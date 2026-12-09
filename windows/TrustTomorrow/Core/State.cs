using System.Text;
using System.Text.Json;

namespace TrustTomorrow.Core;

/// <summary>
/// C:\ProgramData\TrustTomorrow
///   config.json        관리자와 SYSTEM만 읽기 가능 (로그인 정보)
///   state\cache.json   서버에서 받은 일정 사본 (인터넷 끊겨도 이걸로 집행)
///   state\usage.json   블록별 사용 시간
///   state\status.json  서비스가 쓰고 트레이 앱이 읽는 현재 상태
///   logs\service.log
/// </summary>
public static class Paths
{
    public static string Root => Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.CommonApplicationData), "TrustTomorrow");
    public static string Config => Path.Combine(Root, "config.json");
    public static string StateDir => Path.Combine(Root, "state");
    public static string Cache => Path.Combine(StateDir, "cache.json");
    public static string Usage => Path.Combine(StateDir, "usage.json");
    public static string Status => Path.Combine(StateDir, "status.json");
    public static string LogDir => Path.Combine(Root, "logs");
}

public sealed class AppConfig
{
    public string Email { get; set; } = "";
    public string Uid { get; set; } = "";
    public string RefreshToken { get; set; } = "";
    /// <summary>제한을 적용할 윈도우 사용자 이름 (예: eunjin)</summary>
    public string TargetUser { get; set; } = "";
    /// <summary>비워 두면 프로그램에 들어 있는 서버를 쓴다 (테스트용)</summary>
    public string? ServerUrl { get; set; }
    public string? ServerKey { get; set; }

    [System.Text.Json.Serialization.JsonIgnore]
    public string Url => string.IsNullOrEmpty(ServerUrl) ? AppInfo.SupabaseUrl : ServerUrl;
    [System.Text.Json.Serialization.JsonIgnore]
    public string Key => string.IsNullOrEmpty(ServerKey) ? AppInfo.SupabaseKey : ServerKey;
}

public sealed class CacheData
{
    public Dictionary<string, string> Days { get; set; } = new();
    public Dictionary<string, string> Fallback { get; set; } = new();
    public EscapeRecord? Escape { get; set; }
    public long LastSyncMs { get; set; }
    public string? LastError { get; set; }

    public DaySchedule? Effective(string date)
    {
        var text = Days.GetValueOrDefault(date) ?? Fallback.GetValueOrDefault(date);
        if (text == null)
        {
            var key = Days.Keys.Where(k => string.CompareOrdinal(k, date) < 0).OrderByDescending(k => k, StringComparer.Ordinal).FirstOrDefault();
            if (key != null) text = Days[key];
        }
        var s = Codec.Decode(text);
        if (s != null) s.Date = date;
        return s;
    }

    public void Prune(string today)
    {
        var cutoff = Kst.AddDays(today, -14);
        var latest = Days.Keys.OrderByDescending(k => k, StringComparer.Ordinal).FirstOrDefault();
        foreach (var k in Days.Keys.ToList())
            if (string.CompareOrdinal(k, cutoff) < 0 && k != latest) Days.Remove(k);
        foreach (var k in Fallback.Keys.ToList())
            if (string.CompareOrdinal(k, cutoff) < 0) Fallback.Remove(k);
    }
}

/// <summary>서비스 > 트레이 앱으로 전달하는 현재 상태</summary>
public sealed class AgentStatus
{
    public bool Configured { get; set; }
    public long NowMs { get; set; }
    public string Date { get; set; } = "";
    public string Mode { get; set; } = "FREE";
    public string Reason { get; set; } = "NO_BLOCK";
    public string Describe { get; set; } = "";
    public string? BlockId { get; set; }
    public string? BlockTitle { get; set; }
    public string? BlockStart { get; set; }
    public string? BlockEnd { get; set; }
    public List<string> Apps { get; set; } = new();
    public int? RemainingSec { get; set; }
    public long? LogoffAtMs { get; set; }
    public List<string> TodayLines { get; set; } = new();
    public int EscapesLeft { get; set; } = 2;
    public long LastSyncMs { get; set; }
    public string? LastError { get; set; }
    public string TargetUser { get; set; } = "";
    /// <summary>로그인이 풀려서 다시 설치(로그인)해야 함</summary>
    public bool LoginNeeded { get; set; }
}

public static class JsonFile
{
    public static T? Read<T>(string path) where T : class
    {
        try
        {
            using var fs = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete);
            return JsonSerializer.Deserialize<T>(fs, Codec.Options);
        }
        catch
        {
            return null;
        }
    }

    /// <summary>임시 파일에 쓰고 바꿔치기해서, 읽는 쪽이 반쯤 쓰인 파일을 보지 않게 한다</summary>
    public static void Write<T>(string path, T value)
    {
        Directory.CreateDirectory(Path.GetDirectoryName(path)!);
        var tmp = path + ".tmp";
        File.WriteAllText(tmp, JsonSerializer.Serialize(value, Codec.Options), new UTF8Encoding(false));
        File.Move(tmp, path, true);
    }
}

public static class Log
{
    private static readonly object Gate = new();

    public static void Write(string msg)
    {
        try
        {
            lock (Gate)
            {
                Directory.CreateDirectory(Paths.LogDir);
                var f = Path.Combine(Paths.LogDir, "service.log");
                if (File.Exists(f) && new FileInfo(f).Length > 1_000_000) File.Move(f, f + ".old", true);
                File.AppendAllText(f, $"{DateTimeOffset.Now:yyyy-MM-dd HH:mm:ss} {msg}{Environment.NewLine}");
            }
        }
        catch
        {
            // 로그 실패는 무시
        }
    }
}
