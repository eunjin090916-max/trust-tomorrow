using System.Text.Json;
using System.Text.Json.Nodes;
using TrustTomorrow.Core;

namespace TrustTomorrow.Service;

/// <summary>편집 창의 부탁 처리: 일정 받기, 저장, 다시 로그인</summary>
public sealed partial class GuardWorker
{
    private async Task<EditorReply> HandleEditor(EditorRequest r, CancellationToken ct)
    {
        var cfg = _cfg;
        var api = _api;
        if (cfg == null || api == null) return EditorReply.Fail("설정이 없어요. 설치 파일을 다시 실행해 주세요");
        EditorReply reply;
        try
        {
            if (r.Op == "relogin") reply = await Relogin(cfg, api, r.RefreshToken, ct);
            else if (_sessionDead) reply = new EditorReply { LoginNeeded = true, Error = "로그인이 풀렸어요. 다시 로그인해 주세요" };
            else if (r.Op == "load") reply = await LoadDays(api, ct);
            else if (r.Op == "save") reply = await SaveDay(cfg, api, r.Schedule, ct);
            else reply = EditorReply.Fail("알 수 없는 부탁");
        }
        catch (Exception e)
        {
            // 다시 로그인하려다 실패한 것은 지금 로그인과 상관없다
            if (r.Op != "relogin" && e is ApiException { IsSessionDead: true }) _sessionDead = true;
            Log.Write($"편집 오류({r.Op}): {e.Message}");
            reply = EditorReply.Fail(e is ApiException { IsDenied: true } ? "이미 봉인됐어요 (전날 23:00 마감)" : SupabaseClient.Friendly(e));
            reply.LoginNeeded = _sessionDead;
        }
        reply.Email = cfg.Email;
        return reply;
    }

    private async Task<EditorReply> LoadDays(SupabaseClient api, CancellationToken ct)
    {
        var first = Kst.DateStr(TrustedClock.Now);
        var rows = await api.Select("days", $"select=date,schedule&date=gt.{first}&date=lte.{Kst.AddDays(first, EditorLink.EditDays)}", ct);
        // 요청하는 사이 서버 시각으로 시계가 맞춰졌을 수 있으므로 다시 읽는다
        var now = TrustedClock.Now;
        var today = Kst.DateStr(now);
        var found = new Dictionary<string, DaySchedule?>();
        foreach (var row in rows)
            if (row?["date"]?.GetValue<string>() is { } d) found[d] = Codec.Decode(row["schedule"]?.GetValue<string>());
        var reply = new EditorReply { Ok = true };
        for (var i = 1; i <= EditorLink.EditDays; i++)
        {
            var d = Kst.AddDays(today, i);
            reply.Days.Add(new EditorDay { Date = d, Sealed = now >= Kst.SealUtc(d), Schedule = found.GetValueOrDefault(d) });
        }
        lock (_gate) reply.Today = _cache.Effective(today);
        return reply;
    }

    private async Task<EditorReply> SaveDay(AppConfig cfg, SupabaseClient api, DaySchedule? s, CancellationToken ct)
    {
        if (EditorLink.CheckSave(s, TrustedClock.Now) is { } err) return EditorReply.Fail(err);
        var text = JsonSerializer.Serialize(s, Codec.Options);
        await api.Upsert("days", "user_id,date", new JsonObject { ["user_id"] = cfg.Uid, ["date"] = s!.Date, ["schedule"] = text }, ct);
        lock (_gate)
        {
            _cache.Days[s.Date] = text;
            JsonFile.Write(Paths.Cache, _cache);
        }
        Log.Write($"PC에서 일정 저장: {s.Date}");
        return new EditorReply { Ok = true };
    }

    /// <summary>새 로그인을 받아 설정을 바꾼다. 일정을 피하려고 다른 계정으로 갈아타지 못하게, 같은 계정인지 서버에 확인한다</summary>
    private async Task<EditorReply> Relogin(AppConfig cfg, SupabaseClient old, string? refreshToken, CancellationToken ct)
    {
        if (string.IsNullOrEmpty(refreshToken)) return EditorReply.Fail("로그인 정보가 없어요");
        var fresh = new SupabaseClient(cfg.Url, cfg.Key);
        fresh.UseSession("", refreshToken);
        var uid = await fresh.Renew(ct);
        if (uid != cfg.Uid) return EditorReply.Fail("이 PC에 연결된 계정이 아니에요. 설치할 때 쓴 계정으로 로그인해 주세요");
        old.RefreshTokenChanged = null;
        JsonFile.Write(Paths.Config, new AppConfig
        {
            Email = cfg.Email, Uid = cfg.Uid, RefreshToken = fresh.RefreshToken!, TargetUser = cfg.TargetUser,
            ServerUrl = cfg.ServerUrl, ServerKey = cfg.ServerKey,
        });
        // 다음 판정(2초 안)에서 새 설정을 읽는다. 그때까지 기다려야 바로 이어서 일정을 받을 수 있다
        for (var i = 0; i < 60 && ReferenceEquals(_api, old); i++) await Task.Delay(100, ct);
        _lastSyncStart = -1_000_000;
        return new EditorReply { Ok = true };
    }
}
