namespace TrustTomorrow.Core;

/// <summary>모든 날짜 계산은 한국 시간(UTC+9) 고정. 서버 보안 규칙과 같은 기준.</summary>
public static class Kst
{
    public static readonly TimeSpan Offset = TimeSpan.FromHours(9);

    public static DateTimeOffset ToKst(DateTimeOffset utc) => utc.ToOffset(Offset);

    public static string DateStr(DateTimeOffset utc) => ToKst(utc).ToString("yyyy-MM-dd");

    public static int MinuteOfDay(DateTimeOffset utc)
    {
        var k = ToKst(utc);
        return k.Hour * 60 + k.Minute;
    }

    /// <summary>D일 일정의 봉인 시각 = 전날 23:00 KST</summary>
    public static DateTimeOffset SealUtc(string date)
    {
        var d = DateOnly.ParseExact(date, "yyyy-MM-dd");
        return new DateTimeOffset(d.Year, d.Month, d.Day, 0, 0, 0, TimeSpan.Zero) - TimeSpan.FromHours(10);
    }

    public static string Month(string date) => date[..7];

    public static string AddDays(string date, int days) =>
        DateOnly.ParseExact(date, "yyyy-MM-dd").AddDays(days).ToString("yyyy-MM-dd");
}

/// <summary>
/// 기기 시계를 바꿔도 속지 않는 시계. 서버 응답의 Date 헤더와 부팅 후 경과 시간을 기준점으로 쓴다.
/// (일반 사용자 계정은 원래 윈도우 시계를 못 바꾸지만 한 번 더 막는다)
/// </summary>
public static class TrustedClock
{
    private static long _serverMs;
    private static long _tickAt;
    private static readonly object Gate = new();

    public static void OnServerTime(DateTimeOffset serverUtc)
    {
        lock (Gate)
        {
            _serverMs = serverUtc.ToUnixTimeMilliseconds();
            _tickAt = Environment.TickCount64;
        }
    }

    public static bool Anchored { get { lock (Gate) return _serverMs > 0; } }

    public static DateTimeOffset Now
    {
        get
        {
            lock (Gate)
            {
                if (_serverMs > 0) return DateTimeOffset.FromUnixTimeMilliseconds(_serverMs + (Environment.TickCount64 - _tickAt));
            }
            return DateTimeOffset.UtcNow;
        }
    }
}
