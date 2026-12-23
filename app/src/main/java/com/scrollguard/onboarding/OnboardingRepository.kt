package com.scrollguard.onboarding

import android.content.Context

/** Stable identifiers are independent of the copy displayed by the UI. */
enum class OnboardingStep { INTRO, PRIVACY, SCREEN_TIME, PROFILE, GOALS, EXPERIENCE, COMPLETE }
enum class ScreenTimeRange { UNDER_2_HOURS, HOURS_2_TO_4, HOURS_4_TO_6, OVER_6_HOURS, UNSURE }
enum class UserProfile { STUDENT, EXAM_PREPARATION, PROFESSIONAL, BUSINESS_OWNER, FREELANCER, OTHER }
enum class UserGoal { LESS_SCROLLING, STUDY_FOCUS, WORK_FOCUS, BETTER_HABITS, BETTER_SLEEP, TIME_MANAGEMENT, PERSONAL_TIME }
/** Personal Edition has a single experience; a stored FAMILY value from the combined build reads as null. */
enum class Experience { PERSONAL }

data class OnboardingState(
    val version: Int,
    val currentStep: OnboardingStep,
    val completedSteps: Set<OnboardingStep>,
    val skippedSteps: Set<OnboardingStep>,
    val screenTimeRange: ScreenTimeRange?,
    val profile: UserProfile?,
    val goals: Set<UserGoal>,
    val experience: Experience?,
    val isComplete: Boolean
)

/** Local-only preferences. No account, network call, or measured usage data is involved. */
class OnboardingRepository(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("minutemine_onboarding", Context.MODE_PRIVATE)

    companion object {
        const val VERSION = 1
        private val steps = OnboardingStep.values().toList()
    }

    fun read(): OnboardingState {
        val legacyComplete = preferences.getBoolean("seen_welcome_v1", false)
        val completed = decodeSteps(preferences.getStringSet("completed_steps", emptySet()))
        val isComplete = preferences.getBoolean("complete", legacyComplete)
        return OnboardingState(
            version = preferences.getInt("version", if (legacyComplete) VERSION else 0),
            currentStep = enumValue<OnboardingStep>(preferences.getString("current_step", null)) ?: if (isComplete) OnboardingStep.COMPLETE else OnboardingStep.INTRO,
            completedSteps = completed,
            skippedSteps = decodeSteps(preferences.getStringSet("skipped_steps", emptySet())),
            screenTimeRange = enumValue<ScreenTimeRange>(preferences.getString("screen_time", null)),
            profile = enumValue<UserProfile>(preferences.getString("profile", null)),
            goals = preferences.getStringSet("goals", emptySet()).orEmpty().mapNotNull { enumValue<UserGoal>(it) }.toSet(),
            experience = enumValue<Experience>(preferences.getString("experience", null)),
            isComplete = isComplete
        )
    }

    fun selectScreenTime(value: ScreenTimeRange?) = preferences.edit().putString("screen_time", value?.name).apply()
    fun selectProfile(value: UserProfile?) = preferences.edit().putString("profile", value?.name).apply()
    fun selectGoals(values: Set<UserGoal>) = preferences.edit().putStringSet("goals", values.map { it.name }.toSet()).apply()
    fun selectExperience(value: Experience?) = preferences.edit().putString("experience", value?.name).apply()

    /** The existing WelcomeActivity owns intro/privacy/experience presentation. */
    fun beginQuestions(): OnboardingState {
        val state = read()
        if (state.currentStep in setOf(OnboardingStep.INTRO, OnboardingStep.PRIVACY, OnboardingStep.EXPERIENCE)) {
            preferences.edit().putInt("version", VERSION)
                .putString("current_step", OnboardingStep.SCREEN_TIME.name)
                .putStringSet("completed_steps", (state.completedSteps + setOf(OnboardingStep.INTRO, OnboardingStep.PRIVACY))
                    .map { it.name }.toSet()).apply()
        }
        return read()
    }

    fun editQuestions(): OnboardingState {
        preferences.edit().putString("current_step", OnboardingStep.SCREEN_TIME.name)
            .putBoolean("complete", false).apply()
        return read()
    }

    fun continueFrom(step: OnboardingStep): OnboardingState = advance(step, skipped = false)
    fun skip(step: OnboardingStep): OnboardingState = advance(step, skipped = true)

    private fun advance(step: OnboardingStep, skipped: Boolean): OnboardingState {
        require(step != OnboardingStep.COMPLETE)
        val state = read()
        require(state.currentStep == step) { "Cannot advance a different onboarding step" }
        val next = steps[steps.indexOf(step) + 1]
        val completed = state.completedSteps + step
        val skippedSteps = if (skipped) state.skippedSteps + step else state.skippedSteps - step
        val edit = preferences.edit()
        if (skipped) when (step) {
            OnboardingStep.SCREEN_TIME -> edit.remove("screen_time")
            OnboardingStep.PROFILE -> edit.remove("profile")
            OnboardingStep.GOALS -> edit.remove("goals")
            else -> Unit
        }
        edit
            .putInt("version", VERSION)
            .putString("current_step", next.name)
            .putStringSet("completed_steps", completed.map { it.name }.toSet())
            .putStringSet("skipped_steps", skippedSteps.map { it.name }.toSet())
            .putBoolean("complete", next == OnboardingStep.COMPLETE)
            .putBoolean("seen_welcome_v1", next == OnboardingStep.COMPLETE)
            .apply()
        return read()
    }

    fun back(): OnboardingState {
        val state = read()
        if (state.currentStep == OnboardingStep.INTRO) return state
        val previous = steps[steps.indexOf(state.currentStep) - 1]
        preferences.edit().putString("current_step", previous.name).putBoolean("complete", false).apply()
        return read()
    }

    /** Existing installations can retain their completed welcome flow without being re-enrolled. */
    fun markComplete() {
        preferences.edit().putInt("version", VERSION).putString("current_step", OnboardingStep.COMPLETE.name)
            .putBoolean("complete", true).putBoolean("seen_welcome_v1", true).apply()
    }

    fun clear() = preferences.edit().clear().apply()

    /** Erases voluntary answers without sending an existing user through first-launch again. */
    fun clearAnswers() {
        preferences.edit().remove("screen_time").remove("profile").remove("goals")
            .remove("experience").remove("completed_steps")
            .remove("onboarding_profiles").remove("onboarding_goals")
            .remove("onboarding_preferred_tone").remove("onboarding_skipped")
            .remove("skipped_steps").putBoolean("complete", true)
            .putBoolean("seen_welcome_v1", true).putInt("version", VERSION)
            .putString("current_step", OnboardingStep.COMPLETE.name).apply()
    }

    fun messageContext(): String = when (read().profile) {
        UserProfile.STUDENT, UserProfile.EXAM_PREPARATION -> "Your goals deserve your attention."
        UserProfile.PROFESSIONAL, UserProfile.FREELANCER -> "Make space for meaningful work and fewer interruptions."
        UserProfile.BUSINESS_OWNER -> "Give your priorities the attention they deserve."
        else -> "Make more time for what matters to you."
    }

    private fun decodeSteps(raw: Set<String>?): Set<OnboardingStep> = raw.orEmpty().mapNotNull { enumValue<OnboardingStep>(it) }.toSet()
    private inline fun <reified T : Enum<T>> enumValue(raw: String?): T? =
        raw?.let { value -> enumValues<T>().firstOrNull { it.name == value } }
}
