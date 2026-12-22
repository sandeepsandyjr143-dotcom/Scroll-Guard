package com.scrollguard.commitment

import kotlin.random.Random

/**
 * Offline general-knowledge bank for 2 of the 5 commitment stages. Every entry has exactly one
 * clearly correct answer and three distractors that are unambiguously wrong; choices are
 * shuffled per question. No network, no personal data.
 */
object GeneralKnowledgeQuestions {

    data class Entry(val prompt: String, val correct: String, val distractors: List<String>)

    val BANK = listOf(
        Entry("Which planet is called the Red Planet?", "Mars", listOf("Venus", "Saturn", "Jupiter")),
        Entry("How many minutes are in two hours?", "120", listOf("90", "100", "150")),
        Entry("Which ocean is the largest on Earth?", "Pacific Ocean", listOf("Atlantic Ocean", "Indian Ocean", "Arctic Ocean")),
        Entry("Which gas do plants mainly absorb for photosynthesis?", "Carbon dioxide", listOf("Nitrogen", "Oxygen", "Helium")),
        Entry("How many continents are there on Earth?", "7", listOf("5", "6", "8")),
        Entry("Which instrument measures air pressure?", "Barometer", listOf("Thermometer", "Compass", "Ruler")),
        Entry("What is the chemical formula for water?", "H2O", listOf("CO2", "O2", "NaCl")),
        Entry("Which organ pumps blood through the human body?", "Heart", listOf("Lungs", "Liver", "Kidney")),
        Entry("How many sides does a hexagon have?", "6", listOf("5", "7", "8")),
        Entry("Which star is at the centre of our solar system?", "The Sun", listOf("Polaris", "Sirius", "Betelgeuse")),
        Entry("At what temperature does pure water freeze at sea level?", "0 °C", listOf("-10 °C", "10 °C", "32 °C")),
        Entry("Which metal is liquid at room temperature?", "Mercury", listOf("Aluminium", "Copper", "Iron")),
        Entry("How many days are in a non-leap year?", "365", listOf("360", "364", "366")),
        Entry("Which mammal can truly fly?", "Bat", listOf("Flying squirrel", "Penguin", "Ostrich")),
        Entry("What is the capital city of Japan?", "Tokyo", listOf("Kyoto", "Osaka", "Seoul")),
        Entry("Which planet is closest to the Sun?", "Mercury", listOf("Venus", "Earth", "Mars")),
        Entry("How many degrees are in a right angle?", "90°", listOf("45°", "120°", "180°")),
        Entry("Which vitamin does skin make in sunlight?", "Vitamin D", listOf("Vitamin C", "Vitamin B12", "Vitamin K")),
        Entry("What is the hardest natural mineral?", "Diamond", listOf("Quartz", "Granite", "Talc")),
        Entry("Which river flows through Egypt?", "Nile", listOf("Amazon", "Danube", "Yangtze")),
        Entry("How many seconds are in one minute?", "60", listOf("30", "50", "100")),
        Entry("Which force keeps planets in orbit around the Sun?", "Gravity", listOf("Magnetism", "Friction", "Buoyancy")),
        Entry("What is the largest land animal?", "African elephant", listOf("Giraffe", "Hippopotamus", "Rhinoceros")),
        Entry("Which instrument usually has 88 keys?", "Piano", listOf("Violin", "Flute", "Trumpet")),
        Entry("How many hours are in one day?", "24", listOf("12", "20", "36")),
        Entry("How many legs does a spider have?", "8", listOf("6", "10", "4")),
        Entry("Which colour do you get by mixing blue and yellow paint?", "Green", listOf("Purple", "Orange", "Pink")),
        Entry("Which is the shortest month of the year?", "February", listOf("April", "June", "November")),
        Entry("Which shape has three sides?", "Triangle", listOf("Square", "Circle", "Pentagon")),
        Entry("Which is the largest planet in our solar system?", "Jupiter", listOf("Earth", "Mars", "Mercury"))
    )

    /** A question from an entry not in [excludePrompts] (falls back to the whole bank). */
    fun generate(random: Random, excludePrompts: Set<String> = emptySet()): Question {
        val pool = BANK.filter { it.prompt !in excludePrompts }.ifEmpty { BANK }
        val e = pool.random(random)
        return Question(QuestionFormat.GK_CHOICE, e.prompt, e.correct, (e.distractors + e.correct).shuffled(random))
    }
}
