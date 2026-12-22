package com.scrollguard.commitment

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test fun everyChallengeHasOneAddOneSubOneMulTwoGeneralKnowledge() {
        val r = Random(1)
        repeat(2_000) {
            val set = ArithmeticQuestions.challengeSet(r)
            assertEquals(5, set.size)
            val byOp = set.groupingBy { it.operation }.eachCount()
            assertEquals(mapOf(Operation.ADDITION to 1, Operation.SUBTRACTION to 1, Operation.MULTIPLICATION to 1,
                Operation.GENERAL_KNOWLEDGE to 2), byOp)
            assertEquals("no prompt repeated within a challenge", 5, set.map { it.expression }.toSet().size)
        }
    }

    @Test fun orderIsRandomised() {
        val r = Random(2)
        val orders = (1..200).map { ArithmeticQuestions.challengeSet(r).map { it.operation } }.toSet()
        assertTrue("expected many orders, got ${orders.size}", orders.size >= 15)
    }

    @Test fun everyArithmeticFormatHasOneUnambiguousNonNegativeIntegerAnswer() {
        val r = Random(3)
        for (f in QuestionFormat.values().filter { it.op != Operation.GENERAL_KNOWLEDGE }) repeat(500) {
            val q = ArithmeticQuestions.generate(f, r)
            val value = q.answer.toInt()
            assertTrue(q.toString(), value >= 0)
            assertEquals(q.toString(), listOf(value), solutions(q.expression))
            assertMultipleChoice(q)
            assertTrue(q.toString(), q.choices.all { it.toInt() >= 0 })
        }
    }

    @Test fun generalKnowledgeBankIsWellFormed() {
        val bank = GeneralKnowledgeQuestions.BANK
        assertEquals("prompts unique", bank.size, bank.map { it.prompt }.toSet().size)
        for (e in bank) {
            assertEquals(e.prompt, 3, e.distractors.size)
            assertEquals(e.prompt, 4, (e.distractors + e.correct).toSet().size)
        }
        val r = Random(5)
        repeat(500) { assertMultipleChoice(GeneralKnowledgeQuestions.generate(r)) }
        val positions = (1..400).map { GeneralKnowledgeQuestions.generate(r).correctIndex }.toSet()
        assertEquals("correct choice position is shuffled", setOf(0, 1, 2, 3), positions)
    }

    @Test fun isCorrectOnlyForTheAnswerChoice() {
        val q = ArithmeticQuestions.generate(QuestionFormat.ADD_TWO, Random(6))
        q.choices.indices.forEach { assertEquals(it == q.correctIndex, q.isCorrect(it)) }
        assertFalse(q.isCorrect(null)); assertFalse(q.isCorrect(-1)); assertFalse(q.isCorrect(4))
    }

    @Test fun allSupportedFormatsAreUsed() {
        val r = Random(4)
        val seen = (1..3_000).flatMap { ArithmeticQuestions.challengeSet(r) }.map { it.format }.toSet()
        assertEquals(QuestionFormat.values().toSet(), seen)
    }

    private fun assertMultipleChoice(q: Question) {
        assertEquals(q.toString(), ArithmeticQuestions.CHOICES, q.choices.size)
        assertEquals(q.toString(), q.choices.size, q.choices.toSet().size)
        assertEquals(q.toString(), 1, q.choices.count { it == q.answer })
    }

    @Test fun retryDelays() {
        assertEquals(listOf(0, 0, 10, 20, 30, 40, 50, 60, 60, 60), (1..10).map(RetryPolicy::delaySeconds))
    }
}
