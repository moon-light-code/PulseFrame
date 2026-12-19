/*
 * SPDX-FileCopyrightText: 2025 kenway214
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.gamebar

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.net.Uri
import android.os.DeadObjectException
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import rikka.shizuku.Shizuku
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Manages Shizuku binder lifecycle, permission requests, and binding to
 * [ShizukuTelemetryService] so GameBar works on unrooted devices.
 */
object ShizukuBridge {

    private const val TAG = "ShizukuBridge"
    private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    const val REQUEST_CODE_SHIZUKU = 9001

    enum class Status {
        NOT_INSTALLED,
        NOT_RUNNING,
        PERMISSION_REQUIRED,
        CONNECTING,
        CONNECTED_SHELL,
        CONNECTED_ROOT
    }

    interface StatusListener {
        fun onShizukuStatusChanged(status: Status)
    }

    @Volatile
    private var initialized = false
    private lateinit var appContext: Context

    @Volatile
    private var service: IShizukuTelemetryService? = null

    @Volatile
    private var bindingInProgress = false

    @Volatile
    private var cachedUid = -1

    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<StatusListener>()

    private val userServiceArgs by lazy {
        Shizuku.UserServiceArgs(
            ComponentName(appContext.packageName, ShizukuTelemetryService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("telemetry")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            bindingInProgress = false
            if (binder != null && binder.pingBinder()) {
                val stub = IShizukuTelemetryService.Stub.asInterface(binder)
                service = stub
                cachedUid = runCatching { stub.uid }.getOrDefault(2000)
                Log.i(TAG, "Shizuku telemetry service connected (uid=$cachedUid)")
            } else {
                service = null
                cachedUid = -1
            }
            notifyListeners()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            bindingInProgress = false
            service = null
            cachedUid = -1
            Log.w(TAG, "Shizuku telemetry service disconnected")
            notifyListeners()
        }
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        Log.d(TAG, "Shizuku binder received")
        ensureBound()
        notifyListeners()
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        Log.w(TAG, "Shizuku binder dead")
        bindingInProgress = false
        service = null
        cachedUid = -1
        notifyListeners()
    }

    private val permissionResultListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == REQUEST_CODE_SHIZUKU) {
                if (grantResult == PackageManager.PERMISSION_GRANTED) {
                    ensureBound()
                }
                notifyListeners()
            }
        }

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            appContext = context.applicationContext
            initialized = true
            try {
                Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
                Shizuku.addBinderDeadListener(binderDeadListener)
                Shizuku.addRequestPermissionResultListener(permissionResultListener)
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to register Shizuku listeners", t)
            }
            ensureBound()
        }
    }

    fun addStatusListener(listener: StatusListener) {
        listeners.add(listener)
    }

    fun removeStatusListener(listener: StatusListener) {
        listeners.remove(listener)
    }

    fun isShizukuInstalled(context: Context): Boolean {
        return try {
            context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    fun getStatus(context: Context = appContext): Status {
        if (!isShizukuInstalled(context)) return Status.NOT_INSTALLED
        val alive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!alive) return Status.NOT_RUNNING
        val granted = runCatching {
            !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        if (!granted) return Status.PERMISSION_REQUIRED

        val active = service
        if (active != null && active.asBinder().pingBinder()) {
            return if (cachedUid == 0) Status.CONNECTED_ROOT else Status.CONNECTED_SHELL
        }
        ensureBound()
        return Status.CONNECTING
    }

    fun isConnected(): Boolean {
        val active = service ?: return false
        return active.asBinder().pingBinder()
    }

    fun requestPermission() {
        try {
            if (!Shizuku.pingBinder() || Shizuku.isPreV11()) return
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                ensureBound()
                notifyListeners()
            } else {
                Shizuku.requestPermission(REQUEST_CODE_SHIZUKU)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "requestPermission failed", t)
        }
    }

    fun openShizukuOrDownload(context: Context) {
        val launchIntent = context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)
        if (launchIntent != null) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launchIntent)
        } else {
            val webIntent = Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://shizuku.rikka.app/download/")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(webIntent)
        }
    }

    fun ensureBound() {
        if (!initialized) return
        try {
            if (!Shizuku.pingBinder() || Shizuku.isPreV11()) return
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) return
            val active = service
            if (active != null && active.asBinder().pingBinder()) return
            if (bindingInProgress) return
            bindingInProgress = true
            Shizuku.bindUserService(userServiceArgs, serviceConnection)
        } catch (t: Throwable) {
            bindingInProgress = false
            Log.w(TAG, "bindUserService failed", t)
        }
    }

    private inline fun <T> withService(block: (IShizukuTelemetryService) -> T): T? {
        val active = service
        if (active == null || !active.asBinder().pingBinder()) {
            ensureBound()
            return null
        }
        return try {
            block(active)
        } catch (_: DeadObjectException) {
            service = null
            bindingInProgress = false
            ensureBound()
            null
        } catch (t: Throwable) {
            Log.w(TAG, "Shizuku IPC call failed", t)
            null
        }
    }

    fun getForegroundPackage(): String? = withService { it.foregroundPackage }

    fun getFocusedTaskId(): Int = withService { it.focusedTaskId } ?: -1

    fun getSurfaceFlingerFps(targetPackage: String?): Float =
        withService { it.getSurfaceFlingerFps(targetPackage) } ?: -1f

    fun readTextFile(path: String): String? = withService { it.readTextFile(path) }

    fun listDirectory(path: String): Array<String>? = withService { it.listDirectory(path) }

    fun getCpuUsagePercent(): Float = withService { it.cpuUsagePercent } ?: -1f

    fun readThermalServiceTemp(thermalType: Int): String? =
        withService { it.readThermalServiceTemp(thermalType) }

    private fun notifyListeners() {
        val status = runCatching { getStatus() }.getOrDefault(Status.NOT_RUNNING)
        mainHandler.post {
            for (listener in listeners) {
                listener.onShizukuStatusChanged(status)
            }
        }
    }
}
