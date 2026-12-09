package com.trusttomorrow.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.trusttomorrow.app.core.Block
import com.trusttomorrow.app.core.DaySchedule
import com.trusttomorrow.app.core.DeviceRule
import com.trusttomorrow.app.core.Policy
import com.trusttomorrow.app.data.Store
import com.trusttomorrow.app.data.Sync
import com.trusttomorrow.app.guard.AppCatalog
import com.trusttomorrow.app.guard.AppInfo
import com.trusttomorrow.app.guard.Guard
import com.trusttomorrow.app.guard.GuardService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun EditorScreen(go: (Screen) -> Unit) {
    val ctx = LocalContext.current
    val store = Store(ctx)
    val dates = remember { Sync.editableDates(ctx) }
    var date by remember { mutableStateOf(dates.first()) }
    val blocks = remember { mutableStateListOf<Block>() }
    var hasDoc by remember { mutableStateOf(false) }
    var dirty by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Block?>(null) }
    var adding by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    val editable = Sync.isEditable(ctx, date)

    LaunchedEffect(date) {
        val s = store.pending(date) ?: store.day(date)
        hasDoc = s != null
        blocks.clear()
        s?.let { blocks.addAll(Policy.validBlocks(it)) }
        dirty = false
        msg = null
    }

    fun save() {
        val s = DaySchedule(date, blocks.sortedBy { Policy.parseHm(it.start) })
        val err = Policy.validate(s)
        if (err != null) {
            msg = err
            return
        }
        if (!Sync.isEditable(ctx, date)) {
            msg = "이미 봉인됐다 (전날 23:00 마감)"
            return
        }
        store.putPending(date, s)
        hasDoc = true
        dirty = false
        msg = "저장했다. 전날 23:00 전에 인터넷에 연결돼 있어야 확정된다."
        GuardService.requestSync(ctx)
    }

    Column(Modifier.fillMaxSize()) {
        Header("일정 짜기") { go(Screen.HOME) }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            dates.forEach { d ->
                val sealed = !Sync.isEditable(ctx, d)
                FilterChip(
                    selected = d == date,
                    onClick = { if (!dirty || d == date) date = d else msg = "먼저 저장하거나 되돌려라" },
                    label = { Text(dateLabel(d) + if (sealed) " 봉인" else "") },
                )
            }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            SectionCard {
                Text("${dateLabel(date)} 일정", fontWeight = FontWeight.Bold)
                when {
                    !editable -> Hint("봉인됐다. 이 날 일정은 더 이상 바꿀 수 없다.")
                    !hasDoc -> Hint("아직 안 정했다. 안 정하면 가장 최근에 봉인된 일정이 그대로 반복된다. 블록 없이 저장하면 일정 없는 자유로운 날이 된다.")
                    else -> Hint("전날 23:00에 봉인된다. 그 전까지는 고칠 수 있다.")
                }
                if (editable) {
                    TextButton(onClick = {
                        val today = Guard.now(ctx).date
                        val src = store.effective(today)
                        blocks.clear()
                        src?.let { s -> blocks.addAll(Policy.validBlocks(s).map { it.copy(id = newId()) }) }
                        dirty = true
                    }) { Text("오늘 일정 불러오기") }
                }
            }
            blocks.sortedBy { Policy.parseHm(it.start) }.forEach { b ->
                SectionCard {
                    Text(blockSummary(b))
                    if (editable) Row {
                        TextButton(onClick = { editing = b }) { Text("수정") }
                        TextButton(onClick = { blocks.remove(b); dirty = true }) { Text("삭제") }
                    }
                }
            }
            msg?.let { Text(it, Modifier.padding(16.dp), color = if (it.startsWith("저장")) FreeGreen else LockRed) }
            Spacer(Modifier.height(12.dp))
        }
        if (editable) {
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { adding = true }, modifier = Modifier.weight(1f)) { Text("블록 추가") }
                Button(onClick = { save() }, modifier = Modifier.weight(1f), enabled = dirty || !hasDoc) { Text("저장") }
            }
        }
    }

    if (adding || editing != null) {
        BlockDialog(
            initial = editing,
            onDismiss = { adding = false; editing = null },
            onSave = { nb ->
                editing?.let { old -> blocks.remove(old) }
                blocks.add(nb)
                dirty = true
                adding = false
                editing = null
            },
        )
    }
}

@Composable
fun BlockDialog(initial: Block?, onDismiss: () -> Unit, onSave: (Block) -> Unit) {
    var title by remember { mutableStateOf(initial?.title ?: "") }
    var start by remember { mutableStateOf(initial?.start ?: "") }
    var end by remember { mutableStateOf(initial?.end ?: "") }
    var type by remember { mutableStateOf(initial?.type ?: "offline") }
    var phoneOn by remember { mutableStateOf(initial?.phone?.allowed ?: false) }
    var phoneMin by remember { mutableStateOf((initial?.phone?.budgetMin ?: 0).toString()) }
    var phoneApps by remember { mutableStateOf(initial?.phone?.apps ?: emptyList()) }
    var pcOn by remember { mutableStateOf(initial?.pc?.allowed ?: false) }
    var pcMin by remember { mutableStateOf((initial?.pc?.budgetMin ?: 0).toString()) }
    var pcApps by remember { mutableStateOf(initial?.pc?.apps?.joinToString(", ") ?: "") }
    var picking by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "블록 추가" else "블록 수정") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(title, { title = it.take(30) }, label = { Text("제목 (예: 수학 숙제)") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(start, { start = it }, label = { Text("시작 07:00") }, singleLine = true, modifier = Modifier.weight(1f),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    OutlinedTextField(end, { end = it }, label = { Text("끝 08:30") }, singleLine = true, modifier = Modifier.weight(1f),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                }
                Hint("자정까지는 24:00으로 쓴다")
                listOf("offline" to "기기 없이 (폰, PC 모두 잠금)", "use" to "정해서 사용 (기기, 시간, 앱 지정)", "rest" to "쉬는 시간 (자유)").forEach { (v, l) ->
                    Row(Modifier.fillMaxWidth().selectable(selected = type == v, onClick = { type = v }), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = type == v, onClick = { type = v })
                        Text(l)
                    }
                }
                if (type == "use") {
                    HorizontalDivider()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("폰 사용", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                        Switch(phoneOn, { phoneOn = it })
                    }
                    if (phoneOn) {
                        OutlinedTextField(phoneMin, { phoneMin = it.filter(Char::isDigit).take(4) }, label = { Text("폰 사용 시간(분), 0 = 블록 내내") },
                            singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                        OutlinedButton(onClick = { picking = true }) {
                            Text(if (phoneApps.isEmpty()) "허용 앱 고르기 (안 고르면 전부)" else "허용 앱 ${phoneApps.size}개")
                        }
                    }
                    HorizontalDivider()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("PC 사용", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                        Switch(pcOn, { pcOn = it })
                    }
                    if (pcOn) {
                        OutlinedTextField(pcMin, { pcMin = it.filter(Char::isDigit).take(4) }, label = { Text("PC 사용 시간(분), 0 = 블록 내내") },
                            singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                        OutlinedTextField(pcApps, { pcApps = it }, label = { Text("허용 프로그램 (비우면 전부)") })
                        Hint("예: chrome.exe, Code.exe, hwp.exe  (작업 관리자의 '세부 정보' 탭 이름)")
                    }
                }
                err?.let { Text(it, color = LockRed) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val s = Policy.normalizeHm(start)
                val e = Policy.normalizeHm(end)
                if (s == null || e == null) { err = "시각은 07:00 같은 형식으로"; return@TextButton }
                if (Policy.parseHm(s)!! >= Policy.parseHm(e)!!) { err = "끝 시각이 시작보다 늦어야 한다"; return@TextButton }
                val b = Block(
                    id = initial?.id ?: newId(),
                    title = title.trim(),
                    start = s, end = e, type = type,
                    phone = if (type == "use") DeviceRule(phoneOn, phoneMin.toIntOrNull() ?: 0, if (phoneOn) phoneApps else emptyList()) else null,
                    pc = if (type == "use") DeviceRule(
                        pcOn, pcMin.toIntOrNull() ?: 0,
                        if (pcOn) pcApps.split(',', ' ', '\n').map { it.trim() }.filter { it.isNotEmpty() } else emptyList(),
                    ) else null,
                )
                onSave(b)
            }) { Text("확인") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("취소") } },
    )

    if (picking) AppPicker(phoneApps, onDone = { phoneApps = it; picking = false })
}

@Composable
fun AppPicker(selected: List<String>, onDone: (List<String>) -> Unit) {
    val ctx = LocalContext.current
    var apps by remember { mutableStateOf<List<AppInfo>?>(null) }
    val chosen = remember { mutableStateListOf<String>().apply { addAll(selected) } }
    var q by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { apps = withContext(Dispatchers.IO) { AppCatalog.launchableApps(ctx) } }
    AlertDialog(
        onDismissRequest = { onDone(chosen.toList()) },
        title = { Text("허용할 앱") },
        text = {
            Column {
                OutlinedTextField(q, { q = it }, label = { Text("검색") }, singleLine = true)
                Hint("전화와 홈 화면은 항상 허용된다")
                val list = apps
                if (list == null) Text("불러오는 중")
                else LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    items(list.filter { q.isBlank() || it.label.contains(q, true) }, key = { it.pkg }) { a ->
                        Row(
                            Modifier.fillMaxWidth().clickable { if (a.pkg in chosen) chosen.remove(a.pkg) else chosen.add(a.pkg) },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(a.pkg in chosen, { if (it) chosen.add(a.pkg) else chosen.remove(a.pkg) })
                            Text(a.label)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onDone(chosen.toList()) }) { Text("완료") } },
    )
}
