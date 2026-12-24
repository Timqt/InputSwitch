package com.inputswitch.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.concurrent.TimeUnit

/**
 * Root authorization path: `su -c pm grant/revoke` — for rooted devices
 * where the user has neither Shizuku running nor a PC at hand. Best effort.
 */
object RootHelper {

    /**
     * Runs on a worker thread because `su` blocks for as long as the superuser
     * prompt stays on screen — never on the main thread (ANR). [callback]
     * arrives on the main thread.
     */
    private fun execAsync(context: Context, action: String, grant: Boolean, callback: (Boolean) -> Unit) {
        val appContext = context.applicationContext
        val handler = Handler(Looper.getMainLooper())
        Thread {
            val ok = exec(appContext, action, grant)
            handler.post { callback(ok) }
        }.start()
    }

    private fun exec(context: Context, action: String, grant: Boolean): Boolean {
        val command = "${action} ${context.packageName} android.permission.WRITE_SECURE_SETTINGS"
        var process: Process? = null
        return try {
            val p = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            process = p
            // Close stdin so su never waits on it; pm grant/revoke output is tiny
            // (a few lines at most, far below the pipe buffer).
            p.outputStream.close()
            val finished = p.waitFor(30, TimeUnit.SECONDS)
            if (!finished) {
                p.destroyForcibly()
                false
            } else {
                p.exitValue() == 0 && ImeSwitcher.canDirectSwitch(context) == grant
            }
        } catch (_: Exception) {
            false
        } finally {
            process?.destroy()
        }
    }

    /** Attempts to grant the direct-switch permission via su. */
    fun grantSelf(context: Context, callback: (Boolean) -> Unit) = execAsync(context, "pm grant", true, callback)

    /** Attempts to revoke the direct-switch permission via su. */
    fun revokeSelf(context: Context, callback: (Boolean) -> Unit) = execAsync(context, "pm revoke", false, callback)
}
