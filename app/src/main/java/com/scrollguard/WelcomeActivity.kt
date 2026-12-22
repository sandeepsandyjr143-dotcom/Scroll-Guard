package com.scrollguard

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.transition.Fade
import androidx.transition.TransitionManager
import com.scrollguard.databinding.ActivityWelcomeBinding
import com.scrollguard.onboarding.Experience
import com.scrollguard.onboarding.OnboardingRepository
import com.scrollguard.onboarding.OnboardingStep
import com.scrollguard.onboarding.PersonalizationActivity

class WelcomeActivity : AppCompatActivity() {

    companion object {
        private const val PREFS_NAME = "minutemine_onboarding"
        private const val KEY_SEEN_WELCOME = "seen_welcome_v1"

        fun hasSeenWelcome(context: Context): Boolean =
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_SEEN_WELCOME, false)

        fun markSeen(context: Context) {
            OnboardingRepository(context).markComplete()
        }
    }

    private lateinit var binding: ActivityWelcomeBinding
    private var step = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val onboarding = OnboardingRepository(this).read()
        if (!onboarding.isComplete && onboarding.currentStep in setOf(
                OnboardingStep.SCREEN_TIME, OnboardingStep.PROFILE, OnboardingStep.GOALS,
                OnboardingStep.EXPERIENCE)) {
            startActivity(Intent(this, PersonalizationActivity::class.java))
            finish()
            return
        }
        binding = ActivityWelcomeBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyEdgeToEdge(binding.root)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (step > 0) {
                    showStep(step - 1)
                } else {
                    markSeen(this@WelcomeActivity)
                    finish()
                }
            }
        })

        binding.btnWelcomeGetStarted.setOnClickListener { showStep(1) }
        binding.btnWelcomeExplore.setOnClickListener {
            markSeen(this)
            finish()
        }
        binding.btnWelcomePrivacy.setOnClickListener { openPrivacyPolicy() }
        binding.btnPrivacySkip.setOnClickListener { openPrivacyPolicy() }
        binding.btnPrivacyContinue.setOnClickListener { showStep(2) }

        binding.cardExpPersonal.setOnClickListener {
            OnboardingRepository(this).selectExperience(Experience.PERSONAL)
            startActivity(Intent(this, PersonalizationActivity::class.java))
            finish()
        }

        binding.cardExpFamily.setOnClickListener {
            OnboardingRepository(this).selectExperience(Experience.FAMILY)
            startActivity(Intent(this, PersonalizationActivity::class.java))
            finish()
        }

        // Personal distribution: Family is not part of this build.
        if (!resources.getBoolean(R.bool.family_available)) binding.cardExpFamily.visibility = View.GONE

        showStep(0)
    }

    private fun showStep(next: Int) {
        step = next
        TransitionManager.beginDelayedTransition(binding.root as android.view.ViewGroup, Fade().setDuration(180))
        binding.stepWelcome.visibility = if (step == 0) View.VISIBLE else View.GONE
        binding.stepPrivacy.visibility = if (step == 1) View.VISIBLE else View.GONE
        binding.stepChooseExperience.visibility = if (step == 2) View.VISIBLE else View.GONE
    }

    private fun openPrivacyPolicy() {
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(getString(R.string.ui_privacy_policy_url))))
        }.onFailure {
            Toast.makeText(this, R.string.ui_privacy_no_browser, Toast.LENGTH_SHORT).show()
        }
    }
}
