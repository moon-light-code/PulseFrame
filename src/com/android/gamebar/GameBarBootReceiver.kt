/*
 * SPDX-FileCopyrightText: 2025 kenway214
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.gamebar

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.UserManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.preference.PreferenceManager

class GameBarBootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (Intent.ACTION_BOOT_COMPLETED == intent.action) {
            val um = context.getSystemService(UserManager::class.java)
            if (um != null && !um.isUserUnlocked) return
            restoreOverlayState(context)
        }
    }

    private fun restoreOverlayState(context: Context) {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val mainEnabled = prefs.getBoolean("game_bar_enable", false)
        val autoEnabled = prefs.getBoolean("game_bar_auto_enable", false)

        if (mainEnabled && Settings.canDrawOverlays(context)) {
            val gameBar = GameBar.getInstance(context)
            gameBar.applyPreferences()
            gameBar.show()
        }

        if (mainEnabled || autoEnabled) {
            val monitorIntent = Intent(context, GameBarMonitorService::class.java)
            try {
                ContextCompat.startForegroundService(context, monitorIntent)
            } catch (_: Exception) {
            }
        }
    }
}
