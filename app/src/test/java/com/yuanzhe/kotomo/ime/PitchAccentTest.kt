package com.yuanzhe.kotomo.ime

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Unit tests for [PitchAccent] covering mora splitting (yoon, sokuon, long vowel, moraic nasal)
 * and all four Japanese pitch-accent contour shapes (`⓪`, `①`, `②..n-1`, `n`).
 */
class PitchAccentTest {
    @Test
    fun splitsMoraeCorrectly() {
        assertEquals(listOf("な", "ら", "う"), PitchAccent.splitMorae("ならう"))
        assertEquals(listOf("きゅ", "う", "り"), PitchAccent.splitMorae("きゅうり"))
        assertEquals(listOf("しゃ", "し", "ん"), PitchAccent.splitMorae("しゃしん"))
        assertEquals(listOf("き", "っ", "て"), PitchAccent.splitMorae("きって"))
        assertEquals(listOf("コ", "ー", "ヒ", "ー"), PitchAccent.splitMorae("コーヒー"))
        assertEquals(listOf("パ", "ー", "ティ", "ー"), PitchAccent.splitMorae("パーティー"))
    }

    @Test
    fun computesHeibanAtamadakaNakadakaAndOdaka() {
        // 平板型 ⓪: L H + high extension
        val yuku = PitchAccent.compute("ゆく", 0)
        assertEquals(listOf(false, true), yuku.levels)
        assertEquals(PitchAccent.TailMode.HIGH_EXTENSION, yuku.tailMode)

        // 中高型 ②: ならう -> L H L
        val narau = PitchAccent.compute("ならう", 2)
        assertEquals(listOf(false, true, false), narau.levels)
        assertEquals(PitchAccent.TailMode.NONE, narau.tailMode)

        // 頭高型 ①: きって -> H L L
        val kitte = PitchAccent.compute("きって", 1)
        assertEquals(listOf(true, false, false), kitte.levels)
        assertEquals(PitchAccent.TailMode.NONE, kitte.tailMode)

        // 1-mora 頭高/尾高 ①: え -> H + drop down
        val e = PitchAccent.compute("え", 1)
        assertEquals(listOf(true), e.levels)
        assertEquals(PitchAccent.TailMode.DROP_DOWN, e.tailMode)

        // 尾高型 ② on 2 morae: はし ② -> L H + drop down
        val hashiOdaka = PitchAccent.compute("はし", 2)
        assertEquals(listOf(false, true), hashiOdaka.levels)
        assertEquals(PitchAccent.TailMode.DROP_DOWN, hashiOdaka.tailMode)

        // 尾高型 ③ on 3 morae: おとこ ③ -> L H H + drop down
        val otoko = PitchAccent.compute("おとこ", 3)
        assertEquals(listOf(false, true, true), otoko.levels)
        assertEquals(PitchAccent.TailMode.DROP_DOWN, otoko.tailMode)
    }

    @Test
    fun formatsCircledNuclei() {
        assertEquals("⓪", PitchAccent.circledNumber(0))
        assertEquals("①", PitchAccent.circledNumber(1))
        assertEquals("②", PitchAccent.circledNumber(2))
        assertEquals("⑳", PitchAccent.circledNumber(20))
        assertEquals("[21]", PitchAccent.circledNumber(21))
    }
}
