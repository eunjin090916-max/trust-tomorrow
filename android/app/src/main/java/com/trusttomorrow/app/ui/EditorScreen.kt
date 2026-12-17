package com.trusttomorrow.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import kotlinx.coroutines.delay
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
    var picked by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var dragging by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var saved by remember { mutableStateOf<DaySchedule?>(null) }
    val editable = Sync.isEditable(ctx, date)

    LaunchedEffect(Unit) { GuardService.requestSync(ctx) }
    LaunchedEffect(date) {
        msg = null
        dirty = false
        while (true) {
            // PC에서 고친 일정이 동기화되면, 여기서 고치는 중이 아닐 때만 따라간다
            if (!dirty && !adding && editing == null) {
                val s = store.pending(date) ?: store.day(date)
                val new = s?.let { Policy.validBlocks(it) }.orEmpty()
                hasDoc = s != null
                if (new != blocks.toList()) {
                    blocks.clear()
                    blocks.addAll(new)
                }
            }
            delay(1000)
        }
    }

    fun save() {
        blocks.sortBy { Policy.parseHm(it.start) }
        val s = DaySchedule(date, blocks.toList())
        val err = Policy.validate(s)
        if (err != null) {
            msg = err
            return
        }
        if (!Sync.isEditable(ctx, date)) {
            msg = "이미 봉인됐어요 (전날 23:00 마감)"
            return
        }
        store.putPending(date, s)
        hasDoc = true
        dirty = false
        msg = "저장했어요"
        saved = s
        GuardService.requestSync(ctx)
    }

    Column(Modifier.fillMaxSize()) {
        Header("일정 짜기") { go(Screen.HOME) }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            dates.forEach { d ->
                val sealed = !Sync.isEditable(ctx, d)
                FilterChip(
                    selected = d == date,
                    onClick = { if (!dirty || d == date) date = d else msg = "먼저 저장하거나 되돌려 주세요" },
                    label = { Text(dateLabel(d) + if (sealed) " 봉인" else "") },
                )
            }
        }
        val day = DaySchedule(date, blocks.toList())
        // 높이를 고정해서, 드래그하는 동안 글이 바뀌어도 시간표가 움직이지 않게 한다
        Box(Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 16.dp), contentAlignment = Alignment.CenterStart) {
            val d = dragging
            val locks = lockLines(day)
            when {
                d != null -> Text("${Policy.formatRange(d)}  (${durationLabel(d.second - d.first)})", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Navy)
                msg != null -> Text(msg!!, color = if (msg!!.startsWith("저장")) FreeGreen else LockRed, fontWeight = FontWeight.SemiBold)
                locks.isNotEmpty() -> Column {
                    locks.forEach { (who, r) ->
                        Text("$who 잠금  ${r.joinToString(", ")}", fontSize = 13.sp, lineHeight = 18.sp, color = LockRed,
                            fontWeight = FontWeight.SemiBold, maxLines = if (locks.size == 1) 2 else 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                !editable -> Hint("봉인됐어요. 이 날 일정은 더 이상 바꿀 수 없어요.")
                !hasDoc && blocks.isEmpty() -> Hint("빈 칸을 드래그해 시간을 골라요. 저장하지 않으면 최근 일정이 반복돼요.")
                else -> Hint("빈 칸을 드래그하면 추가, 색칠된 칸을 누르면 수정이에요.")
            }
        }
        BoxWithConstraints(Modifier.weight(1f)) {
            // 하루가 한 화면에 들어오게 맞춘다. 아주 작은 화면에서만 스크롤이 생긴다
            val rowH = ((maxHeight - GRID_HEADER_H) / 24).coerceIn(17.dp, 40.dp)
            Column(Modifier.verticalScroll(rememberScrollState())) {
                TimeGrid(
                    schedule = day, editable = editable, rowHeight = rowH,
                    onPreview = { dragging = it; if (it != null) msg = null },
                    onSelect = { picked = it; adding = true },
                    onBlock = { editing = it },
                )
            }
        }
        if (editable) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = {
                    val src = store.effective(Guard.now(ctx).date)
                    blocks.clear()
                    src?.let { s -> blocks.addAll(Policy.validBlocks(s).map { it.copy(id = newId()) }) }
                    dirty = true
                    msg = null
                }) { Text("오늘 일정 복사") }
                TextButton(onClick = { picked = null; adding = true }) { Text("직접 추가") }
                Spacer(Modifier.weight(1f))
                Button(onClick = { save() }, enabled = dirty || !hasDoc) { Text("저장") }
            }
        }
    }

    if (adding || editing != null) {
        BlockDialog(
            initial = editing,
            range = picked,
            onDismiss = { adding = false; editing = null },
            onDelete = { editing?.let { blocks.remove(it) }; dirty = true; editing = null },
            onSave = { nb ->
                editing?.let { old -> blocks.remove(old) }
                blocks.add(nb)
                dirty = true
                msg = null
                adding = false
                editing = null
            },
        )
    }

    saved?.let { s ->
        AlertDialog(
            onDismissRequest = { saved = null },
            title = { Text("${dateLabel(s.date)} 잠금 시간") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val lines = lockLines(s)
                    if (lines.isEmpty()) Text("잠기는 시간이 없어요")
                    lines.forEach { (who, ranges) ->
                        Text(who, fontWeight = FontWeight.SemiBold)
                        ranges.forEach { Text(it, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = LockRed) }
                    }
                    Hint("저장했어요. 전날 23:00 전에 인터넷에 연결돼 있어야 확정돼요. 그 전까지는 고칠 수 있어요.")
                }
            },
            confirmButton = { TextButton(onClick = { saved = null }) { Text("확인") } },
        )
    }
}

/** 시각 하나를 −/+ 단추로 10분씩 옮기거나 직접 쓴다 */
@Composable
private fun TimeField(label: String, value: String, onChange: (String) -> Unit) {
    fun move(dir: Int) {
        val m = Policy.parseHm(value) ?: return
        val next = if (dir > 0) (m / GRID_STEP + 1) * GRID_STEP else (m - 1).coerceAtLeast(0) / GRID_STEP * GRID_STEP
        onChange(Policy.formatHm(next.coerceIn(0, 1440)))
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, Modifier.width(36.dp))
        TextButton(onClick = { move(-1) }) { Text("−", fontSize = 22.sp) }
        OutlinedTextField(value, onChange, singleLine = true, modifier = Modifier.width(92.dp),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        TextButton(onClick = { move(1) }) { Text("+", fontSize = 22.sp) }
    }
}

@Composable
fun BlockDialog(initial: Block?, range: Pair<Int, Int>?, onDismiss: () -> Unit, onDelete: () -> Unit, onSave: (Block) -> Unit) {
    val store = Store(LocalContext.current)
    var title by remember { mutableStateOf(initial?.title ?: "") }
    var start by remember { mutableStateOf(initial?.start ?: Policy.formatHm(range?.first ?: 540)) }
    var end by remember { mutableStateOf(initial?.end ?: Policy.formatHm(range?.second ?: 600)) }
    var type by remember { mutableStateOf(initial?.type ?: "offline") }
    var phoneOn by remember { mutableStateOf(initial?.phone?.allowed ?: false) }
    var phoneMin by remember { mutableStateOf((initial?.phone?.budgetMin ?: 0).toString()) }
    // 허용 앱은 고치지 않으면 지난번에 고른 그대로 이어진다
    var phoneApps by remember { mutableStateOf(initial?.phone?.takeIf { it.allowed }?.apps ?: store.recentApps(pc = false)) }
    var pcOn by remember { mutableStateOf(initial?.pc?.allowed ?: false) }
    var pcMin by remember { mutableStateOf((initial?.pc?.budgetMin ?: 0).toString()) }
    var pcApps by remember { mutableStateOf((initial?.pc?.takeIf { it.allowed }?.apps ?: store.recentApps(pc = true)).joinToString(", ")) }
    var picking by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "블록 추가" else "블록 수정") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                TimeField("시작", start) { start = it }
                TimeField("끝", end) { end = it }
                OutlinedTextField(title, { title = it.take(30) }, label = { Text("제목 (안 써도 돼요)") }, singleLine = true)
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
                        Hint("고른 앱은 바꾸기 전까지 다른 블록에도 그대로 들어가요.")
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
                        Hint("고친 목록은 다음 블록에도 그대로 들어가요.")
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
                if (s == null || e == null) { err = "시각은 07:00 같은 형식으로 써 주세요"; return@TextButton }
                if (Policy.parseHm(s)!! >= Policy.parseHm(e)!!) { err = "끝 시각이 시작보다 늦어야 해요"; return@TextButton }
                val pcList = pcApps.split(',', ' ', '\n').map { it.trim() }.filter { it.isNotEmpty() }
                val b = Block(
                    id = initial?.id ?: newId(),
                    title = title.trim(),
                    start = s, end = e, type = type,
                    phone = if (type == "use") DeviceRule(phoneOn, phoneMin.toIntOrNull() ?: 0, if (phoneOn) phoneApps else emptyList()) else null,
                    pc = if (type == "use") DeviceRule(pcOn, pcMin.toIntOrNull() ?: 0, if (pcOn) pcList else emptyList()) else null,
                )
                if (type == "use") {
                    if (phoneOn) store.lastPhoneApps = phoneApps
                    if (pcOn) store.lastPcApps = pcList
                }
                onSave(b)
            }) { Text("확인") }
        },
        dismissButton = {
            Row {
                if (initial != null) TextButton(onClick = onDelete) { Text("삭제", color = LockRed) }
                TextButton(onClick = onDismiss) { Text("취소") }
            }
        },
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
                Hint("전화와 홈 화면은 항상 허용돼요")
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
