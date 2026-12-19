/*
 * SPDX-FileCopyrightText: 2025 kenway214
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.gamebar

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import com.android.gamebar.utils.SysfsDetector

/**
 * Cross-device FPS meter powered by Shizuku (SurfaceFlinger --latency / --timestats)
 * with legacy sysfs fallback for devices exposing kernel FPS nodes.
 */
class GameBarFpsMeter private constructor(context: Context) {

    companion object {
        @Volatile
        private var INSTANCE: GameBarFpsMeter? = null

        @JvmStatic
        @Synchronized
        fun getInstance(context: Context): GameBarFpsMeter {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: GameBarFpsMeter(context.applicationContext).also { INSTANCE = it }
            }
        }
    }

    private val context: Context = context.applicationContext
    private val prefs: SharedPreferences = PreferenceManager.getDefaultSharedPreferences(this.context)

    @Volatile
    private var currentFps = -1f

    @Volatile
    private var running = false

    fun start() {
        running = true
    }

    fun stop() {
        running = false
        currentFps = -1f
    }

    /**
     * Samples live FPS from Shizuku SurfaceFlinger or legacy sysfs.
     * Should be called from a background thread to avoid blocking the UI thread.
     */
    fun getFps(): Float {
        val method = prefs.getString("game_bar_fps_method", "new")
        if (method == "legacy") {
            val legacy = readLegacyFps()
            if (legacy >= 0f) {
                currentFps = legacy
                return legacy
            }
        }

        if (ShizukuBridge.isConnected()) {
            val fgPkg = ForegroundAppDetector.getForegroundPackageName(context)
            val sfFps = ShizukuBridge.getSurfaceFlingerFps(fgPkg)
            if (sfFps >= 0f) {
                currentFps = sfFps
                return sfFps
            }
        }

        val legacyFallback = readLegacyFps()
        if (legacyFallback >= 0f) {
            currentFps = legacyFallback
            return legacyFallback
        }

        return currentFps
    }

    private fun readLegacyFps(): Float {
        val path = GameBarConfig.fpsSysfsPath ?: return -1f
        val line = SysfsDetector.readText(path) ?: return -1f
        return try {
            if (line.startsWith("fps:")) {
                val parts = line.split(Regex("\\s+"))
                if (parts.size >= 2) parts[1].trim().toFloat() else -1f
            } else {
                line.trim().toFloatOrNull() ?: -1f
            }
        } catch (_: NumberFormatException) {
            -1f
        }
    }
}
