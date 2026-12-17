using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Security.Principal;
using System.ServiceProcess;
using Microsoft.Win32;
using TrustTomorrow.Core;

namespace TrustTomorrow.Setup;

/// <summary>설치 창(일반 권한)이 관리자 권한 설치 작업에 넘기는 내용</summary>
public sealed class InstallJob
{
    public bool KeepConfig { get; set; }
    public string Email { get; set; } = "";
    public string Uid { get; set; } = "";
    public string RefreshToken { get; set; } = "";
    public string TargetUser { get; set; } = "";
    public bool SafeMode { get; set; }
    public string ResultPath { get; set; } = "";
    /// <summary>설치 창의 프로세스 ID (끄지 않도록)</summary>
    public int CallerPid { get; set; }
}

public sealed class InstallResult
{
    public bool Ok { get; set; }
    public string? Error { get; set; }
    public bool TargetIsAdmin { get; set; }
}

/// <summary>
/// 설치와 제거. 실행 파일 하나가 스스로를 Program Files에 복사하고 윈도우 서비스로 등록한다.
/// 이 클래스의 Run* 메서드는 관리자 권한으로 실행될 때만 쓴다.
/// </summary>
public static class Installer
{
    public const string ServiceName = "TrustTomorrow";
    public const string DisplayName = "TrustTomorrow (내일의 나)";
    private const string UninstallKey = @"SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall\TrustTomorrow";

    public static string InstallDir => Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles), "TrustTomorrow");
    public static string InstalledExe => Path.Combine(InstallDir, "TrustTomorrow.exe");
    private static string ShortcutPath => Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.CommonPrograms), "내일의 나.lnk");
    /// <summary>모든 사용자의 바탕화면(공용 바탕화면)에 두는 바로가기</summary>
    private static string DesktopShortcutPath => Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.CommonDesktopDirectory), "내일의 나.lnk");

    public static bool IsAdmin() => new WindowsPrincipal(WindowsIdentity.GetCurrent()).IsInRole(WindowsBuiltInRole.Administrator);

    public static bool IsInstalledCopy() =>
        string.Equals(Path.GetFullPath(Environment.ProcessPath ?? ""), Path.GetFullPath(InstalledExe), StringComparison.OrdinalIgnoreCase);

    public static bool ServiceExists() =>
        ServiceController.GetServices().Any(s => string.Equals(s.ServiceName, ServiceName, StringComparison.OrdinalIgnoreCase));

    public static string? InstalledVersion()
    {
        try
        {
            using var k = Registry.LocalMachine.OpenSubKey(UninstallKey);
            return k?.GetValue("DisplayVersion") as string;
        }
        catch { return null; }
    }

    /// <summary>관리자 권한으로 이 실행 파일을 다시 띄운다. 사용자가 거절하면 null</summary>
    public static Process? StartElevated(string args)
    {
        try
        {
            return Process.Start(new ProcessStartInfo(Environment.ProcessPath!, args) { UseShellExecute = true, Verb = "runas" });
        }
        catch (System.ComponentModel.Win32Exception e) when (e.NativeErrorCode == 1223)
        {
            return null; // 사용자가 권한 요청을 취소함
        }
    }

    private static string Run(string file, params string[] args)
    {
        var psi = new ProcessStartInfo(file) { UseShellExecute = false, CreateNoWindow = true, RedirectStandardOutput = true, RedirectStandardError = true };
        foreach (var a in args) psi.ArgumentList.Add(a);
        using var p = Process.Start(psi)!;
        var output = p.StandardOutput.ReadToEnd() + p.StandardError.ReadToEnd();
        p.WaitForExit();
        Log.Write($"{file} {string.Join(' ', args)} > {p.ExitCode}");
        return output;
    }

    private static void StopService()
    {
        if (!ServiceExists()) return;
        using var sc = new ServiceController(ServiceName);
        try
        {
            if (sc.Status != ServiceControllerStatus.Stopped)
            {
                sc.Stop();
                sc.WaitForStatus(ServiceControllerStatus.Stopped, TimeSpan.FromSeconds(20));
            }
        }
        catch (Exception e) { Log.Write("서비스 멈춤 실패: " + e.Message); }
    }

    /// <summary>다른 세션에서 돌고 있는 이 프로그램(트레이 앱, 옛 서비스)을 끈다</summary>
    private static void KillOthers(int keepPid = 0)
    {
        var me = Environment.ProcessId;
        foreach (var p in Process.GetProcessesByName("TrustTomorrow"))
        {
            using (p)
            {
                if (p.Id == me || p.Id == keepPid) continue;
                try { p.Kill(); p.WaitForExit(5000); } catch { /* 이미 종료 */ }
            }
        }
    }

    private static void PrepareDataDirs()
    {
        Directory.CreateDirectory(Paths.Root);
        Directory.CreateDirectory(Paths.StateDir);
        Directory.CreateDirectory(Paths.LogDir);
        // 관리자와 SYSTEM만 접근, state 폴더만 일반 사용자가 읽기 가능
        Run("icacls.exe", Paths.Root, "/inheritance:r", "/grant:r", "*S-1-5-18:(OI)(CI)F", "*S-1-5-32-544:(OI)(CI)F", "/T", "/Q");
        Run("icacls.exe", Paths.StateDir, "/grant", "*S-1-5-32-545:(OI)(CI)RX", "/T", "/Q");
    }

    private static void RegisterService(string exe)
    {
        var bin = $"\"{exe}\" --service";
        if (ServiceExists()) Run("sc.exe", "config", ServiceName, "binPath=", bin, "start=", "auto", "DisplayName=", DisplayName);
        else Run("sc.exe", "create", ServiceName, "binPath=", bin, "start=", "auto", "DisplayName=", DisplayName);
        Run("sc.exe", "description", ServiceName, "어제 정한 일정대로 PC 사용을 제한해요");
        Run("sc.exe", "failure", ServiceName, "reset=", "0", "actions=", "restart/3000/restart/3000/restart/3000");
        Run("sc.exe", "failureflag", ServiceName, "1");
        if (!ServiceExists()) throw new InvalidOperationException("서비스 등록에 실패했어요");
    }

    private static void SetSafeBoot(bool on)
    {
        foreach (var k in new[] { "Minimal", "Network" })
        {
            var path = $@"SYSTEM\CurrentControlSet\Control\SafeBoot\{k}\{ServiceName}";
            if (on)
            {
                using var key = Registry.LocalMachine.CreateSubKey(path);
                key.SetValue("", "Service");
            }
            else
            {
                Registry.LocalMachine.DeleteSubKeyTree(path, false);
            }
        }
    }

    private static void RegisterUninstall(string exe)
    {
        using var k = Registry.LocalMachine.CreateSubKey(UninstallKey);
        k.SetValue("DisplayName", "믿는다, 내일의 나");
        k.SetValue("DisplayVersion", AppInfo.Version);
        k.SetValue("Publisher", "TrustTomorrow");
        k.SetValue("DisplayIcon", exe);
        k.SetValue("InstallLocation", InstallDir);
        k.SetValue("UninstallString", $"\"{exe}\" --uninstall");
        k.SetValue("NoModify", 1, RegistryValueKind.DWord);
        k.SetValue("NoRepair", 1, RegistryValueKind.DWord);
        k.SetValue("EstimatedSize", (int)(new FileInfo(exe).Length / 1024), RegistryValueKind.DWord);
    }

    private static bool CreateShortcut(string exe, string path)
    {
        try
        {
            var shellType = Type.GetTypeFromProgID("WScript.Shell");
            if (shellType == null) return false;
            dynamic shell = Activator.CreateInstance(shellType)!;
            dynamic lnk = shell.CreateShortcut(path);
            lnk.TargetPath = exe;
            lnk.WorkingDirectory = InstallDir;
            lnk.Description = "오늘 일정과 상태 보기";
            lnk.IconLocation = exe + ",0";
            lnk.Save();
            Marshal.FinalReleaseComObject(lnk);
            Marshal.FinalReleaseComObject(shell);
            return true;
        }
        catch (Exception e)
        {
            Log.Write("바로가기 만들기 실패: " + e.Message);
            return false;
        }
    }

    /// <summary>바탕화면 바로가기는 처음 설치할 때 한 번만 만든다. 지운 사람에게 업데이트할 때마다 다시 생기지 않게</summary>
    private static void CreateDesktopShortcutOnce(string exe)
    {
        using var k = Registry.LocalMachine.CreateSubKey(UninstallKey);
        if (k.GetValue("DesktopShortcut") != null) return;
        if (CreateShortcut(exe, DesktopShortcutPath)) k.SetValue("DesktopShortcut", 1, RegistryValueKind.DWord);
    }

    private static void StartService()
    {
        using var sc = new ServiceController(ServiceName);
        sc.Refresh();
        if (sc.Status != ServiceControllerStatus.Running)
        {
            sc.Start();
            sc.WaitForStatus(ServiceControllerStatus.Running, TimeSpan.FromSeconds(20));
        }
    }

    /// <summary>관리자 권한으로 실행되는 설치 작업. 결과는 job.ResultPath에 쓴다</summary>
    public static int RunInstall(string jobPath)
    {
        var job = JsonFile.Read<InstallJob>(jobPath);
        try { File.Delete(jobPath); } catch { /* 무시 */ }
        if (job == null) return 2;
        var result = new InstallResult();
        try
        {
            if (!IsAdmin()) throw new InvalidOperationException("관리자 권한이 없어요");
            Log.Write($"설치 시작: 버전 {AppInfo.Version}, 대상 {job.TargetUser}");
            StopService();
            KillOthers(job.CallerPid);

            Directory.CreateDirectory(InstallDir);
            var exe = InstalledExe;
            var src = Path.GetFullPath(Environment.ProcessPath!);
            if (!string.Equals(src, Path.GetFullPath(exe), StringComparison.OrdinalIgnoreCase))
            {
                for (var i = 0; ; i++)
                {
                    try { File.Copy(src, exe, true); break; }
                    catch (IOException) when (i < 10) { Thread.Sleep(500); } // 끄는 중인 프로그램이 파일을 잡고 있을 때
                }
            }
            // 인터넷에서 받은 파일 표시를 지워서, 시작 메뉴로 열 때마다 보안 경고가 뜨지 않게 한다
            try { File.Delete(exe + ":Zone.Identifier"); } catch { /* 표시가 없거나 지원 안 함 */ }

            PrepareDataDirs();
            if (job.KeepConfig)
            {
                if (!File.Exists(Paths.Config)) throw new InvalidOperationException("기존 설정이 없어요. 로그인해서 설치해 주세요");
            }
            else
            {
                var old = JsonFile.Read<AppConfig>(Paths.Config);
                JsonFile.Write(Paths.Config, new AppConfig
                {
                    Email = job.Email,
                    Uid = job.Uid,
                    RefreshToken = job.RefreshToken,
                    TargetUser = job.TargetUser,
                    ServerUrl = old?.ServerUrl,
                    ServerKey = old?.ServerKey,
                });
                SetSafeBoot(job.SafeMode);
            }

            RegisterService(exe);
            RegisterUninstall(exe);
            CreateShortcut(exe, ShortcutPath);
            CreateDesktopShortcutOnce(exe);
            StartService();
            var target = job.KeepConfig ? JsonFile.Read<AppConfig>(Paths.Config)?.TargetUser ?? "" : job.TargetUser;
            result.TargetIsAdmin = Accounts.IsAdmin(target);
            result.Ok = true;
            Log.Write("설치 완료");
        }
        catch (Exception e)
        {
            result.Error = e.Message;
            Log.Write("설치 실패: " + e);
        }
        try { JsonFile.Write(job.ResultPath, result); } catch { /* 결과 파일 실패는 종료 코드로 대신 */ }
        return result.Ok ? 0 : 1;
    }

    /// <summary>제거. 관리자 권한이 필요하다 (평소 계정이 표준 사용자면 가족의 관리자 비밀번호가 필요)</summary>
    public static int RunUninstall()
    {
        if (!IsAdmin())
        {
            StartElevated("--uninstall");
            return 0;
        }
        var ok = MessageBox.Show("이 PC에서 '믿는다, 내일의 나'를 지울까요?\n지우면 PC 사용 제한이 풀려요.", "내일의 나 제거",
            MessageBoxButtons.YesNo, MessageBoxIcon.Question);
        if (ok != DialogResult.Yes) return 0;
        try
        {
            StopService();
            Run("sc.exe", "delete", ServiceName);
            KillOthers();
            SetSafeBoot(false);
            Registry.LocalMachine.DeleteSubKeyTree(UninstallKey, false);
            try { File.Delete(ShortcutPath); } catch { /* 무시 */ }
            try { File.Delete(DesktopShortcutPath); } catch { /* 무시 */ }
            var wipe = MessageBox.Show("설정과 기록(C:\\ProgramData\\TrustTomorrow)도 지울까요?", "내일의 나 제거",
                MessageBoxButtons.YesNo, MessageBoxIcon.Question);
            if (wipe == DialogResult.Yes)
            {
                try { Directory.Delete(Paths.Root, true); } catch (Exception e) { Log.Write("데이터 삭제 실패: " + e.Message); }
            }
            // 실행 중인 자기 자신은 바로 못 지우므로, 몇 초 뒤 지우도록 맡긴다
            Process.Start(new ProcessStartInfo("cmd.exe", $"/c ping -n 4 127.0.0.1 > nul & rmdir /s /q \"{InstallDir}\"")
            { UseShellExecute = false, CreateNoWindow = true });
            MessageBox.Show("지웠어요.", "내일의 나 제거", MessageBoxButtons.OK, MessageBoxIcon.Information);
            return 0;
        }
        catch (Exception e)
        {
            MessageBox.Show("지우는 중 문제가 생겼어요: " + e.Message, "내일의 나 제거", MessageBoxButtons.OK, MessageBoxIcon.Error);
            return 1;
        }
    }
}

/// <summary>윈도우 사용자 계정 확인</summary>
public static class Accounts
{
    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    private struct LOCALGROUP_USERS_INFO_0
    {
        [MarshalAs(UnmanagedType.LPWStr)] public string Name;
    }

    [DllImport("netapi32.dll", CharSet = CharSet.Unicode)]
    private static extern int NetUserGetLocalGroups(string? server, string user, int level, int flags, out IntPtr buf,
        int prefMaxLen, out int entriesRead, out int totalEntries);

    [DllImport("netapi32.dll")]
    private static extern int NetApiBufferFree(IntPtr buf);

    /// <summary>이 계정이 관리자 그룹에 속하는지</summary>
    public static bool IsAdmin(string user)
    {
        if (string.IsNullOrWhiteSpace(user)) return false;
        try
        {
            var adminName = new SecurityIdentifier(WellKnownSidType.BuiltinAdministratorsSid, null).Translate(typeof(NTAccount)).Value;
            adminName = adminName[(adminName.LastIndexOf('\\') + 1)..];
            if (NetUserGetLocalGroups(null, user, 0, 1, out var buf, -1, out var read, out _) != 0) return false;
            try
            {
                var size = Marshal.SizeOf<LOCALGROUP_USERS_INFO_0>();
                for (var i = 0; i < read; i++)
                {
                    var g = Marshal.PtrToStructure<LOCALGROUP_USERS_INFO_0>(buf + i * size);
                    if (string.Equals(g.Name, adminName, StringComparison.OrdinalIgnoreCase)) return true;
                }
            }
            finally
            {
                NetApiBufferFree(buf);
            }
        }
        catch { /* 확인 실패는 관리자 아님으로 */ }
        return false;
    }
}
