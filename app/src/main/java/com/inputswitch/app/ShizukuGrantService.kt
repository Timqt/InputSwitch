package com.inputswitch.app

import android.os.IBinder
import android.os.RemoteException

/**
 * Runs inside the Shizuku server process with shell identity, so `pm grant`
 * is permitted without a PC. Bound via Shizuku.bindUserService — it is not an
 * Android Service component and therefore not declared in the manifest.
 */
class ShizukuGrantService : IShizukuGrantService.Stub() {

    override fun grant(packageName: String, permission: String): Int = try {
        val process = Runtime.getRuntime().exec(arrayOf("pm", "grant", packageName, permission))
        val exited = process.waitFor()
        exited
    } catch (_: Exception) {
        -1
    }
}
