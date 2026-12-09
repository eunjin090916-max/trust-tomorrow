using System.Diagnostics;
using System.Runtime.InteropServices;

namespace TrustTomorrow.Service;

public sealed record SessionInfo(int Id, string User, bool Active);

/// <summary>윈도우 로그인 세션 다루기 (SYSTEM 권한 서비스에서만 동작)</summary>
public static class Sessions
{
    private static readonly IntPtr Server = IntPtr.Zero;

    private enum ConnectState { Active = 0, Connected, ConnectQuery, Shadow, Disconnected, Idle, Listen, Reset, Down, Init }

    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    private struct WTS_SESSION_INFO
    {
        public int SessionId;
        [MarshalAs(UnmanagedType.LPWStr)] public string WinStationName;
        public ConnectState State;
    }

    [DllImport("wtsapi32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
    private static extern bool WTSEnumerateSessionsW(IntPtr server, int reserved, int version, out IntPtr info, out int count);

    [DllImport("wtsapi32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
    private static extern bool WTSQuerySessionInformationW(IntPtr server, int sessionId, int infoClass, out IntPtr buffer, out int bytes);

    [DllImport("wtsapi32.dll")]
    private static extern void WTSFreeMemory(IntPtr memory);

    [DllImport("wtsapi32.dll", SetLastError = true)]
    private static extern bool WTSLogoffSession(IntPtr server, int sessionId, bool wait);

    [DllImport("wtsapi32.dll", SetLastError = true)]
    private static extern bool WTSQueryUserToken(int sessionId, out IntPtr token);

    [DllImport("userenv.dll", SetLastError = true)]
    private static extern bool CreateEnvironmentBlock(out IntPtr env, IntPtr token, bool inherit);

    [DllImport("userenv.dll", SetLastError = true)]
    private static extern bool DestroyEnvironmentBlock(IntPtr env);

    [DllImport("kernel32.dll", SetLastError = true)]
    private static extern bool CloseHandle(IntPtr handle);

    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    private struct STARTUPINFO
    {
        public int cb;
        public string? lpReserved;
        public string? lpDesktop;
        public string? lpTitle;
        public int dwX, dwY, dwXSize, dwYSize, dwXCountChars, dwYCountChars, dwFillAttribute, dwFlags;
        public short wShowWindow, cbReserved2;
        public IntPtr lpReserved2, hStdInput, hStdOutput, hStdError;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct PROCESS_INFORMATION
    {
        public IntPtr hProcess, hThread;
        public int dwProcessId, dwThreadId;
    }

    [DllImport("advapi32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
    private static extern bool CreateProcessAsUserW(IntPtr token, string? app, string cmdLine, IntPtr procAttr, IntPtr threadAttr,
        bool inherit, int flags, IntPtr env, string? dir, ref STARTUPINFO si, out PROCESS_INFORMATION pi);

    private const int WTSUserName = 5;
    private const int CREATE_UNICODE_ENVIRONMENT = 0x400;

    private static string QueryString(int sessionId, int cls)
    {
        if (!WTSQuerySessionInformationW(Server, sessionId, cls, out var buf, out _)) return "";
        try { return Marshal.PtrToStringUni(buf) ?? ""; }
        finally { WTSFreeMemory(buf); }
    }

    public static List<SessionInfo> List()
    {
        var result = new List<SessionInfo>();
        if (!WTSEnumerateSessionsW(Server, 0, 1, out var info, out var count)) return result;
        try
        {
            var size = Marshal.SizeOf<WTS_SESSION_INFO>();
            for (var i = 0; i < count; i++)
            {
                var s = Marshal.PtrToStructure<WTS_SESSION_INFO>(info + i * size);
                if (s.SessionId == 0) continue;
                var user = QueryString(s.SessionId, WTSUserName);
                if (user.Length == 0) continue;
                result.Add(new SessionInfo(s.SessionId, user, s.State == ConnectState.Active));
            }
        }
        finally
        {
            WTSFreeMemory(info);
        }
        return result;
    }

    public static SessionInfo? FindActive(string user) =>
        List().FirstOrDefault(s => s.Active && string.Equals(s.User, user, StringComparison.OrdinalIgnoreCase));

    public static bool Logoff(int sessionId) => WTSLogoffSession(Server, sessionId, false);

    /// <summary>잠금 화면이 떠 있으면 LogonUI.exe가 그 세션에서 돈다</summary>
    public static bool IsLocked(int sessionId) => ProcessInSession("LogonUI", sessionId);

    public static bool ProcessInSession(string name, int sessionId)
    {
        foreach (var p in Process.GetProcessesByName(name))
        {
            using (p)
            {
                try { if (p.SessionId == sessionId) return true; }
                catch { /* 종료 중인 프로세스 */ }
            }
        }
        return false;
    }

    /// <summary>사용자 세션 안에서 프로그램 실행 (트레이 앱 띄우기)</summary>
    public static bool LaunchInSession(int sessionId, string exe, string args)
    {
        if (!WTSQueryUserToken(sessionId, out var token)) return false;
        var env = IntPtr.Zero;
        try
        {
            CreateEnvironmentBlock(out env, token, false);
            var si = new STARTUPINFO { cb = Marshal.SizeOf<STARTUPINFO>(), lpDesktop = @"winsta0\default" };
            var ok = CreateProcessAsUserW(token, null, $"\"{exe}\" {args}", IntPtr.Zero, IntPtr.Zero, false,
                CREATE_UNICODE_ENVIRONMENT, env, Path.GetDirectoryName(exe), ref si, out var pi);
            if (ok)
            {
                CloseHandle(pi.hThread);
                CloseHandle(pi.hProcess);
            }
            return ok;
        }
        finally
        {
            if (env != IntPtr.Zero) DestroyEnvironmentBlock(env);
            CloseHandle(token);
        }
    }
}
