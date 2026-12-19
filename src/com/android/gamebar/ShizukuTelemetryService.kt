/*
 * SPDX-FileCopyrightText: 2025 kenway214
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.gamebar

import android.content.Context
import android.os.Process
import android.util.Log
import androidx.annotation.Keep
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import kotlin.system.exitProcess

/**
 * Privileged UserService executed by Shizuku (runs as shell UID 2000 or root UID 0).
 * Provides SurfaceFlinger FPS sampling, foreground task inspection, CPU usage,
 * and sysfs/thermalservice access across unrooted and rooted Android devices.
 */
@Keep
class ShizukuTelemetryService : IShizukuTelemetryService.Stub {

    @Suppress("unused")
    private var context: Context? = null

    private var prevCpuTotal = -1L
    private var prevCpuIdle = -1L

    private var cachedLayerPkg: String? = null
    private var cachedLayerName: String? = null
    private var cachedLayerTimeMs = 0L
    private var timestatsEnabled = false

    @Keep
    constructor() : super()

    @Keep
    constructor(context: Context) : super() {
        this.context = context
    }

    override fun destroy() {
        exitProcess(0)
    }

    override fun getUid(): Int = Process.myUid()

    override fun getForegroundPackage(): String? {
        // 1) Try ActivityTaskManager.getTasks(1) via reflection (permitted for shell/root)
        try {
            val atmClass = Class.forName("android.app.ActivityTaskManager")
            val getService = atmClass.getDeclaredMethod("getService")
            getService.isAccessible = true
            val atm = getService.invoke(null)
            val getTasks = atm.javaClass.getMethod("getTasks", Int::class.javaPrimitiveType)
            @Suppress("UNCHECKED_CAST")
            val tasks = getTasks.invoke(atm, 1) as? List<*>
            if (!tasks.isNullOrEmpty()) {
                val task = tasks[0]
                if (task != null) {
                    val topActivity = task.javaClass.getMethod("getTopActivity").invoke(task)
                        ?: runCatching { task.javaClass.getField("topActivity").get(task) }.getOrNull()
                    if (topActivity != null) {
                        val pkg = topActivity.javaClass.getMethod("getPackageName").invoke(topActivity) as? String
                        if (!pkg.isNullOrBlank()) return pkg
                    }
                }
            }
        } catch (_: Throwable) {
        }

        // 2) Fallback: parse dumpsys window displays / windows for mCurrentFocus
        val windowOut = runCommand("dumpsys window displays") ?: runCommand("dumpsys window windows")
        if (!windowOut.isNullOrEmpty()) {
            val regex = Regex("""mCurrentFocus=Window\{[^}]*\s+\S+\s+([A-Za-z0-9_.]+)/""")
            val match = regex.find(windowOut)
            if (match != null) {
                return match.groupValues[1]
            }
        }

        // 3) Fallback: dumpsys activity top
        val actOut = runCommand("dumpsys activity top")
        if (!actOut.isNullOrEmpty()) {
            val regex = Regex("""ACTIVITY\s+([A-Za-z0-9_.]+)/""")
            val match = regex.findAll(actOut).lastOrNull()
            if (match != null) {
                return match.groupValues[1]
            }
        }
        return null
    }

    override fun getFocusedTaskId(): Int {
        try {
            val atmClass = Class.forName("android.app.ActivityTaskManager")
            val getService = atmClass.getDeclaredMethod("getService")
            getService.isAccessible = true
            val atm = getService.invoke(null)
            val getFocusedRootTaskInfo = atm.javaClass.getMethod("getFocusedRootTaskInfo")
            val taskInfo = getFocusedRootTaskInfo.invoke(atm) ?: return -1
            return try {
                taskInfo.javaClass.getField("taskId").getInt(taskInfo)
            } catch (_: NoSuchFieldException) {
                taskInfo.javaClass.getField("mTaskId").getInt(taskInfo)
            }
        } catch (_: Throwable) {
            return -1
        }
    }

    override fun getSurfaceFlingerFps(targetPackage: String?): Float {
        val pkg = targetPackage?.takeIf { it.isNotBlank() && it != "Unknown" }
            ?: getForegroundPackage()

        // Tier 1: SurfaceFlinger --latency on active layer (non-destructive, real-time)
        if (!pkg.isNullOrBlank()) {
            val layer = resolveTargetLayer(pkg)
            if (layer != null) {
                val fpsFromLatency = sampleLatencyFps(layer)
                if (fpsFromLatency >= 0f) {
                    return fpsFromLatency
                }
            }
        }

        // Tier 2: SurfaceFlinger --timestats (works on BLAST / newer Android versions)
        return sampleTimestatsFps(pkg)
    }

    private fun resolveTargetLayer(pkg: String): String? {
        val now = System.currentTimeMillis()
        if (pkg == cachedLayerPkg && cachedLayerName != null && now - cachedLayerTimeMs < 2500L) {
            return cachedLayerName
        }

        val listOut = runCommand("dumpsys SurfaceFlinger --list") ?: return null
        val candidates = listOut.lineSequence()
            .map { it.trim() }
            .filter {
                it.contains(pkg) &&
                    !it.contains("com.pulseframe.overlay") &&
                    !it.contains("com.android.gamebar") &&
                    !it.contains("SnapshotStartingWindow") &&
                    !it.contains("Splash Screen")
            }
            .toList()

        val chosen = candidates.firstOrNull { it.contains("SurfaceView") && it.contains("BLAST") }
            ?: candidates.firstOrNull { it.contains("SurfaceView") }
            ?: candidates.firstOrNull { it.contains("BLAST") }
            ?: candidates.firstOrNull()

        cachedLayerPkg = pkg
        cachedLayerName = chosen
        cachedLayerTimeMs = now
        return chosen
    }

    private fun sampleLatencyFps(layer: String): Float {
        val out = runCommand("dumpsys SurfaceFlinger --latency \"$layer\"") ?: return -1f
        val lines = out.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (lines.size < 3) return -1f

        val timestamps = ArrayList<Long>(lines.size)
        for (i in 1 until lines.size) {
            val parts = lines[i].split(Regex("\\s+"))
            if (parts.size >= 3) {
                val presentNs = parts[1].toLongOrNull() ?: continue
                if (presentNs > 0L && presentNs != Long.MAX_VALUE) {
                    timestamps.add(presentNs)
                }
            }
        }
        if (timestamps.size < 2) return -1f

        timestamps.sort()
        val nowNs = System.nanoTime()
        val latestNs = timestamps.last()
        // If no new frames rendered recently relative to monotonic clock, treat as idle/stale
        if (nowNs - latestNs > 2_000_000_000L) {
            return 0f
        }

        val windowStart = latestNs - 1_500_000_000L
        val recent = timestamps.filter { it >= windowStart }
        if (recent.size < 2) {
            return 0f
        }
        val spanNs = recent.last() - recent.first()
        if (spanNs <= 0L) return -1f
        return ((recent.size - 1).toDouble() * 1_000_000_000.0 / spanNs.toDouble()).toFloat()
    }

    private fun sampleTimestatsFps(targetPkg: String?): Float {
        if (!timestatsEnabled) {
            runCommand("dumpsys SurfaceFlinger --timestats -clear -enable")
            timestatsEnabled = true
            return -1f
        }

        val dump = runCommand("dumpsys SurfaceFlinger --timestats -dump") ?: return -1f
        runCommand("dumpsys SurfaceFlinger --timestats -clear")

        var bestMatchingFps = -1f
        var bestMatchingFrames = -1L
        var bestAnyFps = -1f
        var bestAnyFrames = -1L
        var globalAvgFps = -1f

        var currentLayer: String? = null
        var currentFrames = -1L
        var currentFps = -1f

        fun flushLayer() {
            val layer = currentLayer
            if (layer != null && currentFps >= 0f && currentFrames > 0L && !layer.contains("com.pulseframe.overlay") && !layer.contains("com.android.gamebar")) {
                if (!targetPkg.isNullOrBlank() && layer.contains(targetPkg)) {
                    if (currentFrames > bestMatchingFrames) {
                        bestMatchingFrames = currentFrames
                        bestMatchingFps = currentFps
                    }
                }
                if (!layer.contains("StatusBar") && !layer.contains("NavigationBar")) {
                    if (currentFrames > bestAnyFrames) {
                        bestAnyFrames = currentFrames
                        bestAnyFps = currentFps
                    }
                }
            }
            currentLayer = null
            currentFrames = -1L
            currentFps = -1f
        }

        for (rawLine in dump.lineSequence()) {
            val line = rawLine.trim()
            when {
                line.startsWith("layerName") -> {
                    flushLayer()
                    currentLayer = line.substringAfter("=", "").trim()
                }
                line.startsWith("totalFrames") -> {
                    currentFrames = line.substringAfter("=", "").trim().toLongOrNull() ?: -1L
                }
                line.startsWith("averageFPS") -> {
                    val fpsVal = line.substringAfter("=", "").trim().toFloatOrNull() ?: -1f
                    if (currentLayer == null) {
                        if (globalAvgFps < 0f) globalAvgFps = fpsVal
                    } else {
                        currentFps = fpsVal
                    }
                }
            }
        }
        flushLayer()

        return when {
            bestMatchingFps >= 0f -> bestMatchingFps
            bestAnyFps >= 0f -> bestAnyFps
            else -> globalAvgFps
        }
    }

    override fun readTextFile(path: String?): String? {
        if (path.isNullOrBlank()) return null
        return try {
            val f = File(path)
            if (f.exists() && f.canRead()) f.readText().trim() else null
        } catch (_: Throwable) {
            null
        }
    }

    override fun listDirectory(path: String?): Array<String>? {
        if (path.isNullOrBlank()) return null
        return try {
            val f = File(path)
            if (f.exists() && f.isDirectory) f.list() else null
        } catch (_: Throwable) {
            null
        }
    }

    override fun getCpuUsagePercent(): Float {
        // 1) Try /proc/stat directly
        val statLine = readFirstLine("/proc/stat")
        if (statLine != null && statLine.startsWith("cpu ")) {
            val parts = statLine.split(Regex("\\s+"))
            if (parts.size >= 8) {
                try {
                    val user = parts[1].toLong()
                    val nice = parts[2].toLong()
                    val system = parts[3].toLong()
                    val idle = parts[4].toLong()
                    val iowait = parts[5].toLong()
                    val irq = parts[6].toLong()
                    val softirq = parts[7].toLong()
                    val steal = if (parts.size > 8) parts[8].toLong() else 0L
                    val total = user + nice + system + idle + iowait + irq + softirq + steal
                    if (prevCpuTotal != -1L && total != prevCpuTotal) {
                        val diffTotal = total - prevCpuTotal
                        val diffIdle = idle - prevCpuIdle
                        prevCpuTotal = total
                        prevCpuIdle = idle
                        return ((diffTotal - diffIdle) * 100f / diffTotal).coerceIn(0f, 100f)
                    } else {
                        prevCpuTotal = total
                        prevCpuIdle = idle
                    }
                } catch (_: NumberFormatException) {
                }
            }
        }

        // 2) Fallback: toybox `top -b -n 1` (works on Android 8+ when /proc/stat is SELinux-restricted)
        val topOut = runCommand("top -b -n 1 -m 1") ?: runCommand("top -b -n 1")
        if (!topOut.isNullOrEmpty()) {
            val cpuRegex = Regex("""(\d+(?:\.\d+)?)%cpu.*?(\d+(?:\.\d+)?)%idle""")
            val match = cpuRegex.find(topOut)
            if (match != null) {
                val totalCpu = match.groupValues[1].toFloatOrNull() ?: 0f
                val idleCpu = match.groupValues[2].toFloatOrNull() ?: 0f
                if (totalCpu > 0f) {
                    return (((totalCpu - idleCpu) / totalCpu) * 100f).coerceIn(0f, 100f)
                }
            }
        }

        // 3) Fallback: dumpsys cpuinfo TOTAL line
        val cpuInfo = runCommand("dumpsys cpuinfo")
        if (!cpuInfo.isNullOrEmpty()) {
            val totalMatch = Regex("""(\d+(?:\.\d+)?)%\s+TOTAL:""").find(cpuInfo)
            if (totalMatch != null) {
                return (totalMatch.groupValues[1].toFloatOrNull() ?: -1f).coerceIn(0f, 100f)
            }
        }

        return -1f
    }

    override fun readThermalServiceTemp(thermalType: Int): String? {
        val out = runCommand("dumpsys thermalservice") ?: return null
        val regex = Regex("""Temperature\{mValue=([-\d.]+),\s*mType=(\d+),""")
        var inCurrentHal = false
        for (rawLine in out.lineSequence()) {
            val line = rawLine.trim()
            if (line.startsWith("Current temperatures from HAL:")) {
                inCurrentHal = true
                continue
            }
            if (inCurrentHal && line.isEmpty()) break
            if (inCurrentHal || !out.contains("Current temperatures from HAL:")) {
                val m = regex.find(line)
                if (m != null && m.groupValues[2].toIntOrNull() == thermalType) {
                    val temp = m.groupValues[1].toFloatOrNull()
                    if (temp != null && temp > -40f && temp < 150f) {
                        return String.format(java.util.Locale.US, "%.1f", temp)
                    }
                }
            }
        }
        return null
    }

    private fun readFirstLine(path: String): String? {
        return try {
            File(path).bufferedReader().use { it.readLine() }
        } catch (_: Throwable) {
            null
        }
    }

    private fun runCommand(cmd: String): String? {
        return try {
            val process = Runtime.getRuntime().exec(arrayOf("sh", "-c", cmd))
            val out = BufferedReader(InputStreamReader(process.inputStream)).use { it.readText() }
            process.waitFor()
            out
        } catch (t: Throwable) {
            Log.w("ShizukuTelemetryService", "Command failed: $cmd", t)
            null
        }
    }
}
