package com.scrollguard.onboarding

import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.FrameLayout
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.scrollguard.AccessibilityUtils
import com.scrollguard.R
import com.scrollguard.applyEdgeToEdge
import com.scrollguard.databinding.ActivityAccessibilityWalkthroughBinding

/**
 * Offline, device-specific Accessibility setup walkthrough using verified owner screenshots
 * where available and clean text fallbacks otherwise. Never auto-enables or suppresses warnings.
 */
class AccessibilityWalkthroughActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_FAMILY = "extra_device_family"
        const val EXTRA_START_STEP = "extra_start_step"
        /**
         * The bundled owner captures are marked runtime_eligible=false in the Final UI/UX guide
         * manifest (historic OS build, older app branding). Until version-matched recaptures exist
         * they are shown only in debug builds, labelled as examples; release builds use the
         * text steps, which are the authoritative instructions either way.
         */
        fun showReferenceCaptures(context: android.content.Context): Boolean =
            (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
    }

    private lateinit var binding: ActivityAccessibilityWalkthroughBinding
    private var selectedFamily = DeviceFamily.OTHER
    private var stepIndex = 0
    private var steps: List<WalkthroughStep> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAccessibilityWalkthroughBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyEdgeToEdge(binding.root)

        binding.toolbar.setNavigationOnClickListener { finish() }
        binding.tvDetectedModel.text = DeviceGuideCatalog.detectedDeviceSummary()

        binding.btnChangeDevice.setOnClickListener { showDevicePicker() }
        binding.btnScreenDifferent.setOnClickListener { showScreenDifferentDialog() }

        binding.btnPrevStep.setOnClickListener {
            if (stepIndex > 0) {
                stepIndex--
                renderStep()
            }
        }
        binding.btnNextStep.setOnClickListener {
            if (stepIndex < steps.lastIndex) {
                stepIndex++
                renderStep()
            }
        }

        binding.btnOpenAccessibilitySettings.setOnClickListener {
            runCatching {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }.onFailure {
                Toast.makeText(this, R.string.intro_open_settings_failed, Toast.LENGTH_LONG).show()
            }
        }

        binding.btnCheckPermission.setOnClickListener {
            refreshLiveStatus(showToast = true)
        }

        binding.btnSkipWalkthrough.setOnClickListener {
            Toast.makeText(this, R.string.intro_declined, Toast.LENGTH_SHORT).show()
            finish()
        }

        val requested = intent.getStringExtra(EXTRA_FAMILY)?.let { runCatching { DeviceFamily.valueOf(it) }.getOrNull() }
        loadFamily(requested ?: DeviceGuideCatalog.familyFor(this))
        stepIndex = (savedInstanceState?.getInt("step") ?: intent.getIntExtra(EXTRA_START_STEP, 0))
            .coerceIn(0, (steps.size - 1).coerceAtLeast(0))
        renderStep()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("step", stepIndex)
    }

    override fun onResume() {
        super.onResume()
        refreshLiveStatus(showToast = false)
    }

    private fun loadFamily(family: DeviceFamily) {
        selectedFamily = family
        DeviceGuideCatalog.confirmFamily(this, family)
        steps = DeviceGuideCatalog.stepsFor(family)
        stepIndex = 0
        binding.tvDetectedDevice.text = family.displayName
        renderStep()
    }

    private fun renderStep() {
        val step = steps.getOrNull(stepIndex) ?: return
        binding.tvWalkthroughStep.text = getString(R.string.walkthrough_step_format, step.stepNumber, steps.size)
        binding.progressWalkthrough.max = steps.size
        binding.progressWalkthrough.progress = step.stepNumber
        binding.tvStepTitle.text = step.title
        binding.tvStepInstruction.text = step.instruction
        binding.btnPrevStep.isEnabled = stepIndex > 0
        binding.btnNextStep.isEnabled = stepIndex < steps.lastIndex

        val asset = step.assetPath?.takeIf { showReferenceCaptures(this) }
        if (asset != null) {
            val bmp = runCatching { assets.open(asset).use { BitmapFactory.decodeStream(it) } }.getOrNull()
            binding.tvScreenshotCaption.visibility = if (bmp != null) View.VISIBLE else View.GONE
            if (bmp != null) {
                binding.cardScreenshotFrame.visibility = View.VISIBLE
                binding.ivStepScreenshot.setImageBitmap(bmp)
                positionHighlight(step.highlight, bmp.width, bmp.height)
            } else {
                binding.cardScreenshotFrame.visibility = View.GONE
            }
        } else {
            binding.cardScreenshotFrame.visibility = View.GONE
            binding.tvScreenshotCaption.visibility = View.GONE
        }
    }

    private fun positionHighlight(hl: GuideHighlight?, bmpW: Int, bmpH: Int) {
        if (hl == null || bmpW <= 0 || bmpH <= 0) {
            binding.viewHighlightBox.visibility = View.GONE
            return
        }
        binding.ivStepScreenshot.post {
            val viewW = binding.ivStepScreenshot.width
            val viewH = binding.ivStepScreenshot.height
            if (viewW <= 0 || viewH <= 0) return@post
            val scale = minOf(viewW.toFloat() / bmpW, viewH.toFloat() / bmpH)
            val drawnW = bmpW * scale
            val drawnH = bmpH * scale
            val offsetX = (viewW - drawnW) / 2f
            val offsetY = (viewH - drawnH) / 2f

            val lp = binding.viewHighlightBox.layoutParams as FrameLayout.LayoutParams
            lp.leftMargin = (offsetX + drawnW * (hl.leftPct / 100f)).toInt()
            lp.topMargin = (offsetY + drawnH * (hl.topPct / 100f)).toInt()
            lp.width = (drawnW * (hl.widthPct / 100f)).toInt().coerceAtLeast(24)
            lp.height = (drawnH * (hl.heightPct / 100f)).toInt().coerceAtLeast(24)
            binding.viewHighlightBox.layoutParams = lp
            binding.viewHighlightBox.visibility = View.VISIBLE
        }
    }

    private fun refreshLiveStatus(showToast: Boolean) {
        val state = AccessibilityUtils.getProtectionState(this)
        when (state) {
            AccessibilityUtils.ProtectionState.ACTIVE -> {
                binding.tvPermissionLiveStatus.setText(R.string.intro_status_connected)
                binding.tvPermissionLiveStatus.setTextColor(getColor(R.color.mm_orange_dark))
                if (showToast) {
                    Toast.makeText(this, R.string.intro_status_connected, Toast.LENGTH_SHORT).show()
                    finish()
                }
            }
            AccessibilityUtils.ProtectionState.ENABLED_BUT_NOT_RUNNING -> {
                binding.tvPermissionLiveStatus.setText(R.string.intro_status_not_running)
                binding.tvPermissionLiveStatus.setTextColor(getColor(R.color.sg_error))
                if (showToast) {
                    Toast.makeText(this, "Enabled in Settings, but Android hasn't connected it yet.", Toast.LENGTH_LONG).show()
                }
            }
            AccessibilityUtils.ProtectionState.DISABLED_MAY_BE_RESTRICTED -> {
                binding.tvPermissionLiveStatus.setText(R.string.intro_status_restricted)
                binding.tvPermissionLiveStatus.setTextColor(getColor(R.color.sg_error))
                if (showToast) {
                    Toast.makeText(this, "Open App info → ⋮ menu → Allow restricted settings, then enable.", Toast.LENGTH_LONG).show()
                }
            }
            AccessibilityUtils.ProtectionState.DISABLED -> {
                binding.tvPermissionLiveStatus.setText(R.string.intro_status_off)
                binding.tvPermissionLiveStatus.setTextColor(getColor(R.color.sg_text_secondary))
                if (showToast) {
                    Toast.makeText(this, "Not enabled yet — tap Open Accessibility settings.", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun showDevicePicker() {
        val families = DeviceFamily.values()
        val labels = families.map { it.displayName }.toTypedArray()
        val currentIdx = families.indexOf(selectedFamily).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("Choose your phone")
            .setSingleChoiceItems(labels, currentIdx) { dialog, which ->
                loadFamily(families[which])
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showScreenDifferentDialog() {
        AlertDialog.Builder(this)
            .setTitle("My screen looks different")
            .setMessage(
                "Android menus vary by OS version.\n\n" +
                    "1. Open Settings and search for 'Accessibility'.\n" +
                    "2. Look for 'Downloaded apps', 'Installed apps', or 'Downloaded services'.\n" +
                    "3. Select 'MinuteMine Blocker', read Android's warning, and decide whether to enable it.\n\n" +
                    "If Android says 'Restricted setting', open App info → ⋮ menu → Allow restricted settings."
            )
            .setPositiveButton("Switch phone guide") { _, _ -> showDevicePicker() }
            .setNegativeButton("Close", null)
            .show()
    }
}
