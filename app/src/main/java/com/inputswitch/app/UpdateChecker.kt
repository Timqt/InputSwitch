package com.inputswitch.app

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Update check via the GitHub Releases API — the app's only network call.
 * No telemetry, nothing else is fetched.
 */
object UpdateChecker {

    private const val API = "https://api.github.com/repos/Timqt/InputSwitch/releases/latest"

    /** What the update flow needs, fetched in one request. */
    data class ReleaseInfo(val tagName: String, val apkUrl: String?, val notes: String?)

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
            if (conn.responseCode != 200) {
                null
            } else {
                val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                val tag = json.optString("tag_name").takeIf { it.isNotBlank() }

                // Prefer an asset that is actually an APK; fall back to the first one.
                val assets = json.optJSONArray("assets")
                var firstUrl: String? = null
                var apkUrl: String? = null
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val url = assets.optJSONObject(i)?.optString("browser_download_url").orEmpty()
                        if (url.isEmpty()) continue
                        if (firstUrl == null) firstUrl = url
                        if (url.endsWith(".apk", ignoreCase = true)) {
                            apkUrl = url
                            break
                        }
                    }
                }

                val notes = plainNotes(json.optString("body"))

                if (tag == null) null else ReleaseInfo(tag, apkUrl ?: firstUrl, notes)
            }
        } catch (_: Exception) {
            null
        } finally {
            conn.disconnect()
        }
        return result
    }

    /** Longer release notes are cut for the update card. */
    private const val NOTES_MAX = 220

    /**
     * GitHub's release body as plain text for the update card. Markdown marks
     * are dropped. So is the "Full Changelog" compare line and the "… in
     * <link>" tail GitHub puts after each change: those are web links, they
     * lead nowhere from the app, and a long URL wraps mid-token on a phone.
     */
    fun plainNotes(body: String): String {
        val text = body.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("**Full Changelog**") }
            .map { line ->
                line
                    .replace(Regex("^#+\\s*"), "")
                    .replace(Regex("^[-*+]\\s+"), "· ")
                    .replace("**", "")
                    .replace(Regex("\\[([^\\]]+)]\\([^)]*\\)"), "$1")
                    .replace(Regex("\\s+in\\s+https?://\\S+$"), "")
                    .replace(Regex("<[^>]+>"), "")
                    .trim()
            }
            .filter { it.isNotEmpty() && !it.matches(Regex("https?://\\S+")) }
            .joinToString("\n")
        return if (text.length > NOTES_MAX) text.take(NOTES_MAX).trimEnd() + "…" else text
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
