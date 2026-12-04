package com.scrollguard.commitment

import kotlin.random.Random

/**
 * Offline commitment-message library (assets/commitment/NN_<category>.tsv). One file per
 * category, UTF-8, '#' comments. Header lines:
 *   #category=<id>      (one of [CommitmentCategory])
 *   #version=<int>      (content version)
 * Message lines (tab separated):
 *   id  tone  profiles  contexts  headline  support  [question]
 *   - tone: G (gentle) | D (direct) | I (intense)
 *   - profiles: '*' or comma list of [Profiles]; contexts: '*' or comma list of [Contexts]
 * No network, no Firebase, no generated text: every entry is a hand-written line in the asset.
 */
enum class CommitmentCategory(val id: String, val number: Int) {
    FUTURE_SELF("future_self", 1),
    REALITY_CHECK("reality_check", 2),
    OPPORTUNITY_COST("opportunity_cost", 3),
    SELF_COMMITMENT("self_commitment", 4),
    ALGORITHM_AWARENESS("algorithm_awareness", 5),
    RESILIENCE("resilience", 6),
    STUDENT("student", 7),
    CAREER("career", 8),
    REFLECTION("reflection", 9),
    DISCIPLINE("discipline", 10);

    companion object {
        fun byId(id: String) = values().firstOrNull { it.id == id }
    }
}

enum class MessageTone { GENTLE, DIRECT, INTENSE }

object Profiles {
    const val STUDENT = "student"
    const val EXAM = "exam"
    const val PROFESSIONAL = "professional"
    const val BUSINESS = "business"
    const val GROWTH = "growth"
    const val SCREEN_TIME = "screen_time"
    const val SLEEP = "sleep"
    val ALL = setOf(STUDENT, EXAM, PROFESSIONAL, BUSINESS, GROWTH, SCREEN_TIME, SLEEP)
}

object Contexts {
    const val END_SESSION = "end_session"
    const val DISABLE_RULE = "disable_rule"
    const val LOOSEN_RULE = "loosen_rule"
    const val REMOVE_APP = "remove_app"
    val ALL = setOf(END_SESSION, DISABLE_RULE, LOOSEN_RULE, REMOVE_APP)
}

data class CommitmentMessage(
    val id: String,
    val category: CommitmentCategory,
    val headline: String,
    val support: String,
    val tone: MessageTone,
    /** Empty = suitable for everyone. */
    val profiles: Set<String>,
    /** Empty = any challenge context. */
    val contexts: Set<String>,
    val question: String?,
    val version: Int
)

object CommitmentMessageParser {
    data class Result(val messages: List<CommitmentMessage>, val errors: List<String>)

    fun parse(text: String, source: String = "?"): Result {
        var category: CommitmentCategory? = null
        var version = 1
        val out = ArrayList<CommitmentMessage>()
        val errors = ArrayList<String>()
        text.lineSequence().forEachIndexed { n, raw ->
            val line = raw.trimEnd('\r')
            if (line.isBlank()) return@forEachIndexed
            if (line.startsWith("#")) {
                val kv = line.removePrefix("#").split('=', limit = 2)
                if (kv.size == 2) when (kv[0].trim()) {
                    "category" -> category = CommitmentCategory.byId(kv[1].trim())
                        ?: null.also { errors += "$source:${n + 1} unknown category ${kv[1]}" }
                    "version" -> version = kv[1].trim().toIntOrNull() ?: version
                }
                return@forEachIndexed
            }
            val f = line.split('\t')
            val cat = category
            if (cat == null) { errors += "$source:${n + 1} message before #category"; return@forEachIndexed }
            if (f.size !in 6..7) { errors += "$source:${n + 1} expected 6-7 fields, got ${f.size}"; return@forEachIndexed }
            val tone = when (f[1].trim()) { "G" -> MessageTone.GENTLE; "D" -> MessageTone.DIRECT; "I" -> MessageTone.INTENSE; else -> null }
            if (tone == null) { errors += "$source:${n + 1} bad tone ${f[1]}"; return@forEachIndexed }
            fun set(s: String) = if (s.trim() == "*") emptySet() else s.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
            out += CommitmentMessage(
                id = f[0].trim(), category = cat, headline = f[4].trim(), support = f[5].trim(), tone = tone,
                profiles = set(f[2]), contexts = set(f[3]),
                question = f.getOrNull(6)?.trim()?.takeIf { it.isNotEmpty() }, version = version
            )
        }
        return Result(out, errors)
    }
}

/**
 * Picks one message per challenge stage: never repeated within a challenge, avoids the local
 * recent history, spreads across categories, and favours (never requires) the user's voluntary
 * onboarding profiles. Users without a profile get the full general library.
 */
class CommitmentMessageSelector(library: List<CommitmentMessage>) {
    private val all = library
    private val byCategory = library.groupBy { it.category }

    /** Categories that suit each profile (extra weight, not exclusivity). */
    private val profileCategories = mapOf(
        Profiles.STUDENT to setOf(CommitmentCategory.STUDENT, CommitmentCategory.FUTURE_SELF),
        Profiles.EXAM to setOf(CommitmentCategory.STUDENT, CommitmentCategory.OPPORTUNITY_COST),
        Profiles.PROFESSIONAL to setOf(CommitmentCategory.CAREER, CommitmentCategory.OPPORTUNITY_COST),
        Profiles.BUSINESS to setOf(CommitmentCategory.CAREER, CommitmentCategory.DISCIPLINE),
        Profiles.GROWTH to setOf(CommitmentCategory.DISCIPLINE, CommitmentCategory.REFLECTION),
        Profiles.SCREEN_TIME to setOf(CommitmentCategory.ALGORITHM_AWARENESS, CommitmentCategory.REALITY_CHECK),
        Profiles.SLEEP to setOf(CommitmentCategory.REFLECTION, CommitmentCategory.ALGORITHM_AWARENESS)
    )

    val size: Int get() = all.size

    fun byId(id: String): CommitmentMessage? = all.firstOrNull { it.id == id }

    fun pick(
        random: Random,
        context: String,
        profiles: Set<String>,
        excludeIds: Set<String>,
        recentIds: Collection<String>,
        usedCategories: Set<CommitmentCategory>
    ): CommitmentMessage? {
        if (all.isEmpty()) return null
        val recent = recentIds.toHashSet()
        // Category: unused in this challenge first, weighted towards the user's profiles.
        val cats = byCategory.keys.toList()
        val fresh = cats.filter { it !in usedCategories }.ifEmpty { cats }
        val preferred = profiles.flatMap { profileCategories[it].orEmpty() }.toSet()
        val weighted = fresh.flatMap { c -> if (c in preferred) listOf(c, c, c) else listOf(c) }
        val order = (weighted.shuffled(random) + fresh.shuffled(random) + cats.shuffled(random)).distinct()

        fun eligible(m: CommitmentMessage, strict: Boolean): Boolean {
            if (m.id in excludeIds) return false
            if (strict && m.id in recent) return false
            if (m.contexts.isNotEmpty() && context !in m.contexts) return false
            if (m.profiles.isNotEmpty() && profiles.isNotEmpty() && m.profiles.none { it in profiles } && strict) return false
            if (m.profiles.isNotEmpty() && profiles.isEmpty() && strict) return false
            return true
        }
        for (strict in listOf(true, false)) {
            for (c in order) {
                val pool = byCategory[c].orEmpty().filter { eligible(it, strict) }
                if (pool.isNotEmpty()) return pool.random(random)
            }
        }
        return all.filter { it.id !in excludeIds }.randomOrNull(random)
    }
}
