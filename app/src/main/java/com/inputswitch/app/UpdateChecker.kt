package com.inputswitch.app

import java.net.HttpURLConnection
import java.net.URL

/**
 * Update check via the GitHub Releases API — the app's only network call.
 * No telemetry, nothing else is fetched.
 */
object UpdateChecker {

    const val REPO = "Timqt/InputSwitch"
    private const val API = "https://api.github.com/repos/$REPO/releases/latest"

    /** Release page of the latest version (opens in the browser). */
    fun latestReleasePage(): String = "https://github.com/$REPO/releases/latest"

    /**
     * Fetches the latest release tag (e.g. "v1.3.1") from the GitHub API.
     * Blocking — call from a background thread. Null on any failure.
     */
    fun fetchLatestTagName(): String? = try {
        val conn = URL(API).openConnection() as HttpURLConnection
        conn.connectTimeout = 5000
        conn.readTimeout = 5000
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        conn.setRequestProperty("User-Agent", "InputSwitch-app")
        val body = if (conn.responseCode == 200) {
            conn.inputStream.bufferedReader().readText()
        } else {
            null
        }
        conn.disconnect()
        body?.let {
            Regex("\"tag_name\"\\s*:\\s*\"([^\"]+)\"").find(it)?.groupValues?.get(1)
        }
    } catch (_: Exception) {
        null
    }

    /** Component-wise semantic comparison ("v1.3.1" vs "1.3.0"). */
    fun isNewer(latest: String, current: String): Boolean {
        val l = latest.removePrefix("v").split(".").map { it.toIntOrNull() ?: 0 }
        val c = current.removePrefix("v").split(".").map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(l.size, c.size)) {
            val li = l.getOrElse(i) { 0 }
            val ci = c.getOrElse(i) { 0 }
            if (li != ci) return li > ci
        }
        return false
    }
}
