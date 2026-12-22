package com.scrollguard.onboarding

import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.card.MaterialCardView
import com.scrollguard.AccessibilityUtils
import com.scrollguard.R
import com.scrollguard.applyEdgeToEdge
import com.scrollguard.databinding.ActivityAccessibilityIntroBinding

/**
 * The locked "Setup & trust" flow before Android's own Accessibility screen:
 *  1. Which phone do you use? — live detection, editable, remembered once confirmed.
 *  2. Why Accessibility? — what it is used for and what each mode shares; Open settings / Not now.
 *  3. Set up in N steps — the confirmed phone's steps (each opens its guide) and Check permission,
 *     which reports the service's actual connection, never an assumed one.
 * Nothing here enables, bypasses or covers a system control; declining keeps saved rules.
 */
class AccessibilityIntroActivity : AppCompatActivity() {

    companion object {
        private const val STATE_STAGE = "stage"
        private const val STATE_FAMILY = "family"
        private const val STAGES = 3
    }

    private lateinit var binding: ActivityAccessibilityIntroBinding
    private var stage = 0
    private var family: DeviceFamily = DeviceFamily.OTHER

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAccessibilityIntroBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyEdgeToEdge(binding.root)

        family = savedInstanceState?.getString(STATE_FAMILY)?.let { runCatching { DeviceFamily.valueOf(it) }.getOrNull() }
            ?: DeviceGuideCatalog.familyFor(this)
        stage = savedInstanceState?.getInt(STATE_STAGE, 0) ?: 0

        binding.btnIntroBack.setOnClickListener { onBackPressedDispatcher.onBackPressed() }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (stage > 0) show(stage - 1) else finish()
            }
        })
        binding.btnIntroPrimary.setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            onPrimary()
        }
        binding.btnIntroSecondary.setOnClickListener { onSecondary() }
        show(stage)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_STAGE, stage)
        outState.putString(STATE_FAMILY, family.name)
    }

    override fun onResume() {
        super.onResume()
        // Returning from Android Settings: report the real state.
        if (stage == 2) renderLiveStatus(fromButton = false)
    }

    private fun onPrimary() {
        when (stage) {
            0 -> { DeviceGuideCatalog.confirmFamily(this, family); show(1) }
            1 -> { show(2); openAccessibilitySettings() }
            else -> renderLiveStatus(fromButton = true)
        }
    }

    private fun onSecondary() {
        when (stage) {
            1 -> {
                Toast.makeText(this, R.string.intro_declined, Toast.LENGTH_LONG).show()
                finish()
            }
            2 -> openAccessibilitySettings()
            else -> Unit
        }
    }

    private fun show(next: Int) {
        stage = next.coerceIn(0, STAGES - 1)
        renderDots()
        binding.layoutDeviceChoices.visibility = if (stage == 0) View.VISIBLE else View.GONE
        binding.layoutWhy.visibility = if (stage == 1) View.VISIBLE else View.GONE
        binding.layoutSteps.visibility = if (stage == 2) View.VISIBLE else View.GONE
        binding.tvIntroFootnote.visibility = if (stage != 1) View.VISIBLE else View.GONE
        binding.tvIntroLiveStatus.visibility = if (stage == 2) View.VISIBLE else View.GONE
        binding.btnIntroSecondary.visibility = if (stage == 0) View.GONE else View.VISIBLE
        when (stage) {
            0 -> {
                binding.tvIntroTitle.setText(R.string.intro_device_title)
                binding.tvIntroSubtitle.text = getString(R.string.intro_device_detected,
                    DeviceGuideCatalog.detectDeviceFamily().badgeLabel, DeviceGuideCatalog.detectedDeviceSummary())
                binding.tvIntroFootnote.setText(R.string.intro_device_change_hint)
                binding.btnIntroPrimary.setText(R.string.intro_device_confirm)
                renderDeviceChoices()
            }
            1 -> {
                binding.tvIntroTitle.setText(R.string.intro_why_title)
                binding.tvIntroSubtitle.setText(R.string.intro_why_body)
                binding.btnIntroPrimary.setText(R.string.intro_open_accessibility)
                binding.btnIntroSecondary.setText(R.string.intro_not_now)
            }
            else -> {
                val steps = DeviceGuideCatalog.stepsFor(family)
                binding.tvIntroTitle.text = resources.getQuantityString(R.plurals.intro_steps_title, steps.size, steps.size)
                binding.tvIntroSubtitle.text = getString(R.string.intro_steps_body, family.badgeLabel)
                binding.tvIntroFootnote.setText(R.string.intro_steps_footnote)
                binding.btnIntroPrimary.setText(R.string.intro_check_permission)
                binding.btnIntroSecondary.setText(R.string.intro_open_accessibility)
                renderSteps(steps)
                renderLiveStatus(fromButton = false)
            }
        }
        binding.tvIntroTitle.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_FOCUSED)
    }

    private fun renderDots() {
        val box = binding.layoutIntroDots
        box.removeAllViews()
        val d = resources.displayMetrics.density
        for (i in 0..STAGES) {
            val active = i <= stage
            box.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(((if (i == stage) 22 else 10) * d).toInt(), (10 * d).toInt())
                    .apply { marginStart = (4 * d).toInt(); marginEnd = (4 * d).toInt() }
                background = ContextCompat.getDrawable(this@AccessibilityIntroActivity, R.drawable.bg_pill_badge)
                backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this@AccessibilityIntroActivity,
                    if (active) R.color.mm_orange else R.color.sg_border))
            })
        }
        box.contentDescription = getString(R.string.intro_progress_cd, stage + 1, STAGES)
    }

    private fun renderDeviceChoices() {
        val box = binding.layoutDeviceChoices
        box.removeAllViews()
        val d = resources.displayMetrics.density
        DeviceFamily.values().forEach { f ->
            val selected = f == family
            val card = MaterialCardView(this).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = (10 * d).toInt() }
                radius = 14 * d
                cardElevation = 0f
                strokeWidth = ((if (selected) 2 else 1) * d).toInt()
                strokeColor = ContextCompat.getColor(context, if (selected) R.color.mm_orange else R.color.sg_border)
                setCardBackgroundColor(ContextCompat.getColor(context, if (selected) R.color.mm_orange_container else R.color.sg_surface))
                isClickable = true; isFocusable = true
                contentDescription = getString(if (selected) R.string.intro_device_selected_cd else R.string.intro_device_option_cd, f.displayName)
                setOnClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    family = f
                    renderDeviceChoices()
                }
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = (56 * d).toInt()
                setPadding((16 * d).toInt(), (8 * d).toInt(), (8 * d).toInt(), (8 * d).toInt())
            }
            row.addView(TextView(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                text = f.displayName
                setTextColor(ContextCompat.getColor(context, R.color.sg_text_primary))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                if (selected) setTypeface(typeface, android.graphics.Typeface.BOLD)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            })
            row.addView(RadioButton(this).apply {
                isChecked = selected
                isClickable = false; isFocusable = false
                buttonTintList = ColorStateList.valueOf(ContextCompat.getColor(context, if (selected) R.color.mm_orange else R.color.sg_text_muted))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            })
            card.addView(row)
            box.addView(card)
        }
    }

    private fun renderSteps(steps: List<WalkthroughStep>) {
        val box = binding.layoutSteps
        box.removeAllViews()
        val d = resources.displayMetrics.density
        steps.forEachIndexed { i, step ->
            val card = MaterialCardView(this).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = (10 * d).toInt() }
                radius = 14 * d
                cardElevation = 0f
                strokeWidth = d.toInt()
                strokeColor = ContextCompat.getColor(context, R.color.sg_border)
                setCardBackgroundColor(ContextCompat.getColor(context, R.color.sg_surface))
                isClickable = true; isFocusable = true
                contentDescription = getString(R.string.intro_step_cd, step.stepNumber, steps.size, step.title)
                setOnClickListener { openGuide(i) }
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = (60 * d).toInt()
                setPadding((14 * d).toInt(), (10 * d).toInt(), (8 * d).toInt(), (10 * d).toInt())
            }
            row.addView(TextView(this).apply {
                layoutParams = LinearLayout.LayoutParams((32 * d).toInt(), (32 * d).toInt())
                gravity = Gravity.CENTER
                text = step.stepNumber.toString()
                setTextColor(ContextCompat.getColor(context, R.color.sg_text_primary))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                background = ContextCompat.getDrawable(context, R.drawable.bg_icon_circle)
                backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(context, R.color.mm_orange))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            })
            row.addView(TextView(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { marginStart = (14 * d).toInt() }
                text = step.title
                setTextColor(ContextCompat.getColor(context, R.color.sg_text_primary))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            })
            row.addView(ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams((24 * d).toInt(), (24 * d).toInt())
                setImageResource(R.drawable.ic_chevron_right)
                imageTintList = ColorStateList.valueOf(ContextCompat.getColor(context, R.color.sg_text_muted))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            })
            card.addView(row)
            box.addView(card)
        }
    }

    private fun openGuide(stepIndex: Int) {
        startActivity(Intent(this, AccessibilityWalkthroughActivity::class.java)
            .putExtra(AccessibilityWalkthroughActivity.EXTRA_FAMILY, family.name)
            .putExtra(AccessibilityWalkthroughActivity.EXTRA_START_STEP, stepIndex))
    }

    private fun openAccessibilitySettings() {
        runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            .onFailure { Toast.makeText(this, R.string.intro_open_settings_failed, Toast.LENGTH_LONG).show() }
    }

    private fun renderLiveStatus(fromButton: Boolean) {
        val (textRes, colorRes) = when (AccessibilityUtils.getProtectionState(this)) {
            AccessibilityUtils.ProtectionState.ACTIVE -> R.string.intro_status_connected to R.color.mm_orange_dark
            AccessibilityUtils.ProtectionState.ENABLED_BUT_NOT_RUNNING -> R.string.intro_status_not_running to R.color.sg_error
            AccessibilityUtils.ProtectionState.DISABLED_MAY_BE_RESTRICTED -> R.string.intro_status_restricted to R.color.sg_error
            AccessibilityUtils.ProtectionState.DISABLED -> R.string.intro_status_off to R.color.sg_text_secondary
        }
        binding.tvIntroLiveStatus.setText(textRes)
        binding.tvIntroLiveStatus.setTextColor(ContextCompat.getColor(this, colorRes))
        binding.tvIntroLiveStatus.announceForAccessibility(getString(textRes))
        if (fromButton && textRes == R.string.intro_status_connected) {
            Toast.makeText(this, R.string.intro_status_connected, Toast.LENGTH_SHORT).show()
            setResult(RESULT_OK)
            finish()
        }
    }
}
