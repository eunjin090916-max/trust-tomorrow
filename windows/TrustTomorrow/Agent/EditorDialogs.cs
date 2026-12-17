using System.Drawing;
using TrustTomorrow.Core;

namespace TrustTomorrow.Agent;

/// <summary>작은 창의 공통 모양: 위에서 아래로 쌓고, 크기는 내용에 맞춘다</summary>
public abstract class StackForm : Form
{
    protected readonly FlowLayoutPanel Stack = new()
    {
        FlowDirection = FlowDirection.TopDown, WrapContents = false, AutoSize = true, AutoSizeMode = AutoSizeMode.GrowAndShrink, Dock = DockStyle.Fill,
    };

    protected StackForm(string title)
    {
        Text = title;
        Font = AgentApp.UiFont;
        BackColor = Color.White;
        FormBorderStyle = FormBorderStyle.FixedDialog;
        MaximizeBox = MinimizeBox = false;
        ShowInTaskbar = false;
        StartPosition = FormStartPosition.CenterParent;
        AutoScaleMode = AutoScaleMode.Dpi;
        AutoSize = true;
        AutoSizeMode = AutoSizeMode.GrowAndShrink;
        Padding = new Padding(18);
        Controls.Add(Stack);
    }

    protected int Px(int v) => (int)(v * DeviceDpi / 96f);

    protected Label Line(string text, Color? color = null, int top = 0) => new()
    {
        Text = text, AutoSize = true, MaximumSize = new Size(Px(380), 0), ForeColor = color ?? Color.Black, Margin = new Padding(0, top, 0, 4),
    };

    protected static FlowLayoutPanel Row(params Control[] items)
    {
        var p = new FlowLayoutPanel { AutoSize = true, AutoSizeMode = AutoSizeMode.GrowAndShrink, WrapContents = false, Margin = new Padding(0, 2, 0, 2) };
        foreach (var c in items)
        {
            if (c is Label) c.Anchor = AnchorStyles.Left;
            p.Controls.Add(c);
        }
        return p;
    }

    protected Button Btn(string text, int width = 92) => new() { Text = text, Width = Px(width), Height = Px(32) };
}

/// <summary>저장이 끝나면 잠금이 진행되는 시간을 크게 보여 준다</summary>
public sealed class LockTimesForm : StackForm
{
    public LockTimesForm(DaySchedule s) : base($"{EditorForm.DateLabel(s.Date)} 잠금 시간")
    {
        Stack.Controls.Add(new Label
        {
            Text = EditorForm.LockText(s), AutoSize = true, MinimumSize = new Size(Px(240), 0),
            Font = new Font("Malgun Gothic", 16f, FontStyle.Bold), ForeColor = AgentApp.ModeColor("LOCKED"), Margin = new Padding(0, 0, 0, 12),
        });
        Stack.Controls.Add(Line("저장했어요. 전날 23:00 전까지는 고칠 수 있어요.", Color.DimGray));
        var ok = Btn("확인");
        ok.DialogResult = DialogResult.OK;
        Stack.Controls.Add(Row(ok));
        AcceptButton = CancelButton = ok;
    }
}

/// <summary>블록 추가와 수정. OK = 확인(Result), Abort = 삭제</summary>
public sealed class BlockForm : StackForm
{
    private readonly Block? _old;
    private readonly TextBox _start = new() { TextAlign = HorizontalAlignment.Center };
    private readonly TextBox _end = new() { TextAlign = HorizontalAlignment.Center };
    private readonly TextBox _title = new() { MaxLength = 30, PlaceholderText = "제목 (안 써도 돼요)" };
    private readonly RadioButton[] _types;
    private readonly FlowLayoutPanel _use = new() { FlowDirection = FlowDirection.TopDown, WrapContents = false, AutoSize = true, AutoSizeMode = AutoSizeMode.GrowAndShrink, Margin = new Padding(18, 4, 0, 0) };
    private readonly CheckBox _pc = new() { Text = "PC 사용", AutoSize = true };
    private readonly CheckBox _phone = new() { Text = "폰 사용", AutoSize = true };
    private readonly NumericUpDown _pcMin = new() { Maximum = 1440 };
    private readonly NumericUpDown _phoneMin = new() { Maximum = 1440 };
    private readonly TextBox _pcApps = new() { PlaceholderText = "허용 프로그램 (비우면 전부)  예: chrome.exe, hwp.exe" };
    private readonly Label _err;
    private readonly List<string> _phoneApps;

    public Block? Result { get; private set; }

    /// <param name="recentPc">새 블록이나 PC를 처음 켤 때 미리 넣을 허용 프로그램</param>
    /// <param name="recentPhone">새 블록이나 폰을 처음 켤 때 넣을 폰 허용 앱 (폰에서 고른 목록)</param>
    public BlockForm(Block? old, (int Start, int End)? range, List<string> recentPc, List<string> recentPhone) : base(old == null ? "블록 추가" : "블록 수정")
    {
        _old = old;
        _phoneApps = old?.Phone is { Allowed: true } ph ? ph.Apps : recentPhone;
        _start.Text = old?.Start ?? Policy.FormatHm(range?.Start ?? 540);
        _end.Text = old?.End ?? Policy.FormatHm(range?.End ?? 600);
        _title.Text = old?.Title ?? "";
        _title.Width = _pcApps.Width = Px(360);
        Stack.Controls.Add(Row(TimeBox("시작", _start), TimeBox("끝", _end)));
        Stack.Controls.Add(_title);

        var type = old?.Type ?? "offline";
        _types = new[] { ("offline", "기기 없이 (폰, PC 모두 잠금)"), ("use", "정해서 사용 (기기, 시간, 프로그램 지정)"), ("rest", "쉬는 시간 (자유)") }
            .Select(t => new RadioButton { Tag = t.Item1, Text = t.Item2, AutoSize = true, Checked = t.Item1 == type, Margin = new Padding(0, 6, 0, 0) }).ToArray();
        foreach (var r in _types)
        {
            r.CheckedChanged += (_, _) => UpdateUse();
            Stack.Controls.Add(r);
        }

        _pc.Checked = old?.Pc?.Allowed ?? false;
        _phone.Checked = old?.Phone?.Allowed ?? false;
        _pcMin.Value = Math.Clamp(old?.Pc?.BudgetMin ?? 0, 0, 1440);
        _phoneMin.Value = Math.Clamp(old?.Phone?.BudgetMin ?? 0, 0, 1440);
        _pcMin.Width = _phoneMin.Width = Px(64);
        _pcApps.Text = string.Join(", ", old?.Pc is { Allowed: true } pcRule ? pcRule.Apps : recentPc);
        _use.Controls.Add(Row(_pc, _pcMin, Line("분 (0 = 블록 내내)")));
        _use.Controls.Add(_pcApps);
        _use.Controls.Add(Row(_phone, _phoneMin, Line("분 (0 = 블록 내내)")));
        var apps = _phoneApps.Count;
        _use.Controls.Add(Line(apps > 0 ? $"폰 허용 앱 {apps}개는 최근에 고른 그대로 둬요. 바꾸려면 폰에서 고쳐 주세요." : "폰에서 허용할 앱은 폰에서 골라요.", Color.DimGray));
        _use.Controls.Add(Line("허용 목록은 바꾸기 전까지 다른 블록에도 그대로 들어가요.", Color.DimGray));
        _pc.CheckedChanged += (_, _) => UpdateUse();
        _phone.CheckedChanged += (_, _) => UpdateUse();
        Stack.Controls.Add(_use);

        _err = Line("", AgentApp.ModeColor("LOCKED"), 6);
        Stack.Controls.Add(_err);
        var ok = Btn("확인");
        var cancel = Btn("취소");
        var del = Btn("삭제");
        ok.Click += (_, _) => Accept();
        cancel.DialogResult = DialogResult.Cancel;
        del.DialogResult = DialogResult.Abort;
        del.Visible = old != null;
        Stack.Controls.Add(Row(ok, cancel, del));
        AcceptButton = ok;
        CancelButton = cancel;
        ActiveControl = _title; // 엔터가 −/+ 단추가 아니라 '확인'을 누르게
        UpdateUse();
    }

    private string SelectedType => (string)_types.First(r => r.Checked).Tag!;

    private void UpdateUse()
    {
        if (!_types.Any(r => r.Checked)) return; // 다른 단추로 옮겨 가는 중
        _use.Visible = SelectedType == "use";
        _pcMin.Enabled = _pcApps.Enabled = _pc.Checked;
        _phoneMin.Enabled = _phone.Checked;
    }

    /// <summary>시각 칸. −/+ 단추로 5분씩 옮기거나 직접 쓴다</summary>
    private Control TimeBox(string label, TextBox box)
    {
        void Move(int dir)
        {
            if (Policy.ParseHm(box.Text) is not int m) return;
            var next = dir > 0 ? (m / TimeGrid.Step + 1) * TimeGrid.Step : Math.Max(m - 1, 0) / TimeGrid.Step * TimeGrid.Step;
            box.Text = Policy.FormatHm(Math.Clamp(next, 0, 1440));
        }
        box.Width = Px(60);
        box.Margin = new Padding(0, 5, 0, 0);
        var minus = Btn("−", 32);
        var plus = Btn("+", 32);
        minus.Click += (_, _) => Move(-1);
        plus.Click += (_, _) => Move(1);
        return Row(Line(label, top: 4), minus, box, plus);
    }

    private void Accept()
    {
        var s = Policy.NormalizeHm(_start.Text);
        var e = Policy.NormalizeHm(_end.Text);
        if (s == null || e == null) { _err.Text = "시각은 07:00 같은 형식으로 써 주세요. 자정은 24:00이에요"; return; }
        if (Policy.ParseHm(s) >= Policy.ParseHm(e)) { _err.Text = "끝 시각이 시작보다 늦어야 해요"; return; }
        var use = SelectedType == "use";
        Result = new Block
        {
            Id = _old?.Id ?? EditorForm.NewId(), Title = _title.Text.Trim(), Start = s, End = e, Type = SelectedType,
            Pc = !use ? null : new DeviceRule
            {
                Allowed = _pc.Checked, BudgetMin = (int)_pcMin.Value,
                Apps = _pc.Checked ? _pcApps.Text.Split(new[] { ',', ' ', '\n' }, StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries).ToList() : new List<string>(),
            },
            Phone = !use ? null : new DeviceRule
            {
                Allowed = _phone.Checked, BudgetMin = (int)_phoneMin.Value,
                Apps = _phone.Checked ? _phoneApps : new List<string>(),
            },
        };
        DialogResult = DialogResult.OK;
    }
}

/// <summary>비밀번호를 바꾸거나 해서 로그인이 풀렸을 때 다시 로그인하는 창. 관리자 권한이 필요 없다</summary>
public sealed class ReloginForm : StackForm
{
    private readonly Func<EditorRequest, Task<EditorReply>> _send;
    private readonly TextBox _email = new();
    private readonly TextBox _password = new() { UseSystemPasswordChar = true };
    private readonly Label _status;
    private readonly Button _ok;

    public ReloginForm(Func<EditorRequest, Task<EditorReply>> send, string email) : base("다시 로그인")
    {
        _send = send;
        _email.Text = email;
        _email.Width = _password.Width = Px(340);
        Stack.Controls.Add(Line("폰 앱과 같은 계정으로 로그인해요. 비밀번호를 바꿨다면 새 비밀번호를 써 주세요. 잊었다면 폰 앱의 '비밀번호 바꾸기'에서 메일로 재설정해요."));
        Stack.Controls.Add(Line("이메일", top: 8));
        Stack.Controls.Add(_email);
        Stack.Controls.Add(Line("비밀번호", top: 6));
        Stack.Controls.Add(_password);
        _status = Line("", Color.DimGray, 8);
        Stack.Controls.Add(_status);
        _ok = Btn("로그인");
        var cancel = Btn("취소");
        cancel.DialogResult = DialogResult.Cancel;
        _ok.Click += async (_, _) => await Login();
        Stack.Controls.Add(Row(_ok, cancel));
        AcceptButton = _ok;
        CancelButton = cancel;
        if (email.Length > 0) ActiveControl = _password;
    }

    private async Task Login()
    {
        _ok.Enabled = false;
        _status.ForeColor = Color.DimGray;
        _status.Text = "로그인 중...";
        string? err;
        try
        {
            var s = await new SupabaseClient(AppInfo.SupabaseUrl, AppInfo.SupabaseKey).SignIn(_email.Text.Trim(), _password.Text);
            var r = await _send(new EditorRequest { Op = "relogin", RefreshToken = s.RefreshToken });
            err = r.Ok ? null : r.Error ?? "로그인하지 못했어요";
        }
        catch (Exception e)
        {
            err = SupabaseClient.Friendly(e);
        }
        if (IsDisposed) return;
        if (err == null)
        {
            DialogResult = DialogResult.OK;
            return;
        }
        _ok.Enabled = true;
        _status.ForeColor = AgentApp.ModeColor("LOCKED");
        _status.Text = err;
    }
}
