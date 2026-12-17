using System.IO.Pipes;
using System.Security.AccessControl;
using System.Security.Principal;
using TrustTomorrow.Core;

namespace TrustTomorrow.Service;

/// <summary>편집 창의 부탁을 받는 쪽. 제한 대상 사용자의 부탁만 듣고, 네트워크로는 접속할 수 없다.</summary>
public static class EditorPipe
{
    public static async Task Run(Func<string?> targetUser, Func<EditorRequest, CancellationToken, Task<EditorReply>> handle, CancellationToken ct)
    {
        while (!ct.IsCancellationRequested)
        {
            try
            {
                await using var pipe = Create();
                await pipe.WaitForConnectionAsync(ct).ConfigureAwait(false);
                await Serve(pipe, targetUser, handle, ct).ConfigureAwait(false);
            }
            catch (OperationCanceledException) when (ct.IsCancellationRequested) { return; }
            catch (Exception e) when (e is IOException or OperationCanceledException) { /* 편집 창이 먼저 닫힘 */ }
            catch (Exception e)
            {
                Log.Write("편집 통로 오류: " + e.Message);
                try { await Task.Delay(10_000, ct).ConfigureAwait(false); } catch (OperationCanceledException) { return; }
            }
        }
    }

    private static NamedPipeServerStream Create()
    {
        var sec = new PipeSecurity();
        sec.AddAccessRule(new PipeAccessRule(new SecurityIdentifier(WellKnownSidType.NetworkSid, null), PipeAccessRights.FullControl, AccessControlType.Deny));
        sec.AddAccessRule(new PipeAccessRule(WindowsIdentity.GetCurrent().User!, PipeAccessRights.FullControl, AccessControlType.Allow));
        sec.AddAccessRule(new PipeAccessRule(new SecurityIdentifier(WellKnownSidType.InteractiveSid, null), PipeAccessRights.ReadWrite, AccessControlType.Allow));
        return NamedPipeServerStreamAcl.Create(EditorLink.PipeName, PipeDirection.InOut, 1, PipeTransmissionMode.Byte,
            PipeOptions.Asynchronous | PipeOptions.FirstPipeInstance, 0, 0, sec);
    }

    private static async Task Serve(NamedPipeServerStream pipe, Func<string?> targetUser,
        Func<EditorRequest, CancellationToken, Task<EditorReply>> handle, CancellationToken ct)
    {
        using var cts = CancellationTokenSource.CreateLinkedTokenSource(ct);
        cts.CancelAfter(TimeSpan.FromSeconds(10));
        var req = await EditorLink.ReadLine<EditorRequest>(pipe, cts.Token).ConfigureAwait(false);
        if (req == null) return;
        EditorReply reply;
        if (!string.Equals(pipe.GetImpersonationUserName(), targetUser(), StringComparison.OrdinalIgnoreCase))
        {
            reply = EditorReply.Fail("이 윈도우 계정은 제한 대상이 아니라서 일정을 고칠 수 없어요");
        }
        else
        {
            cts.CancelAfter(TimeSpan.FromSeconds(50));
            reply = await handle(req, cts.Token).ConfigureAwait(false);
        }
        await EditorLink.WriteLine(pipe, reply, cts.Token).ConfigureAwait(false);
        pipe.WaitForPipeDrain();
    }
}
