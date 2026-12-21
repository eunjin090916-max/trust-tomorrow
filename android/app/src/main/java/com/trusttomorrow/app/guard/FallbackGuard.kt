package com.trusttomorrow.app.guard

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import com.trusttomorrow.app.core.Mode

/**
 * 보호 시간에 접근성 서비스가 꺼져 있으면 대신 막는다 (독서실 타이머 앱과 같은 방식).
 * '사용 정보 접근'으로 맨 앞 앱을 알아내고, '다른 앱 위에 표시'로 가림막을 덮는다.
 * 두 권한 중 하나라도 없거나, 접근성이 켜져 있거나, 자유 시간이면 아무것도 하지 않는다.
 * check()는 감시 서비스가 1초마다 백그라운드 스레드에서 부른다.
 */
class FallbackGuard(private val ctx: Context) {
    private val main = Handler(Looper.getMainLooper())
    private val overlay = BlockOverlay(ctx, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY) {
        runCatching {
            ctx.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
    private var front: Pair<String, String>? = null
    private var queriedTo = 0L

    /** 지금 예비 감시가 일하고 있는지 (알림 문구에 쓴다) */
    @Volatile var active = false
        private set

    fun check() {
        val ready = !Hardening.isAccessibilityOn(ctx) && Hardening.canDrawOverlays(ctx) && Hardening.hasUsageAccess(ctx)
        val d = if (ready) runCatching { Guard.now(ctx).decision }.getOrNull() else null
        if (d == null || d.mode == Mode.FREE) {
            stop()
            return
        }
        active = true
        updateFront()
        val (pkg, cls) = front ?: return
        val blocked = AppCatalog.isBlocked(ctx, pkg, cls, d)
        main.post { if (blocked) overlay.show(d, pkg, NOTE) else overlay.hide() }
    }

    fun stop() {
        active = false
        front = null
        queriedTo = 0L
        main.post { overlay.hide() }
    }

    private fun updateFront() {
        val usm = ctx.getSystemService(UsageStatsManager::class.java) ?: return
        val now = System.currentTimeMillis()
        val from = if (queriedTo == 0L) now - 60 * 60_000L else queriedTo - 2_000
        val events = runCatching { usm.queryEvents(from, now) }.getOrNull() ?: return
        queriedTo = now
        val list = ArrayList<Pair<String, String>>()
        val e = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            @Suppress("DEPRECATION")
            if (e.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) list.add(e.packageName to (e.className ?: ""))
        }
        front = Strict.lastForeground(list, front) { p, c -> AppCatalog.isTransient(ctx, p, c) }
    }

    companion object {
        const val NOTE = "접근성 서비스가 꺼져 있어서 예비 감시가 막고 있어요. 자유 시간에 보호 설정에서 다시 켜 주세요."
    }
}
