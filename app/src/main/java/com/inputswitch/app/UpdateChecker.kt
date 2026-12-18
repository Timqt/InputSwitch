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

    /** What the update flow needs, fetched in one request. */
    data class ReleaseInfo(val tagName: String, val apkUrl: String?, val notes: String?)

    /** Release page of the latest version (opens in the browser). */
    fun latestReleasePage(): String = "https://github.com/$REPO/releases/latest"

    /**
     * Fetches the latest release: tag name, the first ".apk" asset's download
     * URL, and the release notes. Blocking — call from a background thread.
     * Null on any failure.
     */
    fun fetchLatestRelease(): ReleaseInfo? {
        val conn = try {
            URL(API).openConnection() as HttpURLConnection
        } catch (_: Exception) {
            return null
        }
        val result = try {
            conn.connectTimeout = 5000
            conn.readTimeout = 5000
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.setRequestProperty("User-Agent", "InputSwitch-app")
            val body = if (conn.responseCode == 200) {
                conn.inputStream.bufferedReader().readText()
            } else {
                null
            }
            if (body == null) null
            else {
                val tag = tagOf(body) ?: return null

                // Prefer an asset that is actually an APK; fall back to the first one.
                val assets = Regex("\"browser_download_url\"\\s*:\\s*\"([^\"]+)\"")
                    .findAll(body).map { it.groupValues[1] }.toList()
                val apkUrl = assets.firstOrNull { it.endsWith(".apk", ignoreCase = true) }
                    ?: assets.firstOrNull()

                ReleaseInfo(tag, apkUrl, notesOf(body))
            }
        } catch (_: Exception) {
            null
        } finally {
            conn.disconnect()
        }
        return result
    }

    private fun tagOf(body: String): String? =
        Regex("\"tag_name\"\\s*:\\s*\"([^\"]+)\"").find(body)?.groupValues?.get(1)

    /** Release notes as one short line: collapse whitespace, trim. */
    private fun notesOf(body: String): String? {
        val notes = Regex("\"body\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"", RegexOption.DOT_MATCHES_ALL)
            .find(body)?.groupValues?.get(1)
            ?.replace("\\n".toRegex(), " ")
            ?.replace("\\\"".toRegex(), "\"")
            ?.replace(Regex("\\s+"), " ")
            ?.trim() ?: return null
        return if (notes.length > 140) "${notes.take(140)}…" else notes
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
