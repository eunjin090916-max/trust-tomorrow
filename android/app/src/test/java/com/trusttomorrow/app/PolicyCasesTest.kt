package com.trusttomorrow.app

import com.trusttomorrow.app.core.Block
import com.trusttomorrow.app.core.Codec
import com.trusttomorrow.app.core.DaySchedule
import com.trusttomorrow.app.core.DeviceKind
import com.trusttomorrow.app.core.Kst
import com.trusttomorrow.app.core.Policy
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset

/** shared/policy_cases.json — 윈도우 프로그램과 같은 판정 사례 */
class PolicyCasesTest {
    private val root = Codec.json.parseToJsonElement(File(System.getProperty("cases")!!).readText()).jsonObject
    private val schedule = Codec.json.decodeFromJsonElement(DaySchedule.serializer(), root["schedule"]!!)

    @Test
    fun sharedCases() {
        for (c in root["cases"]!!.jsonArray) {
            val o = c.jsonObject
            val name = o["name"]!!.jsonPrimitive.content
            val minute = Policy.parseHm(o["time"]!!.jsonPrimitive.content)!!
            val device = if (o["device"]!!.jsonPrimitive.content == "pc") DeviceKind.PC else DeviceKind.PHONE
            val d = Policy.evaluate(schedule, minute, device, o["usedSec"]!!.jsonPrimitive.int, o["escaped"]!!.jsonPrimitive.contentOrNull)
            assertEquals(name, o["mode"]!!.jsonPrimitive.content, d.mode.name)
            assertEquals(name, o["reason"]!!.jsonPrimitive.content, d.reason.name)
            assertEquals(name, o["remainingSec"]!!.jsonPrimitive.intOrNull, d.remainingSec)
        }
    }

    @Test
    fun sealTimeIsPreviousDay2300Kst() {
        val seal = Kst.sealMs(LocalDate.parse("2026-12-08"))
        val expected = OffsetDateTime.of(2026, 12, 7, 23, 0, 0, 0, ZoneOffset.ofHours(9)).toInstant().toEpochMilli()
        assertEquals(expected, seal)
        assertEquals(false, Kst.isSealed("2026-12-08", expected - 1))
        assertEquals(true, Kst.isSealed("2026-12-08", expected))
    }

    @Test
    fun kstDateRollsAtMidnightKst() {
        val justBefore = OffsetDateTime.of(2026, 12, 7, 23, 59, 0, 0, ZoneOffset.ofHours(9)).toInstant().toEpochMilli()
        assertEquals("2026-12-07", Kst.dateStr(justBefore))
        assertEquals(1439, Kst.minuteOfDay(justBefore))
        assertEquals("2026-12-08", Kst.dateStr(justBefore + 60_000))
    }

    @Test
    fun validateCatchesOverlapAndBadTimes() {
        assertNull(Policy.validate(DaySchedule("2026-12-08", schedule.blocks.filter { it.id in setOf("b1", "b2", "b3") })))
        val overlap = DaySchedule("x", listOf(
            schedule.blocks[0], schedule.blocks[0].copy(id = "z", start = "07:30", end = "09:00")))
        assertNotNull(Policy.validate(overlap))
        assertNotNull(Policy.validate(DaySchedule("x", listOf(schedule.blocks[0].copy(start = "9:00", end = "08:00")))))
        assertEquals("07:05", Policy.normalizeHm("7:05"))
        assertNull(Policy.normalizeHm("24:30"))
    }

    private fun strings(e: kotlinx.serialization.json.JsonElement) = e.jsonArray.map { it.jsonPrimitive.content }

    @Test
    fun sharedLockRanges() {
        for (c in root["lockRanges"]!!.jsonArray.map { it.jsonObject }) {
            val device = if (c["device"]!!.jsonPrimitive.content == "pc") DeviceKind.PC else DeviceKind.PHONE
            assertEquals(c["name"]!!.jsonPrimitive.content, strings(c["ranges"]!!), Policy.lockRanges(schedule, device).map(Policy::formatRange))
        }
        val m = root["mergedLock"]!!.jsonObject
        val s = Codec.json.decodeFromJsonElement(DaySchedule.serializer(), m["schedule"]!!)
        assertEquals(strings(m["phone"]!!), Policy.lockRanges(s, DeviceKind.PHONE).map(Policy::formatRange))
        assertEquals(strings(m["pc"]!!), Policy.lockRanges(s, DeviceKind.PC).map(Policy::formatRange))
    }

    @Test
    fun sharedSelections() {
        for (c in root["selections"]!!.jsonArray.map { it.jsonObject }) {
            fun hm(k: String) = Policy.parseHm(c[k]!!.jsonPrimitive.content)!!
            val r = Policy.selectRange(schedule, hm("anchor"), hm("current"), c["step"]!!.jsonPrimitive.int)
            assertEquals(c["name"]!!.jsonPrimitive.content, c["range"]!!.jsonPrimitive.contentOrNull, r?.let(Policy::formatRange))
        }
    }

    @Test
    fun sharedValidate() {
        for (c in root["validate"]!!.jsonArray.map { it.jsonObject }) {
            val blocks = c["blocks"]!!.jsonArray.mapIndexed { i, b ->
                val (st, en) = strings(b)
                Block(id = "v$i", start = st, end = en, type = "offline")
            }
            assertEquals(c["name"]!!.jsonPrimitive.content, c["ok"]!!.jsonPrimitive.content == "true", Policy.validate(DaySchedule("x", blocks)) == null)
        }
    }

    @Test
    fun roundTripJson() {
        val text = Codec.encode(schedule)
        assertEquals(schedule, Codec.decode(text))
    }
}
