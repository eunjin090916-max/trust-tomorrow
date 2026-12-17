package com.trusttomorrow.app.core

enum class Mode { FREE, LIMITED, LOCKED }

enum class Reason { NO_BLOCK, REST, OFFLINE, NOT_ALLOWED, BUDGET_USED, ESCAPED, USE }

enum class DeviceKind { PHONE, PC }

data class Decision(
    val mode: Mode,
    val reason: Reason,
    val block: Block? = null,
    /** LIMITED일 때 허용 앱 목록. 비어 있으면 전부 허용 */
    val apps: List<String> = emptyList(),
    /** 남은 사용 예산(초). 예산이 없으면 null */
    val remainingSec: Int? = null,
)

/**
 * 일정 판정 규칙. 윈도우 프로그램(Policy.cs)과 같은 규칙이며 shared/policy_cases.json으로 함께 검증한다.
 * 애매하면 항상 '자유' 쪽으로 판정한다(잘못된 데이터 때문에 기기가 잠기지 않게).
 */
object Policy {
    val TYPES = setOf("offline", "use", "rest")
    private val HM = Regex("^(\\d{1,2}):(\\d{2})$")

    fun parseHm(s: String): Int? {
        val m = HM.matchEntire(s.trim()) ?: return null
        val h = m.groupValues[1].toInt()
        val min = m.groupValues[2].toInt()
        if (min !in 0..59) return null
        if (h == 24 && min == 0) return 1440
        if (h !in 0..23) return null
        return h * 60 + min
    }

    fun formatHm(minutes: Int): String = "%02d:%02d".format(minutes / 60, minutes % 60)

    fun normalizeHm(s: String): String? = parseHm(s)?.let { formatHm(it) }

    /** 형식이 올바른 블록만 시작 시각 순으로 */
    fun validBlocks(s: DaySchedule): List<Block> =
        s.blocks.filter { b ->
            val st = parseHm(b.start)
            val en = parseHm(b.end)
            b.type in TYPES && st != null && en != null && st < en
        }.sortedBy { parseHm(it.start) }

    fun blockAt(s: DaySchedule?, minute: Int): Block? {
        if (s == null) return null
        return validBlocks(s).firstOrNull { b ->
            minute >= parseHm(b.start)!! && minute < parseHm(b.end)!!
        }
    }

    fun evaluate(
        schedule: DaySchedule?,
        minute: Int,
        device: DeviceKind,
        usedSec: Int,
        escapedBlockId: String?,
    ): Decision {
        val b = blockAt(schedule, minute) ?: return Decision(Mode.FREE, Reason.NO_BLOCK)
        if (escapedBlockId != null && escapedBlockId == b.id) return Decision(Mode.FREE, Reason.ESCAPED, b)
        return when (b.type) {
            "rest" -> Decision(Mode.FREE, Reason.REST, b)
            "offline" -> Decision(Mode.LOCKED, Reason.OFFLINE, b)
            "use" -> {
                val rule = if (device == DeviceKind.PHONE) b.phone else b.pc
                when {
                    rule == null || !rule.allowed -> Decision(Mode.LOCKED, Reason.NOT_ALLOWED, b)
                    rule.budgetMin > 0 && usedSec >= rule.budgetMin * 60 ->
                        Decision(Mode.LOCKED, Reason.BUDGET_USED, b)
                    else -> Decision(
                        Mode.LIMITED, Reason.USE, b, rule.apps,
                        if (rule.budgetMin > 0) rule.budgetMin * 60 - usedSec else null,
                    )
                }
            }
            else -> Decision(Mode.FREE, Reason.NO_BLOCK)
        }
    }

    fun formatRange(r: Pair<Int, Int>): String = "${formatHm(r.first)} - ${formatHm(r.second)}"

    /** 그 기기가 처음부터 끝까지 잠기는 시간대(분). 이어진 블록은 하나로 합친다. 사용 시간을 다 써서 잠기는 경우는 넣지 않는다 */
    fun lockRanges(s: DaySchedule, device: DeviceKind): List<Pair<Int, Int>> {
        val out = ArrayList<Pair<Int, Int>>()
        for (b in validBlocks(s)) {
            val rule = if (device == DeviceKind.PHONE) b.phone else b.pc
            val locked = b.type == "offline" || (b.type == "use" && (rule == null || !rule.allowed))
            if (!locked) continue
            val st = parseHm(b.start)!!
            val en = parseHm(b.end)!!
            val last = out.lastOrNull()
            if (last != null && st <= last.second) out[out.size - 1] = last.first to maxOf(last.second, en)
            else out.add(st to en)
        }
        return out
    }

    /**
     * 시간 칸을 드래그해서 고른 범위(분). anchor = 누르기 시작한 시각, current = 지금 손가락이 있는 시각.
     * 칸 크기(step)에 맞추고, 이미 있는 블록에 닿으면 그 앞에서 멈춘다. 블록 위에서 시작했으면 null
     */
    fun selectRange(s: DaySchedule, anchor: Int, current: Int, step: Int): Pair<Int, Int>? {
        var lo = 0
        var hi = 1440
        for (b in validBlocks(s)) {
            val st = parseHm(b.start)!!
            val en = parseHm(b.end)!!
            if (anchor in st until en) return null
            if (en <= anchor) lo = maxOf(lo, en) else hi = minOf(hi, st)
        }
        val from = minOf(anchor, current) / step * step
        val to = (maxOf(anchor, current) / step + 1) * step
        return maxOf(from, lo) to minOf(to, hi)
    }

    /** 편집기에서 저장 전에 검사. 문제 없으면 null */
    fun validate(s: DaySchedule): String? {
        val ids = HashSet<String>()
        val ranges = ArrayList<Pair<Int, Int>>()
        for (b in s.blocks) {
            if (!ids.add(b.id)) return "블록 ID가 겹쳐요"
            if (b.type !in TYPES) return "'${b.title}' 블록의 종류가 잘못됐어요"
            val st = parseHm(b.start) ?: return "'${b.title}' 시작 시각 형식이 잘못됐어요 (예: 07:00)"
            val en = parseHm(b.end) ?: return "'${b.title}' 끝 시각 형식이 잘못됐어요 (예: 08:30)"
            if (st >= en) return "'${b.title}' 끝 시각이 시작보다 늦어야 해요"
            if (b.title.length > 30) return "블록 제목은 30자 이내로 써 주세요"
            if (b.type == "use") {
                for (r in listOfNotNull(b.phone, b.pc)) {
                    if (r.budgetMin < 0 || r.budgetMin > 1440) return "'${b.title}' 사용 시간이 잘못됐어요"
                }
            }
            ranges.add(st to en)
        }
        val sorted = ranges.sortedBy { it.first }
        for (i in 1 until sorted.size) {
            if (sorted[i].first < sorted[i - 1].second) return "블록 시간이 겹쳐요"
        }
        return null
    }

    fun describe(d: Decision): String = when (d.reason) {
        Reason.NO_BLOCK -> "자유 시간"
        Reason.REST -> "쉬는 시간 (자유)"
        Reason.ESCAPED -> "비상탈출로 해제됨"
        Reason.OFFLINE -> "기기 없이 하는 시간"
        Reason.NOT_ALLOWED -> "이 기기는 쓰지 않기로 한 시간"
        Reason.BUDGET_USED -> "정한 사용 시간을 다 썼어요"
        Reason.USE -> "정한 만큼만 쓰는 시간"
    }
}
