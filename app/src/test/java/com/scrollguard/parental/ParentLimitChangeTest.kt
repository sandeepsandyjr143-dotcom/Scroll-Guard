package com.scrollguard.parental

import com.scrollguard.engine.AppRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DEC22 P0 §1/§3: a parent changing an indefinite pause into a daily total must reach the child
 * as "no pause", and status reports are change-based, never per second.
 */
class ParentLimitChangeTest {

    @Test fun pausedPolicyIsAnIndefiniteBlock() {
        assertTrue(AppRule.ImmediateBlock in parseParentRuleList(mapOf("blockNow" to true, "allowanceSeconds" to 0)))
    }

    @Test fun stepperWriteShapeClearsThePause() {
        // SyncEngine.writeAppRestriction(setsDailyCap = true) merges exactly these fields over the
        // stored doc; the merged doc the child receives must carry no ImmediateBlock.
        val stored = mapOf<String, Any?>("blockNow" to true, "dailyLimitEnabled" to false, "allowanceSeconds" to 0, "label" to "Instagram")
        val merged = stored + mapOf("enabled" to true, "allowanceSeconds" to 300, "blockNow" to false, "dailyLimitEnabled" to true)
        assertFalse(AppRule.ImmediateBlock in parseParentRuleList(merged))
        assertEquals(true, merged["dailyLimitEnabled"])
    }

    @Test fun reportsAreThrottledUrgentFasterThanRoutine() {
        assertTrue(ChildStatusReporter.due(urgent = false, nowElapsed = 1_000, lastElapsed = -1))
        assertFalse(ChildStatusReporter.due(false, 30_000, 0))
        assertTrue(ChildStatusReporter.due(false, ChildStatusReporter.ROUTINE_MIN_GAP_MS, 0))
        assertFalse(ChildStatusReporter.due(true, 1_000, 0))
        assertTrue(ChildStatusReporter.due(true, ChildStatusReporter.URGENT_MIN_GAP_MS, 0))
    }
}
