package com.trusttomorrow.app.data

import android.content.Context
import com.trusttomorrow.app.BuildConfig
import com.trusttomorrow.app.core.Codec
import com.trusttomorrow.app.core.EscapeRecord
import com.trusttomorrow.app.core.Kst
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.time.LocalDate

/** 서버와 기기 저장소를 맞춘다. 서버가 정답이고, 봉인 판정도 서버가 한다. */
object Sync {
    private val lock = Mutex()

    /** 며칠 뒤 일정까지 미리 짤 수 있는지 */
    private const val EDIT_DAYS = 7L

    /** 테스트에서만 바꾼다 */
    var serverUrl: String = BuildConfig.SUPABASE_URL
    var serverKey: String = BuildConfig.SUPABASE_KEY

    fun api(ctx: Context) = SupabaseRest(serverUrl, serverKey, onServerTime = { TrustedClock.onServerTime(ctx, it) })

    sealed class ConnectResult {
        data object Done : ConnectResult()
        data object CheckEmail : ConnectResult()
    }

    /** 로그인 또는 가입 */
    suspend fun connect(ctx: Context, email: String, password: String, create: Boolean): Result<ConnectResult> =
        withContext(Dispatchers.IO) {
            lock.withLock {
                runCatching {
                    val api = api(ctx)
                    val s = if (create) api.signUp(email.trim(), password) else api.signIn(email.trim(), password)
                    if (s == null) return@runCatching ConnectResult.CheckEmail
                    saveLogin(Store(ctx), email.trim(), s)
                    ConnectResult.Done
                }
            }
        }

    private fun saveLogin(store: Store, email: String, s: Session) {
        store.config = Config(email, s.uid, s.refreshToken)
        store.idToken = s.accessToken
        store.idTokenExpMs = s.expiresAtMs
        store.needsLogin = false
        store.lastError = null
    }

    /** 비밀번호 재설정 코드를 메일로 받는다 */
    suspend fun requestReset(ctx: Context, email: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching { api(ctx).requestRecovery(email.trim()) }
            .recoverCatching { throw IllegalStateException(SupabaseRest.friendly(it)) }
    }

    /** 메일로 받은 코드로 로그인한다. 새 비밀번호는 이어서 setPassword로 정한다 */
    suspend fun verifyReset(ctx: Context, email: String, code: String): Result<Unit> = withContext(Dispatchers.IO) {
        lock.withLock {
            runCatching { saveLogin(Store(ctx), email.trim(), api(ctx).verifyRecovery(email.trim(), code)) }
                .recoverCatching { throw IllegalStateException(SupabaseRest.friendly(it)) }
        }
    }

    /** 코드 확인이 끝난 로그인으로 새 비밀번호를 정한다 */
    suspend fun setPassword(ctx: Context, new: String): Result<Unit> = withContext(Dispatchers.IO) {
        lock.withLock {
            runCatching { withToken(ctx, Store(ctx)) { api(ctx).updatePassword(it, null, new) } }
                .recoverCatching { throw IllegalStateException(SupabaseRest.friendly(it)) }
        }
    }

    /** 새 비밀번호 검사. 문제 없으면 null. 지금 비밀번호를 모르면 current는 null */
    fun checkNewPassword(current: String?, new1: String, new2: String): String? = when {
        new1.length < 6 -> "새 비밀번호는 6자 이상으로 해 주세요"
        new1.toByteArray().size > 72 -> "새 비밀번호가 너무 길어요"
        new1 != new2 -> "새 비밀번호 두 칸이 서로 달라요"
        new1 == current -> "새 비밀번호가 지금 비밀번호와 같아요"
        else -> null
    }

    /**
     * 비밀번호 바꾸기. 지금 비밀번호로 새로 로그인해서 본인인지 확인한 뒤 바꾼다.
     * 바꾸는 순간 옛 로그인이 모두 끊기므로, 새 로그인을 먼저 저장해 둔다.
     */
    suspend fun changePassword(ctx: Context, current: String, new: String): Result<Unit> = withContext(Dispatchers.IO) {
        lock.withLock {
            runCatching {
                val store = Store(ctx)
                val cfg = store.config ?: throw IllegalStateException("계정 연결이 필요해요")
                val api = api(ctx)
                val s = try {
                    api.signIn(cfg.email, current)
                } catch (e: ApiError) {
                    throw if (e.code == "invalid_credentials") IllegalStateException("지금 비밀번호가 틀렸어요") else e
                }
                saveLogin(store, cfg.email, s)
                api.updatePassword(s.accessToken, current, new)
            }.recoverCatching { throw IllegalStateException(SupabaseRest.friendly(it)) }
        }
    }

    /** 유효한 접속 토큰. 갱신하면 새 refresh 토큰을 다른 일보다 먼저 저장한다 */
    private fun token(ctx: Context, store: Store, cfg: Config): String {
        val cur = store.idToken
        if (cur != null && System.currentTimeMillis() < store.idTokenExpMs - 120_000) return cur
        val s = try {
            api(ctx).refresh(cfg.refreshToken)
        } catch (e: ApiError) {
            if (e.isSessionDead) store.needsLogin = true
            throw e
        }
        store.config = cfg.copy(refreshToken = s.refreshToken, uid = s.uid)
        store.idToken = s.accessToken
        store.idTokenExpMs = s.expiresAtMs
        return s.accessToken
    }

    /** 토큰이 서버에서 먼저 만료된 경우 한 번만 새로 받아 다시 시도 */
    private fun <T> withToken(ctx: Context, store: Store, block: (String) -> T): T {
        val cfg = store.config ?: throw IllegalStateException("계정 연결이 필요해요")
        return try {
            block(token(ctx, store, cfg))
        } catch (e: ApiError) {
            if (!e.isTokenExpired) throw e
            store.idToken = null
            block(token(ctx, store, store.config!!))
        }
    }

    private fun str(o: JsonObject, k: String): String? = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content

    suspend fun syncNow(ctx: Context): Result<Unit> = withContext(Dispatchers.IO) {
        lock.withLock {
            val store = Store(ctx)
            val cfg = store.config ?: return@withLock Result.failure(IllegalStateException("not configured"))
            if (store.needsLogin) return@withLock Result.failure(IllegalStateException("login needed"))
            runCatching {
                val api = api(ctx)
                withToken(ctx, store) { tok ->
                    // 1. 못 올린 수정본 올리기. 서버가 봉인을 이유로 거절하면 버린다.
                    for (date in store.pendingDates()) {
                        val s = store.pending(date) ?: continue
                        val text = Codec.encode(s.copy(date = date))
                        try {
                            api.upsert(tok, "days", "user_id,date", buildJsonObject {
                                put("user_id", cfg.uid); put("date", date); put("schedule", text)
                            })
                            store.putDay(date, text)
                            store.putPending(date, null)
                        } catch (e: ApiError) {
                            if (e.isDenied || e.status == 400) {
                                store.putPending(date, null)
                                store.notice = "${date} 일정은 마감(전날 23:00) 전에 서버에 올라가지 못해 반영되지 않았어요"
                            } else throw e
                        }
                    }
                    store.pendingSentences?.let { list ->
                        try {
                            api.upsert(tok, "settings", "user_id", buildJsonObject {
                                put("user_id", cfg.uid)
                                putJsonArray("sentences") { list.forEach { add(JsonPrimitive(it)) } }
                            })
                            store.sentences = list
                            store.pendingSentences = null
                        } catch (e: ApiError) {
                            if (e.isDenied || e.status == 400) store.pendingSentences = null else throw e
                        }
                    }

                    // 2. 오늘부터 7일 뒤까지 받기 (PC에서 고친 일정도 편집기에 보이게). 서버에 없다고 기기 사본을 지우지는 않는다(봉인된 일정 보호)
                    val today = Kst.date(TrustedClock.now(ctx))
                    val todayStr = today.toString()
                    val lastStr = today.plusDays(EDIT_DAYS).toString()
                    val rows = api.select(tok, "days", "select=date,schedule&date=gte.$todayStr&date=lte.$lastStr")
                    for (r in rows) {
                        val o = r.jsonObject
                        val d = str(o, "date") ?: continue
                        str(o, "schedule")?.let { store.putDay(d, it) }
                    }
                    if (store.day(todayStr) == null && store.pending(todayStr) == null) {
                        val latest = api.select(tok, "days", "select=date,schedule&date=lt.$todayStr&order=date.desc&limit=1")
                        (latest.firstOrNull() as? JsonObject)?.let { str(it, "schedule") }?.let { store.putFallback(todayStr, it) }
                    }

                    // 3. 비상탈출 기록, 응원 문장
                    val month = Kst.month(todayStr)
                    val esc = api.select(tok, "escapes", "select=used,date,block_id&month=eq.$month").firstOrNull() as? JsonObject
                    store.escape = esc?.let {
                        EscapeRecord(month, (it["used"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0,
                            str(it, "date") ?: "", str(it, "block_id") ?: "")
                    }
                    if (store.pendingSentences == null) {
                        val st = api.select(tok, "settings", "select=sentences").firstOrNull() as? JsonObject
                        (st?.get("sentences") as? JsonArray)?.let { arr ->
                            store.sentences = arr.mapNotNull { (it as? JsonPrimitive)?.content }
                        }
                    }
                    store.prune(todayStr)
                }
                store.lastSyncMs = System.currentTimeMillis()
                store.lastError = null
            }.onFailure { store.lastError = SupabaseRest.friendly(it) }
        }
    }

    /** 이번 달 남은 비상탈출 횟수 (기기에 저장된 기록 기준) */
    fun escapesLeft(ctx: Context): Int {
        val e = Store(ctx).escape ?: return 2
        val month = Kst.month(Kst.dateStr(TrustedClock.now(ctx)))
        return if (e.month == month) (2 - e.count).coerceAtLeast(0) else 2
    }

    /** 비상탈출 사용. 인터넷이 있어야 하고, 횟수 검사는 서버 함수가 한다. 남은 횟수를 돌려준다 */
    suspend fun escape(ctx: Context, blockId: String): Result<Int> = withContext(Dispatchers.IO) {
        lock.withLock {
            val store = Store(ctx)
            runCatching {
                val left = withToken(ctx, store) { tok ->
                    val r = api(ctx).rpc(tok, "use_escape", buildJsonObject { put("p_block_id", blockId) })
                    (r as? JsonPrimitive)?.content?.toIntOrNull() ?: 0
                }
                val today = Kst.dateStr(TrustedClock.now(ctx))
                store.escape = EscapeRecord(Kst.month(today), 2 - left, today, blockId)
                left
            }.recoverCatching { throw IllegalStateException(SupabaseRest.friendly(it)) }
        }
    }

    fun isEditable(ctx: Context, date: String): Boolean = !Kst.isSealed(date, TrustedClock.now(ctx))

    fun editableDates(ctx: Context): List<String> {
        val today = Kst.date(TrustedClock.now(ctx))
        return (1L..EDIT_DAYS).map { today.plusDays(it).toString() }
    }

    fun parseDate(s: String): LocalDate = LocalDate.parse(s)
}
