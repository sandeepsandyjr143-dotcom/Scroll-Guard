package com.scrollguard.commitment

import kotlin.random.Random

data class GeneralKnowledgeQuestion(
    val prompt: String,
    val options: List<String>,
    val correctIndex: Int
)

/**
 * Offline general-knowledge multiple-choice bank used for 2 of the 5 stages
 * in the voluntary commitment challenge (1 add + 1 sub + 1 mul + 2 GK = 5).
 */
object GeneralKnowledgeQuestions {

    private data class RawGk(val prompt: String, val correct: String, val distractors: List<String>)

    private val BANK = listOf(
        RawGk("Which planet is called the Red Planet?", "Mars", listOf("Venus", "Saturn", "Jupiter")),
        RawGk("How many minutes are in two hours?", "120", listOf("90", "100", "150")),
        RawGk("Which ocean is the largest on Earth?", "Pacific Ocean", listOf("Atlantic Ocean", "Indian Ocean", "Arctic Ocean")),
        RawGk("What gas do plants primarily absorb for photosynthesis?", "Carbon dioxide", listOf("Nitrogen", "Oxygen", "Helium")),
        RawGk("How many continents are there on Earth?", "7", listOf("5", "6", "8")),
        RawGk("Which instrument measures atmospheric pressure?", "Barometer", listOf("Thermometer", "Altimeter", "Compass")),
        RawGk("What is the chemical symbol for water?", "H2O", listOf("CO2", "O2", "NaCl")),
        RawGk("Which organ pumps blood through the human body?", "Heart", listOf("Lungs", "Liver", "Kidney")),
        RawGk("How many sides does a hexagon have?", "6", listOf("5", "7", "8")),
        RawGk("Which star is at the center of our solar system?", "The Sun", listOf("Polaris", "Sirius", "Betelgeuse")),
        RawGk("What is the freezing point of water in Celsius?", "0°C", listOf("-10°C", "10°C", "32°C")),
        RawGk("Which metal is liquid at room temperature?", "Mercury", listOf("Aluminum", "Copper", "Iron")),
        RawGk("How many days are in a standard non-leap year?", "365", listOf("360", "364", "366")),
        RawGk("Which mammal is capable of true sustained flight?", "Bat", listOf("Flying squirrel", "Penguin", "Ostrich")),
        RawGk("What is the capital city of Japan?", "Tokyo", listOf("Kyoto", "Osaka", "Seoul")),
        RawGk("Which planet is closest to the Sun?", "Mercury", listOf("Venus", "Earth", "Mars")),
        RawGk("How many degrees are in a right angle?", "90°", listOf("45°", "120°", "180°")),
        RawGk("Which vitamin is primarily produced when skin is exposed to sunlight?", "Vitamin D", listOf("Vitamin C", "Vitamin B12", "Vitamin K")),
        RawGk("What is the hardest naturally occurring mineral?", "Diamond", listOf("Quartz", "Granite", "Topaz")),
        RawGk("Which river flows through Egypt into the Mediterranean Sea?", "Nile", listOf("Amazon", "Danube", "Yangtze")),
        RawGk("How many seconds are in one minute?", "60", listOf("30", "50", "100")),
        RawGk("Which force keeps planets in orbit around the Sun?", "Gravity", listOf("Magnetism", "Friction", "Buoyancy")),
        RawGk("What is the largest land mammal?", "African elephant", listOf("Giraffe", "Hippopotamus", "Rhinoceros")),
        RawGk("Which musical instrument has 88 keys on a standard model?", "Piano", listOf("Violin", "Flute", "Trumpet"))
    )

    fun pickTwo(seed: String): List<GeneralKnowledgeQuestion> {
        val r = Random(seed.hashCode().toLong())
        return BANK.shuffled(r).take(2).map { raw ->
            val all = (listOf(raw.correct) + raw.distractors).shuffled(r)
            GeneralKnowledgeQuestion(
                prompt = raw.prompt,
                options = all,
                correctIndex = all.indexOf(raw.correct)
            )
        }
    }

    fun pickSingle(seed: String): GeneralKnowledgeQuestion {
        val r = Random(seed.hashCode().toLong())
        val raw = BANK[r.nextInt(BANK.size)]
        val all = (listOf(raw.correct) + raw.distractors).shuffled(r)
        return GeneralKnowledgeQuestion(raw.prompt, all, all.indexOf(raw.correct))
    }
}
