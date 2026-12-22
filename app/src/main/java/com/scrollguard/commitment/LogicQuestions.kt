package com.scrollguard.commitment

import kotlin.random.Random

/**
 * Offline logical-reasoning stages for the commitment challenge (owner decision DEC22: two per
 * challenge). Two sources, both with exactly one objectively correct answer among four choices:
 *  - [BANK]: hand-checked everyday reasoning (ordering, syllogisms, analogies, odd one out, days
 *    and directions). Every distractor is wrong under the prompt as written.
 *  - [sequence]: a generated constant-step number sequence; the prompt states the rule ("same
 *    step each time"), so the next term is unique.
 * Kept deliberately easy: friction, not a test, and never an authentication boundary.
 */
object LogicQuestions {

    data class Entry(val prompt: String, val correct: String, val distractors: List<String>)

    val BANK: List<Entry> = listOf(
        Entry("All roses are flowers. All flowers need water. So roses…", "need water", listOf("are trees", "never need water", "are animals")),
        Entry("Tom is taller than Sam. Sam is taller than Raj. Who is the shortest?", "Raj", listOf("Tom", "Sam", "They are all the same height")),
        Entry("Which word does not belong: apple, banana, carrot, mango?", "carrot", listOf("apple", "banana", "mango")),
        Entry("If today is Monday, what day will it be in 3 days?", "Thursday", listOf("Wednesday", "Friday", "Sunday")),
        Entry("Finger is to hand as toe is to…", "foot", listOf("knee", "shoe", "arm")),
        Entry("Which is the odd one out: circle, square, triangle, blue?", "blue", listOf("circle", "square", "triangle")),
        Entry("A is to the left of B. B is to the left of C. Which is furthest left?", "A", listOf("B", "C", "They are in the same place")),
        Entry("All cats have whiskers. Milo is a cat. So Milo…", "has whiskers", listOf("has no whiskers", "is a dog", "can fly")),
        Entry("Book is to reading as fork is to…", "eating", listOf("writing", "drawing", "sleeping")),
        Entry("Which letter comes next: A, C, E, G, ?", "I", listOf("H", "J", "K")),
        Entry("Which number is the odd one out: 2, 4, 7, 8?", "7", listOf("2", "4", "8")),
        Entry("Ana arrived before Ben. Ben arrived before Cara. Who arrived last?", "Cara", listOf("Ana", "Ben", "They arrived together")),
        Entry("It is 3 o'clock now. What time will it be in 4 hours?", "7 o'clock", listOf("6 o'clock", "8 o'clock", "1 o'clock")),
        Entry("Hot is to cold as up is to…", "down", listOf("high", "left", "warm")),
        Entry("Which is the odd one out: dog, cat, eagle, cow?", "eagle", listOf("dog", "cat", "cow")),
        Entry("A box is heavier than a bag. The bag is heavier than a cup. Which is the lightest?", "the cup", listOf("the box", "the bag", "They weigh the same")),
        Entry("Which month comes two months after March?", "May", listOf("April", "June", "July")),
        Entry("Which shape has the most sides?", "hexagon", listOf("triangle", "square", "pentagon")),
        Entry("Bird is to nest as spider is to…", "web", listOf("hive", "kennel", "stable")),
        Entry("Which is the odd one out: Monday, Friday, July, Sunday?", "July", listOf("Monday", "Friday", "Sunday")),
        Entry("No fish can walk. A trout is a fish. So a trout…", "cannot walk", listOf("can walk", "is a bird", "has legs")),
        Entry("Which letter comes next: Z, Y, X, W, ?", "V", listOf("U", "T", "A")),
        Entry("Five people stand in a line. Mia is exactly in the middle. How many people are in front of her?", "2", listOf("1", "3", "4")),
        Entry("Which word does not belong: red, green, yellow, chair?", "chair", listOf("red", "green", "yellow")),
        Entry("Pen is to writing as knife is to…", "cutting", listOf("cooking", "drinking", "reading")),
        Entry("You face north and turn right. Which direction do you face now?", "East", listOf("West", "South", "North")),
        Entry("These are square numbers: 1, 4, 9, 16, ?", "25", listOf("20", "24", "36")),
        Entry("Which is the odd one out: piano, guitar, violin, hammer?", "hammer", listOf("piano", "guitar", "violin")),
        Entry("Lina has more books than Omar. Omar has more books than Priya. Who has the most books?", "Lina", listOf("Omar", "Priya", "They have the same")),
        Entry("Water is to drink as bread is to…", "eat", listOf("read", "sleep", "run")),
        Entry("If yesterday was Friday, what day is tomorrow?", "Sunday", listOf("Saturday", "Monday", "Thursday")),
        Entry("Which number is the odd one out: 10, 20, 30, 35?", "35", listOf("10", "20", "30")),
        Entry("A train leaves at 9:00 and the trip takes 2 hours. When does it arrive?", "11:00", listOf("10:00", "12:00", "7:00")),
        Entry("Every student in the class passed. Leo is in the class. So Leo…", "passed", listOf("failed", "was absent", "is a teacher")),
        Entry("Which is the odd one out: kilometre, metre, centimetre, kilogram?", "kilogram", listOf("kilometre", "metre", "centimetre")),
        Entry("Morning is to breakfast as evening is to…", "dinner", listOf("sunrise", "lunch", "alarm"))
    )

    /** A bank entry not in [excludePrompts] (all of them once every entry was excluded). */
    fun fromBank(random: Random, excludePrompts: Set<String> = emptySet()): Question {
        val pool = BANK.filter { it.prompt !in excludePrompts }.ifEmpty { BANK }
        val e = pool.random(random)
        return Question(QuestionFormat.LOGIC_CHOICE, e.prompt, e.correct, (e.distractors + e.correct).shuffled(random))
    }

    /** "Same step each time: 4, 9, 14, 19, ?" — the rule is stated, so the next term is unique. */
    fun sequence(random: Random): Question {
        val start = random.nextInt(1, 21)
        val step = random.nextInt(2, 10)
        val terms = (0 until 4).map { start + it * step }
        val answer = start + 4 * step
        return Question(QuestionFormat.LOGIC_SEQUENCE,
            "Same step each time: ${terms.joinToString(", ")}, ?", answer.toString(),
            ArithmeticQuestions.numericChoices(answer, random))
    }

    /** One logic stage: a sequence or a bank entry; bank prompts in [excludePrompts] are skipped. */
    fun generate(random: Random, excludePrompts: Set<String> = emptySet()): Question {
        if (random.nextInt(3) == 0) {
            val q = sequence(random)
            if (q.expression !in excludePrompts) return q
        }
        return fromBank(random, excludePrompts)
    }
}
