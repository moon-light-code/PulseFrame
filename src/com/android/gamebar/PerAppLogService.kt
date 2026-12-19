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
import android.widget.Toast
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.app.NotificationCompat
import java.util.concurrent.Executors

/**
 * Dedicated service for per-app logging that runs independently of GameBar display logic.
 * This service only monitors foreground app changes for logging purposes and doesn't 
 * interfere with GameBar functionality.
 */
class PerAppLogService : Service() {

    private var handler: Handler? = null
    private var monitorRunnable: Runnable? = null
    @Volatile
    private var isRunning = false

    private var lastForegroundApp = ""
    private val perAppLogManager = PerAppLogManager.getInstance()
    private val monitorExecutor = Executors.newSingleThreadExecutor()
    @Volatile
    private var checkBusy = false

    companion object {
        private const val TAG = "PerAppLogService"
        private const val MONITOR_INTERVAL = 1000L // 1 second for responsive logging
        private const val CHANNEL_ID = "gamebar_perapp_log_channel"
        private const val NOTIFICATION_ID = 1002
    }

    override fun onCreate() {
        super.onCreate()
        startForegroundNotification()
        handler = Handler(Looper.getMainLooper())
        monitorRunnable = object : Runnable {
            override fun run() {
                if (isRunning) {
                    monitorForPerAppLogging()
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
        val launchIntent = Intent(this, GameBarLogActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_gamebar)
            .setContentTitle(getString(R.string.monitor_notification_title))
            .setContentText("Recording per-app performance logs")
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundNotification()
        if (!isRunning) {
            Log.d(TAG, "Starting per-app logging service")
            isRunning = true
            handler?.let { h ->
                monitorRunnable?.let { r ->
                    h.post(r)
                }
            }
        }
        return START_STICKY
    }

    private fun monitorForPerAppLogging() {
        if (!isRunning) return
        val gameDataExport = GameDataExport.getInstance()
        if (gameDataExport.getLoggingMode() != GameDataExport.LoggingMode.PER_APP ||
            !gameDataExport.isCapturing()) {
            Log.d(TAG, "Per-app logging not active, stopping service")
            stopSelf()
            return
        }

        if (checkBusy) return
        checkBusy = true
        monitorExecutor.execute {
            try {
                if (!isRunning) return@execute
                val foreground = ForegroundAppDetector.getForegroundPackageName(this)
                handler?.post { applyForegroundLogUpdate(foreground) }
            } catch (e: Exception) {
                Log.e(TAG, "Error in monitorForPerAppLogging", e)
            } finally {
                checkBusy = false
            }
        }
    }

    private fun applyForegroundLogUpdate(foreground: String) {
        try {
            if (!isRunning) return
            if (foreground != lastForegroundApp) {
                Log.d(TAG, "Foreground app changed from $lastForegroundApp to $foreground")

                if (lastForegroundApp.isNotEmpty() && lastForegroundApp != "Unknown") {
                    if (perAppLogManager.isAppLoggingActive(lastForegroundApp)) {
                        Log.d(TAG, "Stopping logging for $lastForegroundApp")
                        perAppLogManager.onAppWentToBackground(this, lastForegroundApp)
                    }
                }

                if (foreground.isNotEmpty() && foreground != "Unknown") {
                    if (perAppLogManager.isAppLoggingEnabled(this, foreground)) {
                        Log.d(TAG, "Starting logging for $foreground")
                        perAppLogManager.onAppBecameForeground(this, foreground)
                    }
                }

                lastForegroundApp = foreground
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error in applyForegroundLogUpdate", e)
        }
    }

    private fun getAppName(packageName: String): String {
        return try {
            val pm = packageManager
            val appInfo = pm.getApplicationInfo(packageName, 0)
            pm.getApplicationLabel(appInfo).toString()
        } catch (e: Exception) {
            packageName // Fallback to package name
        }
    }

    private fun showToast(message: String) {
        handler?.post {
            try {
                Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Log.w(TAG, "Failed to show toast: $message", e)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }

    override fun onDestroy() {
        super.onDestroy()
        Log.d(TAG, "Stopping per-app logging service")
        isRunning = false

        handler?.let {
            monitorRunnable?.let { runnable ->
                it.removeCallbacks(runnable)
            }
            it.removeCallbacksAndMessages(null)
        }

        // Stop all active per-app logging sessions
        perAppLogManager.stopAllPerAppLogging()

        // Clear state variables
        lastForegroundApp = ""
        handler = null
        monitorRunnable = null
    }
}
