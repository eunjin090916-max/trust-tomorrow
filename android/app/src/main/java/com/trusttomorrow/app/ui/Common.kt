package com.trusttomorrow.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.trusttomorrow.app.core.Block
import com.trusttomorrow.app.core.DaySchedule
import com.trusttomorrow.app.core.DeviceKind
import com.trusttomorrow.app.core.Policy
import java.time.LocalDate

@Composable
fun Header(title: String, onBack: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) TextButton(onClick = onBack) { Text("‹ 뒤로") }
        else Spacer(Modifier.width(12.dp))
        Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Navy)
    }
}

@Composable
fun SectionCard(modifier: Modifier = Modifier, color: Color = Color.White, content: @Composable () -> Unit) {
    Card(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        colors = CardDefaults.cardColors(containerColor = color),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
    }
}

@Composable
fun Hint(text: String) {
    Text(text, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f))
}

@Composable
fun PasswordField(value: String, label: String, enabled: Boolean, onChange: (String) -> Unit) {
    OutlinedTextField(
        value, onChange, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        visualTransformation = PasswordVisualTransformation(), enabled = enabled,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
    )
}

fun typeLabel(type: String) = when (type) {
    "offline" -> "기기 없이"
    "use" -> "정해서 사용"
    "rest" -> "쉬는 시간"
    else -> type
}

fun blockSummary(b: Block): String {
    val head = "${b.start}~${b.end}  ${b.title.ifBlank { typeLabel(b.type) }}  (${typeLabel(b.type)})"
    if (b.type != "use") return head
    fun rule(name: String, r: com.trusttomorrow.app.core.DeviceRule?): String =
        if (r == null || !r.allowed) "$name 사용 안 함"
        else "$name " + (if (r.budgetMin > 0) "${r.budgetMin}분" else "블록 내내") +
            (if (r.apps.isNotEmpty()) ", 앱 ${r.apps.size}개만" else "")
    return head + "\n" + rule("폰", b.phone) + " / " + rule("PC", b.pc)
}

fun durationLabel(min: Int): String =
    listOfNotNull("${min / 60}시간".takeIf { min >= 60 }, "${min % 60}분".takeIf { min % 60 != 0 }).joinToString(" ")

/** 기기별로 잠기는 시간. 폰과 PC가 같으면 한 줄로 합친다. 예: "폰, PC" to ["07:00 - 08:00"] */
fun lockLines(s: DaySchedule): List<Pair<String, List<String>>> {
    val phone = Policy.lockRanges(s, DeviceKind.PHONE).map(Policy::formatRange)
    val pc = Policy.lockRanges(s, DeviceKind.PC).map(Policy::formatRange)
    val lines = if (phone == pc) listOf("폰, PC" to phone) else listOf("폰" to phone, "PC" to pc)
    return lines.filter { it.second.isNotEmpty() }
}

private val DOW = arrayOf("월", "화", "수", "목", "금", "토", "일")

fun dateLabel(date: String): String {
    val d = LocalDate.parse(date)
    return "${d.monthValue}/${d.dayOfMonth}(${DOW[d.dayOfWeek.value - 1]})"
}

fun newId(): String = java.util.UUID.randomUUID().toString().take(8)
