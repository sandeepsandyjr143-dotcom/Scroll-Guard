package com.scrollguard.motivation

import android.content.Context
import android.util.Log
import com.scrollguard.ParentalControlState
import java.util.Random

/**
 * Pure, deterministic-friendly message selector over the 5,000-message offline library.
 * Handles category diversity, no in-challenge repeats, recent-history avoidance, and
 * voluntary onboarding profile/context relevance.
 */
class CommitmentMessageSelector(private val random: Random = Random()) {

    fun selectNext(
        library: List<CommitmentMessage>,
        challengeContext: String,
        onboarding: OnboardingPreferences = OnboardingPreferences(),
        excludeIds: Set<String> = emptySet(),
        excludeCategories: Set<String> = emptySet(),
        recentIds: Set<String> = emptySet(),
        childSafeOnly: Boolean = false
    ): CommitmentMessage? {
        if (library.isEmpty()) return null

        // Never repeat a message already used in the current challenge if any other exists
        val notInChallenge = library.filter { it.id !in excludeIds }.ifEmpty { library }

        // Child-safe guard: avoid overly intense wording when paired child mode is active
        val audiencePool = if (childSafeOnly) {
            notInChallenge.filter { it.tone != CommitmentTone.INTENSE }.ifEmpty { notInChallenge }
        } else {
            notInChallenge
        }

        // Prefer category diversity across the 5-question sequence
        val diversePool = audiencePool.filter { it.categoryId !in excludeCategories }.ifEmpty { audiencePool }

        // Avoid recently shown messages across sessions
        val freshPool = diversePool.filter { it.id !in recentIds }.ifEmpty { diversePool }

        // Score/prioritize by voluntary onboarding profiles & challenge context
        val userTags = onboarding.effectiveTags
        val tonePref = onboarding.preferredTone
        val scored = freshPool.map { msg ->
            var score = 0
            if (challengeContext in msg.applicableContexts || "general" in msg.applicableContexts) {
                score += 2
            }
            if (userTags.isNotEmpty() && msg.applicableProfiles.any { it in userTags }) {
                score += 3
            }
            if (tonePref != null && msg.tone == tonePref) {
                score += 1
            }
            msg to score
        }

        val maxScore = scored.maxOf { it.second }
        val topPool = if (maxScore > 0) {
            // Take top-scoring tier (or >= maxScore - 1 for healthy variety)
            val threshold = (maxScore - 1).coerceAtLeast(1)
            scored.filter { it.second >= threshold }.map { it.first }
        } else {
            freshPool
        }

        return topPool[random.nextInt(topPool.size)]
    }

    fun selectSequence(
        library: List<CommitmentMessage>,
        count: Int,
        challengeContext: String,
        onboarding: OnboardingPreferences = OnboardingPreferences(),
        recentIds: Set<String> = emptySet(),
        childSafeOnly: Boolean = false
    ): List<CommitmentMessage> {
        val result = ArrayList<CommitmentMessage>(count)
        val usedIds = HashSet<String>(count)
        val usedCategories = HashSet<String>(count)
        repeat(count) {
            val next = selectNext(
                library = library,
                challengeContext = challengeContext,
                onboarding = onboarding,
                excludeIds = usedIds,
                excludeCategories = usedCategories,
                recentIds = recentIds,
                childSafeOnly = childSafeOnly
            ) ?: return@repeat
            result.add(next)
            usedIds.add(next.id)
            usedCategories.add(next.categoryId)
        }
        return result
    }
}

/**
 * Single reusable local message-selection component for MinuteMine.
 *
 * - Hosts the 5,000-message offline commitment library (assets/motivation/commitment_messages.jsonl)
 *   for the 5-question psychological commitment challenge and block interruptions.
 * - Preserves the existing TSV block-message API (assets/motivation/messages.tsv) so existing
 *   callers and regression tests continue to work without competing repositories.
 * - Zero network calls, zero Firebase reads, zero external AI calls.
 */
object MotivationRepository {
    private const val TAG = "Motivation"
    private const val ASSET = "motivation/messages.tsv"
    private const val COMMITMENT_ASSET = "motivation/commitment_messages.jsonl"
    private const val PREFS = "sg_motivation"
    private const val KEY_RECENT_COMMITMENT_IDS = "recent_commitment_ids"
    private const val MAX_RECENT_HISTORY = 100

    @Volatile private var cache: List<Message>? = null
    @Volatile private var commitmentCache: List<CommitmentMessage>? = null

    /** Built-in fallback if the asset is missing or unreadable (original wording). */
    private val FALLBACK = listOf(
        Message("fallback-1", "build", Tone.CALM, true, "Protect the minutes that build your future."),
        Message("fallback-2", "growth", Tone.CALM, true, "Every minute belongs to you.")
    )

    private val COMMITMENT_FALLBACK = listOf(
        CommitmentMessage(
            id = "fallback-c01",
            categoryId = CommitmentCategory.SELF_COMMITMENT.id,
            headline = "Remember why you set this boundary.",
            supportingMessage = "You made this rule before the distraction arrived. Stay deliberate.",
            tone = CommitmentTone.DIRECT,
            applicableProfiles = setOf("general"),
            applicableContexts = setOf("general"),
            reflectionQuestion = "Would your future self make the same decision?",
            contentVersion = 1
        ),
        CommitmentMessage(
            id = "fallback-c02",
            categoryId = CommitmentCategory.TIME_OPPORTUNITY_COST.id,
            headline = "The feed has no finish line.",
            supportingMessage = "Another video will always be available. This focused moment won't.",
            tone = CommitmentTone.DIRECT,
            applicableProfiles = setOf("general"),
            applicableContexts = setOf("general"),
            reflectionQuestion = "Is this how you intended to spend this hour?",
            contentVersion = 1
        )
    )

    fun library(context: Context): List<Message> = cache ?: synchronized(this) {
        cache ?: try {
            context.assets.open(ASSET).bufferedReader(Charsets.UTF_8).use { MessageLibrary.parse(it.readText()) }
                .ifEmpty { FALLBACK }
        } catch (e: Exception) {
            Log.w(TAG, "Message library unavailable, using fallback", e)
            FALLBACK
        }.also { cache = it }
    }

    fun commitmentLibrary(context: Context): List<CommitmentMessage> = commitmentCache ?: synchronized(this) {
        commitmentCache ?: try {
            context.assets.open(COMMITMENT_ASSET).bufferedReader(Charsets.UTF_8)
                .use { CommitmentMessageLibrary.parseJsonl(it.readText()) }
                .ifEmpty { COMMITMENT_FALLBACK }
        } catch (e: Exception) {
            Log.w(TAG, "Commitment message library unavailable, using fallback", e)
            COMMITMENT_FALLBACK
        }.also { commitmentCache = it }
    }

    /** Pre-warms the 5,000-message cache off the main thread. */
    fun prewarmCommitmentLibrary(context: Context) {
        commitmentLibrary(context.applicationContext)
    }

    fun recentCommitmentIds(context: Context): List<String> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_RECENT_COMMITMENT_IDS, "") ?: ""
        return if (raw.isBlank()) emptyList() else raw.split(',').filter { it.isNotEmpty() }
    }

    @Synchronized
    fun recordShownCommitmentId(context: Context, id: String) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val current = recentCommitmentIds(context).filter { it != id }.toMutableList()
        current.add(id)
        val trimmed = if (current.size > MAX_RECENT_HISTORY) {
            current.subList(current.size - MAX_RECENT_HISTORY, current.size)
        } else {
            current
        }
        p.edit().putString(KEY_RECENT_COMMITMENT_IDS, trimmed.joinToString(",")).apply()
    }

    fun findCommitmentMessageById(context: Context, id: String): CommitmentMessage? =
        commitmentLibrary(context).firstOrNull { it.id == id }

    @Synchronized
    fun selectNextCommitmentMessage(
        context: Context,
        challengeContext: String,
        excludeIds: Set<String> = emptySet(),
        excludeCategories: Set<String> = emptySet()
    ): CommitmentMessage {
        val lib = commitmentLibrary(context)
        val onboarding = OnboardingPreferencesStore.load(context)
        val recent = recentCommitmentIds(context).toSet()
        val isChild = ParentalControlState.isPaired && ParentalControlState.role == "child"
        val picked = CommitmentMessageSelector(Random()).selectNext(
            library = lib,
            challengeContext = challengeContext,
            onboarding = onboarding,
            excludeIds = excludeIds,
            excludeCategories = excludeCategories,
            recentIds = recent,
            childSafeOnly = isChild
        ) ?: COMMITMENT_FALLBACK.first()
        recordShownCommitmentId(context, picked.id)
        return picked
    }

    fun prefs(context: Context): MotivationPrefs {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val isChild = ParentalControlState.isPaired && ParentalControlState.role == "child"
        return MotivationPrefs(
            enabled = p.getBoolean("enabled", true),
            tone = p.getString("tone", null)?.let { runCatching { Tone.valueOf(it) }.getOrNull() },
            categories = p.getStringSet("categories", emptySet()) ?: emptySet(),
            childSafeOnly = isChild || p.getBoolean("childSafeOnly", false)
        )
    }

    fun savePrefs(context: Context, prefs: MotivationPrefs) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("enabled", prefs.enabled)
            .putString("tone", prefs.tone?.name)
            .putStringSet("categories", prefs.categories)
            .putBoolean("childSafeOnly", prefs.childSafeOnly)
            .apply()
    }

    fun messageForBlock(context: Context, blockKey: String): Message? =
        messageForBlock(context, blockKey, prefs(context))

    @Synchronized
    fun messageForBlock(context: Context, blockKey: String, prefs: MotivationPrefs): Message? {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val all = library(context)
        if (p.getString("blockKey", null) == blockKey) {
            p.getString("blockMessageId", null)?.let { id -> all.firstOrNull { it.id == id }?.let { return it } }
        }
        val state = MessageRotation.State(
            order = p.getString("order", "")!!.split(',').filter { it.isNotEmpty() },
            index = p.getInt("index", 0),
            filterKey = p.getString("filterKey", "")!!,
            lastId = p.getString("lastId", null)
        )
        val (msg, next) = MessageRotation(Random()).next(all, prefs, state) ?: return null
        p.edit()
            .putString("order", next.order.joinToString(","))
            .putInt("index", next.index)
            .putString("filterKey", next.filterKey)
            .putString("lastId", next.lastId)
            .putString("blockKey", blockKey)
            .putString("blockMessageId", msg.id)
            .apply()
        return msg
    }
}
