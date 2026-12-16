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
import android.view.View
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import rikka.shizuku.Shizuku

class MainActivity : Activity() {

    private lateinit var cardUpdate: LinearLayout
    private lateinit var textUpdate: TextView
    private lateinit var pillMode: TextView
    private lateinit var btnMore: TextView
    private lateinit var imeContainer: LinearLayout
    private lateinit var swFloating: android.widget.Switch
    private lateinit var swNotification: android.widget.Switch
    private lateinit var textCheckUpdate: TextView

    // Permission keycaps (built in code, 2x2 grid)
    private lateinit var directCard: PermCard
    private lateinit var swDirect: android.widget.Switch
    private lateinit var shizukuCard: PermCard
    private lateinit var btnShizuku: TextView
    private lateinit var overlayCard: PermCard
    private lateinit var notifCard: PermCard

    /** One permission keycap: status LED + text, optional action view at top-right. */
    private class PermCard(val root: FrameLayout, val dot: View, val status: TextView)

    /** Guards against onCheckedChanged firing while we sync UI state in onResume. */
    private var syncing = false

    /** One auto update check per process launch. */
    private var checking = false

    /** Set when launched with EXTRA_SHOW_PICKER; consumed once the window has focus. */
    private var pendingPicker = false

    private fun p(dp: Int): Int = (dp * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        cardUpdate = findViewById(R.id.card_update)
        textUpdate = findViewById(R.id.text_update)
        pillMode = findViewById(R.id.pill_mode)
        btnMore = findViewById(R.id.btn_more)
        imeContainer = findViewById(R.id.ime_container)
        swFloating = findViewById(R.id.sw_floating)
        swNotification = findViewById(R.id.sw_notification)
        textCheckUpdate = findViewById(R.id.text_check_update)

        buildPermCards()

        cardUpdate.setOnClickListener {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(UpdateChecker.latestReleasePage())))
        }
        textCheckUpdate.setOnClickListener { checkNow(auto = false) }
        btnMore.setOnClickListener { showMoreMenu() }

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
                Toast.makeText(this, R.string.toast_overlay_missing, Toast.LENGTH_LONG).show()
                openOverlaySettings()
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
                requestNotifications()
                return@setOnCheckedChangeListener
            }
            Prefs.setNotification(this, checked)
            FloatingService.start(this)
            sendAction(FloatingService.ACTION_SET_NOTIFICATION, checked)
        }
    }

    // ---- Permission keycaps ------------------------------------------------

    private fun buildPermCards() {
        val grid = findViewById<GridLayout>(R.id.perm_grid)

        swDirect = keycapSwitch()
        directCard = permCard(R.drawable.ic_key, R.string.perm_secure_title, swDirect)
        directCard.root.setOnClickListener { swDirect.performClick() }
        swDirect.setOnCheckedChangeListener { _, checked ->
            if (syncing) return@setOnCheckedChangeListener
            if (checked) confirmDirectOn() else confirmDirectOff()
        }

        btnShizuku = keycapButton()
        btnShizuku.setOnClickListener { shizukuAction() }
        shizukuCard = permCard(R.drawable.ic_diamond, R.string.perm_shizuku_title, btnShizuku)
        shizukuCard.root.setOnClickListener { shizukuAction() }

        overlayCard = permCard(R.drawable.ic_layers, R.string.perm_overlay_title, null)
        overlayCard.root.setOnClickListener { openOverlaySettings() }

        notifCard = permCard(R.drawable.ic_bell, R.string.perm_notif_title, null)
        notifCard.root.setOnClickListener { requestNotifications() }

        listOf(directCard, shizukuCard, overlayCard, notifCard).forEachIndexed { i, card ->
            val lp = GridLayout.LayoutParams(GridLayout.spec(i / 2, 1f), GridLayout.spec(i % 2, 1f))
            lp.width = 0
            lp.height = GridLayout.LayoutParams.WRAP_CONTENT
            lp.leftMargin = if (i % 2 == 1) p(12) else 0
            lp.topMargin = if (i / 2 == 1) p(12) else 0
            grid.addView(card.root, lp)
        }
    }

    private fun permCard(iconRes: Int, titleRes: Int, action: View?): PermCard {
        val dot = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(p(16), p(16)).apply { marginEnd = p(6) }
        }
        val status = TextView(this).apply {
            textSize = 12f
            letterSpacing = 0.02f
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(p(14), p(12), p(14), p(16))
            addView(ImageView(context).apply {
                setImageResource(iconRes)
                setColorFilter(getColor(R.color.fg))
                layoutParams = LinearLayout.LayoutParams(p(20), p(20))
            })
            addView(TextView(context).apply {
                setText(titleRes)
                textSize = 14f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(getColor(R.color.fg))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = p(6) }
            })
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = p(6) }
                addView(dot)
                addView(status)
            })
        }
        val root = FrameLayout(this).apply {
            setBackgroundResource(R.drawable.bg_keycap_ripple)
            isClickable = true
            isFocusable = true
            minimumHeight = p(88)
            addView(column)
            if (action != null) {
                addView(action, FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP or Gravity.END
                ).apply {
                    topMargin = p(8)
                    marginEnd = p(8)
                })
            }
        }
        return PermCard(root, dot, status)
    }

    private fun keycapSwitch(): android.widget.Switch = android.widget.Switch(this).apply {
        trackDrawable = getDrawable(R.drawable.sw_track)
        thumbDrawable = getDrawable(R.drawable.sw_thumb)
        switchMinWidth = 0
        switchPadding = 0
        isChecked = false
    }

    private fun keycapButton(): TextView = TextView(this).apply {
        setBackgroundResource(R.drawable.bg_keycap_small_ripple)
        setTextColor(getColor(R.color.fg))
        textSize = 12f
        setPadding(p(10), p(6), p(10), p(9))
    }

    private fun setStatus(card: PermCard, ok: Boolean) {
        card.dot.setBackgroundResource(if (ok) R.drawable.dot_ok else R.drawable.dot_muted)
        card.status.setText(if (ok) R.string.status_ok else R.string.status_no)
        card.status.setTextColor(getColor(if (ok) R.color.ok else R.color.muted))
    }

    private fun shizukuAction() {
        when {
            !ShizukuHelper.installed(this) -> ShizukuHelper.openDownloadPage(this)
            !ShizukuHelper.running() -> showShizukuStartGuide()
            !ShizukuHelper.permitted() -> ShizukuHelper.requestPermission(this)
            !ImeSwitcher.canDirectSwitch(this) -> tryGrantViaShizuku()
        }
    }

    private fun openOverlaySettings() {
        startActivity(
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
        )
    }

    private fun requestNotifications() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    // ---- Lifecycle ---------------------------------------------------------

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

    private fun refresh() {
        syncing = true

        val direct = ImeSwitcher.canDirectSwitch(this)

        pillMode.setText(if (direct) R.string.mode_on else R.string.mode_off)
        setStatus(directCard, direct)
        swDirect.isChecked = direct

        val installed = ShizukuHelper.installed(this)
        val running = installed && ShizukuHelper.running()
        val permitted = running && ShizukuHelper.permitted()
        val shizukuReady = permitted
        shizukuCard.dot.setBackgroundResource(if (shizukuReady) R.drawable.dot_ok else R.drawable.dot_muted)
        shizukuCard.status.setText(
            when {
                !installed -> R.string.shizuku_not_installed
                !running -> R.string.shizuku_not_running
                !permitted -> R.string.shizuku_not_granted
                else -> R.string.shizuku_ready
            }
        )
        shizukuCard.status.setTextColor(getColor(if (shizukuReady) R.color.ok else R.color.muted))
        btnShizuku.setText(
            when {
                !installed -> R.string.shizuku_install
                !running -> R.string.shizuku_how_to_start
                !permitted -> R.string.shizuku_authorize
                else -> R.string.shizuku_grant
            }
        )
        // Nothing to do once Shizuku is ready and direct switching is on.
        btnShizuku.visibility = if (permitted && direct) View.GONE else View.VISIBLE

        setStatus(overlayCard, Settings.canDrawOverlays(this))
        setStatus(
            notifCard,
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || notificationPermissionGranted()
        )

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
        val activity = this@MainActivity

        for (ime in ImeSwitcher.enabledImes(this)) {
            val ink = getColor(if (ime.isCurrent) R.color.accent_ink else R.color.fg)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(
                    if (ime.isCurrent) R.drawable.bg_keycap_accent_ripple else R.drawable.bg_keycap_ripple
                )
                setPadding(p(14), p(13), p(14), p(17))
                minimumHeight = p(52)

                addView(ImageView(context).apply {
                    ime.icon?.let { setImageDrawable(it) }
                    imageAlpha = if (ime.isCurrent) 178 else 255
                    layoutParams = LinearLayout.LayoutParams(p(30), p(30)).apply { marginEnd = p(12) }
                })

                addView(TextView(context).apply {
                    text = ime.label
                    textSize = 15f
                    isSingleLine = true
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    setTextColor(ink)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { weight = 1f }
                })

                if (ime.isCurrent) {
                    addView(TextView(context).apply {
                        text = getString(R.string.current_tag)
                        textSize = 12f
                        letterSpacing = 0.08f
                        setTextColor(ink)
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
            imeContainer.addView(row, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = p(10) })
        }
    }

    // ---- Updates -----------------------------------------------------------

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
                        cardUpdate.visibility = View.VISIBLE
                    }
                    else -> {
                        cardUpdate.visibility = View.GONE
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

    // ---- Grant / revoke flows ----------------------------------------------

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
                    2 -> shizukuAction()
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
