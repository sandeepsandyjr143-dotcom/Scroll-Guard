package com.scrollguard.commitment

import kotlin.random.Random

/**
 * Offline questions for the voluntary commitment challenge (Final UI/UX handoff §5): exactly five
 * sequential multiple-choice stages — three arithmetic (one addition, one subtraction, one
 * multiplication) and two general knowledge — each with one clear correct answer among four
 * shuffled choices. Arithmetic answers are non-negative integers; no fractions or negatives.
 * Behavioural friction only — never an authentication or security boundary.
 */
enum class Operation { ADDITION, SUBTRACTION, MULTIPLICATION, GENERAL_KNOWLEDGE }

enum class QuestionFormat(val op: Operation) {
    ADD_TWO(Operation.ADDITION), ADD_THREE(Operation.ADDITION), ADD_MISSING_FIRST(Operation.ADDITION),
    ADD_MISSING_SECOND(Operation.ADDITION), ADD_MISSING_RESULT(Operation.ADDITION),
    SUB_TWO(Operation.SUBTRACTION), SUB_SEQUENTIAL(Operation.SUBTRACTION), SUB_MISSING_FIRST(Operation.SUBTRACTION),
    SUB_MISSING_SECOND(Operation.SUBTRACTION), SUB_MISSING_RESULT(Operation.SUBTRACTION),
    MUL_STANDARD(Operation.MULTIPLICATION), MUL_MISSING_MULTIPLIER(Operation.MULTIPLICATION),
    MUL_MISSING_MULTIPLICAND(Operation.MULTIPLICATION), MUL_MISSING_PRODUCT(Operation.MULTIPLICATION),
    GK_CHOICE(Operation.GENERAL_KNOWLEDGE);

    companion object {
        fun of(op: Operation) = values().filter { it.op == op }
    }
}

/**
 * One stage. [expression] is the arithmetic expression or the general-knowledge prompt, [answer]
 * the correct choice label and [choices] the four shuffled labels shown (answer included once).
 */
data class Question(
    val format: QuestionFormat,
    val expression: String,
    val answer: String,
    val choices: List<String>
) {
    val operation: Operation get() = format.op
    val correctIndex: Int get() = choices.indexOf(answer)
    fun isCorrect(choiceIndex: Int?): Boolean = choiceIndex != null && choices.getOrNull(choiceIndex) == answer
}

object ArithmeticQuestions {
    const val MINUS = "−"
    const val TIMES = "×"
    const val CHOICES = 4

    /** One addition, one subtraction, one multiplication and two general-knowledge stages. */
    val DISTRIBUTION = listOf(Operation.ADDITION, Operation.SUBTRACTION, Operation.MULTIPLICATION,
        Operation.GENERAL_KNOWLEDGE, Operation.GENERAL_KNOWLEDGE)

    fun challengeSet(random: Random): List<Question> {
        val used = HashSet<String>()
        return DISTRIBUTION.shuffled(random).map { op -> generate(op, random, used).also { used += it.expression } }
    }

    /** A fresh question of [op]; general-knowledge prompts in [excludePrompts] are not reused. */
    fun generate(op: Operation, random: Random, excludePrompts: Set<String> = emptySet()): Question =
        if (op == Operation.GENERAL_KNOWLEDGE) GeneralKnowledgeQuestions.generate(random, excludePrompts)
        else generate(QuestionFormat.of(op).random(random), random)

    fun generate(f: QuestionFormat, r: Random): Question {
        val (expr, value) = arithmetic(f, r)
        return Question(f, expr, value.toString(), numericChoices(value, r))
    }

    /** The expression and its single integer solution. */
    fun arithmetic(f: QuestionFormat, r: Random): Pair<String, Int> = when (f) {
        QuestionFormat.ADD_TWO -> { val a = r.nextInt(12, 90); val b = r.nextInt(12, 90); "$a + $b" to a + b }
        QuestionFormat.ADD_THREE -> { val a = r.nextInt(5, 40); val b = r.nextInt(5, 40); val c = r.nextInt(5, 40); "$a + $b + $c" to a + b + c }
        QuestionFormat.ADD_MISSING_FIRST -> { val a = r.nextInt(11, 80); val b = r.nextInt(11, 80); "? + $b = ${a + b}" to a }
        QuestionFormat.ADD_MISSING_SECOND -> { val a = r.nextInt(11, 80); val b = r.nextInt(11, 80); "$a + ? = ${a + b}" to b }
        QuestionFormat.ADD_MISSING_RESULT -> { val a = r.nextInt(12, 90); val b = r.nextInt(12, 90); "$a + $b = ?" to a + b }
        QuestionFormat.SUB_TWO -> { val a = r.nextInt(40, 100); val b = r.nextInt(11, a - 5); "$a $MINUS $b" to a - b }
        QuestionFormat.SUB_SEQUENTIAL -> {
            val a = r.nextInt(70, 121); val b = r.nextInt(10, 31); val c = r.nextInt(10, a - b - 4)
            "$a $MINUS $b $MINUS $c" to a - b - c
        }
        QuestionFormat.SUB_MISSING_FIRST -> { val b = r.nextInt(11, 50); val c = r.nextInt(11, 60); "? $MINUS $b = $c" to b + c }
        QuestionFormat.SUB_MISSING_SECOND -> { val a = r.nextInt(40, 100); val b = r.nextInt(11, a - 5); "$a $MINUS ? = ${a - b}" to b }
        QuestionFormat.SUB_MISSING_RESULT -> { val a = r.nextInt(40, 100); val b = r.nextInt(11, a - 5); "$a $MINUS $b = ?" to a - b }
        QuestionFormat.MUL_STANDARD -> { val a = r.nextInt(3, 13); val b = r.nextInt(3, 13); "$a $TIMES $b" to a * b }
        // Factors ≥ 2 keep the missing factor unique (0 would make "0 × ? = 0" ambiguous).
        QuestionFormat.MUL_MISSING_MULTIPLIER -> { val a = r.nextInt(3, 13); val b = r.nextInt(2, 13); "$a $TIMES ? = ${a * b}" to b }
        QuestionFormat.MUL_MISSING_MULTIPLICAND -> { val a = r.nextInt(2, 13); val b = r.nextInt(3, 13); "? $TIMES $b = ${a * b}" to a }
        QuestionFormat.MUL_MISSING_PRODUCT -> { val a = r.nextInt(3, 13); val b = r.nextInt(3, 13); "$a $TIMES $b = ?" to a * b }
        QuestionFormat.GK_CHOICE -> throw IllegalArgumentException("general knowledge has no arithmetic form")
    }

    /** The answer plus three distinct, plausible, non-negative distractors, shuffled. */
    fun numericChoices(answer: Int, r: Random): List<String> {
        val offsets = listOf(1, 2, 3, 5, 9, 10, 11, 20).flatMap { listOf(it, -it) }.shuffled(r)
        val distractors = LinkedHashSet<Int>()
        for (o in offsets) {
            val v = answer + o
            if (v >= 0) distractors += v
            if (distractors.size == CHOICES - 1) break
        }
        return (distractors.map { it.toString() } + answer.toString()).shuffled(r)
    }
}

/** Retry delay after the n-th incorrect submission of one challenge (n ≥ 1): 0, 0, 10 … 60 s. */
object RetryPolicy {
    const val FREE_FAILURES = 2
    const val STEP_SECONDS = 10
    /** Owner-approved safety/accessibility ceiling; never longer, never a device lock. */
    const val MAX_SECONDS = 60

    fun delaySeconds(failures: Int): Int =
        if (failures <= FREE_FAILURES) 0 else minOf(MAX_SECONDS, (failures - FREE_FAILURES) * STEP_SECONDS)
}
