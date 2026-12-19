/*
 * SPDX-FileCopyrightText: 2025 kenway214
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.gamebar

import com.android.gamebar.utils.SysfsDetector
import java.util.Locale

object GameBarCpuInfo {

    private var prevIdle = -1L
    private var prevTotal = -1L

    fun getCpuUsage(): String {
        val line = SysfsDetector.readText(GameBarConfig.procStatPath)?.lineSequence()?.firstOrNull()
        if (line != null && line.startsWith("cpu ")) {
            val parts = line.split(Regex("\\s+"))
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
                    if (prevTotal != -1L && total != prevTotal) {
                        val diffTotal = total - prevTotal
                        val diffIdle = idle - prevIdle
                        val usage = 100 * (diffTotal - diffIdle) / diffTotal
                        prevTotal = total
                        prevIdle = idle
                        return usage.toString()
                    } else {
                        prevTotal = total
                        prevIdle = idle
                    }
                } catch (_: NumberFormatException) {
                }
            }
        }

        // Shizuku fallback (uses `top -b -n 1` / `dumpsys cpuinfo` when /proc/stat is SELinux-blocked)
        if (ShizukuBridge.isConnected()) {
            val pct = ShizukuBridge.getCpuUsagePercent()
            if (pct >= 0f) {
                return pct.toInt().toString()
            }
        }
        return "N/A"
    }

    fun getCpuFrequencies(): List<String> {
        val result = mutableListOf<String>()
        val basePath = GameBarConfig.cpuBasePath ?: return result

        val cpuFolders = SysfsDetector.listDir(basePath)
            .filter { it.matches(Regex("cpu\\d+")) }
            .sortedBy { it.removePrefix("cpu").toIntOrNull() ?: Int.MAX_VALUE }

        for (cpuName in cpuFolders) {
            val freqStr = SysfsDetector.readText("$basePath/$cpuName/cpufreq/scaling_cur_freq")
                ?: SysfsDetector.readText("$basePath/$cpuName/cpufreq/cpuinfo_cur_freq")
            if (!freqStr.isNullOrEmpty()) {
                val khz = freqStr.trim().toIntOrNull()
                if (khz != null) {
                    result.add("$cpuName: ${khz / 1000} MHz")
                } else {
                    result.add("$cpuName: N/A")
                }
            } else {
                result.add("$cpuName: offline")
            }
        }
        return result
    }

    fun getCpuTemp(): String {
        val (path, divider) = GameBarConfig.getCpuTempConfig()
        if (path != null) {
            val line = SysfsDetector.readText(path)
            val raw = line?.trim()?.toFloatOrNull()
            if (raw != null) {
                val celsius = raw / divider.toFloat()
                if (celsius > 0f && celsius < 150f) {
                    return String.format(Locale.getDefault(), "%.1f", celsius)
                }
            }
        }
        if (ShizukuBridge.isConnected()) {
            // 0 = PowerManager / ThermalService TYPE_CPU, 3 = TYPE_SKIN fallback
            return ShizukuBridge.readThermalServiceTemp(0)
                ?: ShizukuBridge.readThermalServiceTemp(3)
                ?: "N/A"
        }
        return "N/A"
    }
}
