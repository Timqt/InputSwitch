package com.inputswitch.app

import java.util.concurrent.TimeUnit

/**
 * Runs inside the Shizuku server process with shell identity, so `pm grant`,
 * `pm revoke` and `settings get` are permitted without a PC. Bound via
 * Shizuku.bindUserService — it is not an Android Service component and
 * therefore not declared in the manifest.
 */
class ShizukuGrantService : IShizukuGrantService.Stub() {

    override fun grant(packageName: String, permission: String): Int =
        exec(arrayOf("pm", "grant", packageName, permission))

    override fun revoke(packageName: String, permission: String): Int =
        exec(arrayOf("pm", "revoke", packageName, permission))

    override fun readEnabledInputMethods(): String? {
        var process: Process? = null
        return try {
            val p = ProcessBuilder("settings", "get", "secure", "enabled_input_methods")
                .redirectErrorStream(true)
                .start()
            process = p
            p.outputStream.close()
            val output = p.inputStream.bufferedReader().use { it.readText() }.trim()
            val finished = p.waitFor(10, TimeUnit.SECONDS)
            if (finished && p.exitValue() == 0 && output.isNotEmpty() && output != "null") output else null
        } catch (_: Exception) {
            null
        } finally {
            process?.destroy()
        }
    }

    private fun exec(command: Array<String>): Int {
        var process: Process? = null
        return try {
            val p = ProcessBuilder(*command).redirectErrorStream(true).start()
            process = p
            p.outputStream.close()
            if (p.waitFor(15, TimeUnit.SECONDS)) p.exitValue() else {
                p.destroyForcibly()
                -1
            }
        } catch (_: Exception) {
            -1
        } finally {
            process?.destroy()
        }
    }
}
