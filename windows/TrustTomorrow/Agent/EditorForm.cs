using System.Drawing;
using TrustTomorrow.Core;

namespace TrustTomorrow.Agent;

/// <summary>PC 일정 편집 창. 저장은 서비스에 부탁한다(EditorLink).</summary>
public sealed class EditorForm : Form
{
    private readonly Func<EditorRequest, Task<EditorReply>> _send;
    private readonly FlowLayoutPanel _dates = new() { Dock = DockStyle.Fill, AutoSize = true, WrapContents = false, Margin = new Padding(0) };
    private readonly Label _status = new() { Dock = DockStyle.Fill, TextAlign = ContentAlignment.MiddleLeft, AutoEllipsis = true };
    private readonly TimeGrid _grid = new() { Dock = DockStyle.Fill };
    private readonly Label _locks = new() { Dock = DockStyle.Fill, Font = new Font("Malgun Gothic", 12f, FontStyle.Bold), ForeColor = AgentApp.ModeColor("LOCKED") };
    private readonly Button _copy = MakeButton("오늘 일정 복사");
    private readonly Button _add = MakeButton("직접 추가");
    private readonly Button _save = MakeButton("저장");

    private EditorReply _data = new();
    private EditorDay? _day;
    private List<Block> _blocks = new();
    private bool _dirty;
    private bool _busy;
    // 마지막으로 정한 허용 목록. 고치지 않으면 새 블록에도 그대로 들어간다
    private static List<string>? _lastPcApps, _lastPhoneApps;

    public EditorForm(Func<EditorRequest, Task<EditorReply>> send)
    {
        _send = send;
        Text = "믿는다, 내일의 나 — 일정 짜기";
        Font = AgentApp.UiFont;
        BackColor = Color.White;
        Icon = AgentApp.MakeIcon(AgentApp.ModeColor("FREE"));
        AutoScaleMode = AutoScaleMode.Dpi;
        var area = Screen.PrimaryScreen?.WorkingArea ?? new Rectangle(0, 0, 1280, 800);
        var k = DeviceDpi / 96f;
        Size = new Size(Math.Min((int)(980 * k), area.Width), Math.Min((int)(820 * k), area.Height));
        MinimumSize = new Size((int)(720 * k), (int)(560 * k));
        StartPosition = FormStartPosition.CenterScreen;

        var side = new TableLayoutPanel { Dock = DockStyle.Fill, ColumnCount = 1, RowCount = 6, Padding = new Padding(12, 0, 0, 0) };
        side.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        side.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
        for (var i = 0; i < 4; i++) side.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        side.Controls.Add(new Label { Text = "잠금 시간", AutoSize = true, Margin = new Padding(0, 4, 0, 6) });
        side.Controls.Add(_locks);
        side.Controls.Add(new Label
        {
            Text = "빨강 = 기기 없이, 파랑 = 정해서 사용, 초록 = 쉬는 시간\n전날 23:00에 봉인돼요.", AutoSize = true,
            MaximumSize = new Size((int)(220 * k), 0), ForeColor = Color.DimGray, Margin = new Padding(0, 0, 0, 10),
        });
        side.Controls.Add(_copy);
        side.Controls.Add(_add);
        side.Controls.Add(_save);

        var root = new TableLayoutPanel { Dock = DockStyle.Fill, ColumnCount = 2, RowCount = 3, Padding = new Padding(12) };
        root.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        root.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 240 * k));
        root.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        root.RowStyles.Add(new RowStyle(SizeType.Absolute, 44 * k));
        root.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
        root.Controls.Add(_dates, 0, 0);
        root.SetColumnSpan(_dates, 2);
        root.Controls.Add(_status, 0, 1);
        root.SetColumnSpan(_status, 2);
        root.Controls.Add(_grid, 0, 2);
        root.Controls.Add(side, 1, 2);
        Controls.Add(root);

        _grid.Preview += r => { if (r is { } v) Say($"{Policy.FormatRange(v)}  ({Duration(v.End - v.Start)})", Color.FromArgb(31, 42, 68), big: true); else ShowHint(); };
        _grid.Selected += r => EditBlock(null, r);
        _grid.BlockClicked += b => EditBlock(b, null);
        _add.Click += (_, _) => EditBlock(null, null);
        _copy.Click += (_, _) => CopyToday();
        _save.Click += async (_, _) => await Save();
        Shown += async (_, _) => await LoadDays();
        UpdateView();
    }

    private static Button MakeButton(string text) => new()
    {
        Text = text, Dock = DockStyle.Fill, AutoSize = true, Padding = new Padding(0, 4, 0, 4), Margin = new Padding(0, 0, 0, 8), FlatStyle = FlatStyle.System,
    };

    public static string Duration(int min) =>
        string.Join(" ", new[] { min >= 60 ? $"{min / 60}시간" : "", min % 60 != 0 ? $"{min % 60}분" : "" }.Where(s => s.Length > 0));

    public static string DateLabel(string date)
    {
        var d = DateOnly.ParseExact(date, "yyyy-MM-dd");
        return $"{d.Month}/{d.Day}({"일월화수목금토"[(int)d.DayOfWeek]})";
    }

    /// <summary>기기별로 잠기는 시간. 폰과 PC가 같으면 하나로 합친다</summary>
    public static string LockText(DaySchedule s)
    {
        var phone = string.Join("\n", Policy.LockRanges(s, DeviceKind.Phone).Select(Policy.FormatRange));
        var pc = string.Join("\n", Policy.LockRanges(s, DeviceKind.Pc).Select(Policy.FormatRange));
        if (phone.Length + pc.Length == 0) return "잠기는 시간이 없어요";
        if (phone == pc) return "폰, PC\n" + pc;
        return string.Join("\n\n", new[] { pc.Length > 0 ? "PC\n" + pc : "", phone.Length > 0 ? "폰\n" + phone : "" }.Where(t => t.Length > 0));
    }

    private DaySchedule Current => new() { Date = _day?.Date ?? "", Blocks = _blocks.OrderBy(b => Policy.ParseHm(b.Start)).ToList() };
    private bool Editable => _day is { Sealed: false } && !_busy;

    private void Say(string text, Color color, bool big = false)
    {
        _status.Font = big ? AgentApp.BigFont : AgentApp.UiFont;
        _status.ForeColor = color;
        _status.Text = text;
    }

    private void ShowHint()
    {
        if (_day == null) return;
        Say(_day.Sealed ? "봉인됐어요. 이 날 일정은 더 이상 바꿀 수 없어요."
            : _day.Schedule == null && _blocks.Count == 0 ? "빈 칸을 드래그해 시간을 골라요. 저장하지 않으면 가장 최근 일정이 반복돼요."
            : "빈 칸을 드래그하면 추가, 색칠된 칸을 누르면 수정이에요." + (_dirty ? "  아직 저장하지 않았어요." : ""), Color.DimGray);
    }

    private void UpdateView()
    {
        var s = Current;
        _grid.Schedule = s;
        _grid.Editable = Editable;
        _locks.Text = _day == null ? "" : LockText(s);
        _copy.Enabled = _add.Enabled = Editable;
        _save.Enabled = Editable && (_dirty || _day!.Schedule == null);
    }

    private async Task<EditorReply> Ask(EditorRequest req)
    {
        _busy = true;
        UpdateView();
        var r = await _send(req);
        _busy = false;
        return r;
    }

    private async Task LoadDays()
    {
        Say("일정을 불러오는 중...", Color.DimGray);
        var r = await Ask(new EditorRequest { Op = "load" });
        if (IsDisposed) return;
        if (!r.Ok)
        {
            Say(r.Error ?? "불러오지 못했어요", AgentApp.ModeColor("LOCKED"));
            if (!r.LoginNeeded) return;
            using var login = new ReloginForm(_send, r.Email);
            if (login.ShowDialog(this) == DialogResult.OK) await LoadDays();
            return;
        }
        _data = r;
        _dates.Controls.Clear();
        foreach (var d in r.Days)
        {
            var b = new RadioButton
            {
                Appearance = Appearance.Button, AutoSize = true, AutoCheck = false, Tag = d, Padding = new Padding(6, 2, 6, 2),
                Text = DateLabel(d.Date) + (d.Sealed ? " 봉인" : ""),
            };
            b.Click += (_, _) => { if (d != _day && !_busy && DiscardOk()) Pick(d); };
            _dates.Controls.Add(b);
        }
        Pick(r.Days.FirstOrDefault(d => !d.Sealed) ?? r.Days[0]);
    }

    private void Pick(EditorDay d)
    {
        _day = d;
        _blocks = d.Schedule == null ? new List<Block>() : Policy.ValidBlocks(d.Schedule);
        _dirty = false;
        foreach (RadioButton b in _dates.Controls) b.Checked = b.Tag == d;
        UpdateView();
        ShowHint();
    }

    private bool DiscardOk() => !_dirty ||
        MessageBox.Show(this, "저장하지 않은 일정이 있어요. 버릴까요?", Text, MessageBoxButtons.YesNo, MessageBoxIcon.Question, MessageBoxDefaultButton.Button2) == DialogResult.Yes;

    private void Changed()
    {
        _dirty = true;
        UpdateView();
        ShowHint();
    }

    private void CopyToday()
    {
        if (_dirty && !DiscardOk()) return;
        _blocks = _data.Today == null ? new List<Block>() : Policy.ValidBlocks(_data.Today).Select(b => new Block
        {
            Id = NewId(), Title = b.Title, Start = b.Start, End = b.End, Type = b.Type, Phone = b.Phone, Pc = b.Pc,
        }).ToList();
        Changed();
    }

    public static string NewId() => Guid.NewGuid().ToString("N")[..8];

    private void EditBlock(Block? old, (int Start, int End)? range)
    {
        using var f = new BlockForm(old, range, RecentApps(pc: true), RecentApps(pc: false));
        var res = f.ShowDialog(this);
        if (res != DialogResult.OK && res != DialogResult.Abort) return;
        if (old != null) _blocks.Remove(old);
        if (res == DialogResult.OK)
        {
            var b = f.Result!;
            _blocks.Add(b);
            if (b.Pc is { Allowed: true }) _lastPcApps = b.Pc.Apps;
            if (b.Phone is { Allowed: true }) _lastPhoneApps = b.Phone.Apps;
        }
        Changed();
    }

    /// <summary>새 블록에 미리 넣을 허용 목록: 이번에 정한 목록 > 지금 고치는 날 > 가장 최근 일정</summary>
    private List<string> RecentApps(bool pc)
    {
        if ((pc ? _lastPcApps : _lastPhoneApps) is { } remembered) return remembered;
        var days = new List<IEnumerable<Block>> { _blocks };
        days.AddRange(_data.Days.Where(d => d.Schedule != null).OrderByDescending(d => d.Date, StringComparer.Ordinal).Select(d => (IEnumerable<Block>)d.Schedule!.Blocks));
        if (_data.Today != null) days.Add(_data.Today.Blocks);
        foreach (var blocks in days)
        {
            foreach (var b in blocks.OrderByDescending(b => Policy.ParseHm(b.Start) ?? 0))
            {
                var r = pc ? b.Pc : b.Phone;
                if (b.Type == "use" && r is { Allowed: true } && r.Apps.Count > 0) return r.Apps;
            }
        }
        return new List<string>();
    }

    private async Task Save()
    {
        var s = Current;
        if (Policy.Validate(s) is { } err)
        {
            Say(err, AgentApp.ModeColor("LOCKED"));
            return;
        }
        Say("저장하는 중...", Color.DimGray);
        var day = _day!;
        var r = await Ask(new EditorRequest { Op = "save", Schedule = s });
        if (IsDisposed) return;
        if (r.Ok)
        {
            day.Schedule = s;
            _dirty = false;
        }
        UpdateView();
        if (r.Ok)
        {
            Say("저장했어요", AgentApp.ModeColor("FREE"));
            using var done = new LockTimesForm(s);
            done.ShowDialog(this);
            return;
        }
        Say(r.Error ?? "저장하지 못했어요", AgentApp.ModeColor("LOCKED"));
        if (!r.LoginNeeded) return;
        using var login = new ReloginForm(_send, r.Email);
        if (login.ShowDialog(this) == DialogResult.OK) await Save();
    }

    protected override void OnFormClosing(FormClosingEventArgs e)
    {
        if (e.CloseReason == CloseReason.UserClosing && !DiscardOk()) e.Cancel = true;
        base.OnFormClosing(e);
    }
}
