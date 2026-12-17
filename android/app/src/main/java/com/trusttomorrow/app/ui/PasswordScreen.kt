package com.trusttomorrow.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.unit.dp
import com.trusttomorrow.app.data.Store
import com.trusttomorrow.app.data.Sync
import kotlinx.coroutines.launch

@Composable
fun PasswordScreen(go: (Screen) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var cur by remember { mutableStateOf("") }
    var new1 by remember { mutableStateOf("") }
    var new2 by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    var done by remember { mutableStateOf(false) }


    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Header("비밀번호 바꾸기") { go(Screen.HOME) }
        if (done) {
            PasswordChangedCard { go(Screen.HOME) }
            return@Column
        }
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Hint("계정: ${Store(ctx).config?.email ?: ""}")
            PasswordField(cur, "지금 비밀번호", !busy) { cur = it; err = null }
            PasswordField(new1, "새 비밀번호 (6자 이상)", !busy) { new1 = it; err = null }
            PasswordField(new2, "새 비밀번호 한 번 더", !busy) { new2 = it; err = null }
            err?.let { Text(it, color = LockRed) }
            if (busy) CircularProgressIndicator()
            Button(
                onClick = {
                    err = Sync.checkNewPassword(cur, new1, new2)
                    if (err != null) return@Button
                    busy = true
                    scope.launch {
                        Sync.changePassword(ctx, cur, new1).onSuccess { done = true }.onFailure { err = it.message }
                        busy = false
                    }
                },
                enabled = !busy && cur.isNotEmpty() && new1.isNotEmpty() && new2.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("바꾸기") }
            TextButton(onClick = { go(Screen.RESET) }, enabled = !busy) { Text("지금 비밀번호를 잊었어요") }
            Hint("바꾸면 PC 프로그램은 로그인이 풀려요. 이미 받은 일정은 계속 지켜져요.")
        }
    }
}
