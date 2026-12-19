/*
 * SPDX-FileCopyrightText: 2025 kenway214
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.gamebar

import android.content.Context
import java.io.File

/**
 * Provides scoped external storage directory accessible without MANAGE_EXTERNAL_STORAGE
 * on Android 10–16, matching FileProvider's <external-files-path>.
 */
object GameBarLogStorage {

    fun getLogDir(context: Context = GameBarApplication.appContext): File {
        val dir = context.getExternalFilesDir(null) ?: context.filesDir
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return dir
    }
}
