using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Text;
using TrustTomorrow.Core;

namespace TrustTomorrow.Agent;

/// <summary>작업 표시줄에 보이는 창(=사용자가 쓰는 프로그램) 찾기</summary>
public static class NativeWindows
{
    private delegate bool EnumProc(IntPtr hwnd, IntPtr lParam);

    [DllImport("user32.dll")] private static extern bool EnumWindows(EnumProc proc, IntPtr lParam);
    [DllImport("user32.dll")] private static extern bool IsWindowVisible(IntPtr hwnd);
    [DllImport("user32.dll")] private static extern int GetWindowTextLengthW(IntPtr hwnd);
    [DllImport("user32.dll")] private static extern IntPtr GetWindow(IntPtr hwnd, uint cmd);
    [DllImport("user32.dll")] private static extern int GetWindowLongW(IntPtr hwnd, int index);
    [DllImport("user32.dll")] private static extern uint GetWindowThreadProcessId(IntPtr hwnd, out int pid);
    [DllImport("user32.dll")] public static extern bool PostMessageW(IntPtr hwnd, uint msg, IntPtr w, IntPtr l);
    [DllImport("dwmapi.dll")] private static extern int DwmGetWindowAttribute(IntPtr hwnd, int attr, out int value, int size);

    private const uint GW_OWNER = 4;
    private const int GWL_EXSTYLE = -20;
    private const int WS_EX_TOOLWINDOW = 0x80;
    private const int DWMWA_CLOAKED = 14;
    public const uint WM_CLOSE = 0x10;

    public static List<(IntPtr Hwnd, int Pid)> AppWindows()
    {
        var list = new List<(IntPtr, int)>();
        EnumWindows((h, _) =>
        {
            if (!IsWindowVisible(h) || GetWindowTextLengthW(h) == 0) return true;
            if (GetWindow(h, GW_OWNER) != IntPtr.Zero) return true;
            if ((GetWindowLongW(h, GWL_EXSTYLE) & WS_EX_TOOLWINDOW) != 0) return true;
            if (DwmGetWindowAttribute(h, DWMWA_CLOAKED, out var cloaked, 4) == 0 && cloaked != 0) return true;
            GetWindowThreadProcessId(h, out var pid);
            list.Add((h, pid));
            return true;
        }, IntPtr.Zero);
        return list;
    }
}

/// <summary>제한 시간에 허용 목록 밖의 프로그램을 닫는다 (먼저 정상 종료 요청, 5초 뒤 강제 종료)</summary>
public sealed class AppEnforcer
{
    /// <summary>윈도우 자체 화면이라 닫으면 안 되는 것들</summary>
    private static readonly HashSet<string> Exempt = new(StringComparer.OrdinalIgnoreCase)
    {
        "trusttomorrow", "explorer", "shellexperiencehost", "startmenuexperiencehost", "searchhost", "searchapp",
        "searchui", "textinputhost", "lockapp", "logonui", "dwm", "ctfmon", "taskmgr", "securityhealthsystray",
        "shellhost", "sihost", "widgets", "systemsettings", "openwith", "pickerhost",
        "consent", "credentialuibroker", "userAccountControlSettings", "rundll32", "dllhost",
    };

    private readonly Dictionary<int, DateTime> _asked = new();

    public List<string> Enforce(IReadOnlyCollection<string> allowed)
    {
        var allow = allowed.Select(Policy.NormalizeApp).ToHashSet(StringComparer.OrdinalIgnoreCase);
        var closed = new List<string>();
        var seen = new HashSet<int>();
        var me = Environment.ProcessId;
        foreach (var (hwnd, pid) in NativeWindows.AppWindows())
        {
            if (pid == me || pid == 0) continue;
            string name;
            try
            {
                using var p = Process.GetProcessById(pid);
                name = Policy.NormalizeApp(p.ProcessName);
            }
            catch { continue; }
            if (Exempt.Contains(name) || allow.Contains(name)) continue;
            seen.Add(pid);
            if (!_asked.TryGetValue(pid, out var t))
            {
                _asked[pid] = DateTime.UtcNow;
                NativeWindows.PostMessageW(hwnd, NativeWindows.WM_CLOSE, IntPtr.Zero, IntPtr.Zero);
                closed.Add(name);
            }
            else if (DateTime.UtcNow - t > TimeSpan.FromSeconds(5))
            {
                try { using var p = Process.GetProcessById(pid); p.Kill(); } catch { /* 이미 종료 */ }
                _asked.Remove(pid);
            }
        }
        foreach (var pid in _asked.Keys.Where(k => !seen.Contains(k)).ToList()) _asked.Remove(pid);
        return closed.Distinct().ToList();
    }
}
