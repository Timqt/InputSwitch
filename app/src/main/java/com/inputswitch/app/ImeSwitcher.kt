package com.inputswitch.app

import android.content.Context
import android.content.SharedPreferences
import android.graphics.drawable.Drawable
import android.provider.Settings
import android.view.inputmethod.InputMethodInfo
import android.view.inputmethod.InputMethodManager

/**
 * The single switching engine shared by all entry points
 * (floating panel, notification actions, QS tile, main screen).
 *
 * Two modes:
 *  - Direct switch: writes [Settings.Secure.DEFAULT_INPUT_METHOD]; needs the
 *    WRITE_SECURE_SETTINGS permission granted once via ADB.
 *  - Fallback: shows the system IME picker dialog (no permission required).
 */
object ImeSwitcher {

    data class ImeInfo(val id: String, val label: String, val icon: Drawable?, val isCurrent: Boolean)

    private const val PREFS = "state"
    private const val KEY_LAST_IME = "last_ime"
    private const val TAG = "InputSwitch"

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun imm(context: Context): InputMethodManager =
        context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager

    fun enabledImes(context: Context): List<ImeInfo> {
        val pm = context.packageManager
        val current = currentImeId(context)
        // Note: Settings.Secure.ENABLED_INPUT_METHODS cannot be read directly
        // (blocked for targetSdk 34+), and some Android 15 ROMs return an
        // incomplete enabled list to third-party callers — verified against
        // `ime list -s` on MuMu. The public enabled-list API is what other
        // switcher apps use; on stock Android it returns the full list.
        return imm(context).enabledInputMethodList
            .map { info: InputMethodInfo ->
                ImeInfo(info.id, info.loadLabel(pm).toString(), info.loadIcon(pm), info.id == current)
            }
            .sortedWith(compareByDescending<ImeInfo> { it.isCurrent }.thenBy { it.label.lowercase() })
    }

    fun currentImeId(context: Context): String? =
        Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)

    fun currentImeLabel(context: Context): String {
        val id = currentImeId(context) ?: return context.getString(R.string.unknown)
        enabledImes(context).firstOrNull { it.id == id }?.let { return it.label }
        // Currently selected IME may not appear in the enabled list on some ROMs; show its package.
        return id.substringBefore('/')
    }

    fun canDirectSwitch(context: Context): Boolean =
        context.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED

    /**
     * Switch to the given IME. Records the current IME as "last" so that
     * [cycle] can toggle back and forth.
     *
     * @return true if switched directly, false if the picker fallback was used.
     */
    fun switchTo(context: Context, imeId: String): Boolean {
        val current = currentImeId(context)
        if (current != null && current != imeId) {
            prefs(context).edit().putString(KEY_LAST_IME, current).apply()
        }
        if (canDirectSwitch(context)) {
            try {
                Settings.Secure.putString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD, imeId)
                return true
            } catch (e: Exception) {
                android.util.Log.e(TAG, "Direct switch failed for $imeId", e)
            }
        }
        showPicker(context)
        return false
    }

    /** Toggle between the current IME and the last non-current one. */
    fun cycle(context: Context): Boolean {
        val current = currentImeId(context) ?: return showPicker(context)
        val last = prefs(context).getString(KEY_LAST_IME, null)
        val target = if (last != null && last != current) last else otherIme(context, current)?.id
        return if (target != null) switchTo(context, target) else showPicker(context)
    }

    fun lastImeId(context: Context): String? {
        val last = prefs(context).getString(KEY_LAST_IME, null)
        if (last == null || last == currentImeId(context)) return null
        return if (enabledImes(context).any { it.id == last }) last else null
    }

    private fun otherIme(context: Context, current: String): ImeInfo? =
        enabledImes(context).firstOrNull { it.id != current }

    /** Shows the system IME picker; the no-permission fallback path. */
    fun showPicker(context: Context): Boolean = try {
        imm(context).showInputMethodPicker()
        true
    } catch (e: Exception) {
        android.util.Log.w("InputSwitch", "showPicker failed", e)
        false
    }

    /**
     * Switch from a background entry point (notification button, QS tile,
     * floating panel). Direct switching works anywhere; the system picker,
     * however, is only shown to the focused window (Android 12+), so without
     * the direct-switch permission we bring the app to the front instead and
     * let [MainActivity] open the picker once it has focus.
     */
    fun switchOrOpenPicker(context: Context, imeId: String) {
        if (canDirectSwitch(context)) {
            switchTo(context, imeId)
            return
        }
        context.startActivity(
            android.content.Intent(context, MainActivity::class.java)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(MainActivity.EXTRA_SHOW_PICKER, true)
        )
    }
}
