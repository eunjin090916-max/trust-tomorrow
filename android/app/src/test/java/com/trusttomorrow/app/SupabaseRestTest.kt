package com.trusttomorrow.app

import com.trusttomorrow.app.data.ApiError
import com.trusttomorrow.app.data.SupabaseRest
import com.trusttomorrow.app.data.Sync
import com.trusttomorrow.app.data.Updates
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Supabase처럼 응답하는 가짜 서버(JDK 내장)를 띄워서 클라이언트가
 * 헤더, 주소, 본문을 제대로 만들고 응답과 오류를 제대로 읽는지 확인한다.
 */
class SupabaseRestTest {
    private lateinit var server: FakeHttpServer
    private lateinit var api: SupabaseRest
    private var serverTime = 0L
    private val seen = mutableListOf<String>()
    private var escapes = 0
    private val usedRefresh = mutableSetOf<String>()

    private fun session(rt: String) =
        """{"access_token":"at-$rt","token_type":"bearer","expires_in":3600,"refresh_token":"$rt","user":{"id":"u1"}}"""

    private fun r(status: Int, body: String) = FakeHttpServer.Res(status, body)

    @Before
    fun start() {
        server = FakeHttpServer { x ->
            val body = x.body
            val auth = x.header("Authorization")
            val path = x.path
            synchronized(seen) { seen.add("${x.method} $path | $auth | ${x.header("Prefer")} | $body") }
            when {
                x.header("apikey") != "sb_publishable_test" -> r(401, """{"message":"No API key found in request"}""")
                path == "/auth/v1/signup" -> r(200, session("rt1"))
                path == "/auth/v1/token?grant_type=password" ->
                    if (body.contains("\"password\":\"right-pass\"")) r(200, session("rt1"))
                    else r(400, """{"code":400,"error_code":"invalid_credentials","msg":"Invalid login credentials"}""")
                path == "/auth/v1/token?grant_type=refresh_token" -> {
                    val rt = Regex("\"refresh_token\":\"([^\"]+)\"").find(body)!!.groupValues[1]
                    if (!usedRefresh.add(rt)) r(400, """{"code":400,"error_code":"refresh_token_already_used","msg":"Invalid Refresh Token: Already Used"}""")
                    else r(200, session(rt + "x"))
                }
                path == "/auth/v1/recover" ->
                    if (body.contains("stranger@")) r(400, """{"code":400,"error_code":"email_address_not_authorized","msg":"Email address not authorized"}""")
                    else r(200, "{}")
                path == "/auth/v1/verify" ->
                    if (body == """{"type":"recovery","email":"me@test.com","token":"123456"}""") r(200, session("rt1"))
                    else r(403, """{"code":403,"error_code":"otp_expired","msg":"Token has expired or is invalid"}""")
                path == "/auth/v1/user" ->
                    if (auth != "Bearer at-rt1") r(401, """{"code":401,"error_code":"no_authorization","msg":"This endpoint requires a Bearer token"}""")
                    else if (body.contains("\"password\":\"right-pass\"")) r(422, """{"code":422,"error_code":"same_password","msg":"New password should be different from the old password."}""")
                    else r(200, """{"id":"u1"}""")
                auth == null || !auth.startsWith("Bearer at-") -> r(401, """{"code":"PGRST301","message":"JWT expired"}""")
                path.startsWith("/rest/v1/days?select=") -> r(200, """[{"date":"2026-12-10","schedule":"{\"date\":\"2026-12-10\",\"blocks\":[]}"}]""")
                path == "/rest/v1/days?on_conflict=user_id,date" ->
                    if (body.contains("2026-12-09")) r(403, """{"code":"42501","details":null,"hint":null,"message":"new row violates row-level security policy for table \"days\""}""")
                    else r(201, "")
                path == "/rest/v1/rpc/use_escape" -> {
                    escapes++
                    if (escapes > 2) r(400, """{"code":"P0001","details":null,"hint":null,"message":"NO_ESCAPES_LEFT"}""")
                    else r(200, (2 - escapes).toString())
                }
                else -> r(404, """{"code":"PGRST205","message":"not found"}""")
            }
        }
        api = SupabaseRest("http://127.0.0.1:${server.port}/", "sb_publishable_test", onServerTime = { serverTime = it })
    }

    @After
    fun stop() = server.stop()

    @Test
    fun signInSendsKeyAndReadsSession() {
        val s = api.signIn("me@test.com", "right-pass")
        assertEquals("u1", s.uid)
        assertEquals("rt1", s.refreshToken)
        assertEquals("at-rt1", s.accessToken)
        assertTrue(seen.last(), seen.last().contains("| null |")) // 로그인 요청에는 Authorization을 보내지 않는다
        assertEquals(1796803200000L, serverTime) // Date 헤더로 서버 시각을 받는다
    }

    @Test
    fun wrongPasswordIsFriendly() {
        val e = runCatching { api.signIn("me@test.com", "wrong") }.exceptionOrNull()
        assertTrue(e is ApiError)
        assertEquals("invalid_credentials", (e as ApiError).code)
        assertEquals("이메일이나 비밀번호가 틀렸어요", SupabaseRest.friendly(e))
    }

    @Test
    fun changePasswordUsesFreshLogin() {
        val s = api.signIn("me@test.com", "right-pass")
        api.updatePassword(s.accessToken, "right-pass", "new-pass")
        assertTrue(seen.last(), seen.last().startsWith("PUT /auth/v1/user | Bearer at-rt1"))
        assertTrue(seen.last(), seen.last().contains("\"password\":\"new-pass\""))
        val e = runCatching { api.updatePassword(s.accessToken, "right-pass", "right-pass") }.exceptionOrNull() as ApiError
        assertEquals("새 비밀번호가 지금 비밀번호와 같아요", SupabaseRest.friendly(e))
    }

    @Test
    fun emailCodeResetsPassword() {
        api.requestRecovery("me@test.com")
        assertEquals("""POST /auth/v1/recover | null | null | {"email":"me@test.com"}""", seen.last())
        val s = api.verifyRecovery("me@test.com", "123456")
        assertEquals("rt1", s.refreshToken)
        api.updatePassword(s.accessToken, null, "new-pass")
        assertEquals("""PUT /auth/v1/user | Bearer at-rt1 | null | {"password":"new-pass"}""", seen.last())
    }

    @Test
    fun emailCodeErrorsAreFriendly() {
        val wrong = runCatching { api.verifyRecovery("me@test.com", "000000") }.exceptionOrNull() as ApiError
        assertFalse(wrong.isSessionDead)
        assertTrue(SupabaseRest.friendly(wrong).startsWith("코드가 틀렸거나 시간이 지났어요"))
        val noMail = runCatching { api.requestRecovery("stranger@test.com") }.exceptionOrNull() as ApiError
        assertTrue(SupabaseRest.friendly(noMail).contains("메일 발송 서비스"))
    }

    @Test
    fun newPasswordCheck() {
        assertNull(Sync.checkNewPassword(null, "new-pass", "new-pass"))
        assertNull(Sync.checkNewPassword("old-pass", "new-pass", "new-pass"))
        assertEquals("새 비밀번호는 6자 이상으로 해 주세요", Sync.checkNewPassword("old-pass", "12345", "12345"))
        assertEquals("새 비밀번호 두 칸이 서로 달라요", Sync.checkNewPassword("old-pass", "new-pass", "new-pasz"))
        assertEquals("새 비밀번호가 지금 비밀번호와 같아요", Sync.checkNewPassword("old-pass", "old-pass", "old-pass"))
        assertEquals("새 비밀번호가 너무 길어요", Sync.checkNewPassword("old-pass", "가".repeat(25), "가".repeat(25)))
    }

    @Test
    fun refreshRotatesAndOldTokenDies() {
        val s1 = api.refresh("rt1")
        assertEquals("rt1x", s1.refreshToken)
        val e = runCatching { api.refresh("rt1") }.exceptionOrNull() as ApiError
        assertTrue(e.isSessionDead)
    }

    @Test
    fun dataCallsUseUserTokenAndPrefer() {
        val rows = api.select("at-rt1", "days", "select=date,schedule&date=in.(2026-12-09,2026-12-10)")
        assertEquals("2026-12-10", (rows[0].jsonObject["date"] as JsonPrimitive).content)
        assertTrue(seen.last().startsWith("GET /rest/v1/days?select=date,schedule&date=in.(2026-12-09,2026-12-10) | Bearer at-rt1"))

        api.upsert("at-rt1", "days", "user_id,date", buildJsonObject { put("user_id", "u1"); put("date", "2026-12-10"); put("schedule", "{}") })
        assertTrue(seen.last().contains("resolution=merge-duplicates"))
        assertTrue(seen.last().contains("""[{"user_id":"u1","date":"2026-12-10","schedule":"{}"}]"""))

        val sealed = runCatching {
            api.upsert("at-rt1", "days", "user_id,date", buildJsonObject { put("user_id", "u1"); put("date", "2026-12-09"); put("schedule", "{}") })
        }.exceptionOrNull() as ApiError
        assertTrue(sealed.isDenied)
        assertFalse(sealed.isTokenExpired)
    }

    @Test
    fun expiredTokenIsRecognized() {
        val e = runCatching { api.select("old", "days", "select=date") }.exceptionOrNull() as ApiError
        assertTrue(e.isTokenExpired)
    }

    @Test
    fun escapeCountsDownThenStops() {
        assertEquals("1", (api.rpc("at-rt1", "use_escape", buildJsonObject { put("p_block_id", "b1") }) as JsonPrimitive).content)
        assertEquals("0", (api.rpc("at-rt1", "use_escape", buildJsonObject { put("p_block_id", "b2") }) as JsonPrimitive).content)
        val e = runCatching { api.rpc("at-rt1", "use_escape", buildJsonObject { put("p_block_id", "b3") }) }.exceptionOrNull() as ApiError
        assertEquals("NO_ESCAPES_LEFT", e.msg)
        assertEquals("이번 달 비상탈출을 다 썼어요", SupabaseRest.friendly(e))
    }

    @Test
    fun versionCompare() {
        assertTrue(Updates.isNewer("1.2.10", "1.2.9"))
        assertTrue(Updates.isNewer("v1.10.0", "1.9.9"))
        assertFalse(Updates.isNewer("1.1.0", "1.1.0"))
        assertFalse(Updates.isNewer("1.0.9", "1.1.0"))
        assertNull(null)
    }
}
