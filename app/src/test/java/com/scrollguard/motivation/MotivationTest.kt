package com.scrollguard.motivation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class MotivationTest {
    private val tsv = """
        # comment
        a1	study	calm	true	Read one page.
        a2	build	ambition	true	Ship something small.
        a3	career	ambition	false	Outwork the feed.
        a1	study	calm	true	duplicate id ignored
        bad line without tabs
        a4	growth	loud	true	invalid tone ignored
    """.trimIndent()

    @Test fun parsesValidLinesOnly() {
        val lib = MessageLibrary.parse(tsv)
        assertEquals(listOf("a1", "a2", "a3"), lib.map { it.id })
    }

    @Test fun everyMessageShownOnceBeforeRepeat_andNoBackToBackAcrossBags() {
        val lib = MessageLibrary.parse(tsv)
        val rot = MessageRotation(Random(7))
        var st = MessageRotation.State()
        val shown = ArrayList<String>()
        repeat(30) { val (m, s) = rot.next(lib, MotivationPrefs(), st)!!; shown += m.id; st = s }
        shown.chunked(3).forEach { assertEquals(3, it.toSet().size) }
        shown.zipWithNext().forEach { (a, b) -> assertNotEquals(a, b) }
    }

    @Test fun childSafeAndToneFilters_andDisabled() {
        val lib = MessageLibrary.parse(tsv)
        val rot = MessageRotation(Random(1))
        val kid = MotivationPrefs(childSafeOnly = true, tone = Tone.AMBITION)
        repeat(5) { assertEquals("a2", rot.next(lib, kid, MessageRotation.State())!!.first.id) }
        assertNull(rot.next(lib, MotivationPrefs(enabled = false), MessageRotation.State()))
        assertNull(rot.next(lib, MotivationPrefs(categories = setOf("nope")), MessageRotation.State()))
    }

    @Test fun seedAssetIsValid() {
        val text = java.io.File("src/main/assets/motivation/messages.tsv").readText()
        val lib = MessageLibrary.parse(text)
        assertTrue(lib.size >= 10)
        assertEquals(lib.size, lib.map { it.id }.toSet().size)
    }
}
