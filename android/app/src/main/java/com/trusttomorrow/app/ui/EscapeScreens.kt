package com.trusttomorrow.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.trusttomorrow.app.core.Mode
import com.trusttomorrow.app.data.Store
import com.trusttomorrow.app.data.Sync
import com.trusttomorrow.app.guard.Guard
import com.trusttomorrow.app.guard.GuardService
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

const val MIN_SENTENCE = 15
const val ESCAPE_WAIT_SEC = 300

@Composable
fun SentencesScreen(go: (Screen) -> Unit) {
    val ctx = LocalContext.current
    val store = Store(ctx)
    val list = remember { mutableStateListOf<String>().apply { addAll(store.pendingSentences ?: store.sentences) } }
    var msg by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Header("응원 문장") { go(Screen.HOME) }
        SectionCard {
            Text("미래의 나에게 남기는 말", fontWeight = FontWeight.Bold)
            Hint("비상탈출을 쓰려면 이 문장 중 3개를 그대로 따라 써야 한다. 최소 3개, 문장마다 ${MIN_SENTENCE}자 이상.")
        }
        list.forEachIndexed { i, s ->
            SectionCard {
                OutlinedTextField(s, { list[i] = it.take(200) }, label = { Text("문장 ${i + 1}") }, modifier = Modifier.fillMaxWidth())
                TextButton(onClick = { list.removeAt(i) }) { Text("삭제") }
            }
        }
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { list.add("") }, modifier = Modifier.fillMaxWidth()) { Text("문장 추가") }
            Button(onClick = {
                val clean = list.map { it.trim() }.filter { it.isNotEmpty() }
                msg = when {
                    clean.size < 3 -> "최소 3개는 써야 한다"
                    clean.any { it.length < MIN_SENTENCE } -> "문장마다 ${MIN_SENTENCE}자 이상 써야 한다"
                    else -> {
                        store.sentences = clean
                        store.pendingSentences = clean
                        GuardService.requestSync(ctx)
                        "저장했다"
                    }
                }
            }, modifier = Modifier.fillMaxWidth()) { Text("저장") }
            msg?.let { Text(it, color = if (it == "저장했다") FreeGreen else LockRed) }
        }
    }
}

@Composable
fun EscapeScreen(tick: Int, go: (Screen) -> Unit) {
    val ctx = LocalContext.current
    @Suppress("UNUSED_VARIABLE") val t = tick
    val scope = rememberCoroutineScope()
    val store = Store(ctx)
    val g = Guard.now(ctx)
    val d = g.decision
    val left = Sync.escapesLeft(ctx)
    val sentences = store.sentences
    val blockId = d.block?.id

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Header("비상탈출") { go(Screen.HOME) }
        SectionCard {
            Text("이번 달 ${left}회 남음", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Hint("지금 진행 중인 블록 하나를 폰과 PC 모두에서 푼다. 인터넷 연결이 필요하다.")
        }
        when {
            d.mode == Mode.FREE || blockId == null -> SectionCard { Text("지금은 풀어야 할 블록이 없다.") }
            left <= 0 -> SectionCard { Text("이번 달 비상탈출을 다 썼다. 다음 달 1일에 다시 2회가 생긴다.") }
            sentences.size < 3 -> SectionCard {
                Text("응원 문장이 3개 이상 있어야 쓸 수 있다.")
                Button(onClick = { go(Screen.SENTENCES) }) { Text("응원 문장 쓰러 가기") }
            }
            else -> EscapeForm(blockId, d.block?.title ?: "", sentences, left) { ok ->
                if (ok) {
                    GuardService.requestSync(ctx)
                    scope.launch { delay(1500); go(Screen.HOME) }
                }
            }
        }
    }
}

@Composable
private fun EscapeForm(blockId: String, title: String, sentences: List<String>, left: Int, onResult: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val picks = remember(blockId) { sentences.shuffled().take(3) }
    val typed = remember(blockId) { mutableStateListOf("", "", "") }
    var waitLeft by remember { mutableIntStateOf(-1) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    val allMatch = picks.indices.all { typed[it].trim() == picks[it].trim() }

    // 화면을 벗어나면 처음부터 다시
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_STOP) {
                for (i in typed.indices) typed[i] = ""
                waitLeft = -1
            }
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    LaunchedEffect(allMatch) {
        if (allMatch && waitLeft < 0) {
            waitLeft = ESCAPE_WAIT_SEC
            while (waitLeft > 0) {
                delay(1000)
                waitLeft--
            }
        }
        if (!allMatch) waitLeft = -1
    }

    SectionCard {
        Text("'${title.ifBlank { "지금 블록" }}'을 풀려면 어제의 내가 남긴 문장을 그대로 따라 써라.", fontWeight = FontWeight.SemiBold)
        Hint("붙여넣기는 안 된다. 다 맞게 쓰면 5분을 기다려야 한다. 이 화면을 나가면 처음부터 다시.")
    }
    picks.forEachIndexed { i, p ->
        SectionCard {
            Text(p, fontWeight = FontWeight.Medium)
            OutlinedTextField(
                value = typed[i],
                onValueChange = { nv ->
                    // 한 번에 3자 이상 들어오면 붙여넣기로 보고 막는다
                    if (nv.length - typed[i].length <= 2) typed[i] = nv
                },
                modifier = Modifier.fillMaxWidth(),
                isError = typed[i].isNotEmpty() && !p.trim().startsWith(typed[i].trim()),
            )
        }
    }
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when {
            !allMatch -> Hint("세 문장을 모두 똑같이 쓰면 대기가 시작된다.")
            waitLeft > 0 -> Text("기다리는 중: ${waitLeft / 60}분 ${waitLeft % 60}초", fontSize = 18.sp)
            else -> Button(
                onClick = {
                    busy = true
                    scope.launch {
                        val r = Sync.escape(ctx, blockId)
                        busy = false
                        r.onSuccess {
                            msg = "풀었다. 이번 달 ${it}회 남았다."
                            onResult(true)
                        }.onFailure {
                            msg = it.message ?: "실패했다"
                            onResult(false)
                        }
                    }
                },
                enabled = !busy,
                colors = ButtonDefaults.buttonColors(containerColor = LockRed),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("해제하기 (${left}회 > ${left - 1}회)") }
        }
        if (busy) CircularProgressIndicator()
        msg?.let { Text(it) }
        Spacer(Modifier.height(24.dp))
    }
}
