package com.scrollguard.commitment

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ArithmeticQuestionsTest {

    /** Independent evaluator: solves the displayed expression for '?' by brute force. */
    private fun solutions(expr: String): List<Int> {
        val e = expr.replace(ArithmeticQuestions.MINUS, "-").replace(ArithmeticQuestions.TIMES, "*")
        fun eval(s: String): Int {
            val t = s.trim().split(" ")
            var acc = t[0].toInt(); var i = 1
            while (i < t.size) { val v = t[i + 1].toInt(); acc = when (t[i]) { "+" -> acc + v; "-" -> acc - v; "*" -> acc * v; else -> error(t[i]) }; i += 2 }
            return acc
        }
        if (!e.contains("=")) return listOf(eval(e))
        val (lhs, rhs) = e.split("=").map { it.trim() }
        if (rhs == "?") return listOf(eval(lhs))
        return (0..1000).filter { x -> eval(lhs.replace("?", x.toString())) == rhs.toInt() }
    }

    @Test fun everyChallengeHasExactlyTwoAddTwoSubOneMul() {
        val r = Random(1)
        repeat(2_000) {
            val set = ArithmeticQuestions.challengeSet(r)
            assertEquals(5, set.size)
            val byOp = set.groupingBy { it.operation }.eachCount()
            assertEquals(2, byOp[Operation.ADDITION]); assertEquals(2, byOp[Operation.SUBTRACTION]); assertEquals(1, byOp[Operation.MULTIPLICATION])
        }
    }

    @Test fun orderIsRandomised() {
        val r = Random(2)
        val orders = (1..200).map { ArithmeticQuestions.challengeSet(r).map { it.operation } }.toSet()
        assertTrue("expected many orders, got ${orders.size}", orders.size >= 20)
    }

    @Test fun everyFormatHasOneUnambiguousNonNegativeIntegerAnswer() {
        val r = Random(3)
        for (f in QuestionFormat.values()) repeat(500) {
            val q = ArithmeticQuestions.generate(f, r)
            assertTrue(q.toString(), q.answer >= 0)
            assertEquals(q.toString(), listOf(q.answer), solutions(q.expression))
        }
    }

    @Test fun allSupportedFormatsAreUsed() {
        val r = Random(4)
        val seen = (1..3_000).flatMap { ArithmeticQuestions.challengeSet(r) }.map { it.format }.toSet()
        assertEquals(QuestionFormat.values().toSet(), seen)
    }

    @Test fun retryDelays() {
        assertEquals(listOf(0, 0, 10, 20, 30, 40, 50, 60, 60, 60), (1..10).map(RetryPolicy::delaySeconds))
    }
}
