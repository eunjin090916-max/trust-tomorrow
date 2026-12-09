using System.Text.Json;
using System.Text.Json.Serialization;

namespace TrustTomorrow.Core;

/// <summary>기기별 사용 규칙. BudgetMin = 0이면 블록 내내, Apps가 비면 모든 프로그램 허용.</summary>
public sealed class DeviceRule
{
    public bool Allowed { get; set; }
    public int BudgetMin { get; set; }
    public List<string> Apps { get; set; } = new();
}

/// <summary>Type: offline(기기 없이) / use(정한 만큼 사용) / rest(자유)</summary>
public sealed class Block
{
    public string Id { get; set; } = "";
    public string Title { get; set; } = "";
    public string Start { get; set; } = "";
    public string End { get; set; } = "";
    public string Type { get; set; } = "";
    public DeviceRule? Phone { get; set; }
    public DeviceRule? Pc { get; set; }
}

public sealed class DaySchedule
{
    public string Date { get; set; } = "";
    public List<Block> Blocks { get; set; } = new();
}

public sealed class EscapeRecord
{
    public string Month { get; set; } = "";
    public int Count { get; set; }
    public string Date { get; set; } = "";
    public string BlockId { get; set; } = "";
}

public static class Codec
{
    public static readonly JsonSerializerOptions Options = new()
    {
        PropertyNamingPolicy = JsonNamingPolicy.CamelCase,
        PropertyNameCaseInsensitive = true,
        DefaultIgnoreCondition = JsonIgnoreCondition.WhenWritingNull,
        WriteIndented = false,
    };

    public static DaySchedule? Decode(string? text)
    {
        if (string.IsNullOrWhiteSpace(text)) return null;
        try { return JsonSerializer.Deserialize<DaySchedule>(text, Options); }
        catch { return null; }
    }
}
