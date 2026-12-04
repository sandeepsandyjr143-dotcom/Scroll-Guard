package com.scrollguard.commitment

import kotlin.random.Random

/**
 * Offline arithmetic for the commitment challenge. Every question has exactly one non-negative
 * integer answer; no fractions, decimals or negative results. Behavioural friction only — never
 * an authentication or security boundary.
 */
enum class Operation { ADDITION, SUBTRACTION, MULTIPLICATION }

enum class QuestionFormat(val op: Operation) {
    ADD_TWO(Operation.ADDITION), ADD_THREE(Operation.ADDITION), ADD_MISSING_FIRST(Operation.ADDITION),
    ADD_MISSING_SECOND(Operation.ADDITION), ADD_MISSING_RESULT(Operation.ADDITION),
    SUB_TWO(Operation.SUBTRACTION), SUB_SEQUENTIAL(Operation.SUBTRACTION), SUB_MISSING_FIRST(Operation.SUBTRACTION),
    SUB_MISSING_SECOND(Operation.SUBTRACTION), SUB_MISSING_RESULT(Operation.SUBTRACTION),
    MUL_STANDARD(Operation.MULTIPLICATION), MUL_MISSING_MULTIPLIER(Operation.MULTIPLICATION),
    MUL_MISSING_MULTIPLICAND(Operation.MULTIPLICATION), MUL_MISSING_PRODUCT(Operation.MULTIPLICATION);

    companion object {
        fun of(op: Operation) = values().filter { it.op == op }
    }
}

data class Question(val format: QuestionFormat, val expression: String, val answer: Int) {
    val operation: Operation get() = format.op
}

object ArithmeticQuestions {
    const val MINUS = "−"
    const val TIMES = "×"

    /** Exactly two additions, two subtractions and one multiplication, in random order. */
    val DISTRIBUTION = listOf(Operation.ADDITION, Operation.ADDITION, Operation.SUBTRACTION,
        Operation.SUBTRACTION, Operation.MULTIPLICATION)

    fun challengeSet(random: Random): List<Question> = DISTRIBUTION.shuffled(random).map { generate(it, random) }

    fun generate(op: Operation, random: Random): Question =
        generate(QuestionFormat.of(op).random(random), random)

    fun generate(f: QuestionFormat, r: Random): Question = when (f) {
        QuestionFormat.ADD_TWO -> { val a = r.nextInt(12, 90); val b = r.nextInt(12, 90); Question(f, "$a + $b", a + b) }
        QuestionFormat.ADD_THREE -> { val a = r.nextInt(5, 40); val b = r.nextInt(5, 40); val c = r.nextInt(5, 40); Question(f, "$a + $b + $c", a + b + c) }
        QuestionFormat.ADD_MISSING_FIRST -> { val a = r.nextInt(11, 80); val b = r.nextInt(11, 80); Question(f, "? + $b = ${a + b}", a) }
        QuestionFormat.ADD_MISSING_SECOND -> { val a = r.nextInt(11, 80); val b = r.nextInt(11, 80); Question(f, "$a + ? = ${a + b}", b) }
        QuestionFormat.ADD_MISSING_RESULT -> { val a = r.nextInt(12, 90); val b = r.nextInt(12, 90); Question(f, "$a + $b = ?", a + b) }
        QuestionFormat.SUB_TWO -> { val a = r.nextInt(40, 100); val b = r.nextInt(11, a - 5); Question(f, "$a $MINUS $b", a - b) }
        QuestionFormat.SUB_SEQUENTIAL -> {
            val a = r.nextInt(70, 121); val b = r.nextInt(10, 31); val c = r.nextInt(10, a - b - 4)
            Question(f, "$a $MINUS $b $MINUS $c", a - b - c)
        }
        QuestionFormat.SUB_MISSING_FIRST -> { val b = r.nextInt(11, 50); val c = r.nextInt(11, 60); Question(f, "? $MINUS $b = $c", b + c) }
        QuestionFormat.SUB_MISSING_SECOND -> { val a = r.nextInt(40, 100); val b = r.nextInt(11, a - 5); Question(f, "$a $MINUS ? = ${a - b}", b) }
        QuestionFormat.SUB_MISSING_RESULT -> { val a = r.nextInt(40, 100); val b = r.nextInt(11, a - 5); Question(f, "$a $MINUS $b = ?", a - b) }
        QuestionFormat.MUL_STANDARD -> { val a = r.nextInt(3, 13); val b = r.nextInt(3, 13); Question(f, "$a $TIMES $b", a * b) }
        // Factors ≥ 2 keep the missing factor unique (0 would make "0 × ? = 0" ambiguous).
        QuestionFormat.MUL_MISSING_MULTIPLIER -> { val a = r.nextInt(3, 13); val b = r.nextInt(2, 13); Question(f, "$a $TIMES ? = ${a * b}", b) }
        QuestionFormat.MUL_MISSING_MULTIPLICAND -> { val a = r.nextInt(2, 13); val b = r.nextInt(3, 13); Question(f, "? $TIMES $b = ${a * b}", a) }
        QuestionFormat.MUL_MISSING_PRODUCT -> { val a = r.nextInt(3, 13); val b = r.nextInt(3, 13); Question(f, "$a $TIMES $b = ?", a * b) }
    }
}

/** Retry delay after the n-th incorrect submission of one challenge (n ≥ 1). */
object RetryPolicy {
    const val FREE_FAILURES = 2
    const val STEP_SECONDS = 10
    /** Owner-approved safety/accessibility ceiling; never longer, never a device lock. */
    const val MAX_SECONDS = 60

    fun delaySeconds(failures: Int): Int =
        if (failures <= FREE_FAILURES) 0 else minOf(MAX_SECONDS, (failures - FREE_FAILURES) * STEP_SECONDS)
}
