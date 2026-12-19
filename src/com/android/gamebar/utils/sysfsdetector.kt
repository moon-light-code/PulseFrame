/*
 * SPDX-FileCopyrightText: 2025 kenway214
 * SPDX-FileCopyrightText: 2025 carlos 'klozz' jesus
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.gamebar.utils

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.util.Log
import com.android.gamebar.R
import com.android.gamebar.ShizukuBridge
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Multi-SoC hardware node detector with transparent Shizuku privileged read fallback
 * and Android public API fallbacks so GameBar works across Snapdragon, MediaTek,
 * Exynos, Tensor, and other devices.
 */
object SysfsDetector {
    private const val TAG = "SysfsDetector"

    private val detectedPaths = ConcurrentHashMap<String, String>()
    private val failedKeys = ConcurrentHashMap.newKeySet<String>()
    private val detectedDividers = ConcurrentHashMap<String, Int>()

    /**
     * Reads trimmed text from [path] directly, or via Shizuku if sandboxed.
     */
    fun readText(path: String?): String? {
        if (path.isNullOrBlank()) return null
        try {
            val f = File(path)
            if (f.exists() && f.canRead()) {
                val content = f.readText().trim()
                if (content.isNotEmpty()) return content
            }
        } catch (_: Throwable) {
        }
        if (ShizukuBridge.isConnected()) {
            return ShizukuBridge.readTextFile(path)?.trim()?.takeIf { it.isNotEmpty() }
        }
        return null
    }

    fun listDir(path: String): List<String> {
        try {
            val f = File(path)
            if (f.exists() && f.isDirectory) {
                val direct = f.list()
                if (direct != null && direct.isNotEmpty()) return direct.toList()
            }
        } catch (_: Throwable) {
        }
        if (ShizukuBridge.isConnected()) {
            return ShizukuBridge.listDirectory(path)?.toList() ?: emptyList()
        }
        return emptyList()
    }

    private fun isReadableNode(path: String): Boolean = readText(path) != null

    private fun detectTemperatureDivider(path: String): Int {
        val content = readText(path) ?: return 1000
        val rawValue = content.toFloatOrNull()?.toInt() ?: return 1000
        return when {
            rawValue >= 10000 -> 1000 // millidegrees (e.g., 35000 -> 35.0°C)
            rawValue >= 1000 -> 100   // centidegrees (e.g., 3500 -> 35.0°C)
            rawValue >= 120 -> 10     // decidegrees (e.g., 350 -> 35.0°C)
            else -> 1                 // degrees C
        }
    }

    // ---- Battery Temperature ----

    private val BATTERY_TEMP_PATHS = arrayOf(
        "/sys/class/power_supply/battery/temp",
        "/sys/class/power_supply/battery/batt_temp",
        "/sys/class/power_supply/bms/temp",
        "/sys/class/oplus_chg/battery/temp",
        "/sys/class/oplus_chg/battery/batt_temp",
        "/sys/class/oplus_chg/battery/temperature",
        "/sys/class/oplus_chg/bq27541/temp"
    )

    fun getBatteryTempPath(): String? = detectPath("battery_temp", BATTERY_TEMP_PATHS)

    fun getBatteryTempInfo(): Pair<String?, Int> {
        val path = getBatteryTempPath() ?: return Pair(null, 10)
        val divider = detectedDividers.getOrPut("battery_temp") { detectTemperatureDivider(path) }
        return Pair(path, divider)
    }

    fun getBatteryTempCelsius(context: Context): String {
        val (path, divider) = getBatteryTempInfo()
        if (path != null) {
            val raw = readText(path)?.toFloatOrNull()
            if (raw != null) {
                val c = raw / divider.toFloat()
                if (c in -20f..100f) {
                    return String.format(Locale.getDefault(), "%.1f", c)
                }
            }
        }
        // Universal Android fallback (no sysfs or Shizuku needed)
        try {
            val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val tenths = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            if (tenths != null && tenths != Int.MIN_VALUE && tenths > -200 && tenths < 1000) {
                return String.format(Locale.getDefault(), "%.1f", tenths / 10f)
            }
        } catch (_: Throwable) {
        }
        return "N/A"
    }

    // ---- Thermal Zone Scanner (CPU / GPU / RAM) ----

    private fun findThermalZone(key: String, priorityTypes: Array<String>, keywords: Array<String>): String? {
        detectedPaths[key]?.let { return it }
        if (failedKeys.contains(key)) return null

        val thermalBaseDirs = arrayOf("/sys/class/thermal", "/sys/devices/virtual/thermal")
        val zones = mutableListOf<Pair<String, String>>() // (typeLower, tempPath)

        for (baseDir in thermalBaseDirs) {
            val entries = listDir(baseDir)
            for (entry in entries) {
                if (!entry.startsWith("thermal_zone")) continue
                val typePath = "$baseDir/$entry/type"
                val tempPath = "$baseDir/$entry/temp"
                val typeText = readText(typePath)?.lowercase(Locale.US) ?: continue
                if (readText(tempPath) != null) {
                    zones.add(typeText to tempPath)
                }
            }
            if (zones.isNotEmpty()) break
        }

        for (prio in priorityTypes) {
            val exact = zones.firstOrNull { (type, _) ->
                type == prio || (prio == "cpuss" && type.startsWith("cpuss"))
            }
            if (exact != null) {
                detectedPaths[key] = exact.second
                return exact.second
            }
        }

        for ((type, tempPath) in zones) {
            if (keywords.any { kw -> type.contains(kw) }) {
                val raw = readText(tempPath)?.toFloatOrNull()
                if (raw != null && raw > 0f) {
                    detectedPaths[key] = tempPath
                    return tempPath
                }
            }
        }

        failedKeys.add(key)
        return null
    }

    fun getCpuTempPath(): String? = findThermalZone(
        "cpu_temp",
        arrayOf("cpu_therm", "cpuss", "cpu", "cluster0", "soc_therm", "tsens_tz_sensor0"),
        arrayOf("cpu", "core", "cluster", "tsens", "ap", "soc", "big", "little")
    )

    fun getCpuTempInfo(): Pair<String?, Int> {
        val path = getCpuTempPath() ?: return Pair(null, 1000)
        val divider = detectedDividers.getOrPut("cpu_temp") { detectTemperatureDivider(path) }
        return Pair(path, divider)
    }

    // ---- GPU Discovery (Adreno / Mali / MediaTek / Exynos / Tensor) ----

    fun getGpuUsagePath(context: Context): String? {
        detectedPaths["gpu_usage"]?.let { return it }
        if (failedKeys.contains("gpu_usage")) return null

        val configured = runCatching { context.getString(R.string.config_gpu_usage_path) }.getOrNull()
        val candidates = mutableListOf<String>()
        if (!configured.isNullOrBlank()) candidates.add(configured)
        candidates.addAll(
            listOf(
                "/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage",
                "/sys/class/kgsl/kgsl-3d0/gpubusy",
                "/sys/class/misc/mali0/device/utilization",
                "/sys/kernel/gpu/gpu_busy",
                "/sys/module/ged/parameters/gpu_loading",
                "/proc/mali/utilization"
            )
        )
        // Scan devfreq & platform mali nodes
        for (df in listDir("/sys/class/devfreq")) {
            val lower = df.lowercase(Locale.US)
            if (lower.contains("gpu") || lower.contains("mali") || lower.contains("kgsl") || lower.contains("g3d")) {
                candidates.add("/sys/class/devfreq/$df/load")
                candidates.add("/sys/class/devfreq/$df/device/utilization")
            }
        }
        for (plat in listDir("/sys/devices/platform")) {
            val lower = plat.lowercase(Locale.US)
            if (lower.contains("mali") || lower.contains("gpu")) {
                candidates.add("/sys/devices/platform/$plat/utilization")
                candidates.add("/sys/devices/platform/$plat/misc/mali0/device/utilization")
            }
        }

        for (c in candidates.distinct()) {
            if (isReadableNode(c)) {
                detectedPaths["gpu_usage"] = c
                return c
            }
        }
        failedKeys.add("gpu_usage")
        return null
    }

    fun getGpuClockPath(context: Context): String? {
        detectedPaths["gpu_clock"]?.let { return it }
        if (failedKeys.contains("gpu_clock")) return null

        val configured = runCatching { context.getString(R.string.config_gpu_clock_path) }.getOrNull()
        val candidates = mutableListOf<String>()
        if (!configured.isNullOrBlank()) candidates.add(configured)
        candidates.addAll(
            listOf(
                "/sys/class/kgsl/kgsl-3d0/gpuclk",
                "/sys/class/kgsl/kgsl-3d0/clock_mhz",
                "/sys/kernel/gpu/gpu_clock",
                "/sys/class/misc/mali0/device/clock",
                "/proc/gpufreq/gpufreq_opp_dump",
                "/proc/gpufreqv2/gpufreq_status"
            )
        )
        for (df in listDir("/sys/class/devfreq")) {
            val lower = df.lowercase(Locale.US)
            if (lower.contains("gpu") || lower.contains("mali") || lower.contains("kgsl") || lower.contains("g3d")) {
                candidates.add("/sys/class/devfreq/$df/cur_freq")
            }
        }
        for (plat in listDir("/sys/devices/platform")) {
            val lower = plat.lowercase(Locale.US)
            if (lower.contains("mali") || lower.contains("gpu")) {
                candidates.add("/sys/devices/platform/$plat/cur_freq")
                candidates.add("/sys/devices/platform/$plat/clock")
            }
        }

        for (c in candidates.distinct()) {
            if (isReadableNode(c)) {
                detectedPaths["gpu_clock"] = c
                return c
            }
        }
        failedKeys.add("gpu_clock")
        return null
    }

    fun getGpuTempInfo(context: Context): Pair<String?, Int> {
        detectedPaths["gpu_temp"]?.let { path ->
            val div = detectedDividers.getOrPut("gpu_temp") { detectTemperatureDivider(path) }
            return Pair(path, div)
        }
        if (!failedKeys.contains("gpu_temp")) {
            val configured = runCatching { context.getString(R.string.config_gpu_temp_path) }.getOrNull()
            if (!configured.isNullOrBlank() && isReadableNode(configured)) {
                detectedPaths["gpu_temp"] = configured
                val div = detectedDividers.getOrPut("gpu_temp") { detectTemperatureDivider(configured) }
                return Pair(configured, div)
            }
            val zone = findThermalZone(
                "gpu_temp",
                arrayOf("gpuss-0", "gpuss-1", "gpu_therm", "gpu", "g3d"),
                arrayOf("gpu", "gpuss", "g3d", "mali")
            )
            if (zone != null) {
                val div = detectedDividers.getOrPut("gpu_temp") { detectTemperatureDivider(zone) }
                return Pair(zone, div)
            }
        }
        return Pair(null, 1000)
    }

    // ---- RAM Discovery (Qualcomm DDR / devfreq dmc / mif / dram) ----

    fun getRamFreqPath(context: Context): String? {
        detectedPaths["ram_freq"]?.let { return it }
        if (failedKeys.contains("ram_freq")) return null

        val configured = runCatching { context.getString(R.string.config_ram_freq_path) }.getOrNull()
        val candidates = mutableListOf<String>()
        if (!configured.isNullOrBlank()) candidates.add(configured)
        candidates.add("/sys/devices/system/cpu/bus_dcvs/DDR/cur_freq")
        for (df in listDir("/sys/class/devfreq")) {
            val lower = df.lowercase(Locale.US)
            if (lower.contains("ddr") || lower.contains("dmc") || lower.contains("mif") || lower.contains("dram")) {
                candidates.add("/sys/class/devfreq/$df/cur_freq")
            }
        }
        for (c in candidates.distinct()) {
            if (isReadableNode(c)) {
                detectedPaths["ram_freq"] = c
                return c
            }
        }
        failedKeys.add("ram_freq")
        return null
    }

    fun getRamTempInfo(context: Context): Pair<String?, Int> {
        detectedPaths["ram_temp"]?.let { path ->
            val div = detectedDividers.getOrPut("ram_temp") { detectTemperatureDivider(path) }
            return Pair(path, div)
        }
        if (!failedKeys.contains("ram_temp")) {
            // Search semantic DDR/RAM thermal zones first (don't blindly trust hardcoded thermal_zone27)
            val zone = findThermalZone(
                "ram_temp",
                arrayOf("ddr", "ddr_therm", "dram", "lpddr"),
                arrayOf("ddr", "dram", "lpddr", "mem")
            )
            if (zone != null) {
                val div = detectedDividers.getOrPut("ram_temp") { detectTemperatureDivider(zone) }
                return Pair(zone, div)
            }
            failedKeys.remove("ram_temp")
            val configured = runCatching { context.getString(R.string.config_ram_temp_path) }.getOrNull()
            if (!configured.isNullOrBlank() && isReadableNode(configured)) {
                detectedPaths["ram_temp"] = configured
                val div = detectedDividers.getOrPut("ram_temp") { detectTemperatureDivider(configured) }
                return Pair(configured, div)
            }
            failedKeys.add("ram_temp")
        }
        return Pair(null, 1000)
    }

    // ---- FPS & CPU Base ----

    private val FPS_PATHS = arrayOf(
        "/sys/class/drm/card0/sde_crtc_fps",
        "/sys/class/graphics/fb0/fps",
        "/sys/class/graphics/fb0/measured_fps",
        "/sys/class/drm/sde-crtc-0/measured_fps"
    )

    private fun detectPath(pathType: String, possiblePaths: Array<String>): String? {
        detectedPaths[pathType]?.let { return it }
        if (failedKeys.contains(pathType)) return null

        for (path in possiblePaths) {
            if (isReadableNode(path)) {
                Log.d(TAG, "Detected $pathType: $path")
                detectedPaths[pathType] = path
                return path
            }
        }
        failedKeys.add(pathType)
        return null
    }

    fun getFpsPath(): String? = detectPath("fps", FPS_PATHS)

    fun getCpuBasePath(): String? {
        detectedPaths["cpu_base"]?.let { return it }
        val path = "/sys/devices/system/cpu"
        if (listDir(path).isNotEmpty()) {
            detectedPaths["cpu_base"] = path
            return path
        }
        return null
    }

    fun resetDetection() {
        detectedPaths.clear()
        failedKeys.clear()
        detectedDividers.clear()
        Log.d(TAG, "Sysfs detection cache cleared")
    }

    fun isComponentSupported(component: String): Boolean {
        return when (component) {
            "fps" -> getFpsPath() != null || ShizukuBridge.isConnected()
            "battery_temp" -> true
            "cpu_temp" -> getCpuTempPath() != null || ShizukuBridge.isConnected()
            "cpu_base" -> getCpuBasePath() != null
            else -> false
        }
    }
}
