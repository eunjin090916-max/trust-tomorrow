package com.trusttomorrow.app.guard

import android.content.Context
import com.trusttomorrow.app.core.Decision
import com.trusttomorrow.app.core.DeviceKind
import com.trusttomorrow.app.core.Kst
import com.trusttomorrow.app.core.Policy
import com.trusttomorrow.app.data.Store
import com.trusttomorrow.app.data.TrustedClock

/** 지금 이 폰에 적용할 판정을 계산한다. 차단 서비스와 화면이 같은 결과를 보도록 한 곳에서 계산한다. */
object Guard {
    data class Now(val date: String, val minute: Int, val decision: Decision)

    fun now(ctx: Context): Now {
        val store = Store(ctx)
        val ms = TrustedClock.now(ctx)
        val date = Kst.dateStr(ms)
        val minute = Kst.minuteOfDay(ms)
        if (store.config == null) return Now(date, minute, Policy.evaluate(null, minute, DeviceKind.PHONE, 0, null))
        val schedule = store.effective(date)
        val block = Policy.blockAt(schedule, minute)
        val used = block?.let { store.usedSec(date, it.id) } ?: 0
        val esc = store.escape
        val escapedId = if (esc != null && esc.date == date) esc.blockId else null
        return Now(date, minute, Policy.evaluate(schedule, minute, DeviceKind.PHONE, used, escapedId))
    }
}
