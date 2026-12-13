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
    private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    private const val SHIZUKU_RELEASES_URL = "https://github.com/RikkaApps/Shizuku/releases"
    private const val DIRECT_SWITCH_PERMISSION = "android.permission.WRITE_SECURE_SETTINGS"
    private const val USER_SERVICE_VERSION = 1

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
        } catch (_: Throwable) {
        }
    }

    /**
     * Runs `pm grant <self> WRITE_SECURE_SETTINGS` via a Shizuku UserService,
     * then reports the result. Callback arrives on a binder thread.
     */
    fun grantSelf(context: Context, callback: (Boolean) -> Unit) {
        val args = Shizuku.UserServiceArgs(ComponentName(context, ShizukuGrantService::class.java))
            .processNameSuffix("grant")
            .version(USER_SERVICE_VERSION)

        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                var ok = false
                try {
                    val service = IShizukuGrantService.Stub.asInterface(binder)
                    ok = service.grant(context.packageName, DIRECT_SWITCH_PERMISSION) == 0
                } catch (_: Throwable) {
                } finally {
                    try { Shizuku.unbindUserService(args, this, true) } catch (_: Throwable) {}
                }
                callback(ok)
            }

            override fun onServiceDisconnected(name: ComponentName?) {}
        }

        try {
            Shizuku.bindUserService(args, connection)
        } catch (_: Throwable) {
            callback(false)
        }
    }

    fun openDownloadPage(context: Context) {
        context.startActivity(
            android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(SHIZUKU_RELEASES_URL))
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
