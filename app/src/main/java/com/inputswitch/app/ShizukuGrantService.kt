package com.inputswitch.app

import android.os.IBinder
import android.os.RemoteException

/**
 * Runs inside the Shizuku server process with shell identity, so `pm grant`
 * and `settings get` are permitted without a PC. Bound via
 * Shizuku.bindUserService — it is not an Android Service component and
 * therefore not declared in the manifest.
 */
class ShizukuGrantService : IShizukuGrantService.Stub() {

    override fun grant(packageName: String, permission: String): Int = try {
        val process = Runtime.getRuntime().exec(arrayOf("pm", "grant", packageName, permission))
        process.waitFor()
    } catch (_: Exception) {
        -1
    }

    override fun readEnabledInputMethods(): String? = try {
        val process = Runtime.getRuntime().exec(
            arrayOf("settings", "get", "secure", "enabled_input_methods")
        )
        val output = process.inputStream.bufferedReader().readText().trim()
        process.waitFor()
        if (process.exitValue() == 0 && output.isNotEmpty() && output != "null") output else null
    } catch (_: Exception) {
        null
    }
}
