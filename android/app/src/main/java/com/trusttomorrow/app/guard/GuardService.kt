package com.trusttomorrow.app.guard

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.trusttomorrow.app.R
import com.trusttomorrow.app.core.Decision
import com.trusttomorrow.app.core.Mode
import com.trusttomorrow.app.core.Policy
import com.trusttomorrow.app.data.Store
import com.trusttomorrow.app.data.Sync
import com.trusttomorrow.app.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** 항상 켜져 있는 감시자: 사용 시간 계산, 동기화, 앱 정지, 알림 표시 */
class GuardService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var lastTick = 0L
    @Volatile private var lastSyncAttempt = 0L
    private var lastText = ""
    private lateinit var fallback: FallbackGuard

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "보호 상태", NotificationManager.IMPORTANCE_LOW))
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, NOTI_ID, build("보호 중"), type)
        fallback = FallbackGuard(this)
        // 접근성이 꺼졌을 때의 예비 감시는 빨리 반응해야 해서 따로 1초마다 돈다
        scope.launch {
            while (isActive) {
                runCatching { fallback.check() }
                delay(1_000)
            }
        }
        scope.launch {
            runCatching { Hardening.applyOwnerBaseline(this@GuardService) }
            while (isActive) {
                runCatching { tick() }
                delay(15_000)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_SYNC) {
            lastSyncAttempt = 0
            scope.launch { runCatching { tick() } }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        scope.cancel()
        if (::fallback.isInitialized) fallback.stop()
        super.onDestroy()
    }

    private fun inUse(): Boolean {
        val pm = getSystemService(PowerManager::class.java)
        val km = getSystemService(KeyguardManager::class.java)
        return pm.isInteractive && !km.isKeyguardLocked
    }

    @Synchronized
    private fun tick() {
        val store = Store(this)
        if (store.config == null) return
        val e = SystemClock.elapsedRealtime()
        val before = Guard.now(this)
        val b = before.decision.block
        if (lastTick != 0L && before.decision.mode == Mode.LIMITED && before.decision.remainingSec != null && b != null && inUse()) {
            val delta = ((e - lastTick) / 1000).toInt().coerceIn(0, 30)
            store.addUsed(before.date, b.id, delta)
        }
        lastTick = e

        val d = Guard.now(this).decision
        Hardening.ensureAccessibility(this)
        Hardening.applySuspension(this, d)
        BlockerService.instance?.requestReevaluate()
        updateNotification(d)

        if (e - lastSyncAttempt > 60_000) {
            lastSyncAttempt = e
            scope.launch { Sync.syncNow(this@GuardService) }
        }
    }

    private fun updateNotification(d: Decision) {
        val text = summary(d) + if (::fallback.isInitialized && fallback.active) " · 접근성 꺼짐, 예비 감시 중" else ""
        if (text == lastText) return
        lastText = text
        getSystemService(NotificationManager::class.java).notify(NOTI_ID, build(text))
    }

    private fun build(text: String): Notification {
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(pi)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    companion object {
        const val CHANNEL = "guard"
        const val NOTI_ID = 1
        const val ACTION_SYNC = "com.trusttomorrow.app.SYNC"

        fun summary(d: Decision): String {
            val b = d.block
            val title = b?.title?.ifBlank { null }
            return when (d.mode) {
                Mode.FREE -> Policy.describe(d) + (if (title != null && d.reason.name != "NO_BLOCK") " — $title" else "")
                Mode.LOCKED -> "잠금: ${title ?: Policy.describe(d)} (${b?.end ?: ""}까지)"
                Mode.LIMITED -> "제한: ${title ?: "사용 시간"}" +
                    (d.remainingSec?.let { " — 남은 ${(it + 59) / 60}분" } ?: " (${b?.end ?: ""}까지)")
            }
        }

        fun start(ctx: Context) {
            if (Store(ctx).config == null) return
            runCatching { ctx.startForegroundService(Intent(ctx, GuardService::class.java)) }
        }

        fun requestSync(ctx: Context) {
            if (Store(ctx).config == null) return
            runCatching { ctx.startForegroundService(Intent(ctx, GuardService::class.java).setAction(ACTION_SYNC)) }
        }
    }
}
