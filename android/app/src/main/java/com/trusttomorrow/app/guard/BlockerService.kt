package com.trusttomorrow.app.guard

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.trusttomorrow.app.core.Decision
import com.trusttomorrow.app.core.Mode
import com.trusttomorrow.app.core.Policy
import com.trusttomorrow.app.ui.MainActivity

/**
 * 화면 맨 앞의 앱을 보고, 지금 쓰면 안 되는 앱이면 전체 화면 가림막을 덮는다.
 * 전화와 긴급 전화는 항상 열려 있다.
 */
class BlockerService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private var overlay: View? = null
    private var titleView: TextView? = null
    private var bodyView: TextView? = null
    private var lastPkg: String? = null
    private var lastCls: String = ""

    private val loop = object : Runnable {
        override fun run() {
            reevaluate()
            handler.postDelayed(this, 3000)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        GuardService.start(this)
        handler.post(loop)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        val cls = event.className?.toString() ?: ""
        if (AppCatalog.isTransient(this, pkg, cls)) return
        lastPkg = pkg
        lastCls = cls
        reevaluate()
    }

    fun requestReevaluate() {
        handler.post { reevaluate() }
    }

    private fun reevaluate() {
        val pkg = lastPkg ?: return
        val d = runCatching { Guard.now(this).decision }.getOrNull() ?: return
        if (AppCatalog.isBlocked(this, pkg, lastCls, d)) show(d, pkg) else hide()
    }

    private fun show(d: Decision, pkg: String) {
        val title = d.block?.title?.ifBlank { null } ?: Policy.describe(d)
        val range = d.block?.let { "${it.start} ~ ${it.end}" } ?: ""
        val body = buildString {
            append(Policy.describe(d))
            if (range.isNotEmpty()) append("\n").append(range)
            if (d.mode == Mode.LIMITED) append("\n\n지금은 정해 둔 앱만 쓸 수 있어요.\n(${AppCatalog.label(this@BlockerService, pkg)} 차단)")
            append("\n\n어제의 내가 정한 일정이에요. 믿고 지켜요.")
        }
        if (overlay != null) {
            titleView?.text = title
            bodyView?.text = body
            return
        }
        val dp = { v: Int -> TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt() }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#F2121417"))
            setPadding(dp(32), dp(32), dp(32), dp(32))
            isClickable = true
            isFocusable = true
        }
        titleView = TextView(this).apply {
            text = title
            setTextColor(Color.WHITE)
            textSize = 26f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }
        bodyView = TextView(this).apply {
            text = body
            setTextColor(Color.parseColor("#C9CDD3"))
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(0, dp(16), 0, dp(32))
        }
        val home = Button(this).apply {
            text = "홈으로"
            setOnClickListener { performGlobalAction(GLOBAL_ACTION_HOME) }
        }
        val open = Button(this).apply {
            text = "일정 보기 / 비상탈출"
            setOnClickListener {
                startActivity(Intent(this@BlockerService, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
        root.addView(titleView)
        root.addView(bodyView)
        root.addView(home)
        root.addView(open)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        )
        runCatching {
            getSystemService(WindowManager::class.java).addView(root, lp)
            overlay = root
        }
    }

    private fun hide() {
        val v = overlay ?: return
        runCatching { getSystemService(WindowManager::class.java).removeView(v) }
        overlay = null
        titleView = null
        bodyView = null
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        handler.removeCallbacks(loop)
        hide()
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        @Volatile var instance: BlockerService? = null
    }
}
