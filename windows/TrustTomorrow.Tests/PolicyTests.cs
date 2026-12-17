using System.Text.Json;
using System.Text.Json.Nodes;
using TrustTomorrow.Core;
using Xunit;

public class PolicyTests
{
    private static string CasesPath()
    {
        var dir = AppContext.BaseDirectory;
        while (dir != null && !File.Exists(Path.Combine(dir, "shared", "policy_cases.json"))) dir = Path.GetDirectoryName(dir);
        return Path.Combine(dir!, "shared", "policy_cases.json");
    }

    [Fact]
    public void SharedCasesMatchAndroid()
    {
        var root = JsonNode.Parse(File.ReadAllText(CasesPath()))!;
        var schedule = JsonSerializer.Deserialize<DaySchedule>(root["schedule"]!.ToJsonString(), Codec.Options)!;
        foreach (var c in root["cases"]!.AsArray())
        {
            var name = c!["name"]!.GetValue<string>();
            var device = c["device"]!.GetValue<string>() == "pc" ? DeviceKind.Pc : DeviceKind.Phone;
            var d = Policy.Evaluate(schedule, Policy.ParseHm(c["time"]!.GetValue<string>())!.Value, device,
                c["usedSec"]!.GetValue<int>(), c["escaped"]?.GetValue<string>());
            Assert.True(c["mode"]!.GetValue<string>() == d.Mode.ToString(), $"{name}: mode {d.Mode}");
            Assert.True(c["reason"]!.GetValue<string>() == d.Reason.ToString(), $"{name}: reason {d.Reason}");
            Assert.True(c["remainingSec"]?.GetValue<int>() == d.RemainingSec, $"{name}: remaining {d.RemainingSec}");
        }
    }

    private static List<string> Strings(JsonNode? n) => n!.AsArray().Select(x => x!.GetValue<string>()).ToList();

    [Fact]
    public void SharedLockRangesMatchAndroid()
    {
        var root = JsonNode.Parse(File.ReadAllText(CasesPath()))!;
        DaySchedule Read(JsonNode n) => JsonSerializer.Deserialize<DaySchedule>(n.ToJsonString(), Codec.Options)!;
        List<string> Ranges(DaySchedule s, DeviceKind d) => Policy.LockRanges(s, d).Select(Policy.FormatRange).ToList();
        var schedule = Read(root["schedule"]!);
        foreach (var c in root["lockRanges"]!.AsArray())
            Assert.Equal(Strings(c!["ranges"]), Ranges(schedule, c["device"]!.GetValue<string>() == "pc" ? DeviceKind.Pc : DeviceKind.Phone));
        var m = root["mergedLock"]!;
        Assert.Equal(Strings(m["phone"]), Ranges(Read(m["schedule"]!), DeviceKind.Phone));
        Assert.Equal(Strings(m["pc"]), Ranges(Read(m["schedule"]!), DeviceKind.Pc));
    }

    [Fact]
    public void SharedSelectionsMatchAndroid()
    {
        var root = JsonNode.Parse(File.ReadAllText(CasesPath()))!;
        var schedule = JsonSerializer.Deserialize<DaySchedule>(root["schedule"]!.ToJsonString(), Codec.Options)!;
        foreach (var c in root["selections"]!.AsArray())
        {
            int Hm(string k) => Policy.ParseHm(c![k]!.GetValue<string>())!.Value;
            var r = Policy.SelectRange(schedule, Hm("anchor"), Hm("current"), c!["step"]!.GetValue<int>());
            Assert.True(c["range"]?.GetValue<string>() == (r is { } v ? Policy.FormatRange(v) : null), c["name"]!.GetValue<string>());
        }
    }

    [Fact]
    public void SharedValidateMatchesAndroid()
    {
        var root = JsonNode.Parse(File.ReadAllText(CasesPath()))!;
        foreach (var c in root["validate"]!.AsArray())
        {
            var s = new DaySchedule { Date = "2026-12-08" };
            foreach (var b in c!["blocks"]!.AsArray())
                s.Blocks.Add(new Block { Id = $"v{s.Blocks.Count}", Start = Strings(b)[0], End = Strings(b)[1], Type = "offline" });
            Assert.True(c["ok"]!.GetValue<bool>() == (Policy.Validate(s) == null), c["name"]!.GetValue<string>());
        }
    }

    [Fact]
    public void SaveIsRefusedAfterSealAndForBadInput()
    {
        var now = new DateTimeOffset(2026, 12, 7, 22, 59, 59, TimeSpan.FromHours(9));
        DaySchedule Day(string date) => new() { Date = date, Blocks = { new Block { Id = "a", Start = "07:00", End = "08:00", Type = "offline" } } };
        Assert.Null(EditorLink.CheckSave(Day("2026-12-08"), now));
        Assert.Null(EditorLink.CheckSave(Day("2026-12-14"), now));
        Assert.NotNull(EditorLink.CheckSave(Day("2026-12-08"), now.AddSeconds(1)));   // 23:00 정각부터 봉인
        Assert.NotNull(EditorLink.CheckSave(Day("2026-12-07"), now));                 // 오늘
        Assert.NotNull(EditorLink.CheckSave(Day("2026-12-15"), now));                 // 8일 뒤
        Assert.NotNull(EditorLink.CheckSave(Day("2026-12-8&x=1"), now));
        Assert.NotNull(EditorLink.CheckSave(null, now));
        var bad = Day("2026-12-08");
        bad.Blocks[0].End = "06:00";
        Assert.NotNull(EditorLink.CheckSave(bad, now));
    }

    [Fact]
    public void SealIsPreviousDay2300Kst()
    {
        var seal = Kst.SealUtc("2026-12-08");
        Assert.Equal(new DateTimeOffset(2026, 12, 7, 23, 0, 0, TimeSpan.FromHours(9)), seal);
    }

    [Fact]
    public void KstDateRollsAtMidnightKst()
    {
        var t = new DateTimeOffset(2026, 12, 7, 23, 59, 0, TimeSpan.FromHours(9));
        Assert.Equal("2026-12-07", Kst.DateStr(t));
        Assert.Equal(1439, Kst.MinuteOfDay(t));
        Assert.Equal("2026-12-08", Kst.DateStr(t.AddMinutes(1)));
    }

    [Fact]
    public void EffectiveFallsBackToLatestEarlierDay()
    {
        var c = new CacheData();
        c.Days["2026-12-05"] = "{\"date\":\"2026-12-05\",\"blocks\":[{\"id\":\"a\",\"start\":\"07:00\",\"end\":\"08:00\",\"type\":\"offline\"}]}";
        c.Days["2026-12-06"] = "{\"date\":\"2026-12-06\",\"blocks\":[{\"id\":\"b\",\"start\":\"09:00\",\"end\":\"10:00\",\"type\":\"offline\"}]}";
        var e = c.Effective("2026-12-08")!;
        Assert.Equal("2026-12-08", e.Date);
        Assert.Equal("b", e.Blocks[0].Id);
        c.Fallback["2026-12-08"] = c.Days["2026-12-05"];
        Assert.Equal("a", c.Effective("2026-12-08")!.Blocks[0].Id);
        Assert.Null(new CacheData().Effective("2026-12-08"));
    }

    [Fact]
    public void AppNamesCompareWithoutExe()
    {
        Assert.Equal(Policy.NormalizeApp("Chrome.exe"), Policy.NormalizeApp("chrome"));
    }

    [Fact]
    public void VersionCompare()
    {
        Assert.True(AppInfo.IsNewer("1.2.10", "1.2.9"));
        Assert.True(AppInfo.IsNewer("v1.10.0", "1.9.9"));
        Assert.False(AppInfo.IsNewer("1.1.0", "1.1.0"));
        Assert.False(AppInfo.IsNewer("1.0.9", "1.1.0"));
    }

    [Fact]
    public void ApiErrorKinds()
    {
        Assert.True(new ApiException(403, "42501", "new row violates row-level security policy", "").IsDenied);
        Assert.True(new ApiException(401, "PGRST301", "JWT expired", "").IsTokenExpired);
        Assert.False(new ApiException(401, "42501", "", "").IsTokenExpired);
        Assert.True(new ApiException(400, "refresh_token_already_used", "", "").IsSessionDead);
        Assert.Equal("이메일이나 비밀번호가 틀렸어요", SupabaseClient.Friendly(new ApiException(400, "invalid_credentials", "", "")));
    }

    [Fact]
    public void CacheNeverForgetsSealedDay()
    {
        // 서버 응답에 오늘 일정이 없어도 기기 사본으로 계속 집행한다
        var c = new CacheData();
        c.Days["2026-12-09"] = "{\"date\":\"2026-12-09\",\"blocks\":[{\"id\":\"a\",\"start\":\"07:00\",\"end\":\"08:00\",\"type\":\"offline\"}]}";
        Assert.Equal("a", c.Effective("2026-12-09")!.Blocks[0].Id);
    }
}
