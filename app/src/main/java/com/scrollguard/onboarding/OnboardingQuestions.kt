package com.scrollguard.onboarding

/** Local copy can be refined without changing persisted answer identifiers. */
data class QuestionOption(val id: String, val label: String)
data class OnboardingQuestion(val step: OnboardingStep, val prompt: String,
    val options: List<QuestionOption>, val multiple: Boolean = false)

object OnboardingQuestions {
    val all: List<OnboardingQuestion> = listOf(
        OnboardingQuestion(OnboardingStep.SCREEN_TIME, "How much time do you usually spend on your phone each day?",
            listOf(
                QuestionOption(ScreenTimeRange.UNDER_2_HOURS.name, "Less than 2 hours"),
                QuestionOption(ScreenTimeRange.HOURS_2_TO_4.name, "2–4 hours"),
                QuestionOption(ScreenTimeRange.HOURS_4_TO_6.name, "4–6 hours"),
                QuestionOption(ScreenTimeRange.OVER_6_HOURS.name, "More than 6 hours"),
                QuestionOption(ScreenTimeRange.UNSURE.name, "I'm not sure")
            )),
        OnboardingQuestion(OnboardingStep.PROFILE, "Tell us a little about yourself",
            listOf(
                QuestionOption(UserProfile.STUDENT.name, "Student"),
                QuestionOption(UserProfile.EXAM_PREPARATION.name, "Preparing for exams"),
                QuestionOption(UserProfile.PROFESSIONAL.name, "Working professional"),
                QuestionOption(UserProfile.BUSINESS_OWNER.name, "Business owner"),
                QuestionOption(UserProfile.FREELANCER.name, "Freelancer"),
                QuestionOption(UserProfile.OTHER.name, "Other")
            )),
        OnboardingQuestion(OnboardingStep.GOALS, "What would you like to improve?",
            listOf(
                QuestionOption(UserGoal.LESS_SCROLLING.name, "Reduce unnecessary scrolling"),
                QuestionOption(UserGoal.STUDY_FOCUS.name, "Focus better on studies"),
                QuestionOption(UserGoal.WORK_FOCUS.name, "Focus better on work"),
                QuestionOption(UserGoal.BETTER_HABITS.name, "Build better habits"),
                QuestionOption(UserGoal.BETTER_SLEEP.name, "Improve sleep"),
                QuestionOption(UserGoal.TIME_MANAGEMENT.name, "Manage my time better"),
                QuestionOption(UserGoal.PERSONAL_TIME.name, "Make more time for myself")
            ), multiple = true)
    )

    fun forStep(step: OnboardingStep): OnboardingQuestion? = all.firstOrNull { it.step == step }
}
