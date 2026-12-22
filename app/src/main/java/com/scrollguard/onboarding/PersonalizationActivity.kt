package com.scrollguard.onboarding

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.scrollguard.NearbyFamilyActivity
import com.scrollguard.R
import com.scrollguard.SetupGuideActivity
import com.scrollguard.applyEdgeToEdge
import com.scrollguard.databinding.ActivityPersonalizationBinding
import com.scrollguard.databinding.ItemOnboardingOptionBinding

/**
 * Modern 3-step personalized onboarding UI backed by Codex's OnboardingRepository.
 * Voluntary, local-only, no registration or uploads.
 */
class PersonalizationActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPersonalizationBinding
    private lateinit var repository: OnboardingRepository

    private var selectedScreenTime: ScreenTimeRange? = null
    private var selectedProfile: UserProfile? = null
    private val selectedGoals = linkedSetOf<UserGoal>()
    private var showingResponse = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPersonalizationBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyEdgeToEdge(binding.root)

        repository = OnboardingRepository(this)
        val isEdit = intent.getBooleanExtra(EXTRA_EDIT, false)
        if (isEdit) repository.editQuestions() else repository.beginQuestions()

        val initial = repository.read()
        selectedScreenTime = initial.screenTimeRange
        selectedProfile = initial.profile
        selectedGoals.clear()
        selectedGoals.addAll(initial.goals)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (showingResponse) {
                    showingResponse = false
                    render()
                    return
                }
                val step = repository.read().currentStep
                if (step == OnboardingStep.SCREEN_TIME) {
                    finish()
                } else {
                    repository.back()
                    render()
                }
            }
        })

        binding.btnOnboardingBack.setOnClickListener {
            onBackPressedDispatcher.onBackPressed()
        }

        binding.btnOnboardingSkip.setOnClickListener {
            val step = repository.read().currentStep
            if (step in setOf(OnboardingStep.SCREEN_TIME, OnboardingStep.PROFILE, OnboardingStep.GOALS)) {
                repository.skip(step)
                val next = repository.read().currentStep
                if (next == OnboardingStep.EXPERIENCE || next == OnboardingStep.COMPLETE) {
                    showPersonalizedResponse()
                } else {
                    render()
                }
            }
        }

        binding.btnOnboardingContinue.setOnClickListener {
            if (showingResponse) {
                finishOnboardingFlow()
                return@setOnClickListener
            }
            val step = repository.read().currentStep
            when (step) {
                OnboardingStep.SCREEN_TIME -> repository.selectScreenTime(selectedScreenTime)
                OnboardingStep.PROFILE -> repository.selectProfile(selectedProfile)
                OnboardingStep.GOALS -> repository.selectGoals(selectedGoals)
                else -> Unit
            }
            if (step in setOf(OnboardingStep.SCREEN_TIME, OnboardingStep.PROFILE, OnboardingStep.GOALS)) {
                repository.continueFrom(step)
            }
            val next = repository.read().currentStep
            if (next == OnboardingStep.EXPERIENCE || next == OnboardingStep.COMPLETE) {
                showPersonalizedResponse()
            } else {
                render()
            }
        }

        if (isEdit) {
            binding.btnOnboardingSkip.text = "Clear"
            binding.btnOnboardingSkip.setOnClickListener {
                AlertDialog.Builder(this)
                    .setTitle("Clear personalization")
                    .setMessage("Remove your local onboarding answers and goals?")
                    .setNegativeButton("Keep", null)
                    .setPositiveButton("Clear") { _, _ ->
                        repository.clearAnswers()
                        finish()
                    }
                    .show()
            }
        }

        render()
    }

    private fun render() {
        val state = repository.read()
        val step = state.currentStep
        if (step == OnboardingStep.COMPLETE || step == OnboardingStep.EXPERIENCE) {
            showPersonalizedResponse()
            return
        }

        showingResponse = false
        binding.scrollQuestions.visibility = View.VISIBLE
        binding.layoutPersonalizedResponse.visibility = View.GONE
        binding.layoutTopBar.visibility = View.VISIBLE
        binding.progressOnboarding.visibility = View.VISIBLE
        binding.btnOnboardingContinue.text = "Continue"

        val stepIndex = when (step) {
            OnboardingStep.SCREEN_TIME -> 1
            OnboardingStep.PROFILE -> 2
            OnboardingStep.GOALS -> 3
            else -> 1
        }
        binding.tvStepIndicator.text = "Step $stepIndex of 3"
        binding.progressOnboarding.progress = stepIndex

        val (title, subtitle) = when (step) {
            OnboardingStep.SCREEN_TIME ->
                "How much of your day belongs to your phone?" to "Let's understand your screen-time habits."
            OnboardingStep.PROFILE ->
                "Tell us a little about yourself." to "Your routine is unique. Your focus experience should be too."
            OnboardingStep.GOALS ->
                "What would you like to make more time for?" to "Let's build your MinuteMine experience around what matters to you."
            else -> "" to ""
        }
        binding.tvQuestionTitle.text = title
        binding.tvQuestionSubtitle.text = subtitle

        binding.layoutOptions.removeAllViews()
        val options = OnboardingQuestions.forStep(step)?.options.orEmpty()
        options.forEach { opt ->
            val cardBinding = ItemOnboardingOptionBinding.inflate(layoutInflater, binding.layoutOptions, false)
            cardBinding.tvOptionLabel.text = opt.label

            fun refreshCardSelection() {
                val isSelected = when (step) {
                    OnboardingStep.SCREEN_TIME -> selectedScreenTime?.name == opt.id
                    OnboardingStep.PROFILE -> selectedProfile?.name == opt.id
                    OnboardingStep.GOALS -> UserGoal.valueOf(opt.id) in selectedGoals
                    else -> false
                }
                val strokeColor = ContextCompat.getColor(
                    this,
                    if (isSelected) R.color.mm_orange else R.color.sg_border
                )
                val bgColor = ContextCompat.getColor(
                    this,
                    if (isSelected) R.color.mm_orange_container else R.color.sg_surface
                )
                val textColor = ContextCompat.getColor(
                    this,
                    if (isSelected) R.color.mm_on_orange_container else R.color.sg_text_primary
                )
                cardBinding.cardOption.strokeColor = strokeColor
                cardBinding.cardOption.setCardBackgroundColor(bgColor)
                cardBinding.tvOptionLabel.setTextColor(textColor)
                cardBinding.tvOptionCheck.visibility = if (isSelected) View.VISIBLE else View.GONE
            }

            refreshCardSelection()
            cardBinding.cardOption.setOnClickListener {
                when (step) {
                    OnboardingStep.SCREEN_TIME -> {
                        selectedScreenTime = ScreenTimeRange.valueOf(opt.id)
                        render()
                    }
                    OnboardingStep.PROFILE -> {
                        selectedProfile = UserProfile.valueOf(opt.id)
                        render()
                    }
                    OnboardingStep.GOALS -> {
                        val goal = UserGoal.valueOf(opt.id)
                        if (goal in selectedGoals) selectedGoals.remove(goal) else selectedGoals.add(goal)
                        refreshCardSelection()
                    }
                    else -> Unit
                }
            }
            binding.layoutOptions.addView(cardBinding.root)
        }
    }

    private fun showPersonalizedResponse() {
        showingResponse = true
        val state = repository.read()
        val (headline, body) = when (state.profile) {
            UserProfile.STUDENT, UserProfile.EXAM_PREPARATION ->
                "YOUR GOALS DESERVE YOUR ATTENTION." to "Let's make more time for learning and fewer distractions."
            UserProfile.PROFESSIONAL, UserProfile.FREELANCER, UserProfile.BUSINESS_OWNER ->
                "MAKE SPACE FOR WHAT MATTERS." to "Let's help you protect your time and focus."
            else ->
                "SMALL CHANGES. MEANINGFUL PROGRESS." to "Let's make your next minute count."
        }
        binding.scrollQuestions.visibility = View.GONE
        binding.layoutTopBar.visibility = View.GONE
        binding.progressOnboarding.visibility = View.GONE
        binding.layoutPersonalizedResponse.visibility = View.VISIBLE
        binding.tvResponseHeadline.text = headline
        binding.tvResponseBody.text = body

        val dailyHours = when (state.screenTimeRange) {
            ScreenTimeRange.UNDER_2_HOURS -> 1.5
            ScreenTimeRange.HOURS_2_TO_4 -> 3.0
            ScreenTimeRange.HOURS_4_TO_6 -> 5.0
            ScreenTimeRange.OVER_6_HOURS -> 6.5
            else -> null
        }
        if (dailyHours != null) {
            val daysPerYear = dailyHours * 365.0 / 24.0
            binding.tvAnnualDays.text = String.format(java.util.Locale.getDefault(), "%.1f days / year", daysPerYear)
            binding.tvAnnualNote.text =
                "Estimated time spent based on your choice — not all time wasted. Imagine what you could do with some of that time back."
        } else {
            // "Not sure" / skipped: no invented personal estimate, only a labelled example.
            binding.tvAnnualDays.text = getString(R.string.onboarding_annual_not_estimated)
            binding.tvAnnualNote.text = getString(R.string.onboarding_annual_example_note)
        }
        binding.btnOnboardingContinue.text = if (state.experience == Experience.PERSONAL && !intent.getBooleanExtra(EXTRA_EDIT, false)) {
            "Choose apps"
        } else {
            "Get started"
        }
    }

    private fun finishOnboardingFlow() {
        if (repository.read().currentStep == OnboardingStep.EXPERIENCE) {
            repository.continueFrom(OnboardingStep.EXPERIENCE)
        }
        if (!intent.getBooleanExtra(EXTRA_EDIT, false)) {
            if (repository.read().experience == Experience.FAMILY) {
                startActivity(Intent(this, NearbyFamilyActivity::class.java))
            } else {
                startActivity(
                    Intent(this, com.scrollguard.AppPickerActivity::class.java)
                        .putExtra(com.scrollguard.AppPickerActivity.EXTRA_FROM_ONBOARDING, true)
                )
            }
        }
        finish()
    }

    companion object {
        const val EXTRA_EDIT = "edit_preferences"
    }
}
