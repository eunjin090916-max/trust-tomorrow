package com.trusttomorrow.app.core

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** 모든 날짜 계산은 한국 시간(UTC+9) 고정. 서버 보안 규칙과 같은 기준이다. */
object Kst {
    val OFFSET: ZoneOffset = ZoneOffset.ofHours(9)

    fun date(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atOffset(OFFSET).toLocalDate()

    fun dateStr(ms: Long): String = date(ms).toString()

    fun minuteOfDay(ms: Long): Int {
        val t = Instant.ofEpochMilli(ms).atOffset(OFFSET)
        return t.hour * 60 + t.minute
    }

    /** D일 일정의 봉인 시각 = 전날 23:00 KST */
    fun sealMs(date: LocalDate): Long =
        date.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli() - 10L * 3600_000L

    fun sealMs(date: String): Long = sealMs(LocalDate.parse(date))

    fun isSealed(date: String, nowMs: Long): Boolean = nowMs >= sealMs(date)

    fun month(date: String): String = date.substring(0, 7)
}
