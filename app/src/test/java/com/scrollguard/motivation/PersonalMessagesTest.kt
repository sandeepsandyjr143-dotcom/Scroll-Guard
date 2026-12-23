package com.scrollguard.motivation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Validates the real asset contents: counts, uniqueness (also against the 5,000 library), tone. */
class PersonalMessagesTest {
    private fun asset(name: String) = listOf("src/main/assets/motivation/$name", "app/src/main/assets/motivation/$name")
        .map(::File).first { it.exists() }.readText()

    private val personal = CommitmentMessageLibrary.parseJsonl(asset("personal_messages.jsonl"), requireKnownCategory = false)
    private val library = CommitmentMessageLibrary.parseJsonl(asset("commitment_messages.jsonl"))

    @Test fun actualCounts() {
        assertEquals(5000, library.size)
        val by = personal.groupBy { it.applicableContexts.single() }.mapValues { it.value.size }
        assertEquals(mapOf(PersonalMessages.REOPEN to 60, PersonalMessages.SLEEP to 50, PersonalMessages.MORNING to 30), by)
    }

    @Test fun uniqueAndNotCopiedFromTheLibrary() {
        val norm = { m: CommitmentMessage -> m.headline.lowercase().filter(Char::isLetter) }
        assertEquals(personal.size, personal.map(norm).toSet().size)
        assertEquals(personal.size, personal.map { it.id }.toSet().size)
        val lib = library.map(norm).toSet()
        personal.forEach { assertFalse("duplicate of library: ${it.headline}", norm(it) in lib) }
    }

    @Test fun noAttributionShameOrMedicalClaims() {
        val banned = listOf("—", " said", "quote", "insomnia", "cure", "diagnos", "proven", "stupid", "lazy",
            "pathetic", "loser", "addict", "you failed", "shame")
        personal.forEach { m ->
            val t = (m.headline + " " + m.supportingMessage).lowercase()
            banned.forEach { b -> assertFalse("'$b' in ${m.id}", t.contains(b)) }
            assertTrue(m.headline.length in 8..90 && m.supportingMessage.length in 8..120)
        }
    }
}
