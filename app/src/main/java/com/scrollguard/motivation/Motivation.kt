package com.scrollguard.motivation

/**
 * Offline motivational-message engine (selection/rotation logic; presentation belongs to the UI).
 *
 * Library format (assets/motivation/messages.tsv, UTF-8, one message per line, '#' = comment):
 *   id <TAB> category <TAB> tone <TAB> childSafe <TAB> text
 *   - id: stable, unique (e.g. mm-0001) — persisted rotation state refers to it
 *   - category: study | skills | career | build | growth | wellbeing (free-form, lower case)
 *   - tone: calm | ambition
 *   - childSafe: true | false
 * No network, no Firebase reads, no AI calls. Malformed lines are skipped.
 */
data class Message(val id: String, val category: String, val tone: Tone, val childSafe: Boolean, val text: String)

enum class Tone { CALM, AMBITION }

data class MotivationPrefs(
    val enabled: Boolean = true,
    val tone: Tone? = null,              // null = both tones
    val categories: Set<String> = emptySet(), // empty = all
    val childSafeOnly: Boolean = false
)

object MessageLibrary {
    fun parse(tsv: String): List<Message> {
        val seen = HashSet<String>()
        return tsv.lineSequence().mapNotNull { raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) return@mapNotNull null
            val f = line.split('\t')
            if (f.size < 5) return@mapNotNull null
            val id = f[0].trim()
            val tone = when (f[2].trim().lowercase()) { "calm" -> Tone.CALM; "ambition" -> Tone.AMBITION; else -> null }
            val text = f.subList(4, f.size).joinToString("\t").trim()
            if (id.isEmpty() || tone == null || text.isEmpty() || text.length > 280 || !seen.add(id)) return@mapNotNull null
            Message(id, f[1].trim().lowercase(), tone, f[3].trim().equals("true", ignoreCase = true), text)
        }.toList()
    }
}

/**
 * Non-repeating rotation ("shuffle bag"): every eligible message is shown once before any repeats,
 * the bag is reshuffled when exhausted, and the first message of a new bag is never the one just
 * shown. State is two strings so it can live in SharedPreferences.
 */
class MessageRotation(private val random: java.util.Random) {
    data class State(val order: List<String> = emptyList(), val index: Int = 0, val filterKey: String = "", val lastId: String? = null)

    fun eligible(all: List<Message>, prefs: MotivationPrefs): List<Message> = all.filter { m ->
        (prefs.tone == null || m.tone == prefs.tone) &&
            (prefs.categories.isEmpty() || m.category in prefs.categories) &&
            (!prefs.childSafeOnly || m.childSafe)
    }

    /** Next message and the state to persist; null when disabled or nothing is eligible. */
    fun next(all: List<Message>, prefs: MotivationPrefs, state: State): Pair<Message, State>? {
        if (!prefs.enabled) return null
        val pool = eligible(all, prefs)
        if (pool.isEmpty()) return null
        val byId = pool.associateBy { it.id }
        val key = "${prefs.tone}|${prefs.categories.sorted()}|${prefs.childSafeOnly}|${pool.size}"
        var s = state
        if (s.filterKey != key || s.index >= s.order.size || s.order.any { it !in byId }) {
            s = State(newBag(pool.map { it.id }, s.lastId), 0, key, s.lastId)
        }
        val msg = byId.getValue(s.order[s.index])
        return msg to s.copy(index = s.index + 1, lastId = msg.id)
    }

    private fun newBag(ids: List<String>, avoidFirst: String?): List<String> {
        val bag = ids.shuffled(random).toMutableList()
        if (bag.size > 1 && bag.first() == avoidFirst) { bag.add(bag.removeAt(0)) }
        return bag
    }
}
