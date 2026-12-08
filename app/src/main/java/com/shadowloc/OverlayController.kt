package com.shadowloc

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 悬浮摇杆面板。需要 SYSTEM_ALERT_WINDOW 权限，未授权时静默跳过（不影响定位注入）。
 *
 * 支持最小化：面板收起成边缘小圆钮（「▸」），点一下恢复完整面板，
 * 方便跑模拟时把摇杆收起来只留一个角落入口，不挡视线。
 * 最小化钮支持任意拖动：按住拖到屏幕任意位置，松手停在那；
 * 位移小于 touchSlop 时按点击处理（展开面板）。
 */
class OverlayController(private val ctx: Context) {

    private var wm: WindowManager? = null
    private var root: View? = null

    /** 当前是否处于最小化状态 */
    private var minimized = false

    /** 最小化钮拖拽位置（窗口左上角 px）；-1 = 未拖过，用默认位置 */
    private var minX = -1
    private var minY = -1

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), ctx.resources.displayMetrics
        ).toInt()

    fun show() {
        if (!Settings.canDrawOverlays(ctx)) return
        if (root != null) return
        val windowManager = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val panel = buildPanel()
        val metrics = ctx.resources.displayMetrics
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            if (minimized) {
                // 最小化钮用左上角原点，x/y 即拖拽位置
                gravity = Gravity.START or Gravity.TOP
                x = if (minX < 0) dp(4) else minX
                y = if (minY < 0) metrics.heightPixels / 2 - dp(60) else minY
            } else {
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                x = dp(10)
                y = 0
            }
        }
        try {
            windowManager.addView(panel, lp)
            wm = windowManager
            root = panel
            if (minimized) attachDrag(panel, lp)
        } catch (e: Exception) {
            root = null
        }
    }

    fun hide() {
        val view = root ?: return
        try {
            wm?.removeView(view)
        } catch (ignored: Exception) {
        }
        root = null
    }

    /** 面板 ↔ 小圆钮 之间切换：翻转状态，摘掉旧视图，按新状态重挂 */
    private fun toggle() {
        minimized = !minimized
        hide()
        show()
    }

    /**
     * 最小化钮任意拖动：按住移动即跟手，松手停住并记住位置（下次最小化还在原处）。
     * 位移小于 touchSlop 视为点击 → 展开完整面板。
     * 监听器挂在窗口根视图上，所以内部 pill 必须保持不可点击，事件才能落到根上。
     */
    private fun attachDrag(view: View, lp: WindowManager.LayoutParams) {
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        val slop = ViewConfiguration.get(ctx).scaledTouchSlop
        val metrics = ctx.resources.displayMetrics
        view.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    startX = lp.x
                    startY = lp.y
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downRawX
                    val dy = ev.rawY - downRawY
                    if (!moved && dx * dx + dy * dy > slop.toFloat() * slop) moved = true
                    if (moved && v.width > 0 && v.height > 0) {
                        lp.x = (startX + dx.toInt()).coerceIn(0, (metrics.widthPixels - v.width).coerceAtLeast(0))
                        lp.y = (startY + dy.toInt()).coerceIn(0, (metrics.heightPixels - v.height).coerceAtLeast(0))
                        minX = lp.x
                        minY = lp.y
                        try {
                            wm?.updateViewLayout(v, lp)
                        } catch (ignored: Exception) {
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) toggle()
                    true
                }
                MotionEvent.ACTION_CANCEL -> true
                else -> true
            }
        }
    }

    private fun buildPanel(): View = if (minimized) buildMinimized() else buildFull()

    private fun panelBackground(radius: Int) = GradientDrawable().apply {
        cornerRadius = dp(radius).toFloat()
        setColor(0xB3101724.toInt())
        setStroke(dp(1), 0x33FFFFFF)
    }

    /** 最小化态：一个小圆钮，点一下展开完整面板，按住可拖到任意位置 */
    private fun buildMinimized(): View {
        val pill = TextView(ctx).apply {
            text = "\u25B8" // ▸
            setTextColor(0xFFFF4D00.toInt())
            textSize = 18f
            gravity = Gravity.CENTER
            // 不可点击：拖拽/点击由窗口根视图的 OnTouchListener 统一处理
            isClickable = false
        }
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = panelBackground(22)
            setPadding(dp(2), dp(2), dp(2), dp(2))
            addView(
                pill,
                LinearLayout.LayoutParams(dp(40), dp(40))
            )
        }
    }

    /** 完整态：摇杆 + 速度切换 + 最小化 + 关闭 */
    private fun buildFull(): View {
        val panel = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = panelBackground(24)
            setPadding(dp(10), dp(10), dp(10), dp(6))
        }

        val joystick = JoystickView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(dp(124), dp(124))
            onMove = { angle, mag -> MockService.pushMove(angle, mag) }
        }
        panel.addView(joystick)

        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(2) }
        }

        val speedLabel = TextView(ctx).apply {
            text = speedText(MockService.speedMode)
            setTextColor(Color.WHITE)
            textSize = 11f
            setPadding(dp(8), dp(4), dp(8), dp(4))
            isClickable = true
            setOnClickListener {
                val next = when (MockService.speedMode) {
                    "walk" -> "run"
                    "run" -> "bike"
                    "bike" -> "drive"
                    else -> "walk"
                }
                MockService.setSpeedMode(next)
                text = speedText(next)
            }
        }

        // 最小化：收起成小圆钮，不停止注入
        val minimize = TextView(ctx).apply {
            text = "\u2013" // –
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 15f
            setPadding(dp(10), dp(2), dp(6), dp(4))
            isClickable = true
            setOnClickListener { toggle() }
        }

        val close = TextView(ctx).apply {
            text = "\u2715"
            setTextColor(0xFFFF8A80.toInt())
            textSize = 15f
            setPadding(dp(6), dp(2), dp(10), dp(4))
            isClickable = true
            setOnClickListener {
                // stopService 不受后台启动服务限制
                ctx.stopService(Intent(ctx, MockService::class.java))
            }
        }

        row.addView(
            speedLabel,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        row.addView(minimize)
        row.addView(close)
        panel.addView(row)
        return panel
    }

    private fun speedText(mode: String): String = when (mode) {
        "run" -> "跑步 3.2"
        "bike" -> "骑行 5.5"
        "drive" -> "驾车 15"
        else -> "步行 1.4"
    }
}
