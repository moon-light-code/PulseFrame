/*
 * SPDX-FileCopyrightText: 2025 kenway214
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.gamebar

import android.app.Application
import android.content.Context

class GameBarApplication : Application() {

    companion object {
        @Volatile
        lateinit var appContext: Context
            private set
    }

    override fun onCreate() {
        super.onCreate()
        appContext = applicationContext
        GameBarConfig.init(applicationContext)
        ShizukuBridge.init(applicationContext)
    }
}
