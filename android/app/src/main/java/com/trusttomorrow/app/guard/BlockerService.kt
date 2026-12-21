package com.trusttomorrow.app.guard

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import com.trusttomorrow.app.core.Decision
import com.trusttomorrow.app.core.Mode

/**
 * 화면에 떠 있는 앱을 보고, 지금 쓰면 안 되는 앱이면 전체 화면 가림막을 덮는다.
 * 맨 앞 앱뿐 아니라 분할 화면, 팝업 창, 작은 화면 재생(PIP)으로 떠 있는 앱도 본다.
 * 보호 시간에는 알림창과 최근 앱 화면도 바로 닫는다. 전화와 긴급 전화는 항상 열려 있다.
 */
class BlockerService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var overlay: BlockOverlay
    private var lastPkg: String? = null
    private var lastCls: String = ""

    private val loop = object : Runnable {
        override fun run() {
            reevaluate()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        overlay = BlockOverlay(this, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY) { performGlobalAction(GLOBAL_ACTION_HOME) }
        instance = this
        GuardService.start(this)
        handler.post(loop)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || !::overlay.isInitialized) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            reevaluate()
            return
        }
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        val cls = event.className?.toString() ?: ""
        if (pkg == "com.android.systemui") closeShadeIfLocked(cls)
        if (AppCatalog.isTransient(this, pkg, cls)) return
        if (Strict.isRecents(cls) && mode() != Mode.FREE) {
            performGlobalAction(GLOBAL_ACTION_HOME)
            return
        }
        lastPkg = pkg
        lastCls = cls
        reevaluate()
    }

    fun requestReevaluate() {
        handler.post { reevaluate() }
    }

    private fun mode(): Mode = runCatching { Guard.now(this).decision.mode }.getOrDefault(Mode.FREE)

    /** 보호 시간에 알림창이나 빠른 설정을 내리면 바로 다시 올린다 (API 31 미만은 Strict가 BACK을 고른다) */
    @SuppressLint("InlinedApi")
    private fun closeShadeIfLocked(cls: String) {
        val audio = getSystemService(AudioManager::class.java)
        val inCall = audio != null && audio.mode != AudioManager.MODE_NORMAL
        val locked = getSystemService(KeyguardManager::class.java)?.isKeyguardLocked ?: true
        when (Strict.shadeAction(mode(), cls, inCall, locked, Build.VERSION.SDK_INT)) {
            Strict.ShadeAction.NONE -> {}
            Strict.ShadeAction.DISMISS -> handler.postDelayed({ performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE) }, 150)
            Strict.ShadeAction.BACK -> handler.postDelayed({ performGlobalAction(GLOBAL_ACTION_BACK) }, 150)
        }
    }

    /** 지금 화면에 보이는 앱 창들의 패키지 이름 (이 앱의 가림막, 키보드, 시스템 창은 빼고) */
    private fun visibleApps(): List<String> = runCatching {
        windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }.mapNotNull { w ->
            val root = w.root ?: return@mapNotNull null
            val p = root.packageName?.toString()
            @Suppress("DEPRECATION") runCatching { root.recycle() }
            p
        }
    }.getOrDefault(emptyList())

    private fun reevaluate() {
        if (!::overlay.isInitialized) return
        val d = runCatching { Guard.now(this).decision }.getOrNull() ?: return
        val front = lastPkg
        val blockedPkg = when {
            d.mode == Mode.FREE -> null
            front != null && AppCatalog.isBlocked(this, front, lastCls, d) -> front
            else -> visibleApps().firstOrNull { !AppCatalog.isTransient(this, it, "") && AppCatalog.isBlocked(this, it, "", d) }
        }
        if (blockedPkg != null) show(d, blockedPkg) else overlay.hide()
    }

    private fun show(d: Decision, pkg: String) = overlay.show(d, pkg)

    override fun onInterrupt() {}

    override fun onDestroy() {
        handler.removeCallbacks(loop)
        if (::overlay.isInitialized) overlay.hide()
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        @Volatile var instance: BlockerService? = null
    }
}
