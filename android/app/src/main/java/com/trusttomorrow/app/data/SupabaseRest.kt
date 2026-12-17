package com.trusttomorrow.app.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/** 서버가 돌려준 오류. code는 Supabase 오류 코드(예: invalid_credentials, 42501) */
class ApiError(val status: Int, val code: String?, val msg: String?, val body: String) :
    Exception("HTTP $status ${code ?: ""} ${msg ?: ""}") {
    /** 보안 규칙이 거절함 (봉인된 날짜 등) */
    val isDenied get() = code == "42501"
    /** 접속 토큰이 만료됨: 새로 받으면 된다 */
    val isTokenExpired get() = status == 401 && code != "42501"
    /** 로그인 자체가 풀림: 다시 로그인해야 한다 */
    val isSessionDead get() = code in DEAD_CODES || (status in 400..401 && body.contains("Invalid Refresh Token"))

    companion object {
        val DEAD_CODES = setOf(
            "refresh_token_not_found", "refresh_token_already_used", "session_not_found",
            "session_expired", "user_not_found", "user_banned", "invalid_grant",
        )
    }
}

data class Session(val accessToken: String, val refreshToken: String, val uid: String, val expiresAtMs: Long)

/**
 * Supabase를 SDK 없이 REST로 쓴다. 윈도우 프로그램(SupabaseClient.cs)도 같은 방식이다.
 *  - 로그인: {base}/auth/v1/...
 *  - 데이터: {base}/rest/v1/... (행 단위 보안 규칙이 본인 데이터만 허용)
 * onServerTime: 응답 헤더의 서버 시각을 시계 보정에 넘긴다.
 */
class SupabaseRest(
    baseUrl: String,
    private val key: String,
    private val onServerTime: (Long) -> Unit = {},
) {
    private val base = baseUrl.trimEnd('/')
    private val json = Json { ignoreUnknownKeys = true }

    private fun call(method: String, path: String, body: String?, token: String? = null, prefer: String? = null): String {
        val c = URL(base + path).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 15000
            c.readTimeout = 20000
            c.setRequestProperty("apikey", key)
            c.setRequestProperty("Accept", "application/json")
            if (token != null) c.setRequestProperty("Authorization", "Bearer $token")
            if (prefer != null) c.setRequestProperty("Prefer", prefer)
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val status = c.responseCode
            c.getHeaderField("Date")?.let { parseHttpDate(it) }?.let(onServerTime)
            val stream = if (status in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (status !in 200..299) throw parseError(status, text)
            return text
        } finally {
            c.disconnect()
        }
    }

    private fun parseError(status: Int, text: String): ApiError {
        val o = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
        val code = o?.prim("error_code")
            ?: (o?.get("code") as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: o?.prim("error")
        val msg = o?.prim("message") ?: o?.prim("msg") ?: o?.prim("error_description")
        return ApiError(status, code, msg, text)
    }

    private fun parseHttpDate(s: String): Long? = runCatching {
        SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).apply { timeZone = TimeZone.getTimeZone("GMT") }.parse(s)!!.time
    }.getOrNull()

    private fun JsonObject.prim(k: String): String? = (this[k] as? JsonPrimitive)?.content

    private fun session(o: JsonObject): Session? {
        val at = o.prim("access_token") ?: return null
        val rt = o.prim("refresh_token") ?: return null
        val uid = (o["user"] as? JsonObject)?.prim("id") ?: return null
        val exp = o.prim("expires_in")?.toLongOrNull() ?: 3600L
        return Session(at, rt, uid, System.currentTimeMillis() + exp * 1000L)
    }

    private fun authBody(email: String, password: String) =
        buildJsonObject { put("email", email); put("password", password) }.toString()

    // ---------- 로그인 ----------
    /** 가입. 메일 인증이 켜져 있으면 null(메일의 링크를 눌러야 로그인 가능) */
    fun signUp(email: String, password: String): Session? =
        session(json.parseToJsonElement(call("POST", "/auth/v1/signup", authBody(email, password))).jsonObject)

    fun signIn(email: String, password: String): Session =
        session(json.parseToJsonElement(call("POST", "/auth/v1/token?grant_type=password", authBody(email, password))).jsonObject)
            ?: throw ApiError(500, "no_session", null, "")

    /** 토큰 갱신. 돌려받은 새 refresh 토큰을 반드시 바로 저장해야 한다(옛 토큰은 곧 무효) */
    fun refresh(refreshToken: String): Session {
        val body = buildJsonObject { put("refresh_token", refreshToken) }.toString()
        return session(json.parseToJsonElement(call("POST", "/auth/v1/token?grant_type=refresh_token", body)).jsonObject)
            ?: throw ApiError(500, "no_session", null, "")
    }

    /**
     * 비밀번호 바꾸기. 서버는 이 토큰의 로그인만 남기고 다른 기기의 로그인을 모두 끊는다.
     * 메일 코드로 재설정할 때는 지금 비밀번호를 모르므로 current가 null이다.
     */
    fun updatePassword(token: String, current: String?, new: String) {
        val body = buildJsonObject { put("password", new); if (current != null) put("current_password", current) }
        call("PUT", "/auth/v1/user", body.toString(), token)
    }

    /** 비밀번호 재설정 코드를 메일로 보내 달라고 한다. 가입하지 않은 주소여도 서버는 성공으로 답한다 */
    fun requestRecovery(email: String) {
        call("POST", "/auth/v1/recover", buildJsonObject { put("email", email) }.toString())
    }

    /** 메일로 받은 코드로 로그인한다. 코드는 한 번만 쓸 수 있다 */
    fun verifyRecovery(email: String, code: String): Session {
        val body = buildJsonObject { put("type", "recovery"); put("email", email); put("token", code) }.toString()
        return session(json.parseToJsonElement(call("POST", "/auth/v1/verify", body)).jsonObject)
            ?: throw ApiError(500, "no_session", null, "")
    }

    // ---------- 데이터 ----------
    /** GET /rest/v1/{table}?{query} */
    fun select(token: String, table: String, query: String): JsonArray =
        json.parseToJsonElement(call("GET", "/rest/v1/$table?$query", null, token)).jsonArray

    /** 있으면 고치고 없으면 만든다 */
    fun upsert(token: String, table: String, onConflict: String, row: JsonObject) {
        call("POST", "/rest/v1/$table?on_conflict=$onConflict", JsonArray(listOf(row)).toString(), token,
            "resolution=merge-duplicates,return=minimal")
    }

    /** 서버 함수 호출 */
    fun rpc(token: String, fn: String, args: JsonObject): JsonElement =
        json.parseToJsonElement(call("POST", "/rest/v1/rpc/$fn", args.toString(), token))

    companion object {
        /** 오류를 사람 말로 */
        fun friendly(e: Throwable): String {
            if (e is ApiError) {
                return when {
                    e.code == "invalid_credentials" || e.code == "invalid_grant" && e.body.contains("credentials") ->
                        "이메일이나 비밀번호가 틀렸어요"
                    e.code == "email_not_confirmed" -> "가입 확인 메일의 링크를 먼저 눌러야 해요"
                    e.code == "user_already_exists" || e.code == "email_exists" -> "이미 가입된 이메일이에요. 로그인을 눌러 주세요"
                    e.code == "same_password" -> "새 비밀번호가 지금 비밀번호와 같아요"
                    e.code == "weak_password" -> "비밀번호가 너무 약해요. 6자 이상으로 해 주세요"
                    e.code == "otp_expired" -> "코드가 틀렸거나 시간이 지났어요. 메일의 코드를 다시 확인하거나 새로 받아 주세요"
                    e.code == "email_address_not_authorized" -> "서버에 메일 발송 서비스가 연결되지 않아서 이 주소로 메일을 보낼 수 없어요"
                    e.code == "email_address_invalid" || e.code == "validation_failed" -> "이메일 형식이 잘못됐어요"
                    e.code == "signup_disabled" -> "지금은 새 가입을 받지 않아요"
                    e.code?.startsWith("over_") == true || e.status == 429 -> "요청이 너무 많아요. 잠시 뒤에 다시 해 주세요"
                    e.isSessionDead -> "로그인이 풀렸어요. 다시 로그인해 주세요"
                    e.isDenied -> "서버가 거절했어요 (봉인됐거나 권한 없음)"
                    e.msg == "NO_ESCAPES_LEFT" -> "이번 달 비상탈출을 다 썼어요"
                    e.status >= 500 -> "서버에 문제가 있어요 (${e.status}). 잠시 뒤에 다시 해 주세요"
                    else -> "요청이 거절됐어요 (${e.status} ${e.code ?: ""})"
                }
            }
            if (e is IOException) return "인터넷 연결을 확인해 주세요"
            return e.message ?: "알 수 없는 오류"
        }
    }
}
