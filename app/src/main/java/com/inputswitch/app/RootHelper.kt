package com.inputswitch.app

import android.content.Context

/**
 * Root authorization path: `su -c pm grant/revoke` — for rooted devices
 * where the user has neither Shizuku running nor a PC at hand. Best effort.
 */
object RootHelper {

    private fun exec(action: String, context: Context): Boolean = try {
        val command = "${action} ${context.packageName} android.permission.WRITE_SECURE_SETTINGS"
        val process = Runtime.getRuntime().exec(arrayOf("su", "-c", command))
        process.waitFor()
        process.exitValue() == 0 && ImeSwitcher.canDirectSwitch(context)
    } catch (_: Exception) {
        false
    }

    /** Attempts to grant the direct-switch permission via su. */
    fun grantSelf(context: Context): Boolean = exec("pm grant", context)

    /** Attempts to revoke the direct-switch permission via su. */
    fun revokeSelf(context: Context): Boolean = exec("pm revoke", context)
}
