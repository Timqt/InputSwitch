package com.inputswitch.app

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * One foreground service backing two entry points:
 *  - the persistent switcher notification (buttons per keyboard + a picker action)
 *  - the draggable floating bubble that expands into a keyboard panel
 *
 * Bubble behavior: drag and drop within EDGE_ZONE of a screen edge morphs it
 * into a fully visible vertical bar docked at that edge (comfortable touch
 * target); dropped anywhere else it just stays where the user left it.
 * Tapping the docked bar slides it out and opens the panel.
 */
class FloatingService : Service() {

    private lateinit var wm: WindowManager
    private var bubble: View? = null
    private var panel: View? = null

    private var docked = false
    private var dockSide = SIDE_LEFT

    // After a tap slides the bubble out, it tucks back to the edge when
    // nothing is touched for AUTO_DOCK_DELAY_MS.
    private val mainHandler = Handler(Looper.getMainLooper())
    private var autoDock: Runnable? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.notif_channel_name), NotificationManager.IMPORTANCE_DEFAULT)
        )
        // FGS contract: must show a notification first, we may remove it later
        // when the user only wants the floating bubble.
        startForeground(NOTIFICATION_ID, buildNotification(this))
        if (Prefs.floatingEnabled(this)) {
            resetBubblePosition()
            showBubble()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_SET_FLOATING -> {
                val show = intent.getBooleanExtra(EXTRA_SHOW, false)
                if (show) {
                    // Every time the bubble is switched on it starts at the
                    // default spot on the left edge, so it can never end up
                    // off-screen from stale coordinates.
                    resetBubblePosition()
                    hideBubble()
                    showBubble()
                } else {
                    hideBubble()
                    if (!Prefs.notificationEnabled(this)) stopSelf()
                }
            }
            ACTION_SHOW_PANEL -> showPanel()
            ACTION_SET_NOTIFICATION -> {
                if (intent.getBooleanExtra(EXTRA_SHOW, false)) {
                    startForeground(NOTIFICATION_ID, buildNotification(this))
                } else {
                    stopForeground(Service.STOP_FOREGROUND_REMOVE)
                    if (!Prefs.floatingEnabled(this)) stopSelf()
                }
            }
            ACTION_REFRESH -> {
                if (Prefs.notificationEnabled(this)) startForeground(NOTIFICATION_ID, buildNotification(this))
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        cancelAutoDock()
        hidePanel(closing = false)
        hideBubble()
        super.onDestroy()
    }

    // ---- Auto dock ---------------------------------------------------------

    private fun cancelAutoDock() {
        autoDock?.let { mainHandler.removeCallbacks(it) }
        autoDock = null
    }

    /** Any touch on the bubble or panel restarts the idle countdown. */
    private fun onUserActivity() {
        cancelAutoDock()
        val view = bubble ?: return
        if (docked) return
        autoDock = Runnable {
            val v = bubble ?: return@Runnable
            if (docked) return@Runnable
            if (panel != null) {
                panel?.let { try { wm.removeView(it) } catch (_: Exception) {} }
                panel = null
            }
            dockNearest(v)
        }
        mainHandler.postDelayed(autoDock!!, AUTO_DOCK_DELAY_MS)
    }

    private fun dockNearest(view: View) {
        val params = view.layoutParams as WindowManager.LayoutParams
        val side = if (params.x + view.width / 2f < resources.displayMetrics.widthPixels / 2f) {
            SIDE_LEFT
        } else {
            SIDE_RIGHT
        }
        docked = true
        dockSide = side
        Prefs.setBubbleDock(this, true, side)
        applyDockedLook(view, side)
    }

    // ---- Floating bubble -------------------------------------------------

    private fun bubbleSizePx(): Int = (46 * resources.displayMetrics.density).toInt()
    private fun barWidthPx(): Int = (54 * resources.displayMetrics.density).toInt()
    private fun barHeightPx(): Int = (46 * resources.displayMetrics.density).toInt()

    private fun statusBarHeight(): Int {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else 0
    }

    /** Default spot: fully visible against the left edge, a bit above center. */
    private fun resetBubblePosition() {
        val margin = (12 * resources.displayMetrics.density).toInt()
        val y = (resources.displayMetrics.heightPixels * 0.38).toInt()
        Prefs.setBubblePos(this, margin, y)
        Prefs.setBubbleDock(this, false, SIDE_LEFT)
    }

    /** Docked keycap hides 28dp off-screen, leaving a small grab sliver. */
    private fun dockedBarX(side: Int): Int {
        val hidden = (28 * resources.displayMetrics.density).toInt()
        return if (side == SIDE_LEFT) -hidden
        else resources.displayMetrics.widthPixels - barWidthPx() + hidden
    }

    private fun applyDockedLook(view: View, side: Int) {
        val params = view.layoutParams as WindowManager.LayoutParams
        params.width = barWidthPx()
        params.height = barHeightPx()
        params.x = dockedBarX(side)
        if (view.parent != null) {
            try { wm.updateViewLayout(view, params) } catch (_: Exception) {}
        }
    }

    private fun applyBubbleLook(view: View) {
        view.setBackgroundResource(R.drawable.bg_bubble)
        val params = view.layoutParams as WindowManager.LayoutParams
        params.width = bubbleSizePx()
        params.height = bubbleSizePx()
        try { wm.updateViewLayout(view, params) } catch (_: Exception) {}
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showBubble() {
        if (bubble != null) return
        if (!Settings.canDrawOverlays(this)) {
            // Otherwise the toggle would silently do nothing.
            Toast.makeText(this, R.string.toast_overlay_missing, Toast.LENGTH_LONG).show()
            return
        }

        val view = ImageView(this).apply {
            setImageResource(R.drawable.ic_swap)
            setColorFilter(getColor(R.color.fg))
            setBackgroundResource(R.drawable.bg_bubble)
            // Bottom padding leaves room for the keycap's 4dp shadow.
            setPadding((11 * resources.displayMetrics.density).toInt(), (9 * resources.displayMetrics.density).toInt(),
                (11 * resources.displayMetrics.density).toInt(), (13 * resources.displayMetrics.density).toInt())
        }
        val screenW = resources.displayMetrics.widthPixels
        val screenH = resources.displayMetrics.heightPixels
        val params = WindowManager.LayoutParams(
            bubbleSizePx(),
            bubbleSizePx(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            // Clamp so a stale position from another screen can never put the
            // bubble out of reach.
            x = Prefs.bubbleX(this@FloatingService).coerceIn(0, maxOf(0, screenW - bubbleSizePx()))
            y = Prefs.bubbleY(this@FloatingService)
                .coerceIn(statusBarHeight(), maxOf(statusBarHeight(), screenH - bubbleSizePx()))
        }
        if (Prefs.bubbleDocked(this)) {
            // Restore docked geometry directly on the params (the view is not
            // attached yet, so layoutParams is null until addView).
            docked = true
            dockSide = Prefs.bubbleSide(this)
            params.width = barWidthPx()
            params.height = barHeightPx()
            params.x = dockedBarX(dockSide)
        }

        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var downX = 0f; var downY = 0f
        var startPx = 0; var startPy = 0
        var moved = false
        var wasDocked = false

        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    cancelAutoDock()
                    wasDocked = docked
                    docked = false
                    downX = event.rawX; downY = event.rawY
                    startPx = params.x; startPy = params.y
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX; val dy = event.rawY - downY
                    if (moved || dx * dx + dy * dy > slop * slop) {
                        moved = true
                        params.x = startPx + dx.toInt()
                        params.y = startPy + dy.toInt()
                        wm.updateViewLayout(v, params)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        // Any drop docks: snap to the nearest edge and tuck
                        // most of the bar off-screen, leaving a small sliver.
                        dockNearest(v)
                    } else if (wasDocked) {
                        docked = false
                        Prefs.setBubbleDock(this@FloatingService, false, dockSide)
                        // Slide fully on screen near the same edge and restore
                        // the circle size — staying at the edge coordinate with
                        // the smaller size would look like a deformed sliver.
                        val margin = (12 * resources.displayMetrics.density).toInt()
                        params.x = if (dockSide == SIDE_LEFT) margin
                        else resources.displayMetrics.widthPixels - bubbleSizePx() - margin
                        Prefs.setBubblePos(this@FloatingService, params.x, params.y)
                        applyBubbleLook(v)
                        showPanel()
                    } else {
                        togglePanel()
                    }
                    true
                }
                else -> false
            }
        }

        wm.addView(view, params)
        bubble = view
    }

    private fun hideBubble() {
        bubble?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        bubble = null
    }

    // ---- Expanding panel --------------------------------------------------

    private fun togglePanel() {
        if (panel != null) hidePanel() else showPanel()
    }

    private fun showPanel() {
        hidePanel(closing = false)
        if (!Settings.canDrawOverlays(this)) return

        val density = resources.displayMetrics.density
        val context = this
        val pad = { dp: Int -> (dp * density).toInt() }

        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_panel)
            setPadding(pad(12), pad(12), pad(12), pad(12))
        }

        box.addView(TextView(context).apply {
            text = getString(R.string.panel_title)
            setTextColor(context.getColor(R.color.muted))
            textSize = 12f
            letterSpacing = 0.1f
            setPadding(pad(4), pad(2), pad(4), pad(10))
        })

        val imes = ImeSwitcher.enabledImes(context)
        for (ime in imes) {
            val ink = context.getColor(if (ime.isCurrent) R.color.accent_ink else R.color.fg)
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(
                    if (ime.isCurrent) R.drawable.bg_panel_row_accent else R.drawable.bg_panel_row_ripple
                )
                setPadding(pad(14), pad(13), pad(14), pad(17))
                minimumHeight = pad(48)
                addView(ImageView(context).apply {
                    ime.icon?.let { setImageDrawable(it) }
                    imageAlpha = if (ime.isCurrent) 178 else 255
                    layoutParams = LinearLayout.LayoutParams(pad(30), pad(30)).apply { marginEnd = pad(12) }
                })
                addView(TextView(context).apply {
                    text = ime.label
                    setTextColor(ink)
                    textSize = 15f
                    isSingleLine = true
                    typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { weight = 1f }
                })
                if (ime.isCurrent) {
                    addView(TextView(context).apply {
                        text = getString(R.string.current_tag)
                        setTextColor(ink)
                        textSize = 12f
                        letterSpacing = 0.08f
                    })
                }
                setOnClickListener {
                    ImeSwitcher.switchOrOpenPicker(context, ime.id)
                    Toast.makeText(
                        context,
                        if (ImeSwitcher.canDirectSwitch(context)) context.getString(R.string.toast_switched, ime.label)
                        else context.getString(R.string.toast_pick_fallback),
                        Toast.LENGTH_SHORT
                    ).show()
                    refreshNotification()
                    hidePanel()
                }
            }
            box.addView(row, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = pad(10) })
        }

        if (!ImeSwitcher.canDirectSwitch(context)) {
            box.addView(TextView(context).apply {
                text = getString(R.string.panel_picker_row)
                setTextColor(context.getColor(R.color.muted))
                textSize = 13f
                setPadding(pad(14), pad(8), pad(14), pad(8))
                setOnClickListener {
                    // Picker can't open from an overlay window; use the app front door.
                    context.startActivity(
                        android.content.Intent(context, MainActivity::class.java)
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                            .putExtra(MainActivity.EXTRA_SHOW_PICKER, true)
                    )
                    hidePanel()
                }
            })
        }

        val scrollable = imes.size > 5
        val content: View =
            if (scrollable) ScrollView(context).apply { addView(box) } else box

        // Measure, then place the panel beside the bubble rather than dead center.
        val minWidth = pad(284)
        content.measure(
            View.MeasureSpec.makeMeasureSpec(minWidth, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val pw = maxOf(content.measuredWidth, minWidth)
        val ph = content.measuredHeight
        val screenW = resources.displayMetrics.widthPixels
        val screenH = resources.displayMetrics.heightPixels
        val bp = bubble?.layoutParams as? WindowManager.LayoutParams

        val params = WindowManager.LayoutParams(
            pw,
            if (scrollable) minOf(ph, pad(420)) else WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (bp != null) {
                val onLeft = bp.x + bp.width / 2 < screenW / 2
                x = if (onLeft) bp.x + bp.width + pad(12) else bp.x - pad(12) - pw
                y = bp.y + bp.height / 2 - ph / 2
            } else {
                x = (screenW - pw) / 2
                y = (screenH - ph) / 2
            }
            x = x.coerceIn(pad(8), maxOf(pad(8), screenW - pw - pad(8)))
            y = y.coerceIn(pad(8), maxOf(pad(8), screenH - ph - pad(8)))
        }

        content.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                hidePanel()
                true
            } else false
        }

        try {
            wm.addView(content, params)
            panel = content
        } catch (_: Exception) {
        }
        onUserActivity()
    }

    private fun hidePanel(closing: Boolean = true) {
        panel?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        panel = null
        // A panel opened from the notification must not keep the service alive.
        if (closing && !Prefs.floatingEnabled(this) && !Prefs.notificationEnabled(this)) stopSelf()
        if (closing) onUserActivity()
    }

    private fun refreshNotification() {
        if (Prefs.notificationEnabled(this)) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.notify(NOTIFICATION_ID, buildNotification(this))
        }
    }

    // ---- Notification ------------------------------------------------------

    companion object {
        const val NOTIFICATION_ID = 1001
        const val CHANNEL_ID = "switcher"
        const val ACTION_SET_FLOATING = "com.inputswitch.app.action.SET_FLOATING"
        const val ACTION_SHOW_PANEL = "com.inputswitch.app.action.SHOW_PANEL"
        const val ACTION_SET_NOTIFICATION = "com.inputswitch.app.action.SET_NOTIFICATION"
        const val ACTION_REFRESH = "com.inputswitch.app.action.REFRESH"
        const val EXTRA_SHOW = "show"

        const val SIDE_LEFT = 0
        const val SIDE_RIGHT = 1

        /** Idle time after a tap before the bubble tucks itself back to the edge. */
        private const val AUTO_DOCK_DELAY_MS = 1000L

        fun buildNotification(context: Context): Notification {
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            // Authorized: a broadcast switches instantly. Otherwise the buttons
            // open an invisible activity that closes the shade and pops the
            // floating panel, so the tap never lands the user in the app.
            val direct = ImeSwitcher.canDirectSwitch(context)
            val switchIntent = { id: String, code: Int ->
                if (direct) {
                    PendingIntent.getBroadcast(
                        context, code,
                        Intent(context, SwitchReceiver::class.java)
                            .setAction(SwitchReceiver.ACTION_SWITCH)
                            .putExtra(SwitchReceiver.EXTRA_IME_ID, id),
                        flags
                    )
                } else {
                    PendingIntent.getActivity(
                        context, code,
                        Intent(context, SwitchPanelActivity::class.java)
                            .setAction(SwitchReceiver.ACTION_SWITCH)
                            .putExtra(SwitchReceiver.EXTRA_IME_ID, id),
                        flags
                    )
                }
            }
            val pickerIntent = PendingIntent.getActivity(
                context, 99,
                Intent(context, SwitchPanelActivity::class.java).setAction(SwitchReceiver.ACTION_PICKER),
                flags
            )
            val openApp = PendingIntent.getActivity(
                context, 0,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val builder = Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_tile)
                .setContentTitle(context.getString(R.string.app_name))
                .setContentText(context.getString(R.string.notif_current, ImeSwitcher.currentImeLabel(context)))
                .setContentIntent(openApp)
                .setOngoing(true)
                .setShowWhen(false)
                .setCategory(Notification.CATEGORY_SYSTEM)

            ImeSwitcher.enabledImes(context).take(3).forEachIndexed { index, ime ->
                builder.addAction(0, ime.label, switchIntent(ime.id, index))
            }
            builder.addAction(0, context.getString(R.string.notif_action_picker), pickerIntent)
            return builder.build()
        }

        fun start(context: Context) {
            context.startForegroundService(Intent(context, FloatingService::class.java))
        }
    }
}
