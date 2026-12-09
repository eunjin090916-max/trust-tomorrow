using Microsoft.Extensions.DependencyInjection;
using Microsoft.Extensions.Hosting;
using TrustTomorrow.Agent;
using TrustTomorrow.Service;
using TrustTomorrow.Setup;

namespace TrustTomorrow;

/// <summary>
/// 실행 파일 하나로 모든 역할을 한다.
///   (인자 없음, 설치 전)  : 설치 창
///   (인자 없음, 설치 후)  : 오늘 일정과 상태 창
///   --service            : 윈도우 서비스 (SYSTEM 권한, 판정과 로그아웃)
///   --agent              : 트레이 앱 (서비스가 사용자 화면에 띄운다)
///   --install-run 파일    : 관리자 권한 설치 작업 (설치 창이 띄운다)
///   --uninstall          : 제거 (윈도우 '앱 제거'에서 실행)
/// </summary>
internal static class Program
{
    [STAThread]
    private static int Main(string[] args)
    {
        if (args.Contains("--service"))
        {
            var builder = Host.CreateApplicationBuilder();
            builder.Services.AddWindowsService(o => o.ServiceName = Installer.ServiceName);
            builder.Services.AddHostedService<GuardWorker>();
            builder.Build().Run();
            return 0;
        }
        var i = Array.IndexOf(args, "--install-run");
        if (i >= 0 && i + 1 < args.Length) return Installer.RunInstall(args[i + 1]);
        if (args.Contains("--uninstall"))
        {
            Application.EnableVisualStyles();
            return Installer.RunUninstall();
        }
        if (args.Contains("--agent"))
        {
            AgentApp.Run(showStatus: false);
            return 0;
        }
        if (Installer.IsInstalledCopy()) AgentApp.Run(showStatus: true);
        else SetupApp.Run();
        return 0;
    }
}
