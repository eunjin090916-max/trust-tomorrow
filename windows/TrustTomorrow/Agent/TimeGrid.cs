using System.Drawing;
using System.Drawing.Text;
using TrustTomorrow.Core;

namespace TrustTomorrow.Agent;

/// <summary>하루 시간표. 한 시간이 한 줄이고 5분짜리 칸이 12개다(폰은 10분, 6칸). 빈 칸을 드래그하면 시간이 골라지고, 블록을 누르면 수정한다.</summary>
public sealed class TimeGrid : Control
{
    public const int Step = 5;
    private static readonly Color Navy = Color.FromArgb(31, 42, 68);
    private static readonly Color Amber = Color.FromArgb(232, 163, 61);

    private DaySchedule _schedule = new();
    private int? _anchor;
    private Block? _pressed;
    private (int Start, int End)? _sel;

    public event Action<(int Start, int End)?>? Preview;
    public event Action<(int Start, int End)>? Selected;
    public event Action<Block>? BlockClicked;

    public TimeGrid()
    {
        SetStyle(ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer | ControlStyles.UserPaint | ControlStyles.ResizeRedraw, true);
        AccessibleName = "시간표";
        BackColor = Color.White;
        Font = new Font("Malgun Gothic", 8.5f);
    }

    public bool Editable { get; set; }

    public DaySchedule Schedule
    {
        get => _schedule;
        set { _schedule = value; Invalidate(); }
    }

    public static Color TypeColor(string type) => type switch
    {
        "offline" => AgentApp.ModeColor("LOCKED"),
        "use" => AgentApp.ModeColor("LIMITED"),
        _ => AgentApp.ModeColor("FREE"),
    };

    private float Dpi => DeviceDpi / 96f;
    private float GridLeft => 46 * Dpi;
    private float GridTop => 22 * Dpi;
    private float GridWidth => Math.Max(1, Width - GridLeft - 8 * Dpi);
    private float RowHeight => Math.Max(1, (Height - GridTop - 2) / 24f);

    /// <summary>화면 좌표에 있는 시각(분). 시간표 밖이면 가장 가까운 칸</summary>
    private int MinuteAt(Point p)
    {
        var row = Math.Clamp((int)Math.Floor((p.Y - GridTop) / RowHeight), 0, 23);
        var min = Math.Clamp((int)Math.Floor((p.X - GridLeft) / GridWidth * 60), 0, 59);
        return row * 60 + min;
    }

    private bool InGrid(Point p) => p.X >= GridLeft && p.Y >= GridTop;

    protected override void OnMouseDown(MouseEventArgs e)
    {
        base.OnMouseDown(e);
        if (e.Button != MouseButtons.Left || !Editable || !InGrid(e.Location)) return;
        var m = MinuteAt(e.Location);
        _pressed = Policy.BlockAt(_schedule, m);
        if (_pressed != null) return;
        _anchor = m;
        SetSelection(Policy.SelectRange(_schedule, m, m, Step));
    }

    protected override void OnMouseMove(MouseEventArgs e)
    {
        base.OnMouseMove(e);
        if (_anchor is int a) SetSelection(Policy.SelectRange(_schedule, a, MinuteAt(e.Location), Step));
        else Cursor = Editable && InGrid(e.Location) ? (Policy.BlockAt(_schedule, MinuteAt(e.Location)) != null ? Cursors.Hand : Cursors.Cross) : Cursors.Default;
    }

    protected override void OnMouseUp(MouseEventArgs e)
    {
        base.OnMouseUp(e);
        if (e.Button != MouseButtons.Left) return;
        var pressed = _pressed;
        var done = _anchor != null ? _sel : null;
        Cancel();
        if (pressed != null && InGrid(e.Location) && Policy.BlockAt(_schedule, MinuteAt(e.Location)) == pressed) BlockClicked?.Invoke(pressed);
        else if (done is { } r) Selected?.Invoke(r);
    }

    protected override void OnMouseCaptureChanged(EventArgs e)
    {
        base.OnMouseCaptureChanged(e);
        if (!Capture && MouseButtons == MouseButtons.None) return; // 단추를 놓은 것은 OnMouseUp이 처리한다
        if (!Capture) Cancel();
    }

    private void Cancel()
    {
        _anchor = null;
        _pressed = null;
        SetSelection(null);
    }

    private void SetSelection((int Start, int End)? r)
    {
        if (_sel == r) return;
        _sel = r;
        Preview?.Invoke(r);
        Invalidate();
    }

    /// <summary>시간 범위를 줄마다 잘라 사각형으로 만든다</summary>
    private List<RectangleF> Segments(int st, int en)
    {
        var list = new List<RectangleF>();
        for (var r = st / 60; r <= (en - 1) / 60; r++)
        {
            int a = Math.Max(st - r * 60, 0), z = Math.Min(en - r * 60, 60);
            list.Add(new RectangleF(GridLeft + GridWidth * a / 60, GridTop + RowHeight * r, GridWidth * (z - a) / 60, RowHeight));
        }
        return list;
    }

    protected override void OnPaint(PaintEventArgs e)
    {
        var g = e.Graphics;
        g.TextRenderingHint = TextRenderingHint.ClearTypeGridFit;
        var blocks = Policy.ValidBlocks(_schedule)
            .Select(b => (Block: b, Parts: Segments(Policy.ParseHm(b.Start)!.Value, Policy.ParseHm(b.End)!.Value))).ToList();
        foreach (var (b, parts) in blocks)
        {
            using var brush = new SolidBrush(Color.FromArgb(205, TypeColor(b.Type)));
            foreach (var p in parts) g.FillRectangle(brush, p);
        }
        if (_sel is { } s)
        {
            using var brush = new SolidBrush(Amber);
            foreach (var p in Segments(s.Start, s.End)) g.FillRectangle(brush, p);
        }

        using var thin = new Pen(Color.FromArgb(34, Navy));
        using var mid = new Pen(Color.FromArgb(90, Navy));
        using var bold = new Pen(Color.FromArgb(150, Navy), 1.5f * Dpi);
        using var text = new SolidBrush(Color.FromArgb(170, Navy));
        using var right = new StringFormat { Alignment = StringAlignment.Far, LineAlignment = StringAlignment.Center };
        for (var c = 0; c <= 60 / Step; c++)
        {
            var x = GridLeft + GridWidth * c * Step / 60;
            g.DrawLine(c % 3 == 0 ? mid : thin, x, GridTop, x, GridTop + RowHeight * 24);
            if (c < 60 / Step) g.DrawString($":{c * Step:00}", Font, text, x, 2 * Dpi);
        }
        for (var h = 0; h <= 24; h++)
        {
            var y = GridTop + RowHeight * h;
            g.DrawLine(h % 6 == 0 ? bold : mid, GridLeft, y, GridLeft + GridWidth, y);
            if (h < 24) g.DrawString($"{h:00}시", Font, text, new RectangleF(0, y, GridLeft - 4 * Dpi, RowHeight), right);
        }

        // 제목은 처음 두 줄 가운데 넓은 쪽에 쓴다
        using var left = new StringFormat(StringFormatFlags.NoWrap) { LineAlignment = StringAlignment.Center, Trimming = StringTrimming.EllipsisCharacter };
        using var titleFont = new Font(Font, FontStyle.Bold);
        foreach (var (b, parts) in blocks)
        {
            var p = parts.Take(2).MaxBy(x => x.Width);
            if (p.Width < 24 * Dpi) continue;
            p.Inflate(-3 * Dpi, 0);
            g.DrawString(b.Title.Length > 0 ? b.Title : Policy.TypeLabel(b.Type), titleFont, Brushes.White, p, left);
        }
    }
}
