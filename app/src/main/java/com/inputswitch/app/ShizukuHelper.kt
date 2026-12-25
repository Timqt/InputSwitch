package com.inputswitch.app

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import rikka.shizuku.Shizuku

/**
 * Shizuku-based authorization for direct switching.
 *
 * All engine logic keys off WRITE_SECURE_SETTINGS (see [ImeSwitcher.canDirectSwitch]);
 * Shizuku is simply a second way to obtain it — a UserService runs `pm grant`
 * on ourselves through Shizuku's shell, so no per-call Shizuku round-trips
 * are needed afterwards.
 */
object ShizukuHelper {

    const val REQUEST_CODE = 1001
    private const val TAG = "InputSwitch"
    private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    private const val SHIZUKU_RELEASES_URL = "https://github.com/RikkaApps/Shizuku/releases"
    private const val DIRECT_SWITCH_PERMISSION = "android.permission.WRITE_SECURE_SETTINGS"
    private const val USER_SERVICE_VERSION = 4

    /** Shizuku manager app installed? */
    fun installed(context: Context): Boolean = try {
        context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
        true
    } catch (_: Exception) {
        false
    }

    /** Shizuku server (started via wireless debugging or root) alive? */
    fun running(): Boolean = try {
        Shizuku.pingBinder()
    } catch (_: Throwable) {
        false
    }

    /** Our app allowed to use the Shizuku server? */
    fun permitted(): Boolean = try {
        Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) {
        false
    }

    fun requestPermission(activity: Activity) {
        try {
            Shizuku.requestPermission(REQUEST_CODE)
            android.util.Log.i(TAG, "requestPermission sent")
        } catch (t: Throwable) {
            android.util.Log.w(TAG, "requestPermission failed", t)
        }
    }

    /**
     * Runs `pm grant` on ourselves through Shizuku's shell.
     * Callback arrives on a binder thread.
     */
    fun grantSelf(context: Context, callback: (Boolean) -> Unit) {
        shellPm(context, "grant", callback)
    }

    /** Counterpart of [grantSelf]: removes the direct-switch permission. */
    fun revokeDirectSwitch(context: Context, callback: (Boolean) -> Unit) {
        shellPm(context, "revoke", callback)
    }

    private fun shellPm(context: Context, action: String, callback: (Boolean) -> Unit) {
        android.util.Log.i(TAG, "shellPm: $action (running=${running()}, permitted=${permitted()})")
        withUserService<Boolean>(context, { service ->
            if (action == "grant") {
                service.grant(context.packageName, DIRECT_SWITCH_PERMISSION) == 0
            } else {
                service.revoke(context.packageName, DIRECT_SWITCH_PERMISSION) == 0
            }
        }) { ok ->
            android.util.Log.i(TAG, "shellPm: $action done ok=${ok == true}")
            callback(ok == true)
        }
    }

    /**
     * Reads the enabled-IME list from the settings table via the Shizuku
     * UserService (shell identity — immune to IMMS caller filtering).
     * Callback arrives on a binder thread; null when unavailable.
     */
    fun readEnabledImeList(context: Context, callback: (String?) -> Unit) {
        withUserService(context, { service -> service.readEnabledInputMethods() }) { result ->
            android.util.Log.i(TAG, "readEnabledImeList: got=${result?.take(120)}")
            callback(result)
        }
    }

    /**
     * Binds the Shizuku UserService once, runs [block] on its binder thread,
     * unbinds and delivers the result exactly once (null on any failure, or
     * when the connection drops before the service comes up).
     */
    private fun <T> withUserService(
        context: Context,
        block: (IShizukuGrantService) -> T?,
        done: (T?) -> Unit,
    ) {
        val args = Shizuku.UserServiceArgs(ComponentName(context.applicationContext, ShizukuGrantService::class.java))
            .processNameSuffix("grant")
            .version(USER_SERVICE_VERSION)

        val connection = object : ServiceConnection {
            @Volatile private var completed = false

            private fun finish(result: T?) {
                if (completed) return
                completed = true
                try { Shizuku.unbindUserService(args, this, true) } catch (_: Throwable) {}
                done(result)
            }

            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                val result = try {
                    block(IShizukuGrantService.Stub.asInterface(binder))
                } catch (_: Throwable) {
                    null
                }
                finish(result)
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                finish(null)
            }
        }

        try {
            Shizuku.bindUserService(args, connection)
        } catch (_: Throwable) {
            try { Shizuku.unbindUserService(args, connection, true) } catch (_: Throwable) {}
            done(null)
        }
    }

    /** Shizuku's own screen, so the user can start it. */
    fun openApp(context: Context) {
        val launch = context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE) ?: return
        context.startActivity(launch.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun openDownloadPage(context: Context) {
        context.startActivity(
            android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(SHIZUKU_RELEASES_URL))
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
