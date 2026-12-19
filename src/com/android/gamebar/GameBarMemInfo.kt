/*
 * SPDX-FileCopyrightText: 2025 kenway214
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.gamebar

import android.app.ActivityManager
import android.content.Context
import com.android.gamebar.utils.SysfsDetector
import java.util.Locale

object GameBarMemInfo {

    fun getRamUsage(): String {
        val memInfoText = SysfsDetector.readText(GameBarConfig.procMeminfoPath)
        if (!memInfoText.isNullOrEmpty()) {
            var memTotal = 0L
            var memAvailable = 0L
            for (line in memInfoText.lineSequence()) {
                when {
                    line.startsWith("MemTotal:") -> memTotal = parseMemValue(line)
                    line.startsWith("MemAvailable:") -> memAvailable = parseMemValue(line)
                }
                if (memTotal > 0 && memAvailable > 0) break
            }
            if (memTotal > 0) {
                val usedMb = (memTotal - memAvailable) / 1024L
                return usedMb.toString()
            }
        }

        // Universal Android ActivityManager fallback
        return try {
            val ctx = GameBarConfig.appContext
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val mi = ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            val usedMb = (mi.totalMem - mi.availMem) / (1024L * 1024L)
            usedMb.toString()
        } catch (_: Throwable) {
            "N/A"
        }
    }

    private fun parseMemValue(line: String): Long {
        val parts = line.split(Regex("\\s+"))
        return if (parts.size >= 2) parts[1].toLongOrNull() ?: 0L else 0L
    }

    fun getRamSpeed(): String {
        val path = GameBarConfig.ramFreqPath ?: return "N/A"
        val raw = SysfsDetector.readText(path)?.lineSequence()?.firstOrNull()?.trim()?.toLongOrNull()
            ?: return "N/A"

        val mhz = when {
            raw >= 10_000_000L -> raw / 1_000_000f // Hz -> MHz
            raw >= 10_000L -> raw / 1_000f         // kHz -> MHz
            else -> raw.toFloat()                  // already MHz
        }
        return if (mhz >= 1000f) {
            String.format(Locale.getDefault(), "%.3f GHz", mhz / 1000f)
        } else {
            String.format(Locale.getDefault(), "%.0f MHz", mhz)
        }
    }

    fun getRamTemp(): String {
        val path = GameBarConfig.ramTempPath ?: return "N/A"
        val raw = SysfsDetector.readText(path)?.trim()?.toFloatOrNull() ?: return "N/A"
        val celsius = raw / GameBarConfig.ramTempDivider.toFloat()
        return if (celsius in 0f..150f) {
            String.format(Locale.getDefault(), "%.1f°C", celsius)
        } else {
            "N/A"
        }
    }
}
