using System.Drawing;
using TrustTomorrow.Agent;
using TrustTomorrow.Core;

namespace TrustTomorrow.Setup;

public static class SetupApp
{
    public static void Run()
    {
        Application.EnableVisualStyles();
        Application.SetHighDpiMode(HighDpiMode.PerMonitorV2);
        Application.SetCompatibleTextRenderingDefault(false);
        Application.Run(new SetupForm());
    }
}

/// <summary>
/// 설치 창. 일반 권한으로 로그인까지 하고, 실제 설치는 관리자 권한으로 자기 자신을 다시 띄워서 한다.
/// </summary>
public sealed class SetupForm : Form
{
    private readonly bool _installed;
    private readonly CheckBox _relogin = new() { Text = "계정을 다시 로그인해요", AutoSize = true };
    private readonly TextBox _email = new() { Width = 360 };
    private readonly TextBox _password = new() { Width = 360, UseSystemPasswordChar = true };
    private readonly CheckBox _signUp = new() { Text = "처음이라 여기서 새로 가입해요 (폰 앱에서 가입했다면 체크하지 마세요)", AutoSize = true };
    private readonly TextBox _target = new() { Width = 200, Text = Environment.UserName };
    private readonly CheckBox _safe = new() { Text = "안전 모드에서도 보호해요 (며칠 써 보고 문제가 없을 때 켜기를 권해요)", AutoSize = true };
    private readonly Label _status = new() { AutoSize = true, MaximumSize = new Size(470, 0), ForeColor = Color.DimGray };
    private readonly Button _install = new() { Text = "설치", Width = 110, Height = 34 };
    private readonly Button _close = new() { Text = "닫기", Width = 110, Height = 34 };
    private readonly Panel _accountPanel;

    public SetupForm()
    {
        Text = "믿는다, 내일의 나 — PC 설치";
        Font = AgentApp.UiFont;
        FormBorderStyle = FormBorderStyle.FixedDialog;
        MaximizeBox = false;
        StartPosition = FormStartPosition.CenterScreen;
        AutoSize = true;
        AutoSizeMode = AutoSizeMode.GrowAndShrink;
        Padding = new Padding(20);
        try { Icon = Icon.ExtractAssociatedIcon(Environment.ProcessPath!); } catch { /* 기본 아이콘 */ }

        _installed = Installer.ServiceExists();

        var flow = new FlowLayoutPanel
        {
            FlowDirection = FlowDirection.TopDown, WrapContents = false, AutoSize = true,
            AutoSizeMode = AutoSizeMode.GrowAndShrink, Dock = DockStyle.Fill,
        };
        Label L(string t, Font? f = null, Color? c = null, int top = 0) => new()
        {
            Text = t, AutoSize = true, MaximumSize = new Size(470, 0), Font = f ?? AgentApp.UiFont,
            ForeColor = c ?? Color.Black, Margin = new Padding(0, top, 0, 4),
        };

        flow.Controls.Add(L("믿는다, 내일의 나", new Font("Malgun Gothic", 16f, FontStyle.Bold), Color.FromArgb(31, 42, 68)));
        flow.Controls.Add(L($"PC 설치  (버전 {AppInfo.Version})", c: Color.DimGray));
        flow.Controls.Add(L("폰 앱과 같은 계정으로 로그인하면, 폰에서 짠 일정이 이 PC에도 그대로 적용돼요. " +
                               "일정은 폰과 PC 어느 쪽에서나 짤 수 있어요.", top: 8));

        if (_installed)
        {
            var v = Installer.InstalledVersion() ?? "?";
            flow.Controls.Add(L($"이 PC에는 이미 버전 {v}이 설치돼 있어요. [설치]를 누르면 이 파일의 버전으로 바뀌고, 계정과 설정은 그대로 남아요.",
                c: Color.FromArgb(47, 109, 179), top: 8));
            flow.Controls.Add(_relogin);
            _relogin.CheckedChanged += (_, _) => UpdateEnabled();
        }

        _accountPanel = new FlowLayoutPanel
        {
            FlowDirection = FlowDirection.TopDown, WrapContents = false, AutoSize = true,
            AutoSizeMode = AutoSizeMode.GrowAndShrink, Margin = new Padding(0, 10, 0, 0),
        };
        _accountPanel.Controls.Add(L("이메일"));
        _accountPanel.Controls.Add(_email);
        _accountPanel.Controls.Add(L("비밀번호", top: 6));
        _accountPanel.Controls.Add(_password);
        _accountPanel.Controls.Add(_signUp);
        _accountPanel.Controls.Add(L("제한할 윈도우 계정", top: 10));
        _accountPanel.Controls.Add(_target);
        _accountPanel.Controls.Add(L("평소 쓰는 계정 이름이에요. 보통 그대로 두면 돼요.", c: Color.DimGray));
        _accountPanel.Controls.Add(_safe);
        flow.Controls.Add(_accountPanel);

        _status.Margin = new Padding(0, 12, 0, 8);
        flow.Controls.Add(_status);

        var buttons = new FlowLayoutPanel { FlowDirection = FlowDirection.LeftToRight, AutoSize = true, Margin = new Padding(0, 4, 0, 0) };
        buttons.Controls.Add(_install);
        buttons.Controls.Add(_close);
        flow.Controls.Add(buttons);
        Controls.Add(flow);

        AcceptButton = _install;
        _install.Click += async (_, _) => await InstallAsync();
        _close.Click += (_, _) => Close();
        UpdateEnabled();
    }

    private bool KeepConfig => _installed && !_relogin.Checked;

    private void UpdateEnabled()
    {
        _accountPanel.Enabled = !KeepConfig;
    }

    private void Status(string text, Color color)
    {
        _status.Text = text;
        _status.ForeColor = color;
    }

    private async Task InstallAsync()
    {
        _install.Enabled = false;
        _close.Enabled = false;
        try
        {
            var job = new InstallJob
            {
                KeepConfig = KeepConfig,
                TargetUser = _target.Text.Trim(),
                SafeMode = _safe.Checked,
                CallerPid = Environment.ProcessId,
            };
            if (!job.KeepConfig)
            {
                var email = _email.Text.Trim();
                var pw = _password.Text;
                if (!email.Contains('@') || pw.Length < 6)
                {
                    Status("이메일과 6자 이상의 비밀번호를 넣어 주세요.", Color.Firebrick);
                    return;
                }
                if (job.TargetUser.Length == 0)
                {
                    Status("제한할 윈도우 계정 이름을 넣어 주세요.", Color.Firebrick);
                    return;
                }
                Status("로그인 중...", Color.DimGray);
                var api = new SupabaseClient(AppInfo.SupabaseUrl, AppInfo.SupabaseKey);
                AuthSession? s;
                try
                {
                    s = _signUp.Checked ? await api.SignUp(email, pw) : await api.SignIn(email, pw);
                }
                catch (Exception e)
                {
                    Status(SupabaseClient.Friendly(e), Color.Firebrick);
                    return;
                }
                if (s == null)
                {
                    Status("가입 확인 메일을 보냈어요. 메일의 링크를 누른 뒤, '새로 가입' 체크를 끄고 [설치]를 다시 눌러 주세요.", Color.FromArgb(47, 109, 179));
                    return;
                }
                job.Email = email;
                job.Uid = s.Uid;
                job.RefreshToken = s.RefreshToken;
            }

            var tmp = Path.GetTempPath();
            var jobPath = Path.Combine(tmp, $"tt-install-{Guid.NewGuid():N}.json");
            job.ResultPath = Path.Combine(tmp, $"tt-result-{Guid.NewGuid():N}.json");
            JsonFile.Write(jobPath, job);

            Status("관리자 권한을 요청해요. 창이 뜨면 '예'를 누르거나 관리자 비밀번호를 넣어 주세요.", Color.DimGray);
            using var p = Installer.StartElevated($"--install-run \"{jobPath}\"");
            if (p == null)
            {
                try { File.Delete(jobPath); } catch { /* 무시 */ }
                Status("관리자 권한이 있어야 설치할 수 있어요. 다시 [설치]를 눌러 주세요.", Color.Firebrick);
                return;
            }
            Status("설치하는 중...", Color.DimGray);
            await p.WaitForExitAsync();
            var result = JsonFile.Read<InstallResult>(job.ResultPath);
            try { File.Delete(job.ResultPath); } catch { /* 무시 */ }

            if (result is { Ok: true })
            {
                var msg = "설치했어요. 바탕화면이나 시작 메뉴의 '내일의 나'로 상태 창을 열 수 있어요. 잠시 뒤 작업 표시줄 오른쪽에 동그란 시계 아이콘이 떠요.\n" +
                          "초록 = 자유, 파랑 = 정한 만큼 사용, 빨강 = 잠금";
                if (result.TargetIsAdmin)
                {
                    msg += "\n\n주의: 이 계정은 관리자라서 보호를 끌 수 있어요. 제대로 쓰려면\n" +
                           "1. 설정 > 계정 > 기타 사용자에서 관리자용 계정을 하나 만들고 비밀번호는 가족에게 맡겨 주세요.\n" +
                           "2. 같은 화면에서 평소 계정의 유형을 '표준 사용자'로 바꿔 주세요.";
                    Status(msg, Color.DarkGoldenrod);
                }
                else
                {
                    Status(msg, Color.SeaGreen);
                }
                _install.Visible = false;
                _close.Text = "완료";
            }
            else
            {
                Status("설치하지 못했어요: " + (result?.Error ?? $"알 수 없는 오류 (코드 {p.ExitCode})"), Color.Firebrick);
            }
        }
        finally
        {
            _install.Enabled = true;
            _close.Enabled = true;
        }
    }
}
