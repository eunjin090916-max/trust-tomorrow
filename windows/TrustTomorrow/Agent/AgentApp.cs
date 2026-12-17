using System.Drawing;
using System.Drawing.Drawing2D;
using TrustTomorrow.Core;

namespace TrustTomorrow.Agent;

public static class AgentApp
{
    public const string ShowStatusEvent = @"Local\TrustTomorrowShowStatus";

    public static void Run(bool showStatus)
    {
        using var mutex = new Mutex(true, @"Local\TrustTomorrowAgent", out var created);
        if (!created)
        {
            // 이미 떠 있는 트레이 앱에 '상태 창 열기'를 부탁한다
            if (showStatus && EventWaitHandle.TryOpenExisting(ShowStatusEvent, out var ev))
            {
                using (ev) ev.Set();
            }
            return;
        }
        Application.EnableVisualStyles();
        Application.SetHighDpiMode(HighDpiMode.PerMonitorV2);
        Application.SetCompatibleTextRenderingDefault(false);
        Application.Run(new AgentContext(showStatus));
    }

    public static readonly Font UiFont = new("Malgun Gothic", 10f);
    public static readonly Font BigFont = new("Malgun Gothic", 14f, FontStyle.Bold);

    public static Color ModeColor(string mode) => mode switch
    {
        "LOCKED" => Color.FromArgb(179, 65, 47),
        "LIMITED" => Color.FromArgb(47, 109, 179),
        _ => Color.FromArgb(60, 141, 90),
    };

    /// <summary>상태 색 동그라미 + 시계 바늘 아이콘</summary>
    public static Icon MakeIcon(Color color)
    {
        using var bmp = new Bitmap(32, 32);
        using (var g = Graphics.FromImage(bmp))
        {
            g.SmoothingMode = SmoothingMode.AntiAlias;
            g.Clear(Color.Transparent);
            using var b = new SolidBrush(color);
            g.FillEllipse(b, 1, 1, 30, 30);
            using var pen = new Pen(Color.White, 3f) { StartCap = LineCap.Round, EndCap = LineCap.Round };
            g.DrawLine(pen, 16, 16, 16, 7);
            g.DrawLine(pen, 16, 16, 23, 20);
        }
        return Icon.FromHandle(bmp.GetHicon());
    }

    public static string Summary(AgentStatus s)
    {
        if (!s.Configured) return "내일의 나: 설정 필요";
        if (s.LoginNeeded && s.Mode == "FREE") return "로그인이 풀렸어요 (다시 로그인 필요)";
        var title = string.IsNullOrEmpty(s.BlockTitle) ? s.Describe : s.BlockTitle;
        return s.Mode switch
        {
            "LOCKED" => $"잠금: {title} ({s.BlockEnd}까지)",
            "LIMITED" => $"제한: {title}" + (s.RemainingSec is int r ? $" — 남은 {(r + 59) / 60}분" : $" ({s.BlockEnd}까지)"),
            _ => s.Describe + (string.IsNullOrEmpty(s.BlockTitle) ? "" : $" — {s.BlockTitle}"),
        };
    }
}

/// <summary>트레이 아이콘 + 경고 배너 + 프로그램 제한</summary>
public sealed class AgentContext : ApplicationContext
{
    private readonly NotifyIcon _tray;
    private readonly System.Windows.Forms.Timer _timer;
    private readonly Dictionary<string, Icon> _icons = new();
    private readonly AppEnforcer _enforcer = new();
    private readonly LockBanner _banner = new();
    private StatusForm? _statusForm;
    private EditorForm? _editor;
    private readonly ToolStripMenuItem _loginItem = new("다시 로그인") { Visible = false };
    private AgentStatus? _status;
    private string? _prevMode;
    private string? _warnedBlock;
    private DateTime _lastClosedTip = DateTime.MinValue;
    private int _n;
    private readonly bool _isTarget;
    private readonly SynchronizationContext? _ui;
    private readonly EventWaitHandle _showEvent;
    private readonly ToolStripMenuItem _updateItem = new() { Visible = false };
    private string? _updateVersion;

    public AgentContext(bool showStatus)
    {
        foreach (var m in new[] { "FREE", "LIMITED", "LOCKED" }) _icons[m] = AgentApp.MakeIcon(AgentApp.ModeColor(m));
        var menu = new ContextMenuStrip { Font = AgentApp.UiFont };
        menu.Items.Add("오늘 일정과 상태", null, (_, _) => ShowStatus());
        menu.Items.Add("일정 짜기", null, (_, _) => ShowEditor());
        _loginItem.Click += (_, _) => Relogin();
        menu.Items.Add(_loginItem);
        _updateItem.Click += (_, _) => OpenUpdate();
        menu.Items.Add(_updateItem);
        menu.Items.Add(new ToolStripSeparator());
        menu.Items.Add(new ToolStripMenuItem("비상탈출은 폰 앱에서") { Enabled = false });
        menu.Items.Add(new ToolStripMenuItem($"버전 {AppInfo.Version}") { Enabled = false });
        _tray = new NotifyIcon { Icon = _icons["FREE"], Visible = true, ContextMenuStrip = menu, Text = "내일의 나" };
        _tray.MouseClick += (_, e) => { if (e.Button == MouseButtons.Left) ShowStatus(); };

        var target = JsonFile.Read<AgentStatus>(Paths.Status)?.TargetUser ?? "";
        _isTarget = target.Length == 0 || string.Equals(target, Environment.UserName, StringComparison.OrdinalIgnoreCase);

        _timer = new System.Windows.Forms.Timer { Interval = 1000 };
        _timer.Tick += (_, _) => Refresh();
        _timer.Start();
        Refresh();

        _ui = SynchronizationContext.Current;
        _showEvent = new EventWaitHandle(false, EventResetMode.AutoReset, AgentApp.ShowStatusEvent);
        ThreadPool.RegisterWaitForSingleObject(_showEvent, (_, _) => _ui?.Post(_ => ShowStatus(), null), null, -1, false);
        if (showStatus) ShowStatus();
        _ = Task.Run(UpdateLoop);
    }

    /// <summary>6시간마다 GitHub에 새 버전이 있는지 확인</summary>
    private async Task UpdateLoop()
    {
        var repo = AppInfo.UpdateRepo;
        if (string.IsNullOrEmpty(repo)) return;
        using var http = new HttpClient { Timeout = TimeSpan.FromSeconds(15) };
        http.DefaultRequestHeaders.UserAgent.ParseAdd("TrustTomorrow-PC");
        http.DefaultRequestHeaders.Accept.ParseAdd("application/vnd.github+json");
        while (true)
        {
            try
            {
                var o = System.Text.Json.Nodes.JsonNode.Parse(await http.GetStringAsync($"https://api.github.com/repos/{repo}/releases/latest"));
                var tag = o?["tag_name"]?.GetValue<string>()?.TrimStart('v');
                if (tag != null && AppInfo.IsNewer(tag, AppInfo.Version) && tag != _updateVersion)
                {
                    _ui?.Post(_ =>
                    {
                        _updateVersion = tag;
                        _updateItem.Text = $"새 버전 받기 ({tag})";
                        _updateItem.Visible = true;
                        _tray.ShowBalloonTip(8000, "새 버전이 나왔어요", $"버전 {tag}. 아이콘을 오른쪽 클릭해 '새 버전 받기'를 눌러 주세요.", ToolTipIcon.Info);
                    }, null);
                }
            }
            catch { /* 인터넷이 없거나 아직 릴리스가 없음 */ }
            await Task.Delay(TimeSpan.FromHours(6));
        }
    }

    private void OpenUpdate()
    {
        var url = $"https://github.com/{AppInfo.UpdateRepo}/releases/latest/download/TrustTomorrow-Setup.exe";
        try { System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo(url) { UseShellExecute = true }); }
        catch { /* 브라우저 없음 */ }
    }

    private void ShowStatus()
    {
        if (_statusForm == null || _statusForm.IsDisposed)
        {
            _statusForm = new StatusForm();
            _statusForm.EditClicked += ShowEditor;
        }
        _statusForm.UpdateStatus(_status, _isTarget);
        _statusForm.Show();
        _statusForm.Activate();
    }

    private void ShowEditor()
    {
        if (_editor == null || _editor.IsDisposed) _editor = new EditorForm(EditorLink.Send);
        _editor.Show();
        _editor.Activate();
    }

    private static async void Relogin()
    {
        var email = (await EditorLink.Send(new EditorRequest { Op = "load" })).Email;
        using var f = new ReloginForm(EditorLink.Send, email) { StartPosition = FormStartPosition.CenterScreen };
        f.ShowDialog();
    }

    private void Refresh()
    {
        _n++;
        var s = JsonFile.Read<AgentStatus>(Paths.Status);
        if (s == null)
        {
            _tray.Text = "내일의 나: 서비스와 연결 안 됨";
            return;
        }
        _status = s;
        _loginItem.Visible = _isTarget && s.LoginNeeded;
        if (!_isTarget)
        {
            _tray.Text = "내일의 나: 이 계정은 제한 대상이 아니에요";
            _tray.Icon = _icons["FREE"];
            _banner.Hide();
            return;
        }
        var text = AgentApp.Summary(s);
        _tray.Text = text.Length > 120 ? text[..120] : text;
        _tray.Icon = _icons.GetValueOrDefault(s.Mode) ?? _icons["FREE"];

        if (_prevMode != null && _prevMode != s.Mode)
            _tray.ShowBalloonTip(6000, "내일의 나", text, s.Mode == "FREE" ? ToolTipIcon.Info : ToolTipIcon.Warning);
        _prevMode = s.Mode;

        if (s.RemainingSec is int r && r <= 300 && _warnedBlock != s.BlockId)
        {
            _warnedBlock = s.BlockId;
            _tray.ShowBalloonTip(8000, "5분 남았어요", "정한 PC 사용 시간이 곧 끝나요. 저장해 두세요.", ToolTipIcon.Warning);
        }

        if (s.LogoffAtMs is long at) _banner.ShowCountdown(s, at);
        else _banner.Hide();

        if (s.Mode == "LIMITED" && s.Apps.Count > 0 && _n % 2 == 0)
        {
            var closed = _enforcer.Enforce(s.Apps);
            if (closed.Count > 0 && DateTime.UtcNow - _lastClosedTip > TimeSpan.FromSeconds(20))
            {
                _lastClosedTip = DateTime.UtcNow;
                _tray.ShowBalloonTip(5000, "지금은 정한 프로그램만", $"허용: {string.Join(", ", s.Apps)}\n닫음: {string.Join(", ", closed)}", ToolTipIcon.Info);
            }
        }
        if (_statusForm is { IsDisposed: false, Visible: true }) _statusForm.UpdateStatus(s, _isTarget);
    }

    protected override void Dispose(bool disposing)
    {
        if (disposing)
        {
            _showEvent.Dispose();
            _timer.Dispose();
            _tray.Visible = false;
            _tray.Dispose();
            _banner.Dispose();
            _editor?.Dispose();
        }
        base.Dispose(disposing);
    }
}
