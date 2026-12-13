package com.trusttomorrow.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.trusttomorrow.app.core.Block
import com.trusttomorrow.app.core.DaySchedule
import com.trusttomorrow.app.core.Policy

/** 폰 시간표의 칸 크기(분). 한 시간이 한 줄이고 칸은 6개다. PC는 5분, 12칸 */
const val GRID_STEP = 10

private val LABEL_W = 34.dp
private val RIGHT_PAD = 10.dp
val GRID_HEADER_H = 18.dp

fun typeColor(type: String): Color = when (type) {
    "offline" -> LockRed
    "use" -> LimitBlue
    else -> FreeGreen
}

/**
 * 하루 시간표. 빈 칸을 드래그하면 시간이 골라지고, 블록을 누르면 수정한다.
 * 왼쪽 시각 글자 부분은 일부러 반응하지 않게 해서, 화면이 작을 때 그곳을 밀어 스크롤할 수 있다.
 */
@Composable
fun TimeGrid(
    schedule: DaySchedule,
    editable: Boolean,
    rowHeight: Dp,
    onPreview: (Pair<Int, Int>?) -> Unit,
    onSelect: (Pair<Int, Int>) -> Unit,
    onBlock: (Block) -> Unit,
) {
    val cur by rememberUpdatedState(schedule)
    val preview by rememberUpdatedState(onPreview)
    val select by rememberUpdatedState(onSelect)
    val tapBlock by rememberUpdatedState(onBlock)
    var sel by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val haptic = LocalHapticFeedback.current
    val measurer = rememberTextMeasurer()

    Canvas(
        Modifier
            .fillMaxWidth()
            .height(GRID_HEADER_H + rowHeight * 24)
            .semantics { contentDescription = "시간표" }
            .pointerInput(editable) {
                val left = LABEL_W.toPx()
                val top = GRID_HEADER_H.toPx()
                fun minuteAt(p: Offset): Int {
                    val row = ((p.y - top) / ((size.height - top) / 24)).toInt().coerceIn(0, 23)
                    val min = ((p.x - left) / (size.width - left - RIGHT_PAD.toPx()) * 60).toInt().coerceIn(0, 59)
                    return row * 60 + min
                }
                awaitEachGesture {
                    val down = awaitFirstDown()
                    if (down.position.x < left || down.position.y < top) return@awaitEachGesture
                    val anchor = minuteAt(down.position)
                    val hit = Policy.blockAt(cur, anchor)
                    if (hit != null) {
                        waitForUpOrCancellation()?.let { it.consume(); if (editable) tapBlock(hit) }
                        return@awaitEachGesture
                    }
                    if (!editable) return@awaitEachGesture
                    down.consume()
                    fun update(minute: Int) {
                        val r = Policy.selectRange(cur, anchor, minute, GRID_STEP)
                        if (r == sel) return
                        if (sel != null) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        sel = r
                        preview(r)
                    }
                    var done: Pair<Int, Int>? = null
                    try {
                        update(anchor)
                        while (true) {
                            val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (c.isConsumed) break
                            update(minuteAt(c.position))
                            val up = c.changedToUpIgnoreConsumed()
                            c.consume()
                            if (up) {
                                done = sel
                                break
                            }
                        }
                    } finally {
                        sel = null
                        preview(null)
                    }
                    done?.let { select(it) }
                }
            }
    ) {
        val left = LABEL_W.toPx()
        val top = GRID_HEADER_H.toPx()
        val w = size.width - left - RIGHT_PAD.toPx()
        val rowH = (size.height - top) / 24
        val small = TextStyle(fontSize = 11.dp.toSp(), color = Navy.copy(alpha = 0.65f))

        drawRect(Color.White, Offset(left, top), Size(w, rowH * 24))
        for (b in Policy.validBlocks(cur)) {
            val color = typeColor(b.type)
            val parts = segments(Policy.parseHm(b.start)!!, Policy.parseHm(b.end)!!, left, top, w, rowH)
            parts.forEach { (o, s) -> drawRect(color.copy(alpha = 0.78f), o, s) }
        }
        sel?.let { (a, z) -> segments(a, z, left, top, w, rowH).forEach { (o, s) -> drawRect(Amber, o, s) } }

        val line = Navy.copy(alpha = 0.16f)
        for (h in 0..24) {
            val y = top + h * rowH
            drawLine(Navy.copy(alpha = if (h % 6 == 0) 0.55f else 0.28f), Offset(left, y), Offset(left + w, y), 1.dp.toPx() * (if (h % 6 == 0) 1.2f else 0.8f))
            if (h < 24) {
                val t = measurer.measure("%02d시".format(h), small)
                drawText(t, topLeft = Offset(left - t.size.width - 4.dp.toPx(), y + (rowH - t.size.height) / 2))
            }
        }
        for (c in 0..60 / GRID_STEP) {
            val x = left + w * c * GRID_STEP / 60
            drawLine(line, Offset(x, top), Offset(x, top + rowH * 24), 1.dp.toPx())
            if (c < 60 / GRID_STEP) drawText(measurer.measure(":%02d".format(c * GRID_STEP), small), topLeft = Offset(x + 2.dp.toPx(), 1.dp.toPx()))
        }
        // 제목은 처음 두 줄 가운데 넓은 쪽에 쓴다
        for (b in Policy.validBlocks(cur)) {
            val (o, s) = segments(Policy.parseHm(b.start)!!, Policy.parseHm(b.end)!!, left, top, w, rowH).take(2).maxBy { it.second.width }
            val pad = 4.dp.toPx()
            if (s.width < pad * 4) continue
            val t = measurer.measure(
                b.title.ifBlank { typeLabel(b.type) },
                TextStyle(fontSize = 12.dp.toSp(), color = Color.White, fontWeight = FontWeight.SemiBold),
                overflow = TextOverflow.Ellipsis, maxLines = 1,
                constraints = Constraints(maxWidth = (s.width - pad * 2).toInt().coerceAtLeast(1)),
            )
            drawText(t, topLeft = Offset(o.x + pad, o.y + (rowH - t.size.height) / 2))
        }
    }
}

/** 시간 범위를 시간표의 줄마다 잘라 사각형으로 만든다 */
@Suppress("UnusedReceiverParameter")
private fun DrawScope.segments(st: Int, en: Int, left: Float, top: Float, w: Float, rowH: Float): List<Pair<Offset, Size>> =
    (st / 60..(en - 1) / 60).map { r ->
        val a = maxOf(st - r * 60, 0)
        val z = minOf(en - r * 60, 60)
        Offset(left + w * a / 60, top + rowH * r) to Size(w * (z - a) / 60, rowH)
    }
