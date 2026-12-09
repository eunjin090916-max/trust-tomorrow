package com.trusttomorrow.app.data

import android.content.Context
import android.os.SystemClock
import android.provider.Settings

/**
 * 기기 시계를 바꿔도 속지 않는 시계.
 * 서버 응답의 Date 헤더 시각과 부팅 후 경과 시간(사용자가 못 바꿈)을 기준점으로 삼는다.
 * 재부팅해서 기준점이 사라지면 다음 동기화 전까지만 기기 시계를 쓴다.
 */
object TrustedClock {
    @Volatile private var serverMs = 0L
    @Volatile private var elapsedAt = 0L
    @Volatile private var loaded = false

    private fun bootCount(ctx: Context): Int =
        runCatching { Settings.Global.getInt(ctx.contentResolver, Settings.Global.BOOT_COUNT) }.getOrDefault(-1)

    private fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        val a = Store(ctx).clockAnchor() ?: return
        if (a.third == bootCount(ctx) && a.third != -1 && SystemClock.elapsedRealtime() >= a.second) {
            serverMs = a.first
            elapsedAt = a.second
        }
    }

    fun onServerTime(ctx: Context, ms: Long) {
        serverMs = ms
        elapsedAt = SystemClock.elapsedRealtime()
        loaded = true
        Store(ctx).putClockAnchor(serverMs, elapsedAt, bootCount(ctx))
    }

    fun now(ctx: Context): Long {
        load(ctx)
        val e = SystemClock.elapsedRealtime()
        return if (serverMs > 0 && e >= elapsedAt) serverMs + (e - elapsedAt) else System.currentTimeMillis()
    }

    fun isAnchored(ctx: Context): Boolean {
        load(ctx)
        return serverMs > 0
    }
}
