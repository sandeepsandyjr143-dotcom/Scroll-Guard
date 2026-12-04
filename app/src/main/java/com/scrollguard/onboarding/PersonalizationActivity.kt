package com.scrollguard.onboarding

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AlertDialog
import com.scrollguard.NearbyFamilyActivity
import com.scrollguard.SetupGuideActivity

/** Functional local questionnaire; the UI team may replace this view while retaining the repository API. */
class PersonalizationActivity : AppCompatActivity() {
    private lateinit var repository: OnboardingRepository
    private lateinit var root: LinearLayout
    private var screenChoices: RadioGroup? = null
    private var profileChoices: RadioGroup? = null
    private val goalChecks = mutableMapOf<UserGoal, CheckBox>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = OnboardingRepository(this)
        if (intent.getBooleanExtra(EXTRA_EDIT, false)) repository.editQuestions() else repository.beginQuestions()
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 32, 24, 24) }
        setContentView(ScrollView(this).apply { addView(root) })
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (repository.read().currentStep == OnboardingStep.SCREEN_TIME) finish()
                else { repository.back(); render() }
            }
        })
        render()
    }

    private fun render() {
        root.removeAllViews()
        goalChecks.clear()
        screenChoices = null
        profileChoices = null
        val state = repository.read()
        val step = state.currentStep
        if (step == OnboardingStep.COMPLETE || step == OnboardingStep.EXPERIENCE) { finishQuestions(); return }
        root.addView(TextView(this).apply {
            text = OnboardingQuestions.forStep(step)?.prompt.orEmpty()
            textSize = 23f
        })
        root.addView(TextView(this).apply {
            text = "Optional. Your answers stay on this device and can be changed later."
            textSize = 15f
            setPadding(0, 12, 0, 18)
        })
        when (step) {
            OnboardingStep.SCREEN_TIME -> {
                val values = OnboardingQuestions.forStep(step)!!.options.map { ScreenTimeRange.valueOf(it.id) to it.label }
                screenChoices = radioChoices(values, state.screenTimeRange)
            }
            OnboardingStep.PROFILE -> {
                val values = OnboardingQuestions.forStep(step)!!.options.map { UserProfile.valueOf(it.id) to it.label }
                profileChoices = radioChoices(values, state.profile)
            }
            OnboardingStep.GOALS -> {
                val values = OnboardingQuestions.forStep(step)!!.options.map { UserGoal.valueOf(it.id) to it.label }
                values.forEach { (value, label) ->
                    val check = CheckBox(this).apply { text = label; isChecked = value in state.goals }
                    goalChecks[value] = check
                    root.addView(check)
                }
            }
            else -> Unit
        }
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 20, 0, 0) }
        buttons.addView(Button(this).apply { text = "Back"; setOnClickListener { onBackPressedDispatcher.onBackPressed() } })
        buttons.addView(Button(this).apply { text = "Skip"; setOnClickListener { repository.skip(step); render() } })
        buttons.addView(Button(this).apply {
            text = "Continue"
            setOnClickListener {
                when (step) {
                    OnboardingStep.SCREEN_TIME -> repository.selectScreenTime(selected<ScreenTimeRange>(screenChoices))
                    OnboardingStep.PROFILE -> repository.selectProfile(selected<UserProfile>(profileChoices))
                    OnboardingStep.GOALS -> repository.selectGoals(goalChecks.filterValues { it.isChecked }.keys)
                    else -> Unit
                }
                repository.continueFrom(step)
                render()
            }
        })
        root.addView(buttons)
        if (intent.getBooleanExtra(EXTRA_EDIT, false)) {
            root.addView(Button(this).apply {
                text = "Clear personalization"
                setOnClickListener {
                    AlertDialog.Builder(this@PersonalizationActivity)
                        .setMessage("Remove your local onboarding answers and goals?")
                        .setNegativeButton("Keep", null)
                        .setPositiveButton("Clear") { _, _ -> repository.clearAnswers(); finish() }
                        .show()
                }
            })
        }
    }

    private fun <T : Enum<T>> radioChoices(values: List<Pair<T, String>>, selected: T?): RadioGroup {
        val group = RadioGroup(this)
        values.forEach { (value, label) ->
            group.addView(RadioButton(this).apply { id = View.generateViewId(); tag = value; text = label; isChecked = value == selected })
        }
        root.addView(group)
        return group
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T : Enum<T>> selected(group: RadioGroup?): T? =
        group?.findViewById<RadioButton>(group.checkedRadioButtonId)?.tag as? T

    private fun finishQuestions() {
        if (repository.read().currentStep == OnboardingStep.EXPERIENCE) repository.continueFrom(OnboardingStep.EXPERIENCE)
        if (!intent.getBooleanExtra(EXTRA_EDIT, false)) {
            val destination = if (repository.read().experience == Experience.FAMILY) NearbyFamilyActivity::class.java else SetupGuideActivity::class.java
            startActivity(Intent(this, destination))
        }
        finish()
    }

    companion object { const val EXTRA_EDIT = "edit_preferences" }
}
