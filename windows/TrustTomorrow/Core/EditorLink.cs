using System.IO.Pipes;
using System.Security.Principal;
using System.Text;
using System.Text.Json;

namespace TrustTomorrow.Core;

/// <summary>편집 창 > 서비스 부탁. Op: load(7일치 받기) / save(하루 저장) / relogin(새 로그인 넘기기)</summary>
public sealed class EditorRequest
{
    public string Op { get; set; } = "";
    public DaySchedule? Schedule { get; set; }
    public string? RefreshToken { get; set; }
}

public sealed class EditorDay
{
    public string Date { get; set; } = "";
    public bool Sealed { get; set; }
    /// <summary>아직 안 정한 날이면 null</summary>
    public DaySchedule? Schedule { get; set; }
}

public sealed class EditorReply
{
    public bool Ok { get; set; }
    public string? Error { get; set; }
    public bool LoginNeeded { get; set; }
    public string Email { get; set; } = "";
    public List<EditorDay> Days { get; set; } = new();
    /// <summary>오늘 적용 중인 일정 ('오늘 일정 복사'용)</summary>
    public DaySchedule? Today { get; set; }

    public static EditorReply Fail(string error) => new() { Error = error };
}

/// <summary>
/// 편집 창(일반 사용자)과 서비스(SYSTEM)를 잇는 통로. 로그인 정보는 서비스만 갖고 있으므로 저장은 서비스가 대신 한다.
/// 부탁 하나에 JSON 한 줄, 대답 하나에 JSON 한 줄.
/// </summary>
public static class EditorLink
{
    public const string PipeName = "TrustTomorrowEditor";
    public const int EditDays = 7;
    private const int MaxBytes = 200_000;

    /// <summary>저장해도 되는 일정인지 서비스가 다시 검사한다. 문제 없으면 null (마지막 판정은 서버가 한다)</summary>
    public static string? CheckSave(DaySchedule? s, DateTimeOffset now)
    {
        if (s == null || !DateOnly.TryParseExact(s.Date, "yyyy-MM-dd", out _)) return "날짜가 잘못됐어요";
        if (now >= Kst.SealUtc(s.Date)) return "이미 봉인됐어요 (전날 23:00 마감)";
        if (string.CompareOrdinal(s.Date, Kst.AddDays(Kst.DateStr(now), EditDays)) > 0) return $"{EditDays}일 뒤까지만 짤 수 있어요";
        if (s.Blocks.Any(b => string.IsNullOrEmpty(b.Id) || b.Id.Length > 64)) return "블록 ID가 잘못됐어요";
        if (Policy.Validate(s) is { } err) return err;
        return JsonSerializer.Serialize(s, Codec.Options).Length >= 20000 ? "일정이 너무 길어요" : null;
    }

    public static async Task<EditorReply> Send(EditorRequest req)
    {
        try
        {
            using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(60));
            // Identification: 서비스가 '누가 부탁했는지'만 알 수 있고 내 권한을 쓸 수는 없다
            await using var pipe = new NamedPipeClientStream(".", PipeName, PipeDirection.InOut, PipeOptions.Asynchronous, TokenImpersonationLevel.Identification);
            await pipe.ConnectAsync(5000, cts.Token).ConfigureAwait(false);
            await WriteLine(pipe, req, cts.Token).ConfigureAwait(false);
            return await ReadLine<EditorReply>(pipe, cts.Token).ConfigureAwait(false) ?? EditorReply.Fail("서비스가 대답하지 않았어요. 잠시 뒤에 다시 해 주세요");
        }
        catch (Exception e) when (e is TimeoutException or IOException or OperationCanceledException or UnauthorizedAccessException)
        {
            return EditorReply.Fail("서비스와 연결하지 못했어요. 잠시 뒤에 다시 해 주세요");
        }
    }

    public static async Task WriteLine<T>(Stream s, T value, CancellationToken ct)
    {
        var bytes = Encoding.UTF8.GetBytes(JsonSerializer.Serialize(value, Codec.Options) + "\n");
        await s.WriteAsync(bytes, ct).ConfigureAwait(false);
        await s.FlushAsync(ct).ConfigureAwait(false);
    }

    /// <summary>한 줄을 읽는다. 너무 길거나 형식이 틀리면 null</summary>
    public static async Task<T?> ReadLine<T>(Stream s, CancellationToken ct) where T : class
    {
        using var all = new MemoryStream();
        var buf = new byte[4096];
        while (all.Length < MaxBytes)
        {
            var n = await s.ReadAsync(buf, ct).ConfigureAwait(false);
            if (n == 0) return null;
            all.Write(buf, 0, n);
            if (buf[n - 1] != (byte)'\n') continue;
            try { return JsonSerializer.Deserialize<T>(all.ToArray(), Codec.Options); }
            catch (JsonException) { return null; }
        }
        return null;
    }
}
