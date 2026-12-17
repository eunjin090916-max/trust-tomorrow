using Microsoft.Extensions.Hosting;
using TrustTomorrow.Core;

namespace TrustTomorrow.Service;

/// <summary>
/// SYSTEM 권한으로 항상 도는 감시자.
/// 1분마다 서버에서 일정을 받고, 2초마다 지금 PC를 써도 되는지 판정한다.
/// 잠금 시간이면 경고 후 로그아웃시키고, 제한 시간이면 사용 시간을 센다.
/// </summary>
public sealed partial class GuardWorker : BackgroundService
{
    private const int FirstGraceSec = 60;   // 블록이 시작될 때 저장할 시간
    private const int RepeatGraceSec = 20;  // 같은 블록 중에 다시 로그인했을 때

    private readonly object _gate = new();
    private AppConfig? _cfg;
    private DateTime _cfgStamp;
    private SupabaseClient? _api;
    private volatile bool _sessionDead;
    private CacheData _cache = new();
    private Dictionary<string, int> _usage = new();
    private bool _usageDirty;
    private long _lastUsageSave;
    private long _lastTick;
    private long _lastSyncStart = -1_000_000;
    private volatile bool _syncing;
    private string? _lockKey;
    private long _logoffAtMs;
    private readonly HashSet<string> _loggedOff = new();
    private long _lastAgentLaunch = -1_000_000;

    protected override async Task ExecuteAsync(CancellationToken ct)
    {
        Log.Write("서비스 시작");
        _cache = JsonFile.Read<CacheData>(Paths.Cache) ?? new CacheData();
        _usage = JsonFile.Read<Dictionary<string, int>>(Paths.Usage) ?? new Dictionary<string, int>();
        _ = Task.Run(() => EditorPipe.Run(() => _cfg?.TargetUser, HandleEditor, ct), ct);
        while (!ct.IsCancellationRequested)
        {
            try { Tick(ct); }
            catch (Exception e) { Log.Write("오류: " + e); }
            try { await Task.Delay(2000, ct); }
            catch (OperationCanceledException) { break; }
        }
        SaveUsage(force: true);
        Log.Write("서비스 종료");
    }

    private void Tick(CancellationToken ct)
    {
        LoadConfigIfChanged();
        if (_cfg == null || string.IsNullOrEmpty(_cfg.RefreshToken))
        {
            JsonFile.Write(Paths.Status, new AgentStatus { Configured = false, Describe = "설정이 없어요. 설치 파일을 다시 실행해 주세요." });
            return;
        }

        var tick = Environment.TickCount64;
        if (!_syncing && !_sessionDead && tick - _lastSyncStart > 60_000)
        {
            _lastSyncStart = tick;
            _syncing = true;
            _ = Task.Run(() => SyncOnce(ct), ct);
        }

        var now = TrustedClock.Now;
        var date = Kst.DateStr(now);
        var minute = Kst.MinuteOfDay(now);
        DaySchedule? schedule;
        EscapeRecord? esc;
        lock (_gate)
        {
            schedule = _cache.Effective(date);
            esc = _cache.Escape;
        }
        var escaped = esc != null && esc.Date == date ? esc.BlockId : null;
        var session = Sessions.FindActive(_cfg.TargetUser);

        Decision Decide()
        {
            var b = Policy.BlockAt(schedule, minute);
            var used = b == null ? 0 : _usage.GetValueOrDefault($"{date}|{b.Id}");
            return Policy.Evaluate(schedule, minute, DeviceKind.Pc, used, escaped);
        }

        // 사용 시간 세기: 제한 블록 중에 대상 사용자가 화면을 쓰고 있을 때만
        var d = Decide();
        if (_lastTick != 0 && d.Mode == Mode.LIMITED && d.RemainingSec != null && d.Block != null
            && session != null && !Sessions.IsLocked(session.Id))
        {
            var dt = (int)Math.Clamp((tick - _lastTick) / 1000, 0, 10);
            var key = $"{date}|{d.Block.Id}";
            _usage[key] = _usage.GetValueOrDefault(key) + dt;
            _usageDirty = true;
        }
        _lastTick = tick;
        d = Decide();

        // 잠금: 경고 후 로그아웃
        long? logoffAt = null;
        var nowMs = now.ToUnixTimeMilliseconds();
        if (d.Mode == Mode.LOCKED && session != null)
        {
            var key = $"{date}|{d.Block?.Id}|{d.Reason}";
            if (_lockKey != key)
            {
                _lockKey = key;
                var grace = _loggedOff.Contains(key) ? RepeatGraceSec : FirstGraceSec;
                _logoffAtMs = nowMs + grace * 1000L;
            }
            logoffAt = _logoffAtMs;
            if (nowMs >= _logoffAtMs)
            {
                Log.Write($"로그아웃: {_cfg.TargetUser} ({d.Block?.Title} {d.Reason})");
                Sessions.Logoff(session.Id);
                _loggedOff.Add(key);
                _lockKey = null;
            }
        }
        else
        {
            _lockKey = null;
        }
        _loggedOff.RemoveWhere(k => !k.StartsWith(date));

        // 트레이 앱이 꺼져 있으면 다시 띄운다
        if (session != null && tick - _lastAgentLaunch > 10_000 && !Sessions.ProcessInSession("TrustTomorrow", session.Id))
        {
            _lastAgentLaunch = tick;
            var exe = Environment.ProcessPath!;
            if (!Sessions.LaunchInSession(session.Id, exe, "--agent")) Log.Write("트레이 앱 실행 실패");
        }

        WriteStatus(now, date, d, logoffAt, schedule, esc);
        SaveUsage(force: false);
    }

    /// <summary>설정 파일이 바뀌었으면(다시 설치, 다시 로그인) 새로 읽는다</summary>
    private void LoadConfigIfChanged()
    {
        DateTime stamp;
        try { stamp = File.GetLastWriteTimeUtc(Paths.Config); }
        catch { return; }
        if (_cfg != null && stamp == _cfgStamp) return;
        var cfg = JsonFile.Read<AppConfig>(Paths.Config);
        _cfgStamp = stamp;
        if (cfg == null) return;
        _cfg = cfg;
        _sessionDead = false;
        _api = new SupabaseClient(cfg.Url, cfg.Key);
        _api.UseSession(cfg.Uid, cfg.RefreshToken);
        // 새 refresh 토큰은 다른 일보다 먼저 저장한다 (옛 토큰은 곧 무효가 된다)
        _api.RefreshTokenChanged = rt =>
        {
            cfg.RefreshToken = rt;
            JsonFile.Write(Paths.Config, cfg);
            try { _cfgStamp = File.GetLastWriteTimeUtc(Paths.Config); } catch { /* 무시 */ }
        };
        Log.Write($"설정 읽음: {cfg.Email}, 대상 사용자 {cfg.TargetUser}");
    }

    private async Task SyncOnce(CancellationToken ct)
    {
        try
        {
            var api = _api!;
            var now = TrustedClock.Now;
            var today = Kst.DateStr(now);
            var tomorrow = Kst.AddDays(today, 1);
            var rows = await api.Select("days", $"select=date,schedule&date=in.({today},{tomorrow})", ct);
            string? fallback = null;
            var hasToday = rows.Any(r => r?["date"]?.GetValue<string>() == today);
            bool cachedToday;
            lock (_gate) cachedToday = _cache.Days.ContainsKey(today);
            if (!hasToday && !cachedToday)
            {
                var latest = await api.Select("days", $"select=date,schedule&date=lt.{today}&order=date.desc&limit=1", ct);
                fallback = latest.FirstOrDefault()?["schedule"]?.GetValue<string>();
            }
            var month = Kst.Month(today);
            var esc = (await api.Select("escapes", $"select=used,date,block_id&month=eq.{month}", ct)).FirstOrDefault();

            lock (_gate)
            {
                // 서버에 없다고 사본을 지우지는 않는다 (봉인된 일정 보호)
                foreach (var r in rows)
                {
                    var d = r?["date"]?.GetValue<string>();
                    var json = r?["schedule"]?.GetValue<string>();
                    if (d != null && json != null) _cache.Days[d] = json;
                }
                if (fallback != null) _cache.Fallback[today] = fallback;
                _cache.Escape = esc == null ? null : new EscapeRecord
                {
                    Month = month,
                    Count = esc["used"]?.GetValue<int>() ?? 0,
                    Date = esc["date"]?.GetValue<string>() ?? "",
                    BlockId = esc["block_id"]?.GetValue<string>() ?? "",
                };
                _cache.LastSyncMs = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
                _cache.LastError = null;
                _cache.Prune(today);
                JsonFile.Write(Paths.Cache, _cache);
            }
        }
        catch (Exception e)
        {
            if (e is ApiException { IsSessionDead: true })
            {
                _sessionDead = true;
                Log.Write("로그인이 풀림: " + e.Message);
            }
            lock (_gate) _cache.LastError = SupabaseClient.Friendly(e);
            if (e is not HttpRequestException and not TaskCanceledException) Log.Write("동기화 오류: " + e.Message);
        }
        finally
        {
            _syncing = false;
        }
    }

    private void WriteStatus(DateTimeOffset now, string date, Decision d, long? logoffAt, DaySchedule? schedule, EscapeRecord? esc)
    {
        var lines = schedule == null ? new List<string>() : Policy.ValidBlocks(schedule).Select(b =>
        {
            var line = $"{b.Start}~{b.End}  {(b.Title.Length > 0 ? b.Title : Policy.TypeLabel(b.Type))}  ({Policy.TypeLabel(b.Type)})";
            if (b.Type == "use")
            {
                var r = b.Pc;
                line += r == null || !r.Allowed ? "  PC 사용 안 함"
                    : "  PC " + (r.BudgetMin > 0 ? $"{r.BudgetMin}분" : "블록 내내") + (r.Apps.Count > 0 ? $", {string.Join(", ", r.Apps)}만" : "");
            }
            return line;
        }).ToList();
        int left;
        long lastSync;
        string? err;
        lock (_gate)
        {
            left = esc != null && esc.Month == Kst.Month(date) ? Math.Max(0, 2 - esc.Count) : 2;
            lastSync = _cache.LastSyncMs;
            err = _cache.LastError;
        }
        JsonFile.Write(Paths.Status, new AgentStatus
        {
            Configured = true,
            NowMs = now.ToUnixTimeMilliseconds(),
            Date = date,
            Mode = d.Mode.ToString(),
            Reason = d.Reason.ToString(),
            Describe = Policy.Describe(d),
            BlockId = d.Block?.Id,
            BlockTitle = d.Block?.Title,
            BlockStart = d.Block?.Start,
            BlockEnd = d.Block?.End,
            Apps = d.AllowedApps.ToList(),
            RemainingSec = d.RemainingSec,
            LogoffAtMs = logoffAt,
            TodayLines = lines,
            EscapesLeft = left,
            LastSyncMs = lastSync,
            LastError = err,
            TargetUser = _cfg?.TargetUser ?? "",
            LoginNeeded = _sessionDead,
        });
    }

    private void SaveUsage(bool force)
    {
        var t = Environment.TickCount64;
        if (!_usageDirty || (!force && t - _lastUsageSave < 30_000)) return;
        var cutoff = Kst.AddDays(Kst.DateStr(TrustedClock.Now), -14);
        foreach (var k in _usage.Keys.Where(k => string.CompareOrdinal(k, cutoff) < 0).ToList()) _usage.Remove(k);
        JsonFile.Write(Paths.Usage, _usage);
        _usageDirty = false;
        _lastUsageSave = t;
    }
}
