using System.Text.RegularExpressions;

namespace TrustTomorrow.Core;

public enum Mode { FREE, LIMITED, LOCKED }

public enum Reason { NO_BLOCK, REST, OFFLINE, NOT_ALLOWED, BUDGET_USED, ESCAPED, USE }

public enum DeviceKind { Phone, Pc }

public sealed record Decision(Mode Mode, Reason Reason, Block? Block = null, IReadOnlyList<string>? Apps = null, int? RemainingSec = null)
{
    public IReadOnlyList<string> AllowedApps => Apps ?? Array.Empty<string>();
}

/// <summary>
/// 일정 판정 규칙. 안드로이드 앱(Policy.kt)과 같은 규칙이며 shared/policy_cases.json으로 함께 검증한다.
/// 애매하면 항상 '자유' 쪽으로 판정한다.
/// </summary>
public static class Policy
{
    public static readonly HashSet<string> Types = new() { "offline", "use", "rest" };
    private static readonly Regex Hm = new(@"^(\d{1,2}):(\d{2})$");

    public static int? ParseHm(string? s)
    {
        if (s == null) return null;
        var m = Hm.Match(s.Trim());
        if (!m.Success) return null;
        int h = int.Parse(m.Groups[1].Value), min = int.Parse(m.Groups[2].Value);
        if (min is < 0 or > 59) return null;
        if (h == 24 && min == 0) return 1440;
        if (h is < 0 or > 23) return null;
        return h * 60 + min;
    }

    public static List<Block> ValidBlocks(DaySchedule s) =>
        s.Blocks.Where(b =>
        {
            var st = ParseHm(b.Start);
            var en = ParseHm(b.End);
            return Types.Contains(b.Type) && st != null && en != null && st < en;
        }).OrderBy(b => ParseHm(b.Start)).ToList();

    public static Block? BlockAt(DaySchedule? s, int minute)
    {
        if (s == null) return null;
        return ValidBlocks(s).FirstOrDefault(b => minute >= ParseHm(b.Start)!.Value && minute < ParseHm(b.End)!.Value);
    }

    public static Decision Evaluate(DaySchedule? schedule, int minute, DeviceKind device, int usedSec, string? escapedBlockId)
    {
        var b = BlockAt(schedule, minute);
        if (b == null) return new Decision(Mode.FREE, Reason.NO_BLOCK);
        if (escapedBlockId != null && escapedBlockId == b.Id) return new Decision(Mode.FREE, Reason.ESCAPED, b);
        switch (b.Type)
        {
            case "rest": return new Decision(Mode.FREE, Reason.REST, b);
            case "offline": return new Decision(Mode.LOCKED, Reason.OFFLINE, b);
            case "use":
                var rule = device == DeviceKind.Phone ? b.Phone : b.Pc;
                if (rule == null || !rule.Allowed) return new Decision(Mode.LOCKED, Reason.NOT_ALLOWED, b);
                if (rule.BudgetMin > 0 && usedSec >= rule.BudgetMin * 60) return new Decision(Mode.LOCKED, Reason.BUDGET_USED, b);
                return new Decision(Mode.LIMITED, Reason.USE, b, rule.Apps,
                    rule.BudgetMin > 0 ? rule.BudgetMin * 60 - usedSec : null);
            default: return new Decision(Mode.FREE, Reason.NO_BLOCK);
        }
    }

    public static string Describe(Decision d) => d.Reason switch
    {
        Reason.NO_BLOCK => "자유 시간",
        Reason.REST => "쉬는 시간 (자유)",
        Reason.ESCAPED => "비상탈출로 해제됨",
        Reason.OFFLINE => "기기 없이 하는 시간",
        Reason.NOT_ALLOWED => "PC는 쓰지 않기로 한 시간",
        Reason.BUDGET_USED => "정한 사용 시간을 다 썼다",
        Reason.USE => "정한 만큼만 쓰는 시간",
        _ => "",
    };

    public static string TypeLabel(string type) => type switch
    {
        "offline" => "기기 없이",
        "use" => "정해서 사용",
        "rest" => "쉬는 시간",
        _ => type,
    };

    /// <summary>"chrome", "Chrome.exe" 모두 같은 프로그램으로 본다</summary>
    public static string NormalizeApp(string name)
    {
        var n = name.Trim().ToLowerInvariant();
        return n.EndsWith(".exe") ? n[..^4] : n;
    }
}
