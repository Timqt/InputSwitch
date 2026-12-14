package com.inputswitch.app

import android.content.Context

/**
 * Root authorization path: `su -c pm grant` — for rooted devices where the
 * user has neither Shizuku running nor a PC at hand. Best effort.
 */
object RootHelper {

    /** Attempts to grant the direct-switch permission via su. */
    fun grantSelf(context: Context): Boolean {
        val command = "pm grant ${context.packageName} android.permission.WRITE_SECURE_SETTINGS"
        return try {
            val process = Runtime.getRuntime().exec(arrayOf("su", "-c", command))
            process.waitFor()
            process.exitValue() == 0 && ImeSwitcher.canDirectSwitch(context)
        } catch (_: Exception) {
            false
        }
    }
}
