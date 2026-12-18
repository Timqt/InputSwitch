package com.inputswitch.app

import android.content.Context
import android.content.Intent
import android.os.Handler
import androidx.core.content.FileProvider
import android.os.Looper
import android.util.Log
import android.widget.Toast
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * D step of the update flow: download the release APK into the app's own
 * files dir, then hand it to the system installer.
 *
 * No new permission: the APK is written under getExternalFilesDir(null),
 * which the system allows to be shared via the [FileProvider] declared in
 * the manifest; installing from a file URI needs no permission either.
 */
object UpdateDownloader {

    private const val TAG = "InputSwitch"

    /** Cancel handle so a "取消" can stop a running download mid-flight. */
    class Handle {
        @Volatile var cancelled = false
        fun cancel() { cancelled = true }
    }

    /** Downloads [url] into [dir]; reports progress and completion on the main thread. */
    fun download(
        url: String,
        dir: File,
        handle: Handle,
        onProgress: (read: Long, total: Long) -> Unit,
        onDone: (file: File?) -> Unit,
    ) {
        Thread {
            var conn: HttpURLConnection? = null
            try {
                val file = File(dir, "update.apk")
                conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = 10_000
                conn.readTimeout = 20_000
                conn.setRequestProperty("User-Agent", "InputSwitch-app")
                val total = conn.contentLengthLong.takeIf { it > 0 } ?: -1L
                conn.inputStream.use { input ->
                    file.outputStream().use { out ->
                        val buf = ByteArray(32 * 1024)
                        var read = 0L
                        while (true) {
                            if (handle.cancelled) break
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            read += n
                            post { onProgress(read, total) }
                        }
                    }
                }
                if (handle.cancelled || file.length() == 0L) {
                    file.delete()
                    post { onDone(null) }
                } else {
                    post { onDone(file) }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Update download failed", e)
                post { onDone(null) }
            } finally {
                conn?.disconnect()
            }
        }.start()
    }

    /** Installs the downloaded APK through the system installer. */
    fun install(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(
            context, "${context.packageName}.fileprovider", file
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { context.startActivity(intent) }
            .onFailure {
                Toast.makeText(context, R.string.update_install_open, Toast.LENGTH_LONG).show()
            }
    }

    private fun post(block: () -> Unit) {
        Handler(Looper.getMainLooper()).post(block)
    }
}
