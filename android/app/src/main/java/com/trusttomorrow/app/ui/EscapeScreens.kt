package com.trusttomorrow.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.trusttomorrow.app.core.Mode
import com.trusttomorrow.app.core.Quote
import com.trusttomorrow.app.core.Quotes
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
            Hint("비상탈출 때 따라 쓰는 문장에 응원 글귀와 함께 섞여 나와요. 안 써도 비상탈출은 쓸 수 있어요. 쓴다면 3개 이상, 문장마다 ${MIN_SENTENCE}자 이상이에요.")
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
                    clean.size < 3 -> "최소 3개는 써야 해요"
                    clean.any { it.length < MIN_SENTENCE } -> "문장마다 ${MIN_SENTENCE}자 이상 써야 해요"
                    else -> {
                        store.sentences = clean
                        store.pendingSentences = clean
                        GuardService.requestSync(ctx)
                        "저장했어요"
                    }
                }
            }, modifier = Modifier.fillMaxWidth()) { Text("저장") }
            msg?.let { Text(it, color = if (it == "저장했어요") FreeGreen else LockRed) }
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
            Hint("지금 진행 중인 블록 하나를 폰과 PC 모두에서 풀어요. 인터넷 연결이 필요해요.")
        }
        when {
            d.mode == Mode.FREE || blockId == null -> SectionCard { Text("지금은 풀어야 할 블록이 없어요.") }
            left <= 0 -> SectionCard { Text("이번 달 비상탈출을 다 썼어요. 다음 달 1일에 다시 2회가 생겨요.") }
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
    val picks: List<Quote> = remember(blockId) { Quotes.pick(sentences) }
    val typed = remember(blockId) { mutableStateListOf<String>().apply { repeat(picks.size) { add("") } } }
    var waitLeft by remember { mutableIntStateOf(-1) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    val doneCount = picks.indices.count { Quotes.matches(typed[it], picks[it].text) }
    val allMatch = doneCount == picks.size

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
        Text("'${title.ifBlank { "지금 블록" }}'을 풀려면 아래 문장 ${picks.size}개를 모두 그대로 따라 써 주세요.", fontWeight = FontWeight.SemiBold)
        Hint("한글 키보드만 있으면 돼요. 띄어쓰기와 문장부호(. , ? !)는 틀려도 괜찮아요. 출처는 따라 쓰지 않아요.")
        Hint("붙여넣기와 자동 완성 단어는 안 들어가요. 한 글자씩 쳐 주세요. 다 맞게 쓰면 5분을 기다려야 하고, 이 화면을 나가면 처음부터 다시 해요.")
    }
    picks.forEachIndexed { i, p ->
        val ok = Quotes.matches(typed[i], p.text)
        SectionCard(color = if (ok) FreeGreen.copy(alpha = 0.08f) else Color.White) {
            Text("${i + 1}. ${p.text}", fontWeight = FontWeight.Medium)
            Hint("— ${p.source}")
            OutlinedTextField(
                value = typed[i],
                onValueChange = { nv ->
                    // 한 번에 3자 이상 들어오면 붙여넣기로 보고 막는다
                    if (nv.length - typed[i].length <= 2) typed[i] = nv
                },
                modifier = Modifier.fillMaxWidth(),
                isError = Quotes.isTypo(typed[i], p.text),
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Text),
                supportingText = if (ok) { { Text("맞았어요", color = FreeGreen) } } else null,
            )
        }
    }
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when {
            !allMatch -> Hint("$doneCount / ${picks.size}개 맞음. 모두 똑같이 쓰면 대기가 시작돼요.")
            waitLeft > 0 -> Text("기다리는 중: ${waitLeft / 60}분 ${waitLeft % 60}초", fontSize = 18.sp)
            else -> Button(
                onClick = {
                    busy = true
                    scope.launch {
                        val r = Sync.escape(ctx, blockId)
                        busy = false
                        r.onSuccess {
                            msg = "풀었어요. 이번 달 ${it}회 남았어요."
                            onResult(true)
                        }.onFailure {
                            msg = it.message ?: "실패했어요"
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
