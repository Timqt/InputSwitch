package com.inputswitch.app

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * In-memory ring buffer of diagnostic lines, shown in-app via the 「调试日志」
 * button on the main screen so users can copy it without a PC or logcat.
 * Last 300 lines are kept.
 */
object DebugLog {

    private const val MAX_LINES = 300
    private val lines = ArrayDeque<String>()
    private val time = SimpleDateFormat("HH:mm:ss", Locale.US)

    fun add(message: String) {
        val stamp = time.format(Date())
        synchronized(lines) {
            lines.addLast("$stamp  $message")
            while (lines.size > MAX_LINES) lines.removeFirst()
        }
    }

    fun snapshot(): String = synchronized(lines) { lines.joinToString("\n") }
}
