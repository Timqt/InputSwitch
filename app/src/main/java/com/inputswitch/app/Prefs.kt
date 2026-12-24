package com.inputswitch.app

import android.content.Context

/** Tiny typed wrapper over the single SharedPreferences file. */
object Prefs {
    private fun sp(context: Context) = context.getSharedPreferences("state", Context.MODE_PRIVATE)

    fun floatingEnabled(context: Context) = sp(context).getBoolean("floating", false)
    fun setFloating(context: Context, value: Boolean) =
        sp(context).edit().putBoolean("floating", value).apply()

    fun notificationEnabled(context: Context) = sp(context).getBoolean("notification", false)
    fun setNotification(context: Context, value: Boolean) =
        sp(context).edit().putBoolean("notification", value).apply()

    fun bubbleX(context: Context) = sp(context).getInt("bubble_x", 48)
    fun bubbleY(context: Context) = sp(context).getInt("bubble_y", 240)
    fun setBubblePos(context: Context, x: Int, y: Int) =
        sp(context).edit().putInt("bubble_x", x).putInt("bubble_y", y).apply()

    /** Edge-docked state: bubble sits at a screen edge, partly off-screen. */
    fun bubbleDocked(context: Context) = sp(context).getBoolean("bubble_docked", false)
    fun bubbleSide(context: Context) = sp(context).getInt("bubble_side", 0)
    fun setBubbleDock(context: Context, docked: Boolean, side: Int) =
        sp(context).edit().putBoolean("bubble_docked", docked).putInt("bubble_side", side).apply()

    /** Vertical position while docked at an edge (independent of the undocked x/y spot). */
    fun bubbleDockY(context: Context) = sp(context).getInt("bubble_dock_y", bubbleY(context))
    fun setBubbleDockY(context: Context, y: Int) =
        sp(context).edit().putInt("bubble_dock_y", y).apply()

    /**
     * Enabled-IME ids read via Shizuku (ground truth on quirky ROMs).
     * Empty string = never read; consumed by ImeSwitcher.enabledImes().
     */
    fun authoritativeImeIds(context: Context) =
        sp(context).getString("authoritative_ime_ids", "")?.split(":")?.filter { it.isNotBlank() }?.toSet().orEmpty()

    fun setAuthoritativeImeIds(context: Context, ids: Set<String>) =
        sp(context).edit().putString("authoritative_ime_ids", ids.joinToString(":")).apply()

    /** Update the user dismissed ("I know, don't remind me") — remembered per version. */
    fun ignoredUpdateTag(context: Context): String? =
        sp(context).getString("ignored_update", null)

    fun setIgnoredUpdate(context: Context, tag: String?) =
        sp(context).edit().putString("ignored_update", tag).apply()

    /** Version whose APK is already downloaded, so reopening doesn't re-download. */
    fun downloadedUpdateTag(context: Context): String? =
        sp(context).getString("downloaded_update", null)

    fun setDownloadedUpdate(context: Context, tag: String?) =
        sp(context).edit().putString("downloaded_update", tag).apply()
}
