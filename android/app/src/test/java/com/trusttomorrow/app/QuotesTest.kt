package com.trusttomorrow.app

import com.trusttomorrow.app.core.Quotes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class QuotesTest {
    @Test
    fun everyQuoteNeedsOnlyKoreanKeyboard() {
        // 따라 쓰는 문장에는 한글, 띄어쓰기, 쉼표, 마침표, 물음표, 느낌표만 있어야 한다
        val ok = Regex("^[가-힣 .,?!]+$")
        Quotes.all.forEach { q ->
            assertTrue("한글 키보드로 못 치는 글자: ${q.text}", ok.matches(q.text))
            assertTrue("출처가 비었다: ${q.text}", q.source.isNotBlank())
        }
        assertEquals("같은 문장이 두 번 들어 있다", Quotes.all.size, Quotes.all.map { Quotes.letters(it.text) }.toSet().size)
    }

    @Test
    fun spacingAndPunctuationAreIgnored() {
        val target = "천 리 길도 발밑에서 시작된다."
        assertTrue(Quotes.matches("천리길도 발밑에서시작된다", target))
        assertTrue(Quotes.matches(" 천 리 길도, 발밑에서 시작된다 ", target))
        assertFalse(Quotes.matches("천 리 길도 발밑에서 시작한다", target))
        assertFalse(Quotes.matches("천 리 길도 발밑에서", target))
    }

    @Test
    fun syllableBeingTypedIsNotATypo() {
        val target = "실패했다. 상관없다."
        assertFalse(Quotes.isTypo("", target))
        assertFalse(Quotes.isTypo("실패해", target)) // '했'을 치는 중
        assertFalse(Quotes.isTypo("실패했ㄷ", target)) // '다'를 치는 중
        assertTrue(Quotes.isTypo("실수했", target))
        assertTrue(Quotes.isTypo("실패했다 상관없다 더", target))
    }

    @Test
    fun pickIsLongEnoughAndMixesOwnSentences() {
        repeat(50) { seed ->
            val picks = Quotes.pick(emptyList(), random = Random(seed))
            assertTrue(picks.size >= Quotes.MIN_COUNT)
            assertTrue(picks.sumOf { Quotes.letters(it.text).length } >= Quotes.MIN_LETTERS)
            assertEquals(picks.size, picks.toSet().size)
        }
        val own = listOf("어제의 내가 정한 일정을 오늘의 내가 지킨다")
        val withOwn = (0 until 200).map { Quotes.pick(own, random = Random(it)) }
        assertTrue("내가 쓴 문장이 한 번도 안 나왔다", withOwn.any { list -> list.any { it.source == Quotes.OWN_SOURCE } })
    }
}
