package com.scrollguard.motivation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Random

class CommitmentMessageLibraryTest {

    private fun loadBundled(): List<CommitmentMessage> {
        val file = File("src/main/assets/motivation/commitment_messages.jsonl")
        assertTrue("Expected commitment_messages.jsonl to exist", file.exists())
        return CommitmentMessageLibrary.parseJsonl(file.readText(Charsets.UTF_8))
    }

    @Test
    fun libraryHasExactly5000MessagesAcross10Categories() {
        val lib = loadBundled()
        assertEquals(5000, lib.size)
        assertEquals(5000, lib.map { it.id }.toSet().size)

        val byCat = lib.groupBy { it.categoryId }
        assertEquals(10, byCat.size)
        CommitmentCategory.values().forEach { cat ->
            assertEquals("Category ${cat.id} should have 500 messages", 500, byCat[cat.id]?.size)
        }
    }

    @Test
    fun messagesHaveValidLengthsAndNoBannedContent() {
        val lib = loadBundled()
        val banned = listOf("addict", "worthless", "pathetic", "loser", "stupid", "idiot", "dopamine detox")
        lib.forEach { msg ->
            assertTrue("Empty headline in ${msg.id}", msg.headline.isNotBlank())
            assertTrue("Empty supporting in ${msg.id}", msg.supportingMessage.isNotBlank())
            assertTrue("Headline too long in ${msg.id}", msg.headline.length <= 85)
            assertTrue("Supporting too long in ${msg.id}", msg.supportingMessage.length <= 220)
            val combined = "${msg.headline} ${msg.supportingMessage}".lowercase()
            banned.forEach { term ->
                val regex = Regex("\\b${Regex.escape(term)}\\b")
                assertFalse("Banned term '$term' in ${msg.id}", regex.containsMatchIn(combined))
            }
        }
    }

    @Test
    fun selectorProduces5UniqueMessagesAcross5DistinctCategories() {
        val lib = loadBundled()
        val selector = CommitmentMessageSelector(Random(42))
        val seq = selector.selectSequence(
            library = lib,
            count = 5,
            challengeContext = "end_focus_session",
            onboarding = OnboardingPreferences(profiles = setOf("student"))
        )
        assertEquals(5, seq.size)
        assertEquals(5, seq.map { it.id }.toSet().size)
        assertEquals(5, seq.map { it.categoryId }.toSet().size)
    }

    @Test
    fun selectorAvoidsRecentHistoryAndWorksWhenOnboardingSkipped() {
        val lib = loadBundled()
        val selector = CommitmentMessageSelector(Random(99))
        val recent = lib.take(100).map { it.id }.toSet()
        val seq = selector.selectSequence(
            library = lib,
            count = 5,
            challengeContext = "disable_app_rule",
            onboarding = OnboardingPreferences(skipped = true),
            recentIds = recent
        )
        assertEquals(5, seq.size)
        assertTrue(seq.none { it.id in recent })
    }
}
