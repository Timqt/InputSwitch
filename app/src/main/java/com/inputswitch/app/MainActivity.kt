package com.inputswitch.app

import android.app.Activity
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import rikka.shizuku.Shizuku

class MainActivity : Activity() {

    private lateinit var textMode: TextView
    private lateinit var textSecure: TextView
    private lateinit var btnSecure: Button
    private lateinit var textShizuku: TextView
    private lateinit var btnShizuku: Button
    private lateinit var textOverlay: TextView
    private lateinit var btnOverlay: Button
    private lateinit var textNotif: TextView
    private lateinit var btnNotif: Button
    private lateinit var imeContainer: LinearLayout
    private lateinit var swFloating: android.widget.Switch
    private lateinit var swNotification: android.widget.Switch

    /** Guards against onCheckedChanged firing while we sync UI state in onResume. */
    private var syncing = false

    /** Set when launched with EXTRA_SHOW_PICKER; consumed once the window has focus. */
    private var pendingPicker = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        textMode = findViewById(R.id.text_mode)
        textSecure = findViewById(R.id.text_secure)
        btnSecure = findViewById(R.id.btn_secure)
        textShizuku = findViewById(R.id.text_shizuku)
        btnShizuku = findViewById(R.id.btn_shizuku)
        textOverlay = findViewById(R.id.text_overlay)
        btnOverlay = findViewById(R.id.btn_overlay)
        textNotif = findViewById(R.id.text_notif)
        btnNotif = findViewById(R.id.btn_notif)
        imeContainer = findViewById(R.id.ime_container)
        swFloating = findViewById(R.id.sw_floating)
        swNotification = findViewById(R.id.sw_notification)

        btnSecure.setOnClickListener { showAdbGuide() }

        btnShizuku.setOnClickListener {
            when {
                ImeSwitcher.canDirectSwitch(this) -> refresh()
                !ShizukuHelper.installed(this) -> ShizukuHelper.openDownloadPage(this)
                !ShizukuHelper.running() -> showShizukuStartGuide()
                !ShizukuHelper.permitted() -> ShizukuHelper.requestPermission(this)
                else -> tryGrantViaShizuku()
            }
        }
        // Shizuku binder may appear/authorize while we're open; keep in sync.
        Shizuku.addBinderReceivedListenerSticky { runOnUiThread { refresh() } }
        Shizuku.addRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == ShizukuHelper.REQUEST_CODE) {
                runOnUiThread {
                    if (grantResult == PackageManager.PERMISSION_GRANTED) tryGrantViaShizuku()
                    refresh()
                }
            }
        }
        btnOverlay.setOnClickListener {
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
        }
        btnNotif.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
            }
        }

        swFloating.setOnCheckedChangeListener { _, checked ->
            if (syncing) return@setOnCheckedChangeListener
            if (checked && !Settings.canDrawOverlays(this)) {
                syncing = true; swFloating.isChecked = false; syncing = false
                startActivity(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
                )
                return@setOnCheckedChangeListener
            }
            Prefs.setFloating(this, checked)
            FloatingService.start(this)
            sendAction(FloatingService.ACTION_SET_FLOATING, checked)
        }

        swNotification.setOnCheckedChangeListener { _, checked ->
            if (syncing) return@setOnCheckedChangeListener
            if (checked && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                !notificationPermissionGranted()
            ) {
                syncing = true; swNotification.isChecked = false; syncing = false
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
                return@setOnCheckedChangeListener
            }
            Prefs.setNotification(this, checked)
            FloatingService.start(this)
            sendAction(FloatingService.ACTION_SET_NOTIFICATION, checked)
        }
    }

    override fun onResume() {
        super.onResume()
        // Self-heal: a force-stop or app update kills the foreground service
        // even though the toggles are still enabled; revive it on next open.
        if (Prefs.floatingEnabled(this) || Prefs.notificationEnabled(this)) {
            FloatingService.start(this)
        }
        refresh()
        // Fresh instance launched from a background entry point (QS tile,
        // notification): open the system picker once this window has focus.
        if (intent?.getBooleanExtra(EXTRA_SHOW_PICKER, false) == true) {
            intent.removeExtra(EXTRA_SHOW_PICKER)
            pendingPicker = true
            consumePendingPicker()
        }
    }

    /** Opens the system picker when both pending and focused; otherwise waits. */
    private fun consumePendingPicker() {
        if (!pendingPicker || !hasWindowFocus()) return
        pendingPicker = false
        // Give the window a moment to register as the IME client after focus;
        // asking too early makes IMMS silently drop the picker request.
        window.decorView.postDelayed({ ImeSwitcher.showPicker(this) }, 300)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_SHOW_PICKER, false)) {
            intent.removeExtra(EXTRA_SHOW_PICKER)
            pendingPicker = true
            consumePendingPicker()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            // Regaining focus can mean a long time has passed (shade over the app
            // does not pause us); re-sync the permission statuses and IME list.
            refresh()
            consumePendingPicker()
        }
    }

    private fun sendAction(action: String, show: Boolean) {
        startService(
            Intent(this, FloatingService::class.java)
                .setAction(action)
                .putExtra(FloatingService.EXTRA_SHOW, show)
        )
    }

    private fun refresh() {
        syncing = true

        textMode.text =
            if (ImeSwitcher.canDirectSwitch(this)) getString(R.string.mode_direct)
            else getString(R.string.mode_fallback)

        textSecure.text = getString(
            R.string.perm_secure_title,
            if (ImeSwitcher.canDirectSwitch(this)) getString(R.string.status_ok) else getString(R.string.status_no)
        )
        btnSecure.visibility = if (ImeSwitcher.canDirectSwitch(this)) Button.GONE else Button.VISIBLE

        findViewById<LinearLayout>(R.id.row_shizuku).visibility =
            if (ImeSwitcher.canDirectSwitch(this)) LinearLayout.GONE else LinearLayout.VISIBLE
        if (!ImeSwitcher.canDirectSwitch(this)) {
            textShizuku.text = getString(
                R.string.perm_shizuku_title,
                when {
                    !ShizukuHelper.installed(this) -> getString(R.string.shizuku_not_installed)
                    !ShizukuHelper.running() -> getString(R.string.shizuku_not_running)
                    !ShizukuHelper.permitted() -> getString(R.string.shizuku_not_granted)
                    else -> getString(R.string.shizuku_ready)
                }
            )
            btnShizuku.setText(
                when {
                    !ShizukuHelper.installed(this) -> R.string.shizuku_install
                    !ShizukuHelper.running() -> R.string.shizuku_how_to_start
                    !ShizukuHelper.permitted() -> R.string.shizuku_authorize
                    else -> R.string.shizuku_grant
                }
            )
        }

        textOverlay.text = getString(
            R.string.perm_overlay_title,
            if (Settings.canDrawOverlays(this)) getString(R.string.status_ok) else getString(R.string.status_no)
        )
        btnOverlay.visibility = if (Settings.canDrawOverlays(this)) Button.GONE else Button.VISIBLE

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            findViewById<LinearLayout>(R.id.row_notif_perm).visibility = LinearLayout.VISIBLE
            textNotif.text = getString(
                R.string.perm_notif_title,
                if (notificationPermissionGranted()) getString(R.string.status_ok) else getString(R.string.status_no)
            )
            btnNotif.visibility =
                if (notificationPermissionGranted()) Button.GONE else Button.VISIBLE
        } else {
            findViewById<LinearLayout>(R.id.row_notif_perm).visibility = LinearLayout.GONE
        }

        swFloating.isChecked = Prefs.floatingEnabled(this) && Settings.canDrawOverlays(this)
        swNotification.isChecked =
            Prefs.notificationEnabled(this) &&
                (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || notificationPermissionGranted())

        buildImeList()
        syncing = false
    }

    private fun notificationPermissionGranted(): Boolean {
        val nm = getSystemService(NotificationManager::class.java) ?: return false
        return nm.areNotificationsEnabled()
    }

    private fun buildImeList() {
        imeContainer.removeAllViews()
        val density = resources.displayMetrics.density
        val padding = (12 * density).toInt()
        val activity = this@MainActivity

        val hint = TextView(this).apply {
            text = getString(R.string.tap_to_switch)
            textSize = 13f
            setAlpha(0.6f)
        }
        imeContainer.addView(hint)

        for (ime in ImeSwitcher.enabledImes(this)) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(padding, padding, padding, padding)
                addView(ImageView(context).apply {
                    ime.icon?.let { setImageDrawable(it) }
                    layoutParams = LinearLayout.LayoutParams((24 * density).toInt(), (24 * density).toInt())
                })
                addView(TextView(context).apply {
                    text = ime.label
                    textSize = 16f
                    isSingleLine = true
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        marginStart = (12 * density).toInt()
                        weight = 1f
                    }
                })
                if (ime.isCurrent) {
                    addView(TextView(context).apply {
                        text = getString(R.string.current_tag)
                        textSize = 13f
                        setTextColor(
                            if (ImeSwitcher.canDirectSwitch(context)) 0xFF0E9F6E.toInt()
                            else 0xFF888888.toInt()
                        )
                    })
                }
                setOnClickListener {
                    val direct = ImeSwitcher.switchTo(activity, ime.id)
                    Toast.makeText(
                        activity,
                        if (direct) activity.getString(R.string.toast_switched, ime.label)
                        else activity.getString(R.string.toast_pick_fallback),
                        Toast.LENGTH_SHORT
                    ).show()
                    refresh()
                }
            }
            imeContainer.addView(row)
        }
    }

    private fun tryGrantViaShizuku() {
        ShizukuHelper.grantSelf(this) { ok ->
            runOnUiThread {
                Toast.makeText(
                    this,
                    getString(if (ok) R.string.toast_shizuku_granted else R.string.toast_shizuku_failed),
                    Toast.LENGTH_SHORT
                ).show()
                refresh()
            }
        }
    }

    private fun showShizukuStartGuide() {
        android.app.AlertDialog.Builder(this)
            .setTitle(R.string.shizuku_start_title)
            .setMessage(R.string.shizuku_start_text)
            .setPositiveButton(R.string.close, null)
            .show()
    }

    private fun showAdbGuide() {
        val command = "adb shell pm grant $packageName android.permission.WRITE_SECURE_SETTINGS"
        val message = getString(R.string.adb_guide_text, command)
        android.app.AlertDialog.Builder(this)
            .setTitle(R.string.adb_guide_title)
            .setMessage(message)
            .setPositiveButton(R.string.copy) { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("adb", command))
                Toast.makeText(this, R.string.toast_copied, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    companion object {
        const val EXTRA_SHOW_PICKER = "show_picker"
    }
}
