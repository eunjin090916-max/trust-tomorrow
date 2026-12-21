package com.trusttomorrow.app.ui

import android.app.admin.DevicePolicyManager
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.trusttomorrow.app.BuildConfig
import com.trusttomorrow.app.data.SupabaseRest
import com.trusttomorrow.app.data.Updates
import com.trusttomorrow.app.core.Mode
import com.trusttomorrow.app.core.Policy
import com.trusttomorrow.app.data.Store
import com.trusttomorrow.app.data.Sync
import com.trusttomorrow.app.data.TrustedClock
import com.trusttomorrow.app.guard.Guard
import com.trusttomorrow.app.guard.GuardService
import com.trusttomorrow.app.guard.Hardening
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SetupScreen(onForgot: (String) -> Unit, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val relogin = Store(ctx).needsLogin
    var email by remember { mutableStateOf(Store(ctx).config?.email ?: "") }
    var pw by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<String?>(null) }

    fun submit(create: Boolean) {
        busy = true
        err = null
        info = null
        scope.launch {
            val r = Sync.connect(ctx, email, pw, create)
            busy = false
            r.onSuccess { res ->
                when (res) {
                    Sync.ConnectResult.Done -> {
                        GuardService.start(ctx)
                        GuardService.requestSync(ctx)
                        onDone()
                    }
                    Sync.ConnectResult.CheckEmail ->
                        info = "가입 확인 메일을 보냈어요. 메일의 링크를 누른 뒤 여기서 '로그인'을 눌러 주세요."
                }
            }.onFailure { err = SupabaseRest.friendly(it) }
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("일해라 내일의 나", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Navy)
        Hint("어제의 내가 정한 일정대로 폰과 PC를 쓰게 돕는 앱이에요. 폰과 PC에서 같은 계정으로 로그인하면 일정이 공유돼요.")
        if (relogin) Text("로그인이 풀렸어요. 다시 로그인해 주세요. 그동안에도 저장된 일정은 그대로 지켜져요.", color = LockRed)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            email, { email = it }, label = { Text("이메일") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
        )
        OutlinedTextField(
            pw, { pw = it }, label = { Text("비밀번호 (6자 이상)") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        )
        err?.let { Text(it, color = LockRed) }
        info?.let { Text(it, color = FreeGreen) }
        if (busy) CircularProgressIndicator()
        val ready = !busy && email.contains('@') && pw.length >= 6
        Button(onClick = { submit(false) }, enabled = ready, modifier = Modifier.fillMaxWidth()) { Text("로그인") }
        if (!relogin) OutlinedButton(onClick = { submit(true) }, enabled = ready, modifier = Modifier.fillMaxWidth()) { Text("처음이면 가입하기") }
        TextButton(onClick = { onForgot(email.trim()) }, enabled = !busy) { Text("비밀번호를 잊었어요") }
        Hint("PC 프로그램을 설치할 때도 같은 이메일과 비밀번호로 로그인해요.")
    }
}

@Composable
fun HomeScreen(tick: Int, go: (Screen) -> Unit) {
    val ctx = LocalContext.current
    @Suppress("UNUSED_VARIABLE") val t = tick
    val store = Store(ctx)
    val g = Guard.now(ctx)
    val d = g.decision
    val today = store.effective(g.date)
    val (label, color) = when (d.mode) {
        Mode.FREE -> "자유" to FreeGreen
        Mode.LIMITED -> "제한" to LimitBlue
        Mode.LOCKED -> "잠금" to LockRed
    }
    val accOn = Hardening.isAccessibilityOn(ctx)
    var update by remember { mutableStateOf(Updates.cached(ctx)) }
    LaunchedEffect(Unit) { update = Updates.check(ctx) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Header("일해라 내일의 나")
        SectionCard(color = color.copy(alpha = 0.12f)) {
            Text("지금: $label", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = color)
            Text(Policy.describe(d))
            d.block?.let { Text("${it.title.ifBlank { typeLabel(it.type) }}  ${it.start}~${it.end}", fontWeight = FontWeight.SemiBold) }
            d.remainingSec?.let { Text("남은 사용 시간: ${it / 60}분 ${it % 60}초") }
            if (d.mode == Mode.LIMITED && d.apps.isNotEmpty()) Hint("허용 앱 ${d.apps.size}개만 열 수 있어요")
        }
        if (!accOn) {
            SectionCard(color = LockRed.copy(alpha = 0.10f)) {
                Text("접근성 서비스가 꺼져 있어서 차단이 동작하지 않아요.", color = LockRed, fontWeight = FontWeight.SemiBold)
                Button(onClick = { go(Screen.PROTECTION) }) { Text("보호 설정 열기") }
            }
        }
        if (store.needsLogin) {
            SectionCard(color = LockRed.copy(alpha = 0.10f)) {
                Text("로그인이 풀려서 일정을 받아오지 못해요. 저장된 일정은 계속 지켜져요.", color = LockRed, fontWeight = FontWeight.SemiBold)
                Button(onClick = { go(Screen.SETUP) }) { Text("다시 로그인") }
            }
        }
        update?.let { u ->
            SectionCard(color = LimitBlue.copy(alpha = 0.10f)) {
                Text("새 버전 ${u.version}이 나왔어요 (지금 ${BuildConfig.VERSION_NAME})", fontWeight = FontWeight.SemiBold)
                Hint("받은 파일을 열어 설치하면 설정과 일정은 그대로 남아요.")
                Button(onClick = {
                    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u.apkUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }) { Text("새 버전 받기") }
            }
        }
        store.notice?.let { n ->
            SectionCard(color = Amber.copy(alpha = 0.18f)) {
                Text(n)
                TextButton(onClick = { store.notice = null }) { Text("확인") }
            }
        }
        SectionCard {
            Text("오늘 일정", fontWeight = FontWeight.Bold)
            val blocks = today?.let { Policy.validBlocks(it) }.orEmpty()
            if (blocks.isEmpty()) Hint(if (today == null) "아직 정한 일정이 없어요. 내일 일정부터 짜 봐요." else "오늘은 일정 없이 자유로운 날이에요.")
            blocks.forEach { b ->
                val now = d.block?.id == b.id
                Text(blockSummary(b), fontWeight = if (now) FontWeight.Bold else FontWeight.Normal, color = if (now) color else Color.Unspecified)
            }
        }
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { go(Screen.EDITOR) }, modifier = Modifier.fillMaxWidth()) { Text("내일 일정 짜기") }
            OutlinedButton(onClick = { go(Screen.SENTENCES) }, modifier = Modifier.fillMaxWidth()) { Text("응원 문장") }
            OutlinedButton(onClick = { go(Screen.ESCAPE) }, modifier = Modifier.fillMaxWidth()) {
                Text("비상탈출 (이번 달 ${Sync.escapesLeft(ctx)}회 남음)")
            }
            OutlinedButton(onClick = { go(Screen.PROTECTION) }, modifier = Modifier.fillMaxWidth()) { Text("보호 설정") }
            OutlinedButton(onClick = { go(Screen.PASSWORD) }, modifier = Modifier.fillMaxWidth()) { Text("비밀번호 바꾸기") }
        }
        val fmt = SimpleDateFormat("M/d HH:mm", Locale.KOREA)
        Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
            Hint("마지막 동기화: " + (if (store.lastSyncMs == 0L) "아직 없음" else fmt.format(Date(store.lastSyncMs))))
            store.lastError?.let { Hint("동기화 문제: $it") }
            if (!TrustedClock.isAnchored(ctx)) Hint("서버 시각을 아직 못 받아서 기기 시계를 쓰고 있어요")
            Hint("계정: ${store.config?.email ?: ""}   버전: ${BuildConfig.VERSION_NAME}")
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
fun ProtectionScreen(tick: Int, go: (Screen) -> Unit) {
    val ctx = LocalContext.current
    @Suppress("UNUSED_VARIABLE") val t = tick
    val acc = Hardening.isAccessibilityOn(ctx)
    val admin = Hardening.isAdminActive(ctx)
    val secure = Hardening.canWriteSecure(ctx)
    val owner = Hardening.isDeviceOwner(ctx)
    val battery = Hardening.isBatteryExempt(ctx)
    val overlayOk = Hardening.canDrawOverlays(ctx)
    val usageOk = Hardening.hasUsageAccess(ctx)
    var confirmRelease by remember { mutableStateOf(false) }
    var showDisclosure by remember { mutableStateOf(false) }
    var released by remember { mutableStateOf(false) }
    var adminMsg by remember { mutableStateOf<String?>(null) }
    // 기기 관리자 화면은 새 작업(FLAG_ACTIVITY_NEW_TASK)으로 열면 안드로이드가 바로 닫아 버린다.
    // 그래서 이 화면에서 결과를 받는 방식으로 연다
    val adminLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        adminMsg = if (Hardening.isAdminActive(ctx)) null
        else "아직 꺼져 있어요. 다시 누르고, 다음 화면 아래의 '활성화'(또는 '이 기기 관리자 앱 활성화')를 눌러 주세요."
    }

    @Composable
    fun Row2(ok: Boolean, title: String, desc: String, action: (@Composable () -> Unit)? = null) {
        SectionCard(color = if (ok) FreeGreen.copy(alpha = 0.08f) else Color.White) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (ok) "켜짐  " else "꺼짐  ", color = if (ok) FreeGreen else LockRed, fontWeight = FontWeight.Bold)
                Text(title, fontWeight = FontWeight.SemiBold)
            }
            Hint(desc)
            if (!ok && action != null) action()
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Header("보호 설정") { go(Screen.HOME) }
        Hint("  위에서부터 순서대로 켜면 돼요. 1~4는 폰에서 바로, 5~6은 PC와 USB 연결이 필요해요. 보호 시간에는 설정 앱이 막히니 자유 시간에 켜 주세요.")
        Row2(acc, "1. 접근성 서비스 (필수)", "화면에 뜬 앱(분할 화면, 팝업 창 포함)을 보고 쓰면 안 되는 앱을 가려요. 보호 시간에는 알림창과 최근 앱 화면도 바로 닫아요. 설정 > 설치된 앱(또는 설치된 서비스) > '내일의 나'를 켜요.") {
            Button(onClick = { showDisclosure = true }) { Text("접근성 설정 열기") }
        }
        Row2(battery, "2. 배터리 최적화 제외", "폰이 이 앱을 몰래 꺼버리지 않게 해요.") {
            Button(onClick = {
                runCatching {
                    ctx.startActivity(
                        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            }) { Text("제외하기") }
        }
        Row2(admin || owner, "3. 기기 관리자", "앱을 강제로 끄거나, 데이터를 지우거나, 바로 삭제할 수 없게 해요.") {
            Button(onClick = {
                adminMsg = null
                runCatching {
                    adminLauncher.launch(
                        Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                            .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, Hardening.admin(ctx))
                            .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, "보호 중에는 앱을 강제로 끄거나 지울 수 없게 해요.")
                    )
                }.onFailure {
                    adminMsg = "기기 관리자 화면을 열지 못했어요. 설정 위쪽 검색창에 '기기 관리자'를 쳐서 '내일의 나'를 켜 주세요."
                }
            }) { Text("기기 관리자 켜기") }
            adminMsg?.let { Text(it, color = LockRed) }
        }
        Row2(overlayOk && usageOk, "4. 접근성을 꺼도 막기", "보호 시간에 누가 접근성을 꺼도, 맨 앞 앱을 확인해서 가림막을 계속 덮어요. 아래 두 권한을 켜요. 다음 화면 목록에서 '내일의 나'를 찾아 허용해 주세요.") {
            if (!overlayOk) Button(onClick = {
                runCatching {
                    ctx.startActivity(
                        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}"))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            }) { Text("다른 앱 위에 표시 허용") }
            if (!usageOk) Button(onClick = {
                runCatching {
                    ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }) { Text("사용 정보 접근 허용") }
        }
        Row2(secure, "5. 접근성 자동 복구 (PC 필요)", "쉬는 시간에 접근성을 꺼도 바로 다시 켜져요. PC에서 아래 명령을 한 번 실행해요.") {
            SelectionContainer {
                Text("adb shell pm grant ${ctx.packageName} android.permission.WRITE_SECURE_SETTINGS", fontFamily = FontFamily.Monospace, fontSize = 12.sp)
            }
        }
        Row2(owner, "6. Device Owner (가장 강함, PC 필요)", "안전 모드 부팅과 시계 변경을 막고, 잠금 시간에는 앱 자체를 일시 정지시켜요. 등록 전에 폰의 모든 계정(구글, 삼성)을 잠시 로그아웃해야 해요.") {
            SelectionContainer {
                Text("adb shell dpm set-device-owner ${ctx.packageName}/.guard.AdminReceiver", fontFamily = FontFamily.Monospace, fontSize = 12.sp)
            }
        }

        SectionCard(color = Color.White) {
            Text("보호 해제", fontWeight = FontWeight.Bold)
            val g = Guard.now(ctx)
            val todayEmpty = Store(ctx).effective(g.date)?.let { Policy.validBlocks(it).isEmpty() } ?: true
            Hint("앱을 지우려면 먼저 보호를 풀어야 해요. 충동적으로 풀지 못하게, 오늘 일정이 비어 있는 날에만 풀 수 있어요. 지우고 싶은 날의 일정을 전날에 '블록 없음'으로 저장해 두면 돼요.")
            if (released) Text("보호를 풀었어요. 이제 접근성 설정에서 서비스를 끄고 앱을 지울 수 있어요.", color = FreeGreen)
            Button(
                onClick = { confirmRelease = true },
                enabled = todayEmpty && g.decision.mode == Mode.FREE && !released,
                colors = ButtonDefaults.buttonColors(containerColor = LockRed),
            ) { Text("보호 해제") }
        }
        Spacer(Modifier.height(24.dp))
    }

    if (showDisclosure) {
        AlertDialog(
            onDismissRequest = { showDisclosure = false },
            title = { Text("접근성 권한을 쓰는 이유") },
            text = {
                Text(
                    "이 앱은 접근성 권한으로 '지금 화면에 떠 있는 앱의 이름'(분할 화면, 팝업 창 포함)만 확인해요. " +
                        "어제 정한 일정에서 쓰지 않기로 한 앱이면 그 위를 가림막으로 덮어요. " +
                        "보호 시간에는 알림창, 빠른 설정, 최근 앱 화면을 열면 바로 닫아요. 통화 중이거나 잠금 화면일 때는 닫지 않아요.\n\n" +
                        "화면에 보이는 글자, 입력 내용, 사진은 읽지 않아요. 앱 이름도 기기 밖으로 보내지 않아요.\n\n" +
                        "다음 화면에서 '내일의 나'를 찾아 켜 주세요. 켜지지 않고 '제한된 설정' 안내가 뜨면 " +
                        "설정 > 애플리케이션 > 내일의 나 > 오른쪽 위 메뉴 > '제한된 설정 허용'을 먼저 눌러 주세요."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showDisclosure = false
                    ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }) { Text("동의하고 설정 열기") }
            },
            dismissButton = { TextButton(onClick = { showDisclosure = false }) { Text("취소") } },
        )
    }

    if (confirmRelease) {
        AlertDialog(
            onDismissRequest = { confirmRelease = false },
            title = { Text("보호를 풀까요?") },
            text = { Text("기기 관리자와 Device Owner 등록이 해제돼요. Device Owner는 다시 등록하려면 계정을 또 로그아웃해야 해요.") },
            confirmButton = {
                TextButton(onClick = {
                    Hardening.releaseAll(ctx)
                    released = true
                    confirmRelease = false
                }) { Text("풀기") }
            },
            dismissButton = { TextButton(onClick = { confirmRelease = false }) { Text("취소") } },
        )
    }
}
