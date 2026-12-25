package com.inputswitch.app

import android.content.Context
import android.content.SharedPreferences
import android.database.ContentObserver
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.inputmethod.InputMethodInfo
import android.view.inputmethod.InputMethodManager

/**
 * The single switching engine shared by all entry points
 * (floating panel, notification actions, QS tile, main screen).
 *
 * Two modes:
 *  - Direct switch: writes [Settings.Secure.DEFAULT_INPUT_METHOD]; needs the
 *    WRITE_SECURE_SETTINGS permission granted once via ADB, Root or Shizuku.
 *  - Fallback: shows the system IME picker dialog (no permission required).
 *    It only appears for the focused window, hence the [PickerActivity]
 *    trampoline for the background entry points.
 */
object ImeSwitcher {

    data class ImeInfo(val id: String, val label: String, val icon: Drawable?, val isCurrent: Boolean)

    private const val PREFS = "state"
    private const val KEY_LAST_IME = "last_ime"
    private const val KEY_SEEN_IME = "seen_ime"
    private const val TAG = "InputSwitch"

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun imm(context: Context): InputMethodManager =
        context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager

    fun enabledImes(context: Context): List<ImeInfo> {
        val pm = context.packageManager
        val current = currentImeId(context)
        val imm = imm(context)
        // Note: Settings.Secure.ENABLED_INPUT_METHODS cannot be read directly
        // (blocked for targetSdk 34+). getEnabledInputMethodList() alone is also
        // unreliable on some ROMs (e.g. MuMu Android 15 filters it for third-party
        // callers). Ground truth comes from Shizuku when it is running right now
        // (see refreshAuthoritativeList). Stale cached Shizuku ids are NOT merged
        // when Shizuku is gone — a keyboard disabled since could otherwise come
        // back into the panel and notification.
        val enabled = LinkedHashMap<String, InputMethodInfo>()
        for (info in imm.enabledInputMethodList) enabled[info.id] = info
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            for (info in imm.inputMethodList) {
                if (info.id in enabled) continue
                try {
                    if (imm.getEnabledInputMethodSubtypeList(info, true).isNotEmpty()) {
                        enabled[info.id] = info
                    }
                } catch (_: Exception) {
                }
            }
        }

        val result = LinkedHashMap<String, ImeInfo>()
        for ((_, info) in enabled) {
            result[info.id] = ImeInfo(info.id, info.loadLabel(pm).toString(), info.loadIcon(pm), info.id == current)
        }
        if (ShizukuHelper.running() && ShizukuHelper.permitted()) {
            for (id in Prefs.authoritativeImeIds(context)) {
                if (id in result) continue
                resolveInstalled(context, pm, id)?.let { result[id] = it.copy(id = id, isCurrent = id == current) }
            }
        }
        // Deliberately unsorted: rows keep the system's own order so the list
        // never shuffles under the user's finger after a switch. The current
        // IME is highlighted, not hoisted to the top.
        return result.values.toList()
    }

    /** Finds an installed IME by id via the full method list, then a PM query. */
    private fun resolveInstalled(context: Context, pm: android.content.pm.PackageManager, id: String): ImeInfo? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                val info = imm(context).inputMethodList.firstOrNull { it.id == id }
                if (info != null) {
                    return ImeInfo(id, info.loadLabel(pm).toString(), info.loadIcon(pm), false)
                }
            } catch (_: Exception) {
            }
        }
        val services = try {
            pm.queryIntentServices(
                android.content.Intent("android.view.InputMethod"),
                android.content.pm.PackageManager.GET_META_DATA
            )
        } catch (_: Exception) {
            return null
        }
        for (ri in services) {
            val si = ri.serviceInfo ?: continue
            val cn = android.content.ComponentName(si.packageName, si.name)
            if (cn.flattenToShortString() == id || cn.flattenToString() == id) {
                return ImeInfo(id, ri.loadLabel(pm).toString(), ri.loadIcon(pm), false)
            }
        }
        return null
    }

    /**
     * Refreshes the cached authoritative enabled-IME list via Shizuku.
     * No-op (and [done] is not called) when Shizuku isn't running/permitted,
     * so callers don't re-render unchanged data. [done] runs on a binder thread.
     */
    fun refreshAuthoritativeList(context: Context, done: () -> Unit) {
        if (!ShizukuHelper.running() || !ShizukuHelper.permitted()) return
        ShizukuHelper.readEnabledImeList(context) { raw ->
            if (raw != null) {
                val ids = raw.split(":").filter { it.isNotBlank() }.toSet()
                if (ids.isNotEmpty()) Prefs.setAuthoritativeImeIds(context, ids)
            }
            done()
        }
    }

    fun currentImeId(context: Context): String? =
        Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)

    fun currentImeLabel(context: Context): String {
        val id = currentImeId(context) ?: return context.getString(R.string.unknown)
        // Fast path for notifications / tile: label of the one current IME only,
        // without loading icons for every installed keyboard.
        currentIme(context)?.let { return it.loadLabel(context.packageManager).toString() }
        enabledImes(context).firstOrNull { it.id == id }?.let { return it.label }
        // Currently selected IME may not appear in the enabled list on some ROMs; show its package.
        return id.substringBefore('/')
    }

    /** Icon of the keyboard in use right now, or null when it cannot be resolved. */
    fun currentImeIcon(context: Context): Drawable? = try {
        currentIme(context)?.loadIcon(context.packageManager)
    } catch (_: Exception) {
        null
    }

    /** The current IME from the cheap system list — null when that list is incomplete. */
    private fun currentIme(context: Context): InputMethodInfo? {
        val id = currentImeId(context) ?: return null
        return try {
            imm(context).enabledInputMethodList.firstOrNull { it.id == id }
        } catch (_: Exception) {
            null
        }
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
                refreshTile(context)
                return true
            } catch (e: Exception) {
                android.util.Log.e(TAG, "Direct switch failed for $imeId", e)
            }
        }
        showPicker(context)
        return false
    }

    /** A tile only re-reads its label on [TileService.onStartListening]; nudge it. */
    fun refreshTile(context: Context) {
        try {
            android.service.quicksettings.TileService.requestListeningState(
                context, android.content.ComponentName(context, SwitchTileService::class.java)
            )
        } catch (_: Exception) {
        }
    }

    /**
     * Keeps "last keyboard" pointing at the keyboard the user actually came from,
     * including switches made outside InputSwitch (keyboard's globe key, system
     * settings, etc.). Idempotent with [switchTo], which records the same value.
     */
    fun recordSeenIme(context: Context) {
        val current = currentImeId(context) ?: return
        val p = prefs(context)
        val seen = p.getString(KEY_SEEN_IME, null)
        if (seen == current) return
        val editor = p.edit().putString(KEY_SEEN_IME, current)
        if (seen != null) editor.putString(KEY_LAST_IME, seen)
        editor.apply()
    }

    /**
     * Watches DEFAULT_INPUT_METHOD while the service runs so external switches
     * immediately update last-keyboard memory, the notification text and the tile.
     * [onChange] runs afterwards on the main thread — the bubble refreshes its
     * icon there. Caller must unregister the returned observer in onDestroy.
     */
    fun registerImeObserver(context: Context, onChange: () -> Unit = {}): ContentObserver {
        val appContext = context.applicationContext
        recordSeenIme(appContext)
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                recordSeenIme(appContext)
                refreshTile(appContext)
                SwitchReceiver.refreshNotification(appContext)
                onChange()
            }
        }
        context.contentResolver.registerContentObserver(
            Settings.Secure.getUriFor(Settings.Secure.DEFAULT_INPUT_METHOD), false, observer
        )
        return observer
    }

    /** Toggle between the current IME and the last non-current one. */
    fun cycle(context: Context): Boolean {
        val current = currentImeId(context) ?: return showPicker(context)
        val target = lastImeId(context) ?: otherIme(context, current)?.id
        return if (target != null) switchTo(context, target) else showPicker(context)
    }

    fun lastImeId(context: Context): String? {
        val last = prefs(context).getString(KEY_LAST_IME, null)
        if (last == null || last == currentImeId(context)) return null
        return if (enabledImes(context).any { it.id == last }) last else null
    }

    private fun otherIme(context: Context, current: String): ImeInfo? =
        enabledImes(context).firstOrNull { it.id != current }

    /**
     * Shows the system IME picker; the no-permission fallback path. The system
     * only honors this from the focused window, so from a background entry
     * point use [openPicker] instead.
     */
    fun showPicker(context: Context): Boolean = try {
        imm(context).showInputMethodPicker()
        true
    } catch (e: Exception) {
        android.util.Log.w(TAG, "showPicker failed", e)
        false
    }

    /** System picker from a background entry point (bubble, notification, QS tile). */
    fun openPicker(context: Context) {
        context.startActivity(
            android.content.Intent(context, PickerActivity::class.java)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
