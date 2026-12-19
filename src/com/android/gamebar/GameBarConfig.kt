/*
 * SPDX-FileCopyrightText: 2025 kenway214
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.gamebar

import android.content.Context
import com.android.gamebar.utils.SysfsDetector

/**
 * Centralized configuration for GameBar hardware paths and conversion factors.
 * Uses multi-SoC auto-detection + Shizuku privileged reads, with config.xml fallbacks.
 */
object GameBarConfig {

    lateinit var appContext: Context
        private set

    fun init(ctx: Context) {
        appContext = ctx.applicationContext
    }

    val fpsSysfsPath: String?
        get() = SysfsDetector.getFpsPath()

    val batteryTempPath: String?
        get() = SysfsDetector.getBatteryTempInfo().first
    val batteryTempDivider: Int
        get() = SysfsDetector.getBatteryTempInfo().second

    fun getBatteryTempConfig(): Pair<String?, Int> = SysfsDetector.getBatteryTempInfo()

    val cpuBasePath: String?
        get() = SysfsDetector.getCpuBasePath()

    val cpuTempPath: String?
        get() = SysfsDetector.getCpuTempInfo().first
    val cpuTempDivider: Int
        get() = SysfsDetector.getCpuTempInfo().second

    fun getCpuTempConfig(): Pair<String?, Int> = SysfsDetector.getCpuTempInfo()

    val gpuUsagePath: String?
        get() = if (::appContext.isInitialized) SysfsDetector.getGpuUsagePath(appContext) else null
    val gpuClockPath: String?
        get() = if (::appContext.isInitialized) SysfsDetector.getGpuClockPath(appContext) else null
    val gpuTempPath: String?
        get() = if (::appContext.isInitialized) SysfsDetector.getGpuTempInfo(appContext).first else null
    val gpuTempDivider: Int
        get() = if (::appContext.isInitialized) SysfsDetector.getGpuTempInfo(appContext).second else 1000
    val gpuClockDivider: Int
        get() = if (::appContext.isInitialized) appContext.resources.getInteger(R.integer.config_gpu_clock_divider) else 1000000

    val ramFreqPath: String?
        get() = if (::appContext.isInitialized) SysfsDetector.getRamFreqPath(appContext) else null
    val ramTempPath: String?
        get() = if (::appContext.isInitialized) SysfsDetector.getRamTempInfo(appContext).first else null
    val ramTempDivider: Int
        get() = if (::appContext.isInitialized) SysfsDetector.getRamTempInfo(appContext).second else 1000

    val procStatPath: String
        get() = if (::appContext.isInitialized) appContext.getString(R.string.config_proc_stat_path) else "/proc/stat"
    val procMeminfoPath: String
        get() = if (::appContext.isInitialized) appContext.getString(R.string.config_proc_meminfo_path) else "/proc/meminfo"

    fun isSystemSupported(): Boolean = true
}
