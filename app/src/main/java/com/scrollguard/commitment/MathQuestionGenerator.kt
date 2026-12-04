package com.scrollguard.commitment

import java.util.Random

enum class MathOperation {
    ADDITION,
    SUBTRACTION,
    MULTIPLICATION
}

enum class MathQuestionFormat {
    ADD_TWO_NUMBER,
    ADD_THREE_NUMBER,
    ADD_MISSING_FIRST,
    ADD_MISSING_SECOND,
    ADD_MISSING_RESULT,
    SUB_TWO_NUMBER,
    SUB_SEQUENTIAL,
    SUB_MISSING_FIRST,
    SUB_MISSING_SECOND,
    SUB_MISSING_RESULT,
    MUL_STANDARD,
    MUL_MISSING_MULTIPLIER,
    MUL_MISSING_MULTIPLICAND,
    MUL_MISSING_PRODUCT
}

data class MathQuestion(
    val operation: MathOperation,
    val format: MathQuestionFormat,
    val expression: String,
    val answer: Int
)

/**
 * Offline mathematical question generator for the 5-stage commitment challenge.
 * Every challenge has exactly 2 addition, 2 subtraction, and 1 multiplication question
 * in randomized order and randomized formats, with one unambiguous positive integer answer.
 */
object MathQuestionGenerator {

    private val ADD_FORMATS = listOf(
        MathQuestionFormat.ADD_TWO_NUMBER,
        MathQuestionFormat.ADD_THREE_NUMBER,
        MathQuestionFormat.ADD_MISSING_FIRST,
        MathQuestionFormat.ADD_MISSING_SECOND,
        MathQuestionFormat.ADD_MISSING_RESULT
    )

    private val SUB_FORMATS = listOf(
        MathQuestionFormat.SUB_TWO_NUMBER,
        MathQuestionFormat.SUB_SEQUENTIAL,
        MathQuestionFormat.SUB_MISSING_FIRST,
        MathQuestionFormat.SUB_MISSING_SECOND,
        MathQuestionFormat.SUB_MISSING_RESULT
    )

    private val MUL_FORMATS = listOf(
        MathQuestionFormat.MUL_STANDARD,
        MathQuestionFormat.MUL_MISSING_MULTIPLIER,
        MathQuestionFormat.MUL_MISSING_MULTIPLICAND,
        MathQuestionFormat.MUL_MISSING_PRODUCT
    )

    fun generateChallengeSet(random: Random = Random()): List<MathQuestion> {
        val ops = mutableListOf(
            MathOperation.ADDITION,
            MathOperation.ADDITION,
            MathOperation.SUBTRACTION,
            MathOperation.SUBTRACTION,
            MathOperation.MULTIPLICATION
        )
        ops.shuffle(random)

        val addFormats = ADD_FORMATS.shuffled(random)
        val subFormats = SUB_FORMATS.shuffled(random)
        var addIdx = 0
        var subIdx = 0

        return ops.map { op ->
            when (op) {
                MathOperation.ADDITION -> generate(op, addFormats[addIdx++], random)
                MathOperation.SUBTRACTION -> generate(op, subFormats[subIdx++], random)
                MathOperation.MULTIPLICATION -> generate(op, MUL_FORMATS[random.nextInt(MUL_FORMATS.size)], random)
            }
        }
    }

    fun generateSingle(operation: MathOperation, random: Random = Random()): MathQuestion {
        val format = when (operation) {
            MathOperation.ADDITION -> ADD_FORMATS[random.nextInt(ADD_FORMATS.size)]
            MathOperation.SUBTRACTION -> SUB_FORMATS[random.nextInt(SUB_FORMATS.size)]
            MathOperation.MULTIPLICATION -> MUL_FORMATS[random.nextInt(MUL_FORMATS.size)]
        }
        return generate(operation, format, random)
    }

    fun generate(
        operation: MathOperation,
        format: MathQuestionFormat,
        random: Random = Random()
    ): MathQuestion = when (format) {
        MathQuestionFormat.ADD_TWO_NUMBER -> {
            val a = 15 + random.nextInt(81) // 15..95
            val b = 15 + random.nextInt(81)
            MathQuestion(operation, format, "$a + $b", a + b)
        }
        MathQuestionFormat.ADD_THREE_NUMBER -> {
            val a = 11 + random.nextInt(39) // 11..49
            val b = 11 + random.nextInt(39)
            val c = 11 + random.nextInt(39)
            MathQuestion(operation, format, "$a + $b + $c", a + b + c)
        }
        MathQuestionFormat.ADD_MISSING_FIRST -> {
            val a = 12 + random.nextInt(54) // 12..65
            val b = 12 + random.nextInt(54)
            val sum = a + b
            MathQuestion(operation, format, "? + $b = $sum", a)
        }
        MathQuestionFormat.ADD_MISSING_SECOND -> {
            val a = 12 + random.nextInt(54)
            val b = 12 + random.nextInt(54)
            val sum = a + b
            MathQuestion(operation, format, "$a + ? = $sum", b)
        }
        MathQuestionFormat.ADD_MISSING_RESULT -> {
            val a = 15 + random.nextInt(81)
            val b = 15 + random.nextInt(81)
            MathQuestion(operation, format, "$a + $b = ?", a + b)
        }
        MathQuestionFormat.SUB_TWO_NUMBER -> {
            val b = 12 + random.nextInt(54) // 12..65
            val ans = 12 + random.nextInt(64) // 12..75
            val a = ans + b
            MathQuestion(operation, format, "$a − $b", ans)
        }
        MathQuestionFormat.SUB_SEQUENTIAL -> {
            val ans = 10 + random.nextInt(41) // 10..50
            val b = 12 + random.nextInt(24) // 12..35
            val c = 12 + random.nextInt(24)
            val a = ans + b + c
            MathQuestion(operation, format, "$a − $b − $c", ans)
        }
        MathQuestionFormat.SUB_MISSING_FIRST -> {
            val b = 12 + random.nextInt(44) // 12..55
            val c = 15 + random.nextInt(51) // 15..65
            val ans = b + c
            MathQuestion(operation, format, "? − $b = $c", ans)
        }
        MathQuestionFormat.SUB_MISSING_SECOND -> {
            val ans = 12 + random.nextInt(44)
            val c = 15 + random.nextInt(51)
            val a = ans + c
            MathQuestion(operation, format, "$a − ? = $c", ans)
        }
        MathQuestionFormat.SUB_MISSING_RESULT -> {
            val b = 12 + random.nextInt(54)
            val ans = 12 + random.nextInt(64)
            val a = ans + b
            MathQuestion(operation, format, "$a − $b = ?", ans)
        }
        MathQuestionFormat.MUL_STANDARD -> {
            val a = 4 + random.nextInt(12) // 4..15
            val b = 4 + random.nextInt(9)  // 4..12
            MathQuestion(operation, format, "$a × $b", a * b)
        }
        MathQuestionFormat.MUL_MISSING_MULTIPLIER -> {
            val a = 4 + random.nextInt(9) // 4..12
            val b = 4 + random.nextInt(9)
            val prod = a * b
            MathQuestion(operation, format, "$a × ? = $prod", b)
        }
        MathQuestionFormat.MUL_MISSING_MULTIPLICAND -> {
            val a = 4 + random.nextInt(9)
            val b = 4 + random.nextInt(9)
            val prod = a * b
            MathQuestion(operation, format, "? × $b = $prod", a)
        }
        MathQuestionFormat.MUL_MISSING_PRODUCT -> {
            val a = 4 + random.nextInt(12)
            val b = 4 + random.nextInt(9)
            MathQuestion(operation, format, "$a × $b = ?", a * b)
        }
    }
}
