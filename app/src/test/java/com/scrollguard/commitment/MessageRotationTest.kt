package com.scrollguard.commitment

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Item 3 (DEC22): a fresh message at every stage from the bundled 5,000-message library, no repeat
 * within a challenge, rotation between consecutive challenges and on retries. Offline only.
 */
@RunWith(RobolectricTestRunner::class)
class MessageRotationTest {

    @Test fun messagesRotateAcrossStagesRetriesAndChallenges() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        CommitmentRepository.clearPersisted(ctx)
        assertEquals(5000, CommitmentRepository.library(ctx).size)

        val seen = HashSet<String>()
        repeat(6) {
            var s = CommitmentRepository.startOrResume(ctx, CommitmentOperation.DisablePersonalRule("a.b"))
            assertEquals("one message per stage", 5, s.messageIds.filter { it.isNotEmpty() }.toSet().size)
            s.messageIds.forEach { id -> assertNotNull(CommitmentRepository.message(ctx, id)) }
            // A wrong answer brings a fresh message for the retry, never one already shown.
            val before = s.currentMessageId
            s = CommitmentRepository.submit(ctx, s, (s.current!!.correctIndex + 1) % 4).first
            assertTrue(s.currentMessageId != before)
            assertEquals(s.shownIds.size, s.shownIds.toSet().size)
            assertTrue("no message repeats across consecutive challenges", s.shownIds.none { it in seen })
            seen += s.shownIds
            CommitmentRepository.cancel(ctx, s)
        }
        assertEquals(36, seen.size)
    }
}
