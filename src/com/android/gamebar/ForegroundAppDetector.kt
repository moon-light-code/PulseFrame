/*
 * SPDX-FileCopyrightText: 2025 kenway214
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.gamebar

import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Process
import android.util.Log

object ForegroundAppDetector {

    private const val TAG = "ForegroundAppDetector"
    private var lastKnownPackage = "Unknown"
    private var lastUpdateTime = 0L
    private const val CACHE_TIMEOUT = 500L

    fun getForegroundPackageName(context: Context): String {
        val currentTime = System.currentTimeMillis()
        if (currentTime - lastUpdateTime < CACHE_TIMEOUT && lastKnownPackage != "Unknown") {
            return lastKnownPackage
        }

        // 1) Shizuku privileged foreground task detection (works on any device without Usage Access)
        if (ShizukuBridge.isConnected()) {
            val shizukuPkg = ShizukuBridge.getForegroundPackage()
            if (!shizukuPkg.isNullOrBlank()) {
                lastKnownPackage = shizukuPkg
                lastUpdateTime = currentTime
                return shizukuPkg
            }
        }

        // 2) UsageStatsManager fallback (works on any non-rooted device if Usage Access granted)
        val usagePkg = tryGetFromUsageStats(context)
        if (!usagePkg.isNullOrBlank()) {
            lastKnownPackage = usagePkg
            lastUpdateTime = currentTime
            return usagePkg
        }

        // 3) Legacy ActivityManager fallback (works if built as system app)
        val runningPkg = tryGetRunningTasks(context)
        if (!runningPkg.isNullOrBlank()) {
            lastKnownPackage = runningPkg
            lastUpdateTime = currentTime
            return runningPkg
        }

        return lastKnownPackage
    }

    private fun tryGetFromUsageStats(context: Context): String? {
        try {
            val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return null
            val mode = appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
            if (mode != AppOpsManager.MODE_ALLOWED) return null

            val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return null
            val endTime = System.currentTimeMillis()
            val beginTime = endTime - 60_000L
            val events = usm.queryEvents(beginTime, endTime)
            val event = UsageEvents.Event()
            var latestPkg: String? = null
            var latestTime = 0L
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                if (event.eventType == UsageEvents.Event.ACTIVITY_RESUMED && event.timeStamp > latestTime) {
                    latestTime = event.timeStamp
                    latestPkg = event.packageName
                }
            }
            return latestPkg
        } catch (e: Exception) {
            Log.w(TAG, "UsageStatsManager query failed", e)
            return null
        }
    }

    @Suppress("DEPRECATION")
    private fun tryGetRunningTasks(context: Context): String? {
        try {
            if (context.checkSelfPermission("android.permission.GET_TASKS") == PackageManager.PERMISSION_GRANTED) {
                val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                val tasks = am.getRunningTasks(1)
                if (tasks.isNotEmpty()) {
                    tasks[0].topActivity?.let { return it.packageName }
                }
            }
        } catch (_: Exception) {
        }
        return null
    }
}
