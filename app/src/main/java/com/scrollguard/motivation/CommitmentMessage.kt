package com.scrollguard.motivation

import android.content.Context

/**
 * Structured local content model for MinuteMine's 5,000-message offline psychological
 * commitment library (bundled at assets/motivation/commitment_messages.jsonl).
 */
enum class CommitmentCategory(val id: String, val displayName: String) {
    FUTURE_SELF_AMBITION("future_self_ambition", "Future Self and Ambition"),
    REALITY_CHECKS("reality_checks", "Hard-Hitting Reality Checks"),
    TIME_OPPORTUNITY_COST("time_opportunity_cost", "Time and Opportunity Cost"),
    SELF_COMMITMENT("self_commitment", "Self-Commitment and Promises"),
    SOCIAL_MEDIA_ALGORITHM("social_media_algorithm", "Social Media and Algorithm Awareness"),
    COMEBACK_RESILIENCE("comeback_resilience", "Comeback and Resilience"),
    STUDENT_EXAM("student_exam", "Student and Exam Motivation"),
    CAREER_BUSINESS("career_business", "Career, Business and Entrepreneurship"),
    PSYCHOLOGICAL_REFLECTION("psychological_reflection", "Psychological Reflection Questions"),
    DISCIPLINE_GROWTH("discipline_growth", "Discipline and Personal Growth");

    companion object {
        private val byId = values().associateBy { it.id }
        fun fromId(id: String): CommitmentCategory? = byId[id]
        fun displayNameFor(id: String): String = byId[id]?.displayName ?: id
    }
}

enum class CommitmentTone {
    GENTLE,
    DIRECT,
    INTENSE;

    companion object {
        fun fromString(raw: String): CommitmentTone? = when (raw.trim().uppercase()) {
            "GENTLE" -> GENTLE
            "DIRECT" -> DIRECT
            "INTENSE" -> INTENSE
            else -> null
        }
    }
}

data class CommitmentMessage(
    val id: String,
    val categoryId: String,
    val headline: String,
    val supportingMessage: String,
    val tone: CommitmentTone,
    val applicableProfiles: Set<String>,
    val applicableContexts: Set<String>,
    val reflectionQuestion: String?,
    val contentVersion: Int
)

/**
 * Voluntary, locally stored onboarding preferences (coordinated with Welcome/Onboarding).
 * Users who skip onboarding receive the full general commitment experience.
 * Never transmitted externally.
 */
data class OnboardingPreferences(
    val profiles: Set<String> = emptySet(),
    val goals: Set<String> = emptySet(),
    val preferredTone: CommitmentTone? = null,
    val skipped: Boolean = false
) {
    val effectiveTags: Set<String>
        get() = (profiles + goals).map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
}

object OnboardingPreferencesStore {
    private const val PREFS_ONBOARDING = "minutemine_onboarding"
    private const val KEY_PROFILES = "onboarding_profiles"
    private const val KEY_GOALS = "onboarding_goals"
    private const val KEY_PREFERRED_TONE = "onboarding_preferred_tone"
    private const val KEY_SKIPPED = "onboarding_skipped"

    fun load(context: Context): OnboardingPreferences {
        val p = context.getSharedPreferences(PREFS_ONBOARDING, Context.MODE_PRIVATE)
        val profiles = p.getStringSet(KEY_PROFILES, emptySet())?.toMutableSet() ?: mutableSetOf()
        val goals = p.getStringSet(KEY_GOALS, emptySet())?.toMutableSet() ?: mutableSetOf()

        // Coordinate with Codex's OnboardingRepository keys in minutemine_onboarding
        when (p.getString("profile", null)) {
            "STUDENT" -> profiles.add("student")
            "EXAM_PREPARATION" -> profiles.add("exam_aspirant")
            "PROFESSIONAL", "FREELANCER" -> profiles.add("working_professional")
            "BUSINESS_OWNER" -> profiles.add("business_owner")
        }
        p.getStringSet("goals", emptySet()).orEmpty().forEach { g ->
            when (g) {
                "LESS_SCROLLING" -> goals.add("reduce_screen_time")
                "STUDY_FOCUS" -> goals.add("student")
                "WORK_FOCUS" -> goals.add("working_professional")
                "BETTER_HABITS", "TIME_MANAGEMENT", "PERSONAL_TIME" -> goals.add("personal_development")
                "BETTER_SLEEP" -> goals.add("improve_sleep")
            }
        }

        val tone = p.getString(KEY_PREFERRED_TONE, null)?.let { CommitmentTone.fromString(it) }
        val skipped = p.getBoolean(KEY_SKIPPED, false)
        return OnboardingPreferences(profiles, goals, tone, skipped)
    }

    fun save(context: Context, prefs: OnboardingPreferences) {
        context.getSharedPreferences(PREFS_ONBOARDING, Context.MODE_PRIVATE).edit()
            .putStringSet(KEY_PROFILES, prefs.profiles)
            .putStringSet(KEY_GOALS, prefs.goals)
            .putString(KEY_PREFERRED_TONE, prefs.preferredTone?.name)
            .putBoolean(KEY_SKIPPED, prefs.skipped)
            .apply()
    }
}

/**
 * Pure-Kotlin JSONL parser for commitment_messages.jsonl.
 * Avoids external JSON library dependencies and works identically on Android & JVM unit tests.
 */
object CommitmentMessageLibrary {

    /** [requireKnownCategory] false: Personal Edition sets (PersonalMessages) with their own
     *  categories, which never enter the challenge's category rotation. */
    fun parseJsonl(jsonl: String, requireKnownCategory: Boolean = true): List<CommitmentMessage> {
        val seenIds = HashSet<String>(5100)
        val result = ArrayList<CommitmentMessage>(5000)
        jsonl.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty() || !line.startsWith("{")) return@forEach
            val msg = parseLine(line, requireKnownCategory) ?: return@forEach
            if (seenIds.add(msg.id)) {
                result.add(msg)
            }
        }
        return result
    }

    internal fun parseLine(line: String, requireKnownCategory: Boolean = true): CommitmentMessage? {
        val fields = parseFlatJsonObject(line) ?: return null
        val id = fields["id"] as? String ?: return null
        val categoryId = fields["categoryId"] as? String ?: return null
        val headline = fields["headline"] as? String ?: return null
        val supporting = fields["supportingMessage"] as? String ?: return null
        val toneStr = fields["tone"] as? String ?: return null
        val tone = CommitmentTone.fromString(toneStr) ?: return null
        if (id.isBlank() || (requireKnownCategory && CommitmentCategory.fromId(categoryId) == null) ||
            headline.isBlank() || supporting.isBlank()
        ) {
            return null
        }
        @Suppress("UNCHECKED_CAST")
        val profiles = (fields["profiles"] as? List<String>)?.toSet() ?: emptySet()
        @Suppress("UNCHECKED_CAST")
        val contexts = (fields["contexts"] as? List<String>)?.toSet() ?: emptySet()
        val reflection = (fields["reflectionQuestion"] as? String)?.takeIf { it.isNotBlank() }
        val version = (fields["version"] as? Number)?.toInt() ?: 1

        return CommitmentMessage(
            id = id,
            categoryId = categoryId,
            headline = headline,
            supportingMessage = supporting,
            tone = tone,
            applicableProfiles = profiles,
            applicableContexts = contexts,
            reflectionQuestion = reflection,
            contentVersion = version
        )
    }

    private fun parseFlatJsonObject(s: String): Map<String, Any?>? {
        var i = 0
        val n = s.length
        fun skipWs() {
            while (i < n && s[i].isWhitespace()) i++
        }

        fun readString(): String? {
            if (i >= n || s[i] != '"') return null
            i++
            val sb = StringBuilder()
            while (i < n) {
                val c = s[i++]
                if (c == '"') return sb.toString()
                if (c == '\\') {
                    if (i >= n) return null
                    when (val esc = s[i++]) {
                        '"', '\\', '/' -> sb.append(esc)
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (i + 4 > n) return null
                            val hex = s.substring(i, i + 4)
                            sb.append(hex.toInt(16).toChar())
                            i += 4
                        }
                        else -> sb.append(esc)
                    }
                } else {
                    sb.append(c)
                }
            }
            return null
        }

        fun readValue(): Any? {
            skipWs()
            if (i >= n) return null
            return when (s[i]) {
                '"' -> readString()
                '[' -> {
                    i++
                    val list = ArrayList<String>()
                    skipWs()
                    if (i < n && s[i] == ']') {
                        i++
                        return list
                    }
                    while (i < n) {
                        skipWs()
                        val item = readString() ?: return null
                        list.add(item)
                        skipWs()
                        if (i < n && s[i] == ',') {
                            i++
                        } else if (i < n && s[i] == ']') {
                            i++
                            break
                        } else {
                            return null
                        }
                    }
                    list
                }
                'n' -> {
                    if (s.startsWith("null", i)) {
                        i += 4
                        null
                    } else null
                }
                else -> {
                    val start = i
                    while (i < n && (s[i].isDigit() || s[i] == '-')) i++
                    s.substring(start, i).toIntOrNull()
                }
            }
        }

        skipWs()
        if (i >= n || s[i] != '{') return null
        i++
        val map = HashMap<String, Any?>(12)
        skipWs()
        if (i < n && s[i] == '}') return map
        while (i < n) {
            skipWs()
            val key = readString() ?: return null
            skipWs()
            if (i >= n || s[i] != ':') return null
            i++
            val value = readValue()
            map[key] = value
            skipWs()
            if (i < n && s[i] == ',') {
                i++
            } else if (i < n && s[i] == '}') {
                i++
                break
            } else {
                return null
            }
        }
        return map
    }
}
