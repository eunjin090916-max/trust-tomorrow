package com.trusttomorrow.app.guard

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.trusttomorrow.app.core.Decision
import com.trusttomorrow.app.core.Mode
import com.trusttomorrow.app.core.Policy
import com.trusttomorrow.app.ui.MainActivity

/**
 * 막힌 앱 위에 덮는 전체 화면 가림막. 접근성 서비스(TYPE_ACCESSIBILITY_OVERLAY)와
 * 접근성이 꺼졌을 때의 예비 감시(TYPE_APPLICATION_OVERLAY)가 같이 쓴다. 메인 스레드에서만 부른다.
 */
class BlockOverlay(
    private val ctx: Context,
    private val windowType: Int,
    private val goHome: () -> Unit,
) {
    private var root: View? = null
    private var titleView: TextView? = null
    private var bodyView: TextView? = null

    val showing get() = root != null

    fun show(d: Decision, pkg: String, note: String? = null) {
        val title = d.block?.title?.ifBlank { null } ?: Policy.describe(d)
        val range = d.block?.let { "${it.start} ~ ${it.end}" } ?: ""
        val body = buildString {
            append(Policy.describe(d))
            if (range.isNotEmpty()) append("\n").append(range)
            if (d.mode == Mode.LIMITED) append("\n\n지금은 정해 둔 앱만 쓸 수 있어요.")
            append("\n(${AppCatalog.label(ctx, pkg)} 차단)")
            if (note != null) append("\n\n").append(note)
            append("\n\n어제의 내가 정한 일정이에요. 믿고 지켜요.")
        }
        if (root != null) {
            titleView?.text = title
            bodyView?.text = body
            return
        }
        val dp = { v: Int -> TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), ctx.resources.displayMetrics).toInt() }
        val layout = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#F2121417"))
            setPadding(dp(32), dp(32), dp(32), dp(32))
            isClickable = true
            isFocusable = true
        }
        val t = TextView(ctx).apply {
            text = title
            setTextColor(Color.WHITE)
            textSize = 26f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }
        val b = TextView(ctx).apply {
            text = body
            setTextColor(Color.parseColor("#C9CDD3"))
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(0, dp(16), 0, dp(32))
        }
        val home = Button(ctx).apply {
            text = "홈으로"
            setOnClickListener { goHome() }
        }
        val open = Button(ctx).apply {
            text = "일정 보기 / 비상탈출"
            setOnClickListener {
                ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
        layout.addView(t)
        layout.addView(b)
        layout.addView(home)
        layout.addView(open)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            windowType,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        )
        runCatching {
            ctx.getSystemService(WindowManager::class.java).addView(layout, lp)
            root = layout
            titleView = t
            bodyView = b
        }
    }

    fun hide() {
        val v = root ?: return
        runCatching { ctx.getSystemService(WindowManager::class.java).removeView(v) }
        root = null
        titleView = null
        bodyView = null
    }
}
