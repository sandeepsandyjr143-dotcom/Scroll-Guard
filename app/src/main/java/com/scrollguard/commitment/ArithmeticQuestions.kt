package com.scrollguard.commitment

import kotlin.random.Random

/**
 * Offline questions for the voluntary commitment challenge (owner decision DEC22, superseding the
 * 3+2 handoff): exactly five sequential multiple-choice stages — two mathematics (two different
 * operations out of addition, subtraction and multiplication), two logical reasoning and one
 * general knowledge — in random order, each with one clear correct answer among four shuffled
 * choices. Arithmetic answers are non-negative integers; no fractions or negatives.
 * Behavioural friction only — never an authentication or security boundary.
 */
enum class Operation { ADDITION, SUBTRACTION, MULTIPLICATION, LOGICAL_REASONING, GENERAL_KNOWLEDGE;
    val isMath: Boolean get() = this == ADDITION || this == SUBTRACTION || this == MULTIPLICATION
}

enum class QuestionFormat(val op: Operation) {
    ADD_TWO(Operation.ADDITION), ADD_THREE(Operation.ADDITION), ADD_MISSING_FIRST(Operation.ADDITION),
    ADD_MISSING_SECOND(Operation.ADDITION), ADD_MISSING_RESULT(Operation.ADDITION),
    SUB_TWO(Operation.SUBTRACTION), SUB_SEQUENTIAL(Operation.SUBTRACTION), SUB_MISSING_FIRST(Operation.SUBTRACTION),
    SUB_MISSING_SECOND(Operation.SUBTRACTION), SUB_MISSING_RESULT(Operation.SUBTRACTION),
    MUL_STANDARD(Operation.MULTIPLICATION), MUL_MISSING_MULTIPLIER(Operation.MULTIPLICATION),
    MUL_MISSING_MULTIPLICAND(Operation.MULTIPLICATION), MUL_MISSING_PRODUCT(Operation.MULTIPLICATION),
    LOGIC_CHOICE(Operation.LOGICAL_REASONING), LOGIC_SEQUENCE(Operation.LOGICAL_REASONING),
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

/**
 * How many questions of each kind a challenge asks (hardening brief §7/§9). [STANDARD] (2 maths,
 * 2 logic, 1 general knowledge) guards app rules and focus sessions; [SLEEP] (4/4/2 = ten
 * questions) guards every Sleep-weakening change. Maths questions spread over the three
 * operations, each used at least once when there are three or more.
 */
data class ChallengeSpec(val math: Int, val logic: Int, val generalKnowledge: Int) {
    init { require(math >= 0 && logic >= 0 && generalKnowledge >= 0 && total > 0) }
    val total: Int get() = math + logic + generalKnowledge

    companion object {
        val STANDARD = ChallengeSpec(2, 2, 1)
        val SLEEP = ChallengeSpec(4, 4, 2)

        /** The spec a challenge for [operation] uses. */
        fun forOperation(operation: CommitmentOperation): ChallengeSpec =
            if (operation.isSleepWeakening) SLEEP else STANDARD
    }
}

object ArithmeticQuestions {
    const val MINUS = "−"
    const val TIMES = "×"
    const val CHOICES = 4

    const val MATH_COUNT = 2
    const val LOGIC_COUNT = 2
    const val GK_COUNT = 1
    const val TOTAL = MATH_COUNT + LOGIC_COUNT + GK_COUNT

    private val MATH_OPS = listOf(Operation.ADDITION, Operation.SUBTRACTION, Operation.MULTIPLICATION)

    /** Two different maths operations, two logic and one general-knowledge stage, shuffled. */
    fun distribution(random: Random): List<Operation> = distribution(ChallengeSpec.STANDARD, random)

    /** [spec]'s stages, shuffled. Maths cycles through a shuffled order of the three operations,
     *  so no operation repeats before every one has been used. */
    fun distribution(spec: ChallengeSpec, random: Random): List<Operation> {
        val order = MATH_OPS.shuffled(random)
        val math = List(spec.math) { order[it % order.size] }
        return (math + List(spec.logic) { Operation.LOGICAL_REASONING } +
            List(spec.generalKnowledge) { Operation.GENERAL_KNOWLEDGE }).shuffled(random)
    }

    /**
     * A fresh five-stage set. [recentPrompts] (local cross-challenge history) are avoided where the
     * banks allow, and no prompt repeats within the set.
     */
    fun challengeSet(random: Random, recentPrompts: Set<String> = emptySet()): List<Question> =
        challengeSet(ChallengeSpec.STANDARD, random, recentPrompts)

    fun challengeSet(spec: ChallengeSpec, random: Random, recentPrompts: Set<String> = emptySet()): List<Question> {
        val used = HashSet<String>()
        return distribution(spec, random).map { op ->
            // Within one challenge no prompt repeats: recent history is avoided only while the
            // bank still has unused prompts, the current set always.
            val q = generate(op, random, used + recentPrompts)
            (if (q.expression in used) generate(op, random, used) else q).also { used += it.expression }
        }
    }

    /** A fresh question of [op]; prompts in [excludePrompts] are not reused where avoidable. */
    fun generate(op: Operation, random: Random, excludePrompts: Set<String> = emptySet()): Question = when (op) {
        Operation.GENERAL_KNOWLEDGE -> GeneralKnowledgeQuestions.generate(random, excludePrompts)
        Operation.LOGICAL_REASONING -> LogicQuestions.generate(random, excludePrompts)
        else -> {
            var q = generate(QuestionFormat.of(op).random(random), random)
            repeat(8) { if (q.expression in excludePrompts) q = generate(QuestionFormat.of(op).random(random), random) }
            q
        }
    }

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
        QuestionFormat.GK_CHOICE, QuestionFormat.LOGIC_CHOICE, QuestionFormat.LOGIC_SEQUENCE ->
            throw IllegalArgumentException("$f has no arithmetic form")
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
