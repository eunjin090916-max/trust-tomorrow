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

    public static string FormatHm(int minutes) => $"{minutes / 60:00}:{minutes % 60:00}";

    public static string? NormalizeHm(string? s) => ParseHm(s) is int m ? FormatHm(m) : null;

    public static string FormatRange((int Start, int End) r) => $"{FormatHm(r.Start)} - {FormatHm(r.End)}";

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

    /// <summary>그 기기가 처음부터 끝까지 잠기는 시간대(분). 이어진 블록은 하나로 합친다. 사용 시간을 다 써서 잠기는 경우는 넣지 않는다</summary>
    public static List<(int Start, int End)> LockRanges(DaySchedule s, DeviceKind device)
    {
        var list = new List<(int Start, int End)>();
        foreach (var b in ValidBlocks(s))
        {
            var rule = device == DeviceKind.Phone ? b.Phone : b.Pc;
            if (b.Type != "offline" && !(b.Type == "use" && (rule == null || !rule.Allowed))) continue;
            int st = ParseHm(b.Start)!.Value, en = ParseHm(b.End)!.Value;
            if (list.Count > 0 && st <= list[^1].End) list[^1] = (list[^1].Start, Math.Max(list[^1].End, en));
            else list.Add((st, en));
        }
        return list;
    }

    /// <summary>
    /// 시간 칸을 드래그해서 고른 범위(분). anchor = 누르기 시작한 시각, current = 지금 마우스가 있는 시각.
    /// 칸 크기(step)에 맞추고, 이미 있는 블록에 닿으면 그 앞에서 멈춘다. 블록 위에서 시작했으면 null
    /// </summary>
    public static (int Start, int End)? SelectRange(DaySchedule s, int anchor, int current, int step)
    {
        int lo = 0, hi = 1440;
        foreach (var b in ValidBlocks(s))
        {
            int st = ParseHm(b.Start)!.Value, en = ParseHm(b.End)!.Value;
            if (anchor >= st && anchor < en) return null;
            if (en <= anchor) lo = Math.Max(lo, en); else hi = Math.Min(hi, st);
        }
        var from = Math.Min(anchor, current) / step * step;
        var to = (Math.Max(anchor, current) / step + 1) * step;
        return (Math.Max(from, lo), Math.Min(to, hi));
    }

    /// <summary>저장 전에 검사. 문제 없으면 null</summary>
    public static string? Validate(DaySchedule s)
    {
        var ids = new HashSet<string>();
        var ranges = new List<(int Start, int End)>();
        foreach (var b in s.Blocks)
        {
            if (!ids.Add(b.Id)) return "블록 ID가 겹쳐요";
            if (!Types.Contains(b.Type)) return $"'{b.Title}' 블록의 종류가 잘못됐어요";
            if (ParseHm(b.Start) is not int st) return $"'{b.Title}' 시작 시각 형식이 잘못됐어요 (예: 07:00)";
            if (ParseHm(b.End) is not int en) return $"'{b.Title}' 끝 시각 형식이 잘못됐어요 (예: 08:30)";
            if (st >= en) return $"'{b.Title}' 끝 시각이 시작보다 늦어야 해요";
            if (b.Title.Length > 30) return "블록 제목은 30자 이내로 써 주세요";
            if (b.Type == "use" && new[] { b.Phone, b.Pc }.Any(r => r is { BudgetMin: < 0 or > 1440 })) return $"'{b.Title}' 사용 시간이 잘못됐어요";
            ranges.Add((st, en));
        }
        ranges.Sort();
        for (var i = 1; i < ranges.Count; i++)
            if (ranges[i].Start < ranges[i - 1].End) return "블록 시간이 겹쳐요";
        return null;
    }

    public static string Describe(Decision d) => d.Reason switch
    {
        Reason.NO_BLOCK => "자유 시간",
        Reason.REST => "쉬는 시간 (자유)",
        Reason.ESCAPED => "비상탈출로 해제됨",
        Reason.OFFLINE => "기기 없이 하는 시간",
        Reason.NOT_ALLOWED => "PC는 쓰지 않기로 한 시간",
        Reason.BUDGET_USED => "정한 사용 시간을 다 썼어요",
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
