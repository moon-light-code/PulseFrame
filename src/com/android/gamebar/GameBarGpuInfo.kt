/*
 * SPDX-FileCopyrightText: 2025 kenway214
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.gamebar

import com.android.gamebar.utils.SysfsDetector
import java.util.Locale

object GameBarGpuInfo {

    fun getGpuUsage(): String {
        val path = GameBarConfig.gpuUsagePath ?: return "N/A"
        val line = SysfsDetector.readText(path) ?: return "N/A"
        val clean = line.replace("%", "").trim()

        // Handle "busy total" (kgsl gpubusy) or "load@freq" (devfreq load)
        if (clean.contains("@")) {
            val pct = clean.substringBefore("@").trim().toIntOrNull()
            return pct?.coerceIn(0, 100)?.toString() ?: "N/A"
        }
        val parts = clean.split(Regex("\\s+"))
        if (parts.size >= 2) {
            val busy = parts[0].toLongOrNull()
            val total = parts[1].toLongOrNull()
            if (busy != null && total != null && total > 0L) {
                return ((busy * 100L) / total).coerceIn(0L, 100L).toString()
            }
        }
        return clean.toFloatOrNull()?.toInt()?.coerceIn(0, 100)?.toString() ?: "N/A"
    }

    fun getGpuClock(): String {
        val path = GameBarConfig.gpuClockPath ?: return "N/A"
        val content = SysfsDetector.readText(path) ?: return "N/A"
        val firstLine = content.lineSequence().firstOrNull()?.trim() ?: return "N/A"

        // Simple single number (Hz, kHz, or MHz depending on SoC driver)
        val raw = firstLine.toLongOrNull()
        if (raw != null) {
            val mhz = when {
                raw >= 10_000_000L -> raw / 1_000_000L // Hz -> MHz
                raw >= 10_000L -> raw / 1_000L         // kHz -> MHz
                else -> raw                             // already MHz
            }
            return mhz.toString()
        }

        // MediaTek gpufreq_status / gpufreq_opp_dump fallback (extract cur_freq / freq = <num>)
        val m = Regex("""(?:cur_)?freq\s*[:=]\s*(\d+)""", RegexOption.IGNORE_CASE).find(content)
        if (m != null) {
            val num = m.groupValues[1].toLongOrNull() ?: return "N/A"
            val mhz = when {
                num >= 10_000_000L -> num / 1_000_000L
                num >= 10_000L -> num / 1_000L
                else -> num
            }
            return mhz.toString()
        }
        return "N/A"
    }

    fun getGpuTemp(): String {
        val path = GameBarConfig.gpuTempPath
        if (path != null) {
            val raw = SysfsDetector.readText(path)?.trim()?.toFloatOrNull()
            if (raw != null) {
                val celsius = raw / GameBarConfig.gpuTempDivider.toFloat()
                if (celsius > 0f && celsius < 150f) {
                    return String.format(Locale.getDefault(), "%.1f", celsius)
                }
            }
        }
        if (ShizukuBridge.isConnected()) {
            // 1 = ThermalService TYPE_GPU
            return ShizukuBridge.readThermalServiceTemp(1) ?: "N/A"
        }
        return "N/A"
    }
}
