package com.inputswitch.app

import android.app.Activity
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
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

    private lateinit var pillMode: TextView
    private lateinit var pillDirect: TextView
    private lateinit var swDirect: android.widget.Switch
    private lateinit var pillShizuku: TextView
    private lateinit var btnShizuku: Button
    private lateinit var pillOverlay: TextView
    private lateinit var pillNotif: TextView
    private lateinit var btnMore: Button
    private lateinit var imeContainer: LinearLayout
    private lateinit var swFloating: android.widget.Switch
    private lateinit var swNotification: android.widget.Switch
    private lateinit var cardUpdate: LinearLayout
    private lateinit var textUpdate: TextView
    private lateinit var textCheckUpdate: TextView

    /** Guards against onCheckedChanged firing while we sync UI state in onResume. */
    private var syncing = false

    /** One auto update check per process launch. */
    private var checking = false

    /** Set when launched with EXTRA_SHOW_PICKER; consumed once the window has focus. */
    private var pendingPicker = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        pillMode = findViewById(R.id.pill_mode)
        pillDirect = findViewById(R.id.pill_direct)
        swDirect = findViewById(R.id.sw_direct)
        pillShizuku = findViewById(R.id.pill_shizuku)
        btnShizuku = findViewById(R.id.btn_shizuku)
        pillOverlay = findViewById(R.id.pill_overlay)
        pillNotif = findViewById(R.id.pill_notif)
        btnMore = findViewById(R.id.btn_more)
        imeContainer = findViewById(R.id.ime_container)
        swFloating = findViewById(R.id.sw_floating)
        swNotification = findViewById(R.id.sw_notification)
        cardUpdate = findViewById(R.id.card_update)
        textUpdate = findViewById(R.id.text_update)
        textCheckUpdate = findViewById(R.id.text_check_update)

        findViewById<LinearLayout>(R.id.row_overlay).setOnClickListener {
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
        }
        findViewById<LinearLayout>(R.id.row_notif_perm).setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
            }
        }

        btnMore.setOnClickListener { showMoreMenu() }

        swDirect.setOnCheckedChangeListener { _, checked ->
            if (syncing) return@setOnCheckedChangeListener
            if (checked) confirmDirectOn() else confirmDirectOff()
        }

        btnShizuku.setOnClickListener {
            when {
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

        findViewById<LinearLayout>(R.id.card_update).setOnClickListener {
            startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(UpdateChecker.latestReleasePage()))
            )
        }
        textCheckUpdate.setOnClickListener { checkNow(auto = false) }
    }

    override fun onResume() {
        super.onResume()
        // Self-heal: a force-stop or app update kills the foreground service
        // even though the toggles are still enabled; revive it on next open.
        if (Prefs.floatingEnabled(this) || Prefs.notificationEnabled(this)) {
            FloatingService.start(this)
        }
        refresh()
        // Auto check for updates once per process launch, then manual anytime.
        if (!autoCheckDone) {
            autoCheckDone = true
            checkNow(auto = true)
        }
        // Ground-truth IME list via Shizuku when available (some ROMs filter
        // the standard list); re-render once it lands.
        ImeSwitcher.refreshAuthoritativeList(this) { runOnUiThread { refresh() } }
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

    private fun setPill(pill: TextView, ok: Boolean) {
        pill.setText(if (ok) R.string.status_ok else R.string.status_no)
        pill.setBackgroundResource(if (ok) R.drawable.bg_pill_ok else R.drawable.bg_pill_warn)
        pill.setTextColor(getColor(if (ok) R.color.pill_ok_text else R.color.pill_warn_text))
    }

    private fun setPillText(pill: TextView, text: String, ok: Boolean) {
        pill.text = text
        pill.setBackgroundResource(if (ok) R.drawable.bg_pill_ok else R.drawable.bg_pill_warn)
        pill.setTextColor(getColor(if (ok) R.color.pill_ok_text else R.color.pill_warn_text))
    }

    private fun refresh() {
        syncing = true

        val direct = ImeSwitcher.canDirectSwitch(this)

        pillMode.setText(if (direct) R.string.mode_on else R.string.mode_off)
        setPill(pillDirect, direct)
        swDirect.isChecked = direct
        swDirect.visibility = if (direct) android.widget.Switch.VISIBLE else android.widget.Switch.GONE

        // Hide the Shizuku row when it's ready and already authorized: showing
        // it there would only be noise (authorization is handled by the menu).
        val shizukuUsable = ShizukuHelper.installed(this) && ShizukuHelper.running()
        val shizukuVisible = !direct || !shizukuUsable || !ShizukuHelper.permitted()
        findViewById<LinearLayout>(R.id.row_shizuku).visibility =
            if (shizukuVisible) LinearLayout.VISIBLE else LinearLayout.GONE
        findViewById<android.view.View>(R.id.divider_shizuku).visibility =
            if (shizukuVisible) android.view.View.VISIBLE else android.view.View.GONE
        if (shizukuVisible) {
            val shizukuReady = shizukuUsable && ShizukuHelper.permitted()
            setPillText(
                pillShizuku,
                when {
                    !ShizukuHelper.installed(this) -> getString(R.string.shizuku_not_installed)
                    !ShizukuHelper.running() -> getString(R.string.shizuku_not_running)
                    !ShizukuHelper.permitted() -> getString(R.string.shizuku_not_granted)
                    else -> getString(R.string.shizuku_ready)
                },
                shizukuReady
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

        setPill(pillOverlay, Settings.canDrawOverlays(this))

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            findViewById<LinearLayout>(R.id.row_notif_perm).visibility = LinearLayout.VISIBLE
            setPill(pillNotif, notificationPermissionGranted())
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
        val activity = this@MainActivity

        for (ime in ImeSwitcher.enabledImes(this)) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding((10 * density).toInt(), (10 * density).toInt(), (10 * density).toInt(), (10 * density).toInt())
                if (ime.isCurrent) setBackgroundResource(R.drawable.bg_row_current)
                minimumHeight = (52 * density).toInt()

                addView(ImageView(context).apply {
                    ime.icon?.let { setImageDrawable(it) }
                    setBackgroundResource(R.drawable.bg_icon_tile)
                    setPadding((7 * density).toInt(), (7 * density).toInt(), (7 * density).toInt(), (7 * density).toInt())
                    layoutParams = LinearLayout.LayoutParams((34 * density).toInt(), (34 * density).toInt())
                })

                addView(TextView(context).apply {
                    text = ime.label
                    textSize = 15f
                    isSingleLine = true
                    setTextColor(getColor(R.color.text_main))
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
                        textSize = 12f
                        typeface = Typeface.DEFAULT_BOLD
                        setBackgroundResource(R.drawable.bg_pill_accent)
                        setTextColor(getColor(R.color.brand))
                        setPadding(
                            (10 * density).toInt(), (3 * density).toInt(),
                            (10 * density).toInt(), (3 * density).toInt()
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

    private fun checkNow(auto: Boolean) {
        if (checking) return
        checking = true
        if (!auto) textCheckUpdate.setText(R.string.update_checking)
        Thread {
            val tag = UpdateChecker.fetchLatestTagName()
            runOnUiThread {
                checking = false
                val current = currentVersion()
                textCheckUpdate.text = getString(R.string.current_version, current)
                when {
                    tag == null -> {
                        if (!auto) Toast.makeText(this, R.string.update_failed, Toast.LENGTH_SHORT).show()
                    }
                    UpdateChecker.isNewer(tag, current) -> {
                        textUpdate.text = getString(R.string.update_available, tag.removePrefix("v"))
                        cardUpdate.visibility = LinearLayout.VISIBLE
                    }
                    else -> {
                        cardUpdate.visibility = LinearLayout.GONE
                        if (!auto) Toast.makeText(this, R.string.update_latest, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }.start()
    }

    private fun currentVersion(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: ""
    } catch (_: Exception) {
        ""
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

    private fun showMoreMenu() {
        val items = arrayOf(
            getString(R.string.more_adb),
            getString(R.string.root_grant),
            getString(R.string.more_shizuku)
        )
        android.app.AlertDialog.Builder(this)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> showAdbCommand(
                        R.string.adb_guide_title,
                        "adb shell pm grant $packageName android.permission.WRITE_SECURE_SETTINGS"
                    )
                    1 -> {
                        if (ImeSwitcher.canDirectSwitch(this)) {
                            refresh()
                        } else {
                            val ok = RootHelper.grantSelf(this)
                            Toast.makeText(
                                this,
                                getString(if (ok) R.string.toast_root_granted else R.string.toast_root_failed),
                                Toast.LENGTH_SHORT
                            ).show()
                            refresh()
                        }
                    }
                    2 -> btnShizuku.performClick()
                }
            }
            .show()
    }

    private fun confirmDirectOn() {
        android.app.AlertDialog.Builder(this)
            .setTitle(R.string.direct_on_title)
            .setMessage(R.string.direct_on_text)
            .setPositiveButton(R.string.direct_on_confirm) { _, _ -> doGrantDirect() }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun confirmDirectOff() {
        android.app.AlertDialog.Builder(this)
            .setTitle(R.string.direct_off_title)
            .setMessage(R.string.direct_off_text)
            .setPositiveButton(R.string.direct_off_confirm) { _, _ -> doRevokeDirect() }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun doGrantDirect() {
        when {
            ShizukuHelper.running() && ShizukuHelper.permitted() ->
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
            else -> {
                val ok = RootHelper.grantSelf(this)
                if (ok) {
                    Toast.makeText(this, R.string.toast_root_granted, Toast.LENGTH_SHORT).show()
                    refresh()
                } else {
                    showAdbCommand(
                        R.string.adb_guide_title,
                        "adb shell pm grant $packageName android.permission.WRITE_SECURE_SETTINGS"
                    )
                }
            }
        }
    }

    private fun doRevokeDirect() {
        when {
            ShizukuHelper.running() && ShizukuHelper.permitted() ->
            ShizukuHelper.revokeDirectSwitch(this) { ok ->
                runOnUiThread {
                    Toast.makeText(
                        this,
                        getString(
                            if (ok) R.string.toast_direct_off else R.string.toast_revoke_failed
                        ),
                        Toast.LENGTH_SHORT
                    ).show()
                    refresh()
                }
            }
            else -> {
                val ok = RootHelper.revokeSelf(this)
                if (ok) {
                    Toast.makeText(this, R.string.toast_direct_off, Toast.LENGTH_SHORT).show()
                    refresh()
                } else {
                    showAdbCommand(
                        R.string.adb_revoke_title,
                        "adb shell pm revoke $packageName android.permission.WRITE_SECURE_SETTINGS"
                    )
                }
            }
        }
    }

    private fun showAdbCommand(titleRes: Int, command: String) {
        val message = getString(R.string.adb_guide_text, command)
        android.app.AlertDialog.Builder(this)
            .setTitle(titleRes)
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

        private var autoCheckDone = false
    }
}
