package com.trusttomorrow.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.trusttomorrow.app.data.Sync
import com.trusttomorrow.app.guard.GuardService
import kotlinx.coroutines.launch

/**
 * 비밀번호를 잊었을 때: 메일로 받은 코드로 본인인지 확인하고 새 비밀번호를 정한다.
 * fixedEmail이 true면 지금 로그인한 계정만 바꿀 수 있다.
 */
@Composable
fun ResetScreen(startEmail: String, fixedEmail: Boolean, onBack: () -> Unit, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf(startEmail) }
    var codeStep by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    var new1 by remember { mutableStateOf("") }
    var new2 by remember { mutableStateOf("") }
    // 코드는 한 번만 쓸 수 있다. 확인이 끝났으면 비밀번호만 다시 시도한다
    var verified by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<String?>(null) }
    var done by remember { mutableStateOf(false) }

    fun send() {
        busy = true
        err = null
        info = null
        scope.launch {
            Sync.requestReset(ctx, email).onSuccess {
                codeStep = true
                info = "메일을 보냈어요. 몇 분 안에 안 오면 스팸함과 이메일 주소를 확인해 주세요."
            }.onFailure { err = it.message }
            busy = false
        }
    }

    fun submit() {
        info = null
        err = Sync.checkNewPassword(null, new1, new2)
        if (err != null) return
        busy = true
        scope.launch {
            val r = if (verified) Result.success(Unit) else Sync.verifyReset(ctx, email, code).onSuccess { verified = true }
            r.fold({ Sync.setPassword(ctx, new1) }, { Result.failure(it) })
                .onSuccess {
                    GuardService.start(ctx)
                    GuardService.requestSync(ctx)
                    done = true
                }.onFailure { err = it.message }
            busy = false
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Header("비밀번호 재설정", if (done) null else onBack)
        if (done) {
            PasswordChangedCard(onDone)
            return@Column
        }
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!codeStep) Hint("가입한 이메일로 확인 코드를 보내요. 그 코드로 새 비밀번호를 정해요.")
            OutlinedTextField(
                email, { email = it; err = null }, label = { Text("이메일") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                enabled = !fixedEmail && !codeStep && !busy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            )
            if (codeStep) {
                OutlinedTextField(
                    code, { s -> code = s.filter { it in '0'..'9' }.take(10); err = null }, label = { Text("메일로 받은 코드") },
                    singleLine = true, modifier = Modifier.fillMaxWidth(), enabled = !verified && !busy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                PasswordField(new1, "새 비밀번호 (6자 이상)", !busy) { new1 = it; err = null }
                PasswordField(new2, "새 비밀번호 한 번 더", !busy) { new2 = it; err = null }
            }
            err?.let { Text(it, color = LockRed) }
            info?.let { Text(it, color = FreeGreen) }
            if (busy) CircularProgressIndicator()
            val mailOk = !busy && email.contains('@')
            if (codeStep) {
                Button(
                    onClick = { submit() }, modifier = Modifier.fillMaxWidth(),
                    enabled = !busy && (verified || code.length >= 6) && new1.isNotEmpty() && new2.isNotEmpty(),
                ) { Text("새 비밀번호로 바꾸기") }
                if (!verified) OutlinedButton(onClick = { send() }, enabled = mailOk, modifier = Modifier.fillMaxWidth()) { Text("코드 다시 받기") }
                Hint("바꾸면 다른 기기는 로그인이 풀려요. 이미 받은 일정은 계속 지켜져요.")
            } else {
                Button(onClick = { send() }, enabled = mailOk, modifier = Modifier.fillMaxWidth()) { Text("코드 받기") }
                // 메일 앱에 다녀오는 사이 앱이 꺼졌어도 받은 코드를 쓸 수 있게
                TextButton(onClick = { codeStep = true; err = null }, enabled = mailOk) { Text("이미 코드를 받았어요") }
            }
        }
    }
}

/** 비밀번호를 바꾼 뒤 안내 */
@Composable
fun PasswordChangedCard(onOk: () -> Unit) {
    SectionCard(color = FreeGreen.copy(alpha = 0.12f)) {
        Text("비밀번호를 바꿨어요", fontWeight = FontWeight.Bold, color = FreeGreen)
        Text("이 폰은 그대로 쓰면 돼요. PC는 보안 때문에 로그인이 풀리니 새 비밀번호로 다시 로그인해 주세요.")
        Hint("PC 작업 표시줄의 시계 아이콘을 오른쪽 클릭 > '다시 로그인'")
        Button(onClick = onOk) { Text("확인") }
    }
}
