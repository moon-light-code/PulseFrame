/*
 * SPDX-FileCopyrightText: 2025 kenway214
 * SPDX-License-Identifier: Apache-2.0
 */


package com.android.gamebar

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.preference.PreferenceManager
import java.util.concurrent.Executors

class GameBarMonitorService : Service() {

    private var handler: Handler? = null
    private var monitorRunnable: Runnable? = null
    @Volatile
    private var isRunning = false

    private var lastForegroundApp = ""
    private var lastGameBarState = false
    private val perAppLogManager = PerAppLogManager.getInstance()
    private val monitorExecutor = Executors.newSingleThreadExecutor()
    @Volatile
    private var monitorBusy = false

    companion object {
        private const val MONITOR_INTERVAL = 2000L // 2 seconds
        private const val CHANNEL_ID = "gamebar_monitor_channel"
        private const val NOTIFICATION_ID = 1001
    }

    override fun onCreate() {
        super.onCreate()
        startForegroundNotification()
        handler = Handler(Looper.getMainLooper())
        monitorRunnable = object : Runnable {
            override fun run() {
                if (isRunning) {
                    scheduleMonitorCheck()
                    if (isRunning && handler != null) {
                        handler!!.postDelayed(this, MONITOR_INTERVAL)
                    }
                }
            }
        }
    }

    private fun startForegroundNotification() {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm != null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.monitor_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
        val launchIntent = Intent(this, GameBarSettingsActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_gamebar)
            .setContentTitle(getString(R.string.monitor_notification_title))
            .setContentText(getString(R.string.monitor_notification_text))
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun scheduleMonitorCheck() {
        val prefs = PreferenceManager.getDefaultSharedPreferences(this)
        val masterEnabled = prefs.getBoolean("game_bar_enable", false)
        if (masterEnabled) {
            if (!lastGameBarState) {
                val gameBar = GameBar.getInstance(this)
                gameBar.applyPreferences()
                gameBar.show()
                lastGameBarState = true
            }
            return
        }

        val autoEnabled = prefs.getBoolean("game_bar_auto_enable", false)
        if (!autoEnabled) {
            if (lastGameBarState) {
                GameBar.getInstance(this).hide()
                lastGameBarState = false
            }
            return
        }

        if (monitorBusy) return
        monitorBusy = true
        monitorExecutor.execute {
            try {
                if (!isRunning) return@execute
                val foreground = ForegroundAppDetector.getForegroundPackageName(this)
                handler?.post { applyForegroundUpdate(foreground) }
            } catch (e: Exception) {
                android.util.Log.e("GameBarMonitorService", "Error detecting foreground app", e)
            } finally {
                monitorBusy = false
            }
        }
    }

    private fun applyForegroundUpdate(foreground: String) {
        try {
            if (!isRunning) return
            val prefs = PreferenceManager.getDefaultSharedPreferences(this)
            if (prefs.getBoolean("game_bar_enable", false)) return
            if (!prefs.getBoolean("game_bar_auto_enable", false)) return

            if (foreground != lastForegroundApp) {
                val autoApps = prefs.getStringSet(
                    GameBarPerAppConfigFragment.PREF_AUTO_APPS,
                    emptySet()
                ) ?: emptySet()

                val shouldShow = autoApps.contains(foreground)

                if (shouldShow && !lastGameBarState) {
                    val gameBar = GameBar.getInstance(this)
                    gameBar.applyPreferences()
                    gameBar.show()
                    lastGameBarState = true
                } else if (!shouldShow && lastGameBarState) {
                    GameBar.getInstance(this).hide()
                    lastGameBarState = false
                }

                if (lastForegroundApp.isNotEmpty() && lastForegroundApp != "Unknown") {
                    perAppLogManager.onAppWentToBackground(this, lastForegroundApp)
                }
                if (foreground.isNotEmpty() && foreground != "Unknown") {
                    perAppLogManager.onAppBecameForeground(this, foreground)
                }
                lastForegroundApp = foreground
            }
        } catch (e: Exception) {
            android.util.Log.e("GameBarMonitorService", "Error applying foreground state", e)
        }
    }
    
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundNotification()
        if (!isRunning) {
            isRunning = true
            handler?.let { h ->
                monitorRunnable?.let { r ->
                    h.post(r)
                }
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        
        handler?.let {
            monitorRunnable?.let { runnable ->
                it.removeCallbacks(runnable)
            }
            it.removeCallbacksAndMessages(null)
        }
        
        // Clean up GameBar instance
        try {
            GameBar.destroyInstance()
        } catch (e: Exception) {
            android.util.Log.e("GameBarMonitorService", "Error destroying GameBar instance", e)
        }
        
        // Clear state variables to prevent lingering references
        lastForegroundApp = ""
        lastGameBarState = false
        handler = null
        monitorRunnable = null
    }
}
