using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Text.Json.Nodes;
using TrustTomorrow.Core;
using Xunit;

/// <summary>Supabase처럼 응답하는 가짜 서버(같은 프로세스 안)로 PC 클라이언트를 확인한다</summary>
public sealed class SupabaseClientTests : IDisposable
{
    private readonly HttpListener _listener = new();
    private readonly string _base;
    private readonly List<string> _seen = new();
    private readonly HashSet<string> _usedRefresh = new();
    private int _expireOnce;
    private int _escapes;

    public SupabaseClientTests()
    {
        var tcp = new TcpListener(IPAddress.Loopback, 0);
        tcp.Start();
        var port = ((IPEndPoint)tcp.LocalEndpoint).Port;
        tcp.Stop();
        _base = $"http://127.0.0.1:{port}";
        _listener.Prefixes.Add(_base + "/");
        _listener.Start();
        _ = Task.Run(Loop);
    }

    private static string Session(string rt) =>
        $"{{\"access_token\":\"at-{rt}\",\"token_type\":\"bearer\",\"expires_in\":3600,\"refresh_token\":\"{rt}\",\"user\":{{\"id\":\"u1\"}}}}";

    private async Task Loop()
    {
        while (_listener.IsListening)
        {
            HttpListenerContext ctx;
            try { ctx = await _listener.GetContextAsync(); } catch { return; }
            var req = ctx.Request;
            var body = new StreamReader(req.InputStream).ReadToEnd();
            var path = req.RawUrl ?? "";
            var auth = req.Headers["Authorization"];
            lock (_seen) _seen.Add($"{req.HttpMethod} {path} | {auth} | {req.Headers["Prefer"]} | {body}");
            (int status, string text) r;
            if (req.Headers["apikey"] != "sb_publishable_test") r = (401, "{\"message\":\"No API key\"}");
            else if (path == "/auth/v1/token?grant_type=password")
                r = body.Contains("\"password\":\"right-pass\"") ? (200, Session("rt1"))
                    : (400, "{\"code\":400,\"error_code\":\"invalid_credentials\",\"msg\":\"Invalid login credentials\"}");
            else if (path == "/auth/v1/token?grant_type=refresh_token")
            {
                var rt = JsonNode.Parse(body)!["refresh_token"]!.GetValue<string>();
                r = _usedRefresh.Add(rt) ? (200, Session(rt + "x"))
                    : (400, "{\"code\":400,\"error_code\":\"refresh_token_already_used\",\"msg\":\"Invalid Refresh Token: Already Used\"}");
            }
            else if (auth == null || !auth.StartsWith("Bearer at-")) r = (401, "{\"code\":\"PGRST301\",\"message\":\"JWT expired\"}");
            else if (Interlocked.Exchange(ref _expireOnce, 0) == 1) r = (401, "{\"code\":\"PGRST301\",\"message\":\"JWT expired\"}");
            else if (path.StartsWith("/rest/v1/days?select=")) r = (200, "[{\"date\":\"2026-12-10\",\"schedule\":\"{}\"}]");
            else if (path.StartsWith("/rest/v1/escapes?")) r = (200, "[{\"used\":1,\"date\":\"2026-12-09\",\"block_id\":\"b1\"}]");
            else if (path == "/rest/v1/rpc/use_escape")
                r = ++_escapes > 2 ? (400, "{\"code\":\"P0001\",\"details\":null,\"hint\":null,\"message\":\"NO_ESCAPES_LEFT\"}") : (200, (2 - _escapes).ToString());
            else r = (404, "{\"code\":\"PGRST205\",\"message\":\"not found\"}");
            ctx.Response.StatusCode = r.status;
            ctx.Response.Headers["Date"] = "Wed, 09 Dec 2026 08:00:00 GMT";
            var bytes = Encoding.UTF8.GetBytes(r.text);
            ctx.Response.ContentType = "application/json";
            ctx.Response.ContentLength64 = bytes.Length;
            await ctx.Response.OutputStream.WriteAsync(bytes);
            ctx.Response.Close();
        }
    }

    public void Dispose() => _listener.Close();

    [Fact]
    public async Task SignInThenWrongPassword()
    {
        var api = new SupabaseClient(_base + "/", "sb_publishable_test");
        var s = await api.SignIn("me@test.com", "right-pass");
        Assert.Equal("u1", s.Uid);
        Assert.Equal("rt1", api.RefreshToken);
        var e = await Assert.ThrowsAsync<ApiException>(() => api.SignIn("me@test.com", "nope"));
        Assert.Equal("이메일이나 비밀번호가 틀렸어요", SupabaseClient.Friendly(e));
    }

    [Fact]
    public async Task ServiceRefreshesAndSavesNewTokenFirst()
    {
        var api = new SupabaseClient(_base, "sb_publishable_test");
        api.UseSession("u1", "rt1");
        var saved = new List<string>();
        api.RefreshTokenChanged = rt => saved.Add(rt);

        var rows = await api.Select("days", "select=date,schedule&date=in.(2026-12-09,2026-12-10)");
        Assert.Equal("2026-12-10", rows[0]!["date"]!.GetValue<string>());
        Assert.Equal(new[] { "rt1x" }, saved);
        Assert.Contains(_seen, l => l.StartsWith("GET /rest/v1/days?select=date,schedule&date=in.(2026-12-09,2026-12-10) | Bearer at-rt1x"));

        // 서버가 토큰을 먼저 만료시키면: 새 토큰을 받아 한 번 다시 시도
        _expireOnce = 1;
        var esc = await api.Select("escapes", "select=used,date,block_id&month=eq.2026-12");
        Assert.Equal(1, esc[0]!["used"]!.GetValue<int>());
        Assert.Equal(new[] { "rt1x", "rt1xx" }, saved);
        Assert.True(TrustedClock.Anchored);
    }

    [Fact]
    public async Task DeadSessionIsRecognized()
    {
        var api = new SupabaseClient(_base, "sb_publishable_test");
        api.UseSession("u1", "used-token");
        await api.Select("days", "select=date");          // used-token 사용
        api.UseSession("u1", "used-token");                 // 옛 토큰을 다시 쓰면
        var e = await Assert.ThrowsAsync<ApiException>(() => api.Select("days", "select=date"));
        Assert.True(e.IsSessionDead);
    }

    [Fact]
    public async Task EscapeRpc()
    {
        var api = new SupabaseClient(_base, "sb_publishable_test");
        api.UseSession("u1", "rt-e");
        Assert.Equal(1, (await api.Rpc("use_escape", new JsonObject { ["p_block_id"] = "b1" }))!.GetValue<int>());
        Assert.Equal(0, (await api.Rpc("use_escape", new JsonObject { ["p_block_id"] = "b2" }))!.GetValue<int>());
        var e = await Assert.ThrowsAsync<ApiException>(() => api.Rpc("use_escape", new JsonObject { ["p_block_id"] = "b3" }));
        Assert.Equal("NO_ESCAPES_LEFT", e.Msg);
    }
}
