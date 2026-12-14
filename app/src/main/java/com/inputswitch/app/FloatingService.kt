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
import android.animation.ValueAnimator
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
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
 * Runs only while at least one of the two toggles is enabled.
 */
class FloatingService : Service() {

    private lateinit var wm: WindowManager
    private var bubble: View? = null
    private var panel: View? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private var autoDock: Runnable? = null

    // Edge-docking: bubble snaps to the nearest edge and slides partly
    // off-screen, leaving a small grab sliver (like ROM edge balls).
    private var docked = false
    private var dockSide = SIDE_LEFT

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
        if (Prefs.floatingEnabled(this)) showBubble()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_SET_FLOATING -> {
                if (intent.getBooleanExtra(EXTRA_SHOW, false)) showBubble() else hideBubble()
                if (!intent.getBooleanExtra(EXTRA_SHOW, false) && !Prefs.notificationEnabled(this)) stopSelf()
            }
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
        hidePanel()
        hideBubble()
        super.onDestroy()
    }

    // ---- Floating bubble -------------------------------------------------

    private fun bubbleSizePx(): Int = (46 * resources.displayMetrics.density).toInt()

    /** Window x for the docked state: ~55% of the bubble hidden off-screen. */
    private fun dockedX(side: Int, size: Int): Int {
        val hidden = (size * DOCK_HIDDEN_FRACTION).toInt()
        return if (side == SIDE_LEFT) -hidden
        else resources.displayMetrics.widthPixels - size + hidden
    }

    private fun nearestSide(view: View): Int {
        val params = view.layoutParams as WindowManager.LayoutParams
        val center = params.x + view.width / 2f
        return if (center < resources.displayMetrics.widthPixels / 2f) SIDE_LEFT else SIDE_RIGHT
    }

    private fun dockBubble(view: View, side: Int, animate: Boolean) {
        docked = true
        dockSide = side
        Prefs.setBubbleDock(this, true, side)
        moveBubbleTo(view, dockedX(side, view.width), animate)
    }

    private fun undockBubble(view: View, animate: Boolean) {
        docked = false
        Prefs.setBubbleDock(this, false, dockSide)
        val margin = (12 * resources.displayMetrics.density).toInt()
        val target = if (dockSide == SIDE_LEFT) margin
        else resources.displayMetrics.widthPixels - view.width - margin
        Prefs.setBubblePos(this, target, (view.layoutParams as WindowManager.LayoutParams).y)
        moveBubbleTo(view, target, animate)
    }

    private fun moveBubbleTo(view: View, targetX: Int, animate: Boolean) {
        val params = view.layoutParams as WindowManager.LayoutParams
        if (!animate) {
            params.x = targetX
            try { wm.updateViewLayout(view, params) } catch (_: Exception) {}
            return
        }
        ValueAnimator.ofInt(params.x, targetX).apply {
            duration = 220
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                params.x = it.animatedValue as Int
                try { wm.updateViewLayout(view, params) } catch (_: Exception) {}
            }
            start()
        }
    }

    private fun scheduleAutoDock() {
        cancelAutoDock()
        autoDock = Runnable {
            val view = bubble
            if (view != null && panel == null && !docked) {
                dockBubble(view, nearestSide(view), true)
            }
        }
        mainHandler.postDelayed(autoDock!!, AUTO_DOCK_DELAY_MS)
    }

    private fun cancelAutoDock() {
        autoDock?.let { mainHandler.removeCallbacks(it) }
        autoDock = null
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showBubble() {
        if (bubble != null) return
        if (!Settings.canDrawOverlays(this)) return

        val view = ImageView(this).apply {
            setImageResource(R.drawable.ic_bubble)
            setBackgroundResource(R.drawable.bg_bubble)
            val pad = (12 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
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
            x = Prefs.bubbleX(this@FloatingService)
            y = Prefs.bubbleY(this@FloatingService)
        }
        if (Prefs.bubbleDocked(this)) {
            docked = true
            dockSide = Prefs.bubbleSide(this)
            params.x = dockedX(dockSide, bubbleSizePx())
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
                        Prefs.setBubblePos(this@FloatingService, params.x, params.y)
                        dockBubble(v, nearestSide(v), true)
                    } else if (wasDocked) {
                        // Tap on the edge sliver: slide out and open the panel.
                        undockBubble(v, true)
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
        hidePanel()
        if (!Settings.canDrawOverlays(this)) return

        val density = resources.displayMetrics.density
        val context = this
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_panel)
            val pad = (6 * density).toInt()
            setPadding(pad, pad, pad, pad)
        }

        val imes = ImeSwitcher.enabledImes(context)
        for (ime in imes) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                val pad = (10 * density).toInt()
                setPadding(pad, pad, pad, pad)
                setBackgroundResource(R.drawable.bg_panel_row)
                addView(ImageView(context).apply {
                    ime.icon?.let { setImageDrawable(it) }
                    setBackgroundResource(R.drawable.bg_icon_tile)
                    setPadding((6 * density).toInt(), (6 * density).toInt(), (6 * density).toInt(), (6 * density).toInt())
                    layoutParams = LinearLayout.LayoutParams((30 * density).toInt(), (30 * density).toInt())
                })
                addView(TextView(context).apply {
                    text = ime.label
                    setTextColor(context.getColor(R.color.text_main))
                    textSize = 15f
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { marginStart = (12 * density).toInt() }
                })
                if (ime.isCurrent) {
                    addView(TextView(context).apply {
                        text = "✓"
                        setTextColor(context.getColor(R.color.brand))
                        textSize = 15f
                        typeface = android.graphics.Typeface.DEFAULT_BOLD
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { marginStart = (8 * density).toInt() }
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
            box.addView(row)
        }

        if (!ImeSwitcher.canDirectSwitch(context)) {
            box.addView(TextView(context).apply {
                text = getString(R.string.panel_picker_row)
                setTextColor(context.getColor(R.color.text_sub))
                textSize = 14f
                val pad = (12 * density).toInt()
                setPadding(pad, pad, pad, pad)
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

        val content: View =
            if (imes.size > 5) {
                ScrollView(context).apply { addView(box) }
            } else {
                box
            }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
            width = maxOf((220 * density).toInt(), content.measuredWidth)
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
    }

    private fun hidePanel() {
        panel?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        panel = null
        // No interaction for a while → tuck the bubble back to the edge.
        if (bubble != null && !docked) scheduleAutoDock()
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
        const val ACTION_REFRESH = "com.inputswitch.app.action.REFRESH"
        const val EXTRA_SHOW = "show"

        const val SIDE_LEFT = 0
        const val SIDE_RIGHT = 1
        private const val DOCK_HIDDEN_FRACTION = 0.55f
        private const val AUTO_DOCK_DELAY_MS = 4000L

        fun buildNotification(context: Context): Notification {
            val switchIntent = { id: String, code: Int ->
                PendingIntent.getBroadcast(
                    context, code,
                    Intent(context, SwitchReceiver::class.java)
                        .setAction(SwitchReceiver.ACTION_SWITCH)
                        .putExtra(SwitchReceiver.EXTRA_IME_ID, id),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            }
            val pickerIntent = PendingIntent.getBroadcast(
                context, 99,
                Intent(context, SwitchReceiver::class.java).setAction(SwitchReceiver.ACTION_PICKER),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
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
