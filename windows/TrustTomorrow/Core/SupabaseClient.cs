using System.Net.Http.Headers;
using System.Reflection;
using System.Text;
using System.Text.Json.Nodes;

namespace TrustTomorrow.Core;

/// <summary>서버 주소, 공개 키, 버전. 빌드할 때 shared/app.properties에서 들어온다.</summary>
public static class AppInfo
{
    private static string Meta(string key) =>
        typeof(AppInfo).Assembly.GetCustomAttributes<AssemblyMetadataAttribute>().FirstOrDefault(a => a.Key == key)?.Value ?? "";

    public static string SupabaseUrl => Meta("SupabaseUrl");
    public static string SupabaseKey => Meta("SupabaseKey");
    /// <summary>새 버전을 확인할 GitHub 저장소 (owner/repo). 비어 있으면 확인하지 않는다</summary>
    public static string UpdateRepo => Meta("UpdateRepo");

    public static string Version
    {
        get
        {
            var v = typeof(AppInfo).Assembly.GetCustomAttribute<AssemblyInformationalVersionAttribute>()?.InformationalVersion ?? "0.0.0";
            var plus = v.IndexOf('+');
            return plus >= 0 ? v[..plus] : v;
        }
    }

    /// <summary>"1.2.10" &gt; "1.2.9"</summary>
    public static bool IsNewer(string candidate, string current)
    {
        static int[] Parts(string v) => v.TrimStart('v').Split('.')
            .Select(p => int.TryParse(new string(p.TakeWhile(char.IsDigit).ToArray()), out var n) ? n : 0).ToArray();
        var a = Parts(candidate);
        var b = Parts(current);
        for (var i = 0; i < Math.Max(a.Length, b.Length); i++)
        {
            var x = i < a.Length ? a[i] : 0;
            var y = i < b.Length ? b[i] : 0;
            if (x != y) return x > y;
        }
        return false;
    }
}

/// <summary>서버가 돌려준 오류. Code는 Supabase 오류 코드 (예: invalid_credentials, 42501)</summary>
public sealed class ApiException : Exception
{
    private static readonly HashSet<string> DeadCodes = new()
    {
        "refresh_token_not_found", "refresh_token_already_used", "session_not_found",
        "session_expired", "user_not_found", "user_banned", "invalid_grant",
    };

    public int Status { get; }
    public string? Code { get; }
    public string? Msg { get; }
    public string Body { get; }

    public ApiException(int status, string? code, string? msg, string body) : base($"HTTP {status} {code} {msg}")
    {
        Status = status;
        Code = code;
        Msg = msg;
        Body = body;
    }

    /// <summary>보안 규칙이 거절함 (봉인된 날짜 등)</summary>
    public bool IsDenied => Code == "42501";
    /// <summary>접속 토큰이 만료됨: 새로 받으면 된다</summary>
    public bool IsTokenExpired => Status == 401 && Code != "42501";
    /// <summary>로그인 자체가 풀림: 다시 로그인해야 한다</summary>
    public bool IsSessionDead => (Code != null && DeadCodes.Contains(Code)) || (Status is 400 or 401 && Body.Contains("Invalid Refresh Token"));
}

public sealed record AuthSession(string AccessToken, string RefreshToken, string Uid, DateTimeOffset ExpiresAt);

/// <summary>
/// Supabase REST 클라이언트. 안드로이드 앱(SupabaseRest.kt)과 같은 방식.
///   로그인: {base}/auth/v1/...    데이터: {base}/rest/v1/...
/// </summary>
public sealed class SupabaseClient
{
    private static readonly HttpClient Http = new() { Timeout = TimeSpan.FromSeconds(20) };
    private readonly string _base;
    private readonly string _key;
    private readonly SemaphoreSlim _tokenGate = new(1, 1);
    private string? _access;
    private DateTimeOffset _accessExp = DateTimeOffset.MinValue;

    public string? Uid { get; private set; }
    public string? RefreshToken { get; private set; }

    /// <summary>refresh 토큰이 바뀌면 즉시 호출된다. 옛 토큰은 곧 무효가 되므로 바로 저장해야 한다</summary>
    public Action<string>? RefreshTokenChanged { get; set; }

    public SupabaseClient(string baseUrl, string key)
    {
        _base = baseUrl.TrimEnd('/');
        _key = key;
    }

    public void UseSession(string uid, string refreshToken)
    {
        Uid = uid;
        RefreshToken = refreshToken;
        _access = null;
    }

    private async Task<string> Send(HttpMethod method, string path, string? body, string? token, string? prefer, CancellationToken ct)
    {
        using var req = new HttpRequestMessage(method, _base + path);
        req.Headers.TryAddWithoutValidation("apikey", _key);
        req.Headers.Accept.Add(new MediaTypeWithQualityHeaderValue("application/json"));
        if (token != null) req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", token);
        if (prefer != null) req.Headers.TryAddWithoutValidation("Prefer", prefer);
        if (body != null) req.Content = new StringContent(body, Encoding.UTF8, "application/json");
        using var res = await Http.SendAsync(req, ct).ConfigureAwait(false);
        if (res.Headers.Date is { } date) TrustedClock.OnServerTime(date);
        var text = await res.Content.ReadAsStringAsync(ct).ConfigureAwait(false);
        if (!res.IsSuccessStatusCode) throw ParseError((int)res.StatusCode, text);
        return text;
    }

    private static ApiException ParseError(int status, string text)
    {
        JsonObject? o = null;
        try { o = JsonNode.Parse(text) as JsonObject; } catch { /* 본문이 JSON이 아님 */ }
        string? Str(string k) => o?[k] is JsonValue v && v.TryGetValue<string>(out var s) ? s : null;
        var code = Str("error_code") ?? Str("code") ?? Str("error");
        var msg = Str("message") ?? Str("msg") ?? Str("error_description");
        return new ApiException(status, code, msg, text);
    }

    private static AuthSession? ToSession(JsonNode? n)
    {
        if (n is not JsonObject o) return null;
        var at = o["access_token"]?.GetValue<string>();
        var rt = o["refresh_token"]?.GetValue<string>();
        var uid = o["user"]?["id"]?.GetValue<string>();
        if (at == null || rt == null || uid == null) return null;
        var sec = long.TryParse(o["expires_in"]?.ToString(), out var s) ? s : 3600;
        return new AuthSession(at, rt, uid, DateTimeOffset.UtcNow.AddSeconds(sec));
    }

    private static string AuthBody(string email, string password) =>
        new JsonObject { ["email"] = email, ["password"] = password }.ToJsonString();

    private AuthSession Adopt(AuthSession s)
    {
        Uid = s.Uid;
        RefreshToken = s.RefreshToken;
        _access = s.AccessToken;
        _accessExp = s.ExpiresAt;
        return s;
    }

    // ---------- 로그인 ----------
    /// <summary>가입. 메일 인증이 켜져 있으면 null (메일의 링크를 눌러야 로그인 가능)</summary>
    public async Task<AuthSession?> SignUp(string email, string password, CancellationToken ct = default)
    {
        var s = ToSession(JsonNode.Parse(await Send(HttpMethod.Post, "/auth/v1/signup", AuthBody(email, password), null, null, ct)));
        return s == null ? null : Adopt(s);
    }

    public async Task<AuthSession> SignIn(string email, string password, CancellationToken ct = default)
    {
        var s = ToSession(JsonNode.Parse(await Send(HttpMethod.Post, "/auth/v1/token?grant_type=password", AuthBody(email, password), null, null, ct)))
            ?? throw new ApiException(500, "no_session", null, "");
        return Adopt(s);
    }

    private async Task<string> Token(CancellationToken ct)
    {
        await _tokenGate.WaitAsync(ct).ConfigureAwait(false);
        try
        {
            if (_access != null && DateTimeOffset.UtcNow < _accessExp - TimeSpan.FromMinutes(2)) return _access;
            if (RefreshToken == null) throw new ApiException(401, "session_not_found", "로그인 정보 없음", "");
            var body = new JsonObject { ["refresh_token"] = RefreshToken }.ToJsonString();
            var s = ToSession(JsonNode.Parse(await Send(HttpMethod.Post, "/auth/v1/token?grant_type=refresh_token", body, null, null, ct)))
                ?? throw new ApiException(500, "no_session", null, "");
            Adopt(s);
            RefreshTokenChanged?.Invoke(s.RefreshToken);
            return s.AccessToken;
        }
        finally
        {
            _tokenGate.Release();
        }
    }

    /// <summary>refresh 토큰으로 새 로그인을 받고, 서버가 알려준 사용자 ID를 돌려준다</summary>
    public async Task<string> Renew(CancellationToken ct = default)
    {
        _access = null;
        await Token(ct).ConfigureAwait(false);
        return Uid!;
    }

    /// <summary>토큰이 서버에서 먼저 만료된 경우 한 번만 새로 받아 다시 시도</summary>
    private async Task<string> WithToken(Func<string, Task<string>> call, CancellationToken ct)
    {
        try
        {
            return await call(await Token(ct)).ConfigureAwait(false);
        }
        catch (ApiException e) when (e.IsTokenExpired)
        {
            _access = null;
            return await call(await Token(ct)).ConfigureAwait(false);
        }
    }

    // ---------- 데이터 ----------
    public async Task<JsonArray> Select(string table, string query, CancellationToken ct = default) =>
        JsonNode.Parse(await WithToken(t => Send(HttpMethod.Get, $"/rest/v1/{table}?{query}", null, t, null, ct), ct)) as JsonArray ?? new JsonArray();

    public Task Upsert(string table, string onConflict, JsonObject row, CancellationToken ct = default) =>
        WithToken(t => Send(HttpMethod.Post, $"/rest/v1/{table}?on_conflict={onConflict}", new JsonArray(row).ToJsonString(), t,
            "resolution=merge-duplicates,return=minimal", ct), ct);

    public async Task<JsonNode?> Rpc(string fn, JsonObject args, CancellationToken ct = default) =>
        JsonNode.Parse(await WithToken(t => Send(HttpMethod.Post, $"/rest/v1/rpc/{fn}", args.ToJsonString(), t, null, ct), ct));

    /// <summary>오류를 사람 말로</summary>
    public static string Friendly(Exception e) => e switch
    {
        ApiException { Code: "invalid_credentials" } => "이메일이나 비밀번호가 틀렸어요",
        ApiException { Code: "email_not_confirmed" } => "가입 확인 메일의 링크를 먼저 눌러야 해요",
        ApiException { Code: "user_already_exists" or "email_exists" } => "이미 가입된 이메일이에요. 가입 대신 로그인해 주세요",
        ApiException { Code: "weak_password" } => "비밀번호가 너무 약해요. 6자 이상으로 해 주세요",
        ApiException { Code: "email_address_invalid" or "validation_failed" } => "이메일 형식이 잘못됐어요",
        ApiException { Code: "signup_disabled" } => "지금은 새 가입을 받지 않아요",
        ApiException a when a.Status == 429 || (a.Code?.StartsWith("over_") ?? false) => "요청이 너무 많아요. 잠시 뒤에 다시 해 주세요",
        ApiException a when a.IsSessionDead => "로그인이 풀렸어요. 다시 로그인해 주세요",
        ApiException a when a.IsDenied => "서버가 거절했어요 (권한 없음)",
        ApiException a when a.Status >= 500 => $"서버에 문제가 있어요 ({a.Status}). 잠시 뒤에 다시 해 주세요",
        ApiException a => $"요청이 거절됐어요 ({a.Status} {a.Code})",
        HttpRequestException or TaskCanceledException => "인터넷 연결을 확인해 주세요",
        _ => e.Message,
    };
}
