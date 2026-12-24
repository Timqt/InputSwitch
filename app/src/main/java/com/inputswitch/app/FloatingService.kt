package com.inputswitch.app

import android.annotation.SuppressLint
import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.database.ContentObserver
import android.graphics.PixelFormat
import android.os.Build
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
 * Bubble behavior: drag and drop anywhere morphs it into a bar docked at the
 * nearest screen edge, tucked mostly off-screen so only a grab sliver shows.
 * Tapping the sliver slides the bubble back out and opens the panel; once the
 * panel closes the bubble tucks itself back to the edge after a short idle.
 * While direct switching is not authorized the panel could not switch
 * anything, so a tap goes straight to the system picker instead.
 *
 * The service is also the long-lived home for watching DEFAULT_INPUT_METHOD:
 * switches made outside InputSwitch (globe key, system settings) update the
 * "last keyboard" memory, notification text and QS tile right away.
 */
class FloatingService : Service() {

    private lateinit var wm: WindowManager
    private var bubble: View? = null
    private var panel: View? = null
    private var imeObserver: ContentObserver? = null

    private var docked = false
    private var dockSide = SIDE_LEFT

    /** MainActivity is in front: the bubble tucks to the edge so it never
     *  covers the app's own cards. */
    private var appInFront = false
    /** The tuck was ours, not the user's, so leaving the app undoes it. */
    private var tuckedForApp = false

    /** downTime of the gesture whose touch outside closed the panel, so a tap
     *  on the bubble closes the panel instead of closing and reopening it. */
    private var panelClosedBy = 0L

    // After a tap slides the bubble out, it tucks back to the edge when
    // nothing is touched for AUTO_DOCK_DELAY_MS.
    private val mainHandler = Handler(Looper.getMainLooper())
    private var autoDock: Runnable? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.notif_channel_name), NotificationManager.IMPORTANCE_LOW)
        )
        syncForeground()
        imeObserver = ImeSwitcher.registerImeObserver(this)
        DebugLog.add("service started, floating=${Prefs.floatingEnabled(this)}")
        if (Prefs.floatingEnabled(this)) {
            // Keep the position the user left it at across reboots / process
            // restarts; only an explicit switch-on resets to the default spot.
            showBubble()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_SET_FLOATING -> {
                val show = intent.getBooleanExtra(EXTRA_SHOW, false)
                DebugLog.add("set floating=$show")
                if (show) {
                    // Every time the bubble is switched on by the user it starts
                    // at the default spot on the left edge.
                    resetBubblePosition()
                    hideBubble()
                    showBubble()
                } else {
                    hideBubble()
                }
            }
            // Falls through to syncForeground(): refreshing foreground state IS
            // the work for this action (start/stop notification with the switch).
            ACTION_SET_NOTIFICATION -> Unit
            ACTION_APP_IN_FRONT -> setAppInFront(intent.getBooleanExtra(EXTRA_SHOW, false))
        }
        if (!Prefs.floatingEnabled(this) && !Prefs.notificationEnabled(this)) {
            // Both switches are off: nothing is left for the service to do.
            stopSelf()
        } else {
            syncForeground()
        }
        return START_STICKY
    }

    /**
     * Foreground — with its notification — exactly while the notification
     * switch is on. Every start may come from startForegroundService(), which
     * obliges us to call startForeground() even with the notification off; it
     * is dropped again right after, so the bubble alone never drags a
     * notification along. When the process died in that bubble-only state the
     * system restarts the service from the background, where Android 12+
     * refuses startForeground(): there is no contract to honour then, the
     * bubble keeps the process visible by itself, and a notification the user
     * did switch on is posted the plain way so it does not vanish.
     */
    private fun syncForeground() {
        val notification = buildNotification(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                startForeground(NOTIFICATION_ID, notification)
            } catch (_: ForegroundServiceStartNotAllowedException) {
                if (Prefs.notificationEnabled(this)) {
                    getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
                }
                return
            }
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        if (!Prefs.notificationEnabled(this)) stopForeground(Service.STOP_FOREGROUND_REMOVE)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Rotation / multi-window resize: never leave the bubble (or panel)
        // stranded outside the new screen bounds.
        bubble?.let { view ->
            val params = view.layoutParams as WindowManager.LayoutParams
            if (docked) {
                params.x = dockedBarX(dockSide)
                params.y = params.y.coerceIn(minTopY(), maxDockedY())
            } else {
                params.x = params.x.coerceIn(0, maxOf(0, screenW() - bubbleSizePx()))
                params.y = params.y.coerceIn(minTopY(), maxBubbleY())
            }
            updateLayout(view, params)
            if (panel != null) showPanel()
        }
    }

    override fun onDestroy() {
        imeObserver?.let { try { contentResolver.unregisterContentObserver(it) } catch (_: Exception) {} }
        imeObserver = null
        hidePanel()
        cancelAutoDock()
        hideBubble()
        super.onDestroy()
    }

    // ---- Auto dock ---------------------------------------------------------

    private fun cancelAutoDock() {
        autoDock?.let { mainHandler.removeCallbacks(it) }
        autoDock = null
    }

    /**
     * Any touch on the bubble or panel restarts the idle countdown.
     * The countdown only ever tucks the bubble away — while the panel is open
     * there is no countdown at all, since the panel is anchored to the bubble
     * and it is the thing the user is actually reading.
     */
    private fun onUserActivity() {
        cancelAutoDock()
        val view = bubble ?: return
        if (docked || panel != null) return
        autoDock = Runnable {
            val v = bubble ?: return@Runnable
            if (!docked) dockNearest(v)
        }
        mainHandler.postDelayed(autoDock!!, AUTO_DOCK_DELAY_MS)
    }

    private fun dockNearest(view: View) {
        val params = view.layoutParams as WindowManager.LayoutParams
        val side = if (params.x + params.width / 2f < screenW() / 2f) SIDE_LEFT else SIDE_RIGHT
        params.y = params.y.coerceIn(minTopY(), maxDockedY())
        docked = true
        dockSide = side
        Prefs.setBubbleDock(this, true, side)
        Prefs.setBubbleDockY(this, params.y)
        applyDockedLook(view, side)
    }

    // ---- Own app in front -------------------------------------------------

    /**
     * The bubble's default spot sits right on top of the permission keycaps, so
     * while MainActivity is in front the bubble tucks into its edge sliver — it
     * stays visible and tappable, it just stops covering the app's own text.
     * Leaving the app puts it back where the user had it. A touch on the bubble
     * gives up that ownership: from then on the bubble is wherever the user
     * left it.
     */
    private fun setAppInFront(inFront: Boolean) {
        if (appInFront == inFront) return
        appInFront = inFront
        DebugLog.add("app in front=$inFront")
        val view = bubble ?: return
        if (panel != null) return
        if (inFront) {
            if (!docked) {
                tuckedForApp = true
                dockNearest(view)
            }
        } else if (tuckedForApp) {
            tuckedForApp = false
            untuckBubble(view)
        }
    }

    /** Undo the in-app tuck: back to the saved undocked spot, fully visible. */
    private fun untuckBubble(view: View) {
        docked = false
        Prefs.setBubbleDock(this, false, dockSide)
        val params = view.layoutParams as WindowManager.LayoutParams
        params.x = Prefs.bubbleX(this).coerceIn(0, maxOf(0, screenW() - bubbleSizePx()))
        params.y = Prefs.bubbleY(this).coerceIn(minTopY(), maxBubbleY())
        applyBubbleLook(view)
    }

    // ---- Floating bubble -------------------------------------------------

    private fun bubbleSizePx(): Int = dp(46)
    private fun barWidthPx(): Int = dp(BAR_WIDTH_DP)
    private fun barHeightPx(): Int = dp(46)

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun screenW(): Int = resources.displayMetrics.widthPixels
    private fun screenH(): Int = resources.displayMetrics.heightPixels

    /** Bounds that keep a bubble or docked bar clear of status bar and nav bar. */
    private fun minTopY(): Int = statusBarHeight()
    private fun maxBubbleY(): Int = maxOf(minTopY(), screenH() - navBarHeight() - bubbleSizePx())
    private fun maxDockedY(): Int = maxOf(minTopY(), screenH() - navBarHeight() - barHeightPx())

    /** Undocked keycap: even padding, plus room for the 4dp shadow below. */
    private fun bubblePadding(view: View) {
        view.setPadding(dp(11), dp(9), dp(11), dp(13))
    }

    /**
     * Docked: only the [DOCKED_VISIBLE_DP] sliver is on screen, so the icon is
     * pushed into it — a centred icon would be sliced in half by the edge.
     */
    private fun dockedPadding(view: View, side: Int) {
        val push = dp(DOCKED_VISIBLE_DP - 6)
        if (side == SIDE_LEFT) view.setPadding(push, dp(9), 0, dp(13))
        else view.setPadding(0, dp(9), push, dp(13))
    }

    @SuppressLint("InternalInsetResource", "DiscouragedApi")
    private fun statusBarHeight(): Int {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else dp(24)
    }

    @SuppressLint("InternalInsetResource", "DiscouragedApi")
    private fun navBarHeight(): Int {
        val id = resources.getIdentifier("navigation_bar_height", "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else 0
    }

    /** Default spot: fully visible against the left edge, a bit above center. */
    private fun resetBubblePosition() {
        val margin = dp(12)
        val y = (screenH() * 0.38).toInt().coerceIn(minTopY(), maxBubbleY())
        Prefs.setBubblePos(this, margin, y)
        Prefs.setBubbleDock(this, false, SIDE_LEFT)
    }

    /** Docked keycap hides part of its width off-screen, leaving a grab sliver. */
    private fun dockedBarX(side: Int): Int {
        val hidden = dp(DOCKED_HIDDEN_DP)
        return if (side == SIDE_LEFT) -hidden
        else screenW() - barWidthPx() + hidden
    }

    private fun updateLayout(view: View, params: WindowManager.LayoutParams) {
        if (view.parent != null) {
            try { wm.updateViewLayout(view, params) } catch (_: Exception) {}
        }
    }

    private fun applyDockedLook(view: View, side: Int) {
        val params = view.layoutParams as WindowManager.LayoutParams
        params.width = barWidthPx()
        params.height = barHeightPx()
        params.x = dockedBarX(side)
        dockedPadding(view, side)
        updateLayout(view, params)
    }

    private fun applyBubbleLook(view: View) {
        view.setBackgroundResource(R.drawable.bg_bubble)
        val params = view.layoutParams as WindowManager.LayoutParams
        params.width = bubbleSizePx()
        params.height = bubbleSizePx()
        bubblePadding(view)
        updateLayout(view, params)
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
            contentDescription = getString(R.string.bubble_desc)
            bubblePadding(this)
        }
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
            x = Prefs.bubbleX(this@FloatingService).coerceIn(0, maxOf(0, screenW() - bubbleSizePx()))
            y = Prefs.bubbleY(this@FloatingService).coerceIn(minTopY(), maxBubbleY())
        }
        // Sync in-memory dock state with prefs: the field may be left over from
        // a previous bubble instance (e.g. switched off while docked).
        docked = Prefs.bubbleDocked(this)
        if (docked) {
            // Restore docked geometry directly on the params (the view is not
            // attached yet, so layoutParams is null until addView).
            dockSide = Prefs.bubbleSide(this)
            params.width = barWidthPx()
            params.height = barHeightPx()
            params.x = dockedBarX(dockSide)
            params.y = Prefs.bubbleDockY(this).coerceIn(minTopY(), maxDockedY())
            dockedPadding(view, dockSide)
        }

        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var downX = 0f; var downY = 0f
        var startPx = 0; var startPy = 0
        var moved = false
        var wasDocked = false
        var longPressed = false
        // Long press = flip to the previous keyboard (what the tile does), so the
        // most frequent switch needs no panel. Only armed when direct switching
        // is authorized — otherwise it degrades to a plain tap.
        val longPress = Runnable {
            if (ImeSwitcher.canDirectSwitch(this)) {
                longPressed = true
                onBubbleLongPress()
            }
        }

        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    cancelAutoDock()
                    // The user owns the bubble from here on.
                    tuckedForApp = false
                    wasDocked = docked
                    docked = false
                    downX = event.rawX; downY = event.rawY
                    startPx = params.x; startPy = params.y
                    moved = false
                    longPressed = false
                    mainHandler.postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX; val dy = event.rawY - downY
                    if (moved || dx * dx + dy * dy > slop * slop) {
                        if (!moved) {
                            moved = true
                            mainHandler.removeCallbacks(longPress)
                        }
                        // Keep the bubble inside reachable bounds even mid-drag
                        // (FLAG_LAYOUT_NO_LIMITS would happily allow off-screen).
                        val minX = -barWidthPx() / 2
                        val maxX = maxOf(minX, screenW() - barWidthPx() / 2)
                        params.x = (startPx + dx.toInt()).coerceIn(minX, maxX)
                        params.y = (startPy + dy.toInt()).coerceIn(minTopY(), maxDockedY())
                        updateLayout(v, params)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    mainHandler.removeCallbacks(longPress)
                    if (longPressed) {
                        // The long press already did the work; a docked sliver
                        // was never moved, so just put it back.
                        if (wasDocked) {
                            docked = true
                            applyDockedLook(v, dockSide)
                        }
                    } else if (moved) {
                        // Any drop docks: snap to the nearest edge and tuck
                        // most of the bar off-screen, leaving a small sliver.
                        dockNearest(v)
                    } else {
                        if (wasDocked) {
                            docked = false
                            Prefs.setBubbleDock(this@FloatingService, false, dockSide)
                            // Slide fully on screen near the same edge and restore
                            // the circle size — staying at the edge coordinate with
                            // the smaller size would look like a deformed sliver.
                            val margin = dp(12)
                            params.x = if (dockSide == SIDE_LEFT) margin
                            else screenW() - bubbleSizePx() - margin
                            params.y = params.y.coerceIn(minTopY(), maxBubbleY())
                            Prefs.setBubblePos(this@FloatingService, params.x, params.y)
                            Prefs.setBubbleDockY(this@FloatingService, params.y)
                            applyBubbleLook(v)
                        }
                        onBubbleTapped(event.downTime)
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    mainHandler.removeCallbacks(longPress)
                    when {
                        moved -> dockNearest(v)
                        wasDocked -> {
                            docked = true
                            applyDockedLook(v, dockSide)
                        }
                        else -> {
                            // Restore dock state flag if we flipped it on DOWN.
                            docked = wasDocked
                        }
                    }
                    false
                }
                else -> false
            }
        }

        wm.addView(view, params)
        bubble = view
        if (appInFront && !docked) {
            tuckedForApp = true
            dockNearest(view)
        }
        DebugLog.add("bubble shown")
    }

    private fun hideBubble() {
        cancelAutoDock()
        if (bubble != null) DebugLog.add("bubble hidden")
        bubble?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        bubble = null
        docked = false
        tuckedForApp = false
    }

    /**
     * Long press on the bubble: flip between the current keyboard and the
     * previous one — the same action the Quick Settings tile performs.
     */
    private fun onBubbleLongPress() {
        // A queued press can outlive the bubble (service stopped mid-press).
        val v = bubble ?: return
        v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        ImeSwitcher.cycle(this)
        refreshNotification()
    }

    // ---- Expanding panel --------------------------------------------------

    /**
     * A tap that stayed put. The panel watches for touches outside itself, so
     * an open panel is closed by this very press — the one on the bubble. Such
     * a tap is spent: it only restarts the idle countdown, which the same
     * press cancelled on its way down.
     */
    private fun onBubbleTapped(downTime: Long) {
        when {
            panel != null -> hidePanel()
            downTime == panelClosedBy -> onUserActivity()
            else -> onBubbleTap()
        }
    }

    /**
     * Tap: with direct switching authorized the panel is a real switcher.
     * Without it no row could do what it says, so go straight to the system
     * picker, which nothing of ours closes — hence the bubble tucks away on
     * its own instead of waiting for a panel to close.
     */
    private fun onBubbleTap() {
        if (ImeSwitcher.canDirectSwitch(this)) {
            showPanel()
        } else {
            onUserActivity()
            ImeSwitcher.openPicker(this)
        }
    }

    private fun showPanel() {
        removePanel()
        DebugLog.add("panel opened")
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
                    DebugLog.add("switch -> ${ime.label}")
                    ImeSwitcher.switchTo(context, ime.id)
                    refreshNotification()
                    hidePanel()
                }
            }
            box.addView(row, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = pad(10) })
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
        val winH = if (scrollable) minOf(ph, pad(420)) else ph
        val bp = bubble?.layoutParams as? WindowManager.LayoutParams ?: return

        val params = WindowManager.LayoutParams(
            pw,
            if (scrollable) winH else WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            val onLeft = bp.x + bp.width / 2 < screenW() / 2
            x = if (onLeft) bp.x + bp.width + pad(12) else bp.x - pad(12) - pw
            y = bp.y + bp.height / 2 - winH / 2
            x = x.coerceIn(pad(8), maxOf(pad(8), screenW() - pw - pad(8)))
            val minY = minTopY()
            val maxY = maxOf(minY, screenH() - navBarHeight() - winH - pad(8))
            y = y.coerceIn(minY, maxY)
        }

        content.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                panelClosedBy = event.downTime
                hidePanel()
                true
            } else false
        }

        try {
            wm.addView(content, params)
            panel = content
        } catch (_: Exception) {
        }
    }

    /** Closing the panel is user activity: the bubble tucks away after a short idle. */
    private fun hidePanel() {
        removePanel()
        onUserActivity()
    }

    private fun removePanel() {
        panel?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        panel = null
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
        const val ACTION_SET_NOTIFICATION = "com.inputswitch.app.action.SET_NOTIFICATION"
        const val ACTION_APP_IN_FRONT = "com.inputswitch.app.action.APP_IN_FRONT"
        const val EXTRA_SHOW = "show"

        const val SIDE_LEFT = 0
        const val SIDE_RIGHT = 1

        /** Docked bar width, and how much of it hides off-screen when tucked. */
        private const val BAR_WIDTH_DP = 54
        private const val DOCKED_HIDDEN_DP = 22
        private const val DOCKED_VISIBLE_DP = BAR_WIDTH_DP - DOCKED_HIDDEN_DP

        /** Idle time after a tap before the bubble tucks itself back to the edge. */
        private const val AUTO_DOCK_DELAY_MS = 1000L


        fun buildNotification(context: Context): Notification {
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val pickerIntent = PendingIntent.getActivity(
                context, 99,
                Intent(context, PickerActivity::class.java),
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

            if (ImeSwitcher.canDirectSwitch(context)) {
                // Authorized: a broadcast switches instantly.
                ImeSwitcher.enabledImes(context).take(3).forEachIndexed { index, ime ->
                    builder.addAction(0, ime.label, PendingIntent.getBroadcast(
                        context, index,
                        Intent(context, SwitchReceiver::class.java)
                            .setAction(SwitchReceiver.ACTION_SWITCH)
                            .putExtra(SwitchReceiver.EXTRA_IME_ID, ime.id),
                        flags
                    ))
                }
                builder.addAction(0, context.getString(R.string.notif_action_picker), pickerIntent)
            } else {
                // No row could switch to the keyboard it names; one honest button.
                builder.addAction(0, context.getString(R.string.notif_action_pick), pickerIntent)
            }
            return builder.build()
        }

        fun start(context: Context) {
            context.startForegroundService(Intent(context, FloatingService::class.java))
        }
    }
}
