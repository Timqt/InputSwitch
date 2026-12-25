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
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import rikka.shizuku.Shizuku

import java.io.File
import java.util.Locale

class MainActivity : Activity() {

    private lateinit var stampUpdate: View
    private lateinit var headerKeycap: LinearLayout
    private lateinit var textUpdateVersion: TextView
    private lateinit var cardUpdate: LinearLayout
    private lateinit var textUpdateTitle: TextView
    private lateinit var textUpdatePct: TextView
    private lateinit var progressUpdate: ProgressBar
    private lateinit var textUpdateMeta: TextView
    private lateinit var textUpdateEta: TextView
    private lateinit var textUpdateNotes: TextView
    private lateinit var btnUpdateDownload: TextView
    private lateinit var btnUpdateInstall: TextView
    private lateinit var btnUpdateCancel: TextView
    private lateinit var btnUpdateDismiss: TextView
    private lateinit var btnUpdateClose: TextView
    private lateinit var updateIgnored: TextView
    private lateinit var pillMode: TextView
    private lateinit var btnDebug: TextView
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

    /** Held as fields so onDestroy can unregister them from Shizuku's static lists. */
    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        runOnUiThread { if (!isDestroyed) refresh() }
    }
    private val requestPermissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == ShizukuHelper.REQUEST_CODE) {
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (grantResult == PackageManager.PERMISSION_GRANTED) applyPendingDirect()
                else pendingDirect = null
                refresh()
            }
        }
    }

    private fun p(dp: Int): Int = (dp * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        stampUpdate = findViewById(R.id.update_stamp)
        headerKeycap = findViewById(R.id.header_keycap)
        textUpdateVersion = findViewById(R.id.text_update_version)
        cardUpdate = findViewById(R.id.card_update)
        textUpdateTitle = findViewById(R.id.text_update_title)
        textUpdatePct = findViewById(R.id.text_update_pct)
        progressUpdate = findViewById(R.id.progress_update)
        textUpdateMeta = findViewById(R.id.text_update_meta)
        textUpdateEta = findViewById(R.id.text_update_eta)
        textUpdateNotes = findViewById(R.id.text_update_notes)
        btnUpdateDownload = findViewById(R.id.btn_update_download)
        btnUpdateInstall = findViewById(R.id.btn_update_install)
        btnUpdateCancel = findViewById(R.id.btn_update_cancel)
        btnUpdateDismiss = findViewById(R.id.btn_update_dismiss)
        btnUpdateClose = findViewById(R.id.btn_update_close)
        updateIgnored = findViewById(R.id.update_ignored)
        pillMode = findViewById(R.id.pill_mode)
        btnDebug = findViewById(R.id.btn_debug)
        imeContainer = findViewById(R.id.ime_container)
        swFloating = findViewById(R.id.sw_floating)
        swNotification = findViewById(R.id.sw_notification)
        textCheckUpdate = findViewById(R.id.text_check_update)

        buildPermCards()

        stampUpdate.setOnClickListener {
            if (updateTag == null && restoreNeedsFetch) checkNow(auto = false, openSheetWhenFound = true)
            else showUpdateSheet()
        }
        btnUpdateClose.setOnClickListener { closeUpdateSheet() }
        btnUpdateDownload.setOnClickListener { startUpdateDownload() }
        btnUpdateInstall.setOnClickListener {
            updateFile?.let { UpdateDownloader.install(this, it) }
        }
        btnUpdateCancel.setOnClickListener {
            updateHandle?.cancel()
            showUpdateSheet()
        }
        btnUpdateDismiss.setOnClickListener { dismissUpdate() }
        updateIgnored.setOnClickListener { restoreUpdate() }
        textCheckUpdate.setOnClickListener { checkNow(auto = false) }
        btnDebug.setOnClickListener { showDebugLog() }

        // Shizuku binder may appear/authorize while we're open; keep in sync.
        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
        Shizuku.addRequestPermissionResultListener(requestPermissionListener)

        findViewById<View>(R.id.row_floating).setOnClickListener { swFloating.performClick() }
        findViewById<View>(R.id.row_notification).setOnClickListener { swNotification.performClick() }

        swFloating.setOnCheckedChangeListener { _, checked ->
            if (syncing) return@setOnCheckedChangeListener
            if (checked && !Settings.canDrawOverlays(this)) {
                syncing = true; swFloating.isChecked = false; syncing = false
                Toast.makeText(this, R.string.toast_overlay_missing, Toast.LENGTH_LONG).show()
                openOverlaySettings()
                return@setOnCheckedChangeListener
            }
            Prefs.setFloating(this, checked)
            if (checked) FloatingService.start(this)
            sendAction(FloatingService.ACTION_SET_FLOATING, checked)
            // A fresh service instance starts out unaware of this screen, so
            // say again that we are in front — otherwise the new bubble would
            // land on top of the permission keycaps again.
            if (checked) sendAction(FloatingService.ACTION_APP_IN_FRONT, true)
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
            if (checked) FloatingService.start(this)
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
            requestDirect(checked)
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

    private fun showShizukuCard(show: Boolean) {
        shizukuCard.root.visibility = if (show) View.VISIBLE else View.GONE
        val lp = directCard.root.layoutParams as GridLayout.LayoutParams
        lp.columnSpec = GridLayout.spec(0, if (show) 1 else 2, if (show) 1f else 2f)
        directCard.root.layoutParams = lp
    }

    private fun shizukuAction() {
        when {
            !ShizukuHelper.installed(this) -> ShizukuHelper.openDownloadPage(this)
            !ShizukuHelper.running() -> showShizukuStartGuide(!ImeSwitcher.canDirectSwitch(this))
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
        // Back from starting Shizuku: finish what the switch asked for, now that it can.
        pendingDirect?.let { wanted ->
            if (ImeSwitcher.canDirectSwitch(this) == wanted) pendingDirect = null
            else if (ShizukuHelper.running()) applyPendingDirect()
        }
        // Auto check for updates once per process launch, then manual anytime.
        if (!autoCheckDone) {
            autoCheckDone = true
            checkNow(auto = true)
        }
        // Ground-truth IME list via Shizuku when available (some ROMs filter
        // the standard list); re-render once it lands.
        ImeSwitcher.refreshAuthoritativeList(this) { runOnUiThread { refresh() } }
        // The bubble's default spot covers the permission keycaps, so it tucks
        // into its edge sliver for as long as this screen is in front.
        sendAction(FloatingService.ACTION_APP_IN_FRONT, true)
    }

    override fun onPause() {
        super.onPause()
        sendAction(FloatingService.ACTION_APP_IN_FRONT, false)
    }

    override fun onDestroy() {
        Shizuku.removeBinderReceivedListener(binderReceivedListener)
        Shizuku.removeRequestPermissionResultListener(requestPermissionListener)
        updateHandle?.cancel()
        updateHandle = null
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            // Regaining focus can mean a long time has passed (shade over the app
            // does not pause us); re-sync the permission statuses and IME list.
            refresh()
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
        if (pendingDirect == null) {
            setStatus(directCard, direct)
        } else {
            // The switch was flipped and the user went off to start Shizuku.
            directCard.dot.setBackgroundResource(R.drawable.dot_muted)
            directCard.status.setText(R.string.direct_pending)
            directCard.status.setTextColor(getColor(R.color.muted))
        }
        swDirect.isChecked = direct
        // The Shizuku card is one way of getting the permission; once it is
        // granted it is noise (Shizuku stops at every reboot), so hide it and
        // let the direct-switch card take the whole row.
        showShizukuCard(!direct)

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
                !running -> R.string.shizuku_open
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

        syncUpdateBadge()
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
                    // The keyboard changing is the feedback; only the fallback
                    // (which jumps to the system picker) needs a hint.
                    if (!ImeSwitcher.switchTo(activity, ime.id)) {
                        Toast.makeText(activity, R.string.toast_pick_fallback, Toast.LENGTH_SHORT).show()
                    }
                    refresh()
                }
            }
            imeContainer.addView(row, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = p(10) })
        }
    }

    // ---- Updates -----------------------------------------------------------

    private enum class UpdateState { HIDDEN, SHEET, DOWNLOADING, READY }

    private var updateState = UpdateState.HIDDEN
    private var updateTag: String? = null
    private var restoreNeedsFetch = false
    private var updateRelease: UpdateChecker.ReleaseInfo? = null
    private var updateFile: File? = null
    private var updateHandle: UpdateDownloader.Handle? = null
    private var downloadStartMs = 0L

    private fun checkNow(auto: Boolean, openSheetWhenFound: Boolean = false) {
        if (checking) return
        checking = true
        if (!auto) textCheckUpdate.setText(R.string.update_checking)
        Thread {
            val release = UpdateChecker.fetchLatestRelease()
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                checking = false
                val current = currentVersion()
                textCheckUpdate.text = getString(R.string.current_version, current)
                when {
                    release == null -> {
                        if (!auto) Toast.makeText(this, R.string.update_failed, Toast.LENGTH_SHORT).show()
                    }
                    !UpdateChecker.isNewer(release.tagName, current) -> {
                        updateTag = null
                        updateRelease = null
                        hideUpdate()
                        if (!auto) Toast.makeText(this, R.string.update_latest, Toast.LENGTH_SHORT).show()
                    }
                    else -> {
                        // Always remember tag + release info so the ignored row can
                        // be restored and reopened even in a fresh process.
                        updateTag = release.tagName
                        restoreNeedsFetch = false
                        updateRelease = release
                        if (Prefs.ignoredUpdateTag(this) == release.tagName) {
                            cardUpdate.visibility = View.GONE
                            updateState = UpdateState.HIDDEN
                            showIgnoredRow()
                        } else {
                            Prefs.setIgnoredUpdate(this, null)
                            cardUpdate.visibility = View.GONE
                            setUpdateState(UpdateState.HIDDEN)
                            showStamp()
                            if (!auto) {
                                Toast.makeText(
                                    this,
                                    getString(R.string.update_available, release.tagName.removePrefix("v")),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                            if (openSheetWhenFound) showUpdateSheet()
                        }
                    }
                }
            }
        }.start()
    }

    /** C: a rubber-stamp badge appears on the header keycap's corner. */
    private fun showStamp() {
        updateTag?.let { textUpdateVersion.text = it.removePrefix("v") }
        updateIgnored.visibility = View.GONE
        stampUpdate.visibility = View.VISIBLE
        stampUpdate.alpha = 1f
        // The stamp hangs off the corner; keep the header's own content clear of it.
        headerKeycap.setPadding(headerKeycap.paddingStart, headerKeycap.paddingTop, p(100), headerKeycap.paddingBottom)
    }

    /** Tapping the stamp opens the sheet — D's download card lives inside it. */
    private fun showUpdateSheet() {
        val tag = updateTag ?: return
        updateIgnored.visibility = View.GONE
        cardUpdate.visibility = View.VISIBLE
        textUpdateTitle.text = getString(R.string.update_sheet_title, tag.removePrefix("v"))
        val notes = updateRelease?.notes
        textUpdateNotes.text = notes.orEmpty()
        textUpdateNotes.visibility = if (notes.isNullOrEmpty()) View.GONE else View.VISIBLE
        textUpdatePct.text = ""
        progressUpdate.progress = 0
        textUpdateMeta.text = getString(R.string.update_now_from, currentVersion())
        textUpdateEta.text = ""
        setUpdateState(UpdateState.SHEET)
    }

    /** The X button only closes the card for now — it never ignores the version. */
    private fun closeUpdateSheet() {
        updateHandle?.cancel()
        updateHandle = null
        cardUpdate.visibility = View.GONE
        updateState = UpdateState.HIDDEN
        syncUpdateBadge()
    }

    /** "以后再说": remembers this version as ignored and shows the restore row. */
    private fun dismissUpdate() {
        updateHandle?.cancel()
        updateHandle = null
        updateTag?.let { Prefs.setIgnoredUpdate(this, it) }
        updateState = UpdateState.HIDDEN
        cardUpdate.visibility = View.GONE
        showIgnoredRow()
    }

    private fun showIgnoredRow() {
        cardUpdate.visibility = View.GONE
        stampUpdate.visibility = View.GONE
        updateIgnored.visibility = View.VISIBLE
        headerKeycap.setPadding(headerKeycap.paddingStart, headerKeycap.paddingTop, p(16), headerKeycap.paddingBottom)
    }

    private fun restoreUpdate() {
        Prefs.setIgnoredUpdate(this, null)
        updateIgnored.visibility = View.GONE
        if (updateTag != null) {
            showStamp()
            showUpdateSheet()
        } else {
            // Restored before any fetch landed (e.g. offline): bring the stamp
            // back immediately as feedback, then open the sheet once fetched.
            // Without release info the stamp cannot open a sheet yet, so fall
            // back to re-fetching when tapped.
            restoreNeedsFetch = true
            textUpdateVersion.text = "…"
            stampUpdate.visibility = View.VISIBLE
            stampUpdate.alpha = 1f
            headerKeycap.setPadding(headerKeycap.paddingStart, headerKeycap.paddingTop, p(100), headerKeycap.paddingBottom)
            checkNow(auto = false, openSheetWhenFound = true)
        }
    }

    /** Keeps the header badge consistent with prefs and in-memory release info. */
    private fun syncUpdateBadge() {
        if (cardUpdate.visibility == View.VISIBLE) return
        when {
            Prefs.ignoredUpdateTag(this) != null -> showIgnoredRow()
            updateTag != null -> showStamp()
            else -> hideUpdate()
        }
    }

    /** Nothing to offer: no stamp, no sheet, no ignored row. */
    private fun hideUpdate() {
        cardUpdate.visibility = View.GONE
        stampUpdate.visibility = View.GONE
        updateIgnored.visibility = View.GONE
        headerKeycap.setPadding(headerKeycap.paddingStart, headerKeycap.paddingTop, p(16), headerKeycap.paddingBottom)
        updateState = UpdateState.HIDDEN
    }

    private fun setUpdateState(state: UpdateState) {
        updateState = state
        btnUpdateDownload.visibility = if (state == UpdateState.SHEET) View.VISIBLE else View.GONE
        btnUpdateInstall.visibility = if (state == UpdateState.READY) View.VISIBLE else View.GONE
        btnUpdateCancel.visibility = if (state == UpdateState.DOWNLOADING) View.VISIBLE else View.GONE
        btnUpdateDismiss.visibility = if (state == UpdateState.DOWNLOADING) View.GONE else View.VISIBLE
    }

    /** D: download the release APK; the card turns into a progress view. */
    private fun startUpdateDownload() {
        val url = updateRelease?.apkUrl
        val tag = updateTag
        if (url == null || tag == null) {
            Toast.makeText(this, R.string.update_failed, Toast.LENGTH_SHORT).show()
            return
        }
        val dir = getExternalFilesDir(null) ?: run {
            Toast.makeText(this, R.string.update_failed, Toast.LENGTH_SHORT).show()
            return
        }
        // Already downloaded once for this version (even in an earlier process):
        // reuse the file on disk instead of downloading again.
        val cached = File(dir, "update.apk")
        if (Prefs.downloadedUpdateTag(this) == tag && cached.isFile && cached.length() > 0L) {
            updateFile = cached
            progressUpdate.progress = 100
            textUpdatePct.text = getString(R.string.update_pct, 100)
            textUpdateMeta.text = getString(R.string.update_downloaded)
            textUpdateEta.text = ""
            setUpdateState(UpdateState.READY)
            UpdateDownloader.install(this, cached)
            return
        }
        val handle = UpdateDownloader.Handle()
        updateHandle = handle
        Prefs.setDownloadedUpdate(this, null)
        downloadStartMs = SystemClock.elapsedRealtime()
        setUpdateState(UpdateState.DOWNLOADING)
        UpdateDownloader.download(
            url, dir, handle,
            onProgress = { read, total ->
                if (isDestroyed || updateState != UpdateState.DOWNLOADING) return@download
                val pct = if (total > 0) ((read * 100) / total).toInt() else 0
                progressUpdate.progress = pct
                textUpdatePct.text = if (total > 0) getString(R.string.update_pct, pct) else "…"
                textUpdateMeta.text = if (total > 0) {
                    String.format(Locale.getDefault(), "%.1f / %.1f MB", read / 1048576.0, total / 1048576.0)
                } else {
                    String.format(Locale.getDefault(), "%.1f MB", read / 1048576.0)
                }
                textUpdateEta.text = if (total > 0 && read > 0) {
                    val seconds = (SystemClock.elapsedRealtime() - downloadStartMs) / 1000.0
                    val speed = if (seconds > 0) read / seconds else 0.0
                    if (speed > 0) getString(R.string.update_eta, ((total - read) / speed).toInt()) else ""
                } else ""
            },
            onDone = { file ->
                if (updateHandle === handle) updateHandle = null
                if (isDestroyed || updateState != UpdateState.DOWNLOADING) return@download
                if (file == null) {
                    Toast.makeText(this, R.string.update_download_failed, Toast.LENGTH_SHORT).show()
                    setUpdateState(UpdateState.SHEET)
                } else {
                    updateFile = file
                    Prefs.setDownloadedUpdate(this, updateTag)
                    progressUpdate.progress = 100
                    textUpdatePct.text = getString(R.string.update_pct, 100)
                    textUpdateMeta.text = getString(R.string.update_downloaded)
                    textUpdateEta.text = ""
                    setUpdateState(UpdateState.READY)
                }
            }
        )
    }

    private fun currentVersion(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: ""
    } catch (_: Exception) {
        ""
    }

    // ---- Grant / revoke flows ----------------------------------------------

    /** After the direct-switch permission changed: the notification's buttons depend on it. */
    private fun onDirectSwitchChanged() {
        SwitchReceiver.refreshNotification(this)
        refresh()
    }

    private fun tryGrantViaShizuku() {
        ShizukuHelper.grantSelf(this) { ok ->
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                Toast.makeText(this, if (ok) R.string.toast_shizuku_granted else R.string.toast_shizuku_failed, Toast.LENGTH_SHORT).show()
                onDirectSwitchChanged()
            }
        }
    }

    /** Debug log viewer: selectable text plus a one-tap copy. */
    private fun showDebugLog() {
        val header = "InputSwitch v${currentVersion()} · ${Build.MANUFACTURER} ${Build.MODEL}" +
            " · API ${Build.VERSION.SDK_INT}\n\n"
        val body = DebugLog.snapshot().ifBlank { getString(R.string.debug_log_empty) }
        val view = TextView(this)
        view.setText(header + body)
        view.setTextIsSelectable(true)
        view.typeface = Typeface.MONOSPACE
        view.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 11f)
        view.setPadding(p(16), p(12), p(16), p(12))
        val scroll = ScrollView(this)
        scroll.addView(view)
        android.app.AlertDialog.Builder(this)
            .setTitle(R.string.debug_log_title)
            .setView(scroll)
            .setPositiveButton(R.string.debug_log_copy) { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("debug", view.text))
                Toast.makeText(this, R.string.toast_copied, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    /**
     * Turns direct switching on or off by whichever way works on this device,
     * cheapest first: Shizuku when it is ready, Root when the device has it,
     * then Shizuku in whatever state it is in, and a choice of methods
     * otherwise. A step that needs the user elsewhere (starting or installing
     * Shizuku) leaves [pendingDirect] behind; coming back resumes it.
     */
    private fun requestDirect(enable: Boolean) {
        when {
            shizukuReady() -> if (enable) tryGrantViaShizuku() else tryRevokeViaShizuku()
            RootHelper.suAvailable() -> doRoot(enable)
            ShizukuHelper.running() -> {
                pendingDirect = enable
                ShizukuHelper.requestPermission(this)
            }
            ShizukuHelper.installed(this) -> showShizukuStartGuide(enable)
            else -> showMethodSheet(enable)
        }
    }

    private fun shizukuReady() = ShizukuHelper.running() && ShizukuHelper.permitted()

    /** Shizuku just allowed this app: carry on with what the switch asked for. */
    private fun applyPendingDirect() {
        val wanted = pendingDirect ?: return
        pendingDirect = null
        requestDirect(wanted)
    }

    private fun tryRevokeViaShizuku() {
        ShizukuHelper.revokeDirectSwitch(this) { ok ->
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                Toast.makeText(
                    this,
                    getString(if (ok) R.string.toast_direct_off else R.string.toast_shizuku_failed),
                    Toast.LENGTH_SHORT
                ).show()
                onDirectSwitchChanged()
            }
        }
    }

    /** Shizuku is installed but not running: send the user to start it; [onResume] resumes. */
    private fun showShizukuStartGuide(enable: Boolean) {
        pendingDirect = enable
        android.app.AlertDialog.Builder(this)
            .setTitle(R.string.shizuku_start_title)
            .setMessage(R.string.shizuku_start_text)
            .setPositiveButton(R.string.shizuku_open) { _, _ -> ShizukuHelper.openApp(this) }
            .setNegativeButton(R.string.close) { _, _ -> pendingDirect = null }
            .setOnCancelListener { pendingDirect = null }
            .show()
    }

    /** Neither Shizuku nor Root is at hand: the user picks a way to authorize. */
    private fun showMethodSheet(enable: Boolean) {
        pendingDirect = enable
        android.app.AlertDialog.Builder(this)
            .setTitle(if (enable) R.string.direct_on_title else R.string.direct_off_title)
            .setItems(arrayOf(getString(R.string.method_shizuku), getString(R.string.method_adb))) { _, which ->
                if (which == 0) {
                    showShizukuInstallGuide()
                } else {
                    pendingDirect = null
                    showAdbCommand(enable)
                }
            }
            .setNegativeButton(R.string.close) { _, _ -> pendingDirect = null }
            .setOnCancelListener { pendingDirect = null }
            .show()
    }

    private fun showShizukuInstallGuide() {
        android.app.AlertDialog.Builder(this)
            .setTitle(R.string.shizuku_install_title)
            .setMessage(R.string.shizuku_install_text)
            .setPositiveButton(R.string.shizuku_download) { _, _ -> ShizukuHelper.openDownloadPage(this) }
            .setNegativeButton(R.string.close) { _, _ -> pendingDirect = null }
            .setOnCancelListener { pendingDirect = null }
            .show()
    }

    private var rootBusy = false

    private fun doRoot(enable: Boolean) {
        if (rootBusy) return
        rootBusy = true
        Toast.makeText(this, R.string.root_requesting, Toast.LENGTH_LONG).show()
        val done = callback@ { ok: Boolean ->
            rootBusy = false
            if (isDestroyed) return@callback
            if (ok) {
                Toast.makeText(
                    this,
                    if (enable) R.string.toast_root_granted else R.string.toast_direct_off,
                    Toast.LENGTH_SHORT
                ).show()
                onDirectSwitchChanged()
            } else {
                // Root did not work (denied, or the prompt could not be answered): offer the other ways.
                showMethodSheet(enable)
            }
        }
        if (enable) RootHelper.grantSelf(this, done) else RootHelper.revokeSelf(this, done)
    }

    private fun showAdbCommand(enable: Boolean) {
        val command = "adb shell pm ${if (enable) "grant" else "revoke"} $packageName " +
            "android.permission.WRITE_SECURE_SETTINGS"
        val title = if (enable) R.string.adb_guide_title else R.string.adb_revoke_title
        android.app.AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(getString(R.string.adb_guide_text, command))
            .setPositiveButton(R.string.copy) { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("adb", command))
                Toast.makeText(this, R.string.toast_copied, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    companion object {
        private var autoCheckDone = false

        /** The switch was flipped but the user still has to start or install
         *  Shizuku; this is the state to finish once they come back. */
        private var pendingDirect: Boolean? = null
    }
}
