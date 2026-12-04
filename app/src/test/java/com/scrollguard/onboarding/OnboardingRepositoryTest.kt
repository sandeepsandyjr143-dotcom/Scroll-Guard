package com.scrollguard.onboarding

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class OnboardingRepositoryTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test fun skippedQuestionsStillCompleteAndResumeWorks() {
        val repo = OnboardingRepository(context)
        repo.clear()
        repo.selectExperience(Experience.PERSONAL)
        repo.beginQuestions()
        assertEquals(OnboardingStep.SCREEN_TIME, repo.read().currentStep)
        repo.skip(OnboardingStep.SCREEN_TIME)
        assertEquals(OnboardingStep.PROFILE, OnboardingRepository(context).read().currentStep)
        repo.skip(OnboardingStep.PROFILE)
        repo.skip(OnboardingStep.GOALS)
        repo.continueFrom(OnboardingStep.EXPERIENCE)
        assertTrue(repo.read().isComplete)
        assertEquals(3, repo.read().skippedSteps.size)
        repo.clear()
    }

    @Test fun preferencesCanBeUpdatedAndCleared() {
        val repo = OnboardingRepository(context)
        repo.clear()
        repo.beginQuestions()
        repo.selectProfile(UserProfile.STUDENT)
        repo.selectGoals(setOf(UserGoal.STUDY_FOCUS))
        assertEquals("Your goals deserve your attention.", repo.messageContext())
        repo.editQuestions()
        assertEquals(UserProfile.STUDENT, OnboardingRepository(context).read().profile)
        repo.clearAnswers()
        assertTrue(repo.read().isComplete)
        assertNull(repo.read().profile)
        repo.clear()
        assertNull(repo.read().profile)
    }
}
