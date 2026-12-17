using System.Drawing;
using TrustTomorrow.Core;

namespace TrustTomorrow.Agent;

/// <summary>화면 위쪽에 뜨는 로그아웃 경고 띠. 저장할 수 있게 작업은 가리지 않는다.</summary>
public sealed class LockBanner : Form
{
    private readonly Label _label;

    public LockBanner()
    {
        FormBorderStyle = FormBorderStyle.None;
        ShowInTaskbar = false;
        TopMost = true;
        StartPosition = FormStartPosition.Manual;
        BackColor = Color.FromArgb(179, 65, 47);
        _label = new Label
        {
            Dock = DockStyle.Fill,
            ForeColor = Color.White,
            Font = new Font("Malgun Gothic", 13f, FontStyle.Bold),
            TextAlign = ContentAlignment.MiddleCenter,
        };
        Controls.Add(_label);
    }

    protected override bool ShowWithoutActivation => true;

    protected override CreateParams CreateParams
    {
        get
        {
            var cp = base.CreateParams;
            cp.ExStyle |= 0x08000000 | 0x00000008 | 0x00000080; // NOACTIVATE | TOPMOST | TOOLWINDOW
            return cp;
        }
    }

    protected override void OnFormClosing(FormClosingEventArgs e)
    {
        if (e.CloseReason == CloseReason.UserClosing) e.Cancel = true;
        else base.OnFormClosing(e);
    }

    public void ShowCountdown(AgentStatus s, long logoffAtMs)
    {
        var area = Screen.PrimaryScreen?.Bounds ?? new Rectangle(0, 0, 1280, 800);
        Bounds = new Rectangle(area.Left, area.Top, area.Width, 130);
        var sec = Math.Max(0, (int)((logoffAtMs - s.NowMs) / 1000));
        var title = string.IsNullOrEmpty(s.BlockTitle) ? s.Describe : $"'{s.BlockTitle}' 시간 ({s.BlockStart}~{s.BlockEnd})";
        _label.Text = $"지금은 {title} — {s.Describe}\n{sec}초 후 로그아웃돼요. 저장할 것이 있으면 지금 저장해 주세요.  (비상탈출은 폰 앱에서)";
        if (!Visible) Show();
        TopMost = true;
    }
}

/// <summary>오늘 일정과 현재 상태</summary>
public sealed class StatusForm : Form
{
    private readonly Label _head;
    private readonly TextBox _body;
    private readonly Button _edit = new() { Text = "일정 짜기", Dock = DockStyle.Bottom, AutoSize = true, Padding = new Padding(0, 6, 0, 6) };

    public event Action? EditClicked;

    public StatusForm()
    {
        Text = "믿는다, 내일의 나";
        Size = new Size(560, 520);
        StartPosition = FormStartPosition.CenterScreen;
        Font = AgentApp.UiFont;
        Icon = AgentApp.MakeIcon(AgentApp.ModeColor("FREE"));
        _head = new Label { Dock = DockStyle.Top, Height = 70, Font = AgentApp.BigFont, Padding = new Padding(12, 12, 12, 0) };
        _body = new TextBox
        {
            Dock = DockStyle.Fill, Multiline = true, ReadOnly = true, ScrollBars = ScrollBars.Vertical,
            BorderStyle = BorderStyle.None, BackColor = Color.White, Font = AgentApp.UiFont,
        };
        var pad = new Panel { Dock = DockStyle.Fill, Padding = new Padding(12), BackColor = Color.White };
        pad.Controls.Add(_body);
        _edit.Click += (_, _) => EditClicked?.Invoke();
        Controls.Add(pad);
        Controls.Add(_head);
        Controls.Add(_edit);
    }

    protected override void OnFormClosing(FormClosingEventArgs e)
    {
        if (e.CloseReason == CloseReason.UserClosing)
        {
            e.Cancel = true;
            Hide();
        }
        else base.OnFormClosing(e);
    }

    public void UpdateStatus(AgentStatus? s, bool isTarget)
    {
        _edit.Enabled = s is { Configured: true } && isTarget;
        if (s == null)
        {
            _head.Text = "서비스와 연결 안 됨";
            _body.Text = "TrustTomorrow 서비스가 꺼져 있을 수 있어요. 관리자에게 설치 상태를 확인해 달라고 해 주세요.";
            return;
        }
        _head.Text = AgentApp.Summary(s);
        _head.ForeColor = AgentApp.ModeColor(s.Mode);
        var lines = new List<string>();
        if (!isTarget) lines.Add($"이 계정({Environment.UserName})은 제한 대상이 아니에요. 대상: {s.TargetUser}\r\n");
        lines.Add($"오늘 ({s.Date}) 일정");
        if (s.TodayLines.Count == 0) lines.Add("  정한 일정이 없어요 (자유)");
        lines.AddRange(s.TodayLines.Select(l => "  " + l));
        lines.Add("");
        if (s.Mode == "LIMITED" && s.Apps.Count > 0) lines.Add("지금 허용된 프로그램: " + string.Join(", ", s.Apps));
        if (s.RemainingSec is int r) lines.Add($"남은 사용 시간: {r / 60}분 {r % 60}초");
        lines.Add($"이번 달 비상탈출: {s.EscapesLeft}회 남음 (폰 앱에서 사용)");
        lines.Add("");
        if (s.LoginNeeded) lines.Add("로그인이 풀려서 일정을 받아오지 못해요. 저장된 일정은 계속 지켜져요. 작업 표시줄의 시계 아이콘을 오른쪽 클릭하고 '다시 로그인'을 눌러 주세요.");
        lines.Add("마지막 동기화: " + (s.LastSyncMs == 0 ? "아직 없음" : DateTimeOffset.FromUnixTimeMilliseconds(s.LastSyncMs).ToLocalTime().ToString("M/d HH:mm")));
        if (s.LastError != null) lines.Add("동기화 문제: " + s.LastError);
        lines.Add("일정은 전날 23:00에 봉인돼요.");
        lines.Add($"버전 {AppInfo.Version}");
        _body.Text = string.Join("\r\n", lines);
    }
}
