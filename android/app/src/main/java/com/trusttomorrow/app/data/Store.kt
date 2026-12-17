package com.trusttomorrow.app.data

import android.content.Context
import android.content.SharedPreferences
import com.trusttomorrow.app.core.Codec
import com.trusttomorrow.app.core.DaySchedule
import com.trusttomorrow.app.core.EscapeRecord
import com.trusttomorrow.app.core.Policy
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer

data class Config(
    val email: String,
    val uid: String,
    val refreshToken: String,
)

/** 기기 안의 저장소. 인터넷이 끊겨도 여기 있는 봉인된 일정대로 집행한다. */
class Store(ctx: Context) {
    private val p: SharedPreferences = ctx.applicationContext.getSharedPreferences("tt_store", Context.MODE_PRIVATE)

    // ---- 계정 ----
    var config: Config?
        get() {
            val rt = p.getString("cfg_refresh", null) ?: return null
            return Config(p.getString("cfg_email", "")!!, p.getString("cfg_uid", "")!!, rt)
        }
        set(c) {
            p.edit().apply {
                if (c == null) {
                    listOf("cfg_email", "cfg_uid", "cfg_refresh", "id_token", "id_exp").forEach { remove(it) }
                } else {
                    putString("cfg_email", c.email)
                    putString("cfg_uid", c.uid)
                    putString("cfg_refresh", c.refreshToken)
                }
            }.commit() // 새 refresh 토큰은 즉시 디스크에 (옛 토큰은 곧 무효가 된다)
        }

    /** 로그인이 풀려서 다시 로그인해야 하는 상태. 집행은 저장된 일정으로 계속한다 */
    var needsLogin: Boolean
        get() = p.getBoolean("needs_login", false)
        set(v) = p.edit().putBoolean("needs_login", v).apply()

    var idToken: String?
        get() = p.getString("id_token", null)
        set(v) = p.edit().putString("id_token", v).apply()

    var idTokenExpMs: Long
        get() = p.getLong("id_exp", 0)
        set(v) = p.edit().putLong("id_exp", v).apply()

    // ---- 일정 ----
    /** 서버에서 확인된 일정 */
    fun day(date: String): DaySchedule? = Codec.decode(p.getString("day_$date", null))

    fun putDay(date: String, json: String?) {
        p.edit().apply { if (json == null) remove("day_$date") else putString("day_$date", json) }.apply()
    }

    /** 아직 서버에 못 올린 수정본 */
    fun pending(date: String): DaySchedule? = Codec.decode(p.getString("pending_$date", null))

    fun putPending(date: String, s: DaySchedule?) {
        p.edit().apply { if (s == null) remove("pending_$date") else putString("pending_$date", Codec.encode(s)) }.apply()
    }

    fun pendingDates(): List<String> = p.all.keys.filter { it.startsWith("pending_") }.map { it.removePrefix("pending_") }.sorted()

    /** 그날 일정이 없을 때 서버가 알려준 '가장 최근 일정' */
    fun fallback(date: String): DaySchedule? = Codec.decode(p.getString("fallback_$date", null))

    fun putFallback(date: String, json: String?) {
        p.edit().apply { if (json == null) remove("fallback_$date") else putString("fallback_$date", json) }.apply()
    }

    fun latestCachedBefore(date: String): DaySchedule? {
        val key = p.all.keys.filter { it.startsWith("day_") && it.removePrefix("day_") < date }.maxOrNull()
        return key?.let { Codec.decode(p.getString(it, null)) }
    }

    /** 오늘 적용할 일정: 미반영 수정본 > 서버 일정 > 가장 최근 일정 반복 */
    fun effective(date: String): DaySchedule? {
        val s = pending(date) ?: day(date) ?: fallback(date) ?: latestCachedBefore(date) ?: return null
        return s.copy(date = date)
    }

    /** 2주보다 오래된 기록 정리 */
    fun prune(today: String) {
        val cutoff = java.time.LocalDate.parse(today).minusDays(14).toString()
        val e = p.edit()
        val prefixes = listOf("day_", "pending_", "fallback_", "used_")
        // 일정 반복을 위해 가장 최근 day_ 하나는 남긴다
        val latestDay = p.all.keys.filter { it.startsWith("day_") }.maxOrNull()
        for (k in p.all.keys) {
            val prefix = prefixes.firstOrNull { k.startsWith(it) } ?: continue
            if (k == latestDay) continue
            val date = k.removePrefix(prefix).take(10)
            if (date < cutoff) e.remove(k)
        }
        e.apply()
    }

    // ---- 사용량 ----
    fun usedSec(date: String, blockId: String): Int = p.getInt("used_${date}_$blockId", 0)

    fun addUsed(date: String, blockId: String, sec: Int) {
        p.edit().putInt("used_${date}_$blockId", usedSec(date, blockId) + sec).apply()
    }

    // ---- 비상탈출 ----
    var escape: EscapeRecord?
        get() = p.getString("escape", null)?.let {
            runCatching { Codec.json.decodeFromString(EscapeRecord.serializer(), it) }.getOrNull()
        }
        set(v) = p.edit().putString("escape", v?.let { Codec.json.encodeToString(EscapeRecord.serializer(), it) }).apply()

    // ---- 응원 문장 ----
    private val listSer = ListSerializer(String.serializer())

    var sentences: List<String>
        get() = p.getString("sentences", null)?.let { runCatching { Codec.json.decodeFromString(listSer, it) }.getOrNull() } ?: emptyList()
        set(v) = p.edit().putString("sentences", Codec.json.encodeToString(listSer, v)).apply()

    var pendingSentences: List<String>?
        get() = p.getString("sentences_pending", null)?.let { runCatching { Codec.json.decodeFromString(listSer, it) }.getOrNull() }
        set(v) = p.edit().apply {
            if (v == null) remove("sentences_pending") else putString("sentences_pending", Codec.json.encodeToString(listSer, v))
        }.apply()

    // ---- 허용 앱 기억 ----
    /** 마지막으로 정한 폰 허용 앱. null이면 아직 정한 적이 없다 */
    var lastPhoneApps: List<String>?
        get() = p.getString("last_phone_apps", null)?.let { runCatching { Codec.json.decodeFromString(listSer, it) }.getOrNull() }
        set(v) = p.edit().putString("last_phone_apps", v?.let { Codec.json.encodeToString(listSer, it) }).apply()

    /** 마지막으로 정한 PC 허용 프로그램 */
    var lastPcApps: List<String>?
        get() = p.getString("last_pc_apps", null)?.let { runCatching { Codec.json.decodeFromString(listSer, it) }.getOrNull() }
        set(v) = p.edit().putString("last_pc_apps", v?.let { Codec.json.encodeToString(listSer, it) }).apply()

    /** 새 블록에 미리 넣을 허용 목록: 기억한 목록 > 저장된 일정 중 가장 최근 것 */
    fun recentApps(pc: Boolean): List<String> {
        (if (pc) lastPcApps else lastPhoneApps)?.let { return it }
        val keys = p.all.keys.filter { it.startsWith("day_") || it.startsWith("pending_") }
            .sortedByDescending { it.substringAfter('_') }
        for (k in keys) {
            val s = Codec.decode(p.getString(k, null)) ?: continue
            for (b in Policy.validBlocks(s).sortedByDescending { Policy.parseHm(it.start) ?: 0 }) {
                val r = (if (pc) b.pc else b.phone) ?: continue
                if (b.type == "use" && r.allowed && r.apps.isNotEmpty()) return r.apps
            }
        }
        return emptyList()
    }

    // ---- 업데이트 ----
    var updateCheckedMs: Long
        get() = p.getLong("upd_checked", 0)
        set(v) = p.edit().putLong("upd_checked", v).apply()

    var updateVersion: String?
        get() = p.getString("upd_version", null)
        set(v) = p.edit().putString("upd_version", v).apply()

    // ---- 상태 ----
    var lastSyncMs: Long
        get() = p.getLong("last_sync", 0)
        set(v) = p.edit().putLong("last_sync", v).apply()

    var lastError: String?
        get() = p.getString("last_error", null)
        set(v) = p.edit().putString("last_error", v).apply()

    var notice: String?
        get() = p.getString("notice", null)
        set(v) = p.edit().putString("notice", v).apply()

    var suspended: Set<String>
        get() = p.getStringSet("suspended", emptySet())!!.toSet()
        set(v) = p.edit().putStringSet("suspended", v).apply()

    // ---- 믿을 수 있는 시계 ----
    fun clockAnchor(): Triple<Long, Long, Int>? {
        val s = p.getLong("clk_server", 0)
        if (s == 0L) return null
        return Triple(s, p.getLong("clk_elapsed", 0), p.getInt("clk_boot", -1))
    }

    fun putClockAnchor(serverMs: Long, elapsed: Long, boot: Int) {
        p.edit().putLong("clk_server", serverMs).putLong("clk_elapsed", elapsed).putInt("clk_boot", boot).apply()
    }
}
