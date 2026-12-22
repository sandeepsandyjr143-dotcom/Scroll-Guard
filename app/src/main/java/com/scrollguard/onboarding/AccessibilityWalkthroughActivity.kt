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

    private lateinit var binding: ActivityAccessibilityWalkthroughBinding
    private var selectedFamily = DeviceGuideCatalog.detectDeviceFamily()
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
                Toast.makeText(this, "Open Settings → Accessibility → MinuteMine Blocker", Toast.LENGTH_LONG).show()
            }
        }

        binding.btnCheckPermission.setOnClickListener {
            refreshLiveStatus(showToast = true)
        }

        binding.btnSkipWalkthrough.setOnClickListener {
            Toast.makeText(this, "You can turn on Accessibility later in Settings.", Toast.LENGTH_SHORT).show()
            finish()
        }

        loadFamily(selectedFamily)
    }

    override fun onResume() {
        super.onResume()
        refreshLiveStatus(showToast = false)
    }

    private fun loadFamily(family: DeviceFamily) {
        selectedFamily = family
        steps = DeviceGuideCatalog.stepsFor(family)
        stepIndex = 0
        binding.tvDetectedDevice.text = family.displayName
        renderStep()
    }

    private fun renderStep() {
        val step = steps.getOrNull(stepIndex) ?: return
        binding.tvWalkthroughStep.text = "Step ${step.stepNumber} of ${steps.size}"
        binding.progressWalkthrough.max = steps.size
        binding.progressWalkthrough.progress = step.stepNumber
        binding.tvStepTitle.text = step.title
        binding.tvStepInstruction.text = step.instruction
        binding.btnPrevStep.isEnabled = stepIndex > 0
        binding.btnNextStep.isEnabled = stepIndex < steps.lastIndex

        val asset = step.assetPath
        if (asset != null) {
            val bmp = runCatching { assets.open(asset).use { BitmapFactory.decodeStream(it) } }.getOrNull()
            if (bmp != null) {
                binding.cardScreenshotFrame.visibility = View.VISIBLE
                binding.ivStepScreenshot.setImageBitmap(bmp)
                positionHighlight(step.highlight, bmp.width, bmp.height)
            } else {
                binding.cardScreenshotFrame.visibility = View.GONE
            }
        } else {
            binding.cardScreenshotFrame.visibility = View.GONE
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
                binding.tvPermissionLiveStatus.text = "Connected"
                binding.tvPermissionLiveStatus.setTextColor(getColor(R.color.mm_orange_dark))
                if (showToast) {
                    Toast.makeText(this, "MinuteMine Blocker is active!", Toast.LENGTH_SHORT).show()
                    finish()
                }
            }
            AccessibilityUtils.ProtectionState.ENABLED_BUT_NOT_RUNNING -> {
                binding.tvPermissionLiveStatus.text = "Service interrupted"
                binding.tvPermissionLiveStatus.setTextColor(getColor(R.color.sg_error))
                if (showToast) {
                    Toast.makeText(this, "Enabled in Settings, but Android hasn't connected it yet.", Toast.LENGTH_LONG).show()
                }
            }
            AccessibilityUtils.ProtectionState.DISABLED_MAY_BE_RESTRICTED -> {
                binding.tvPermissionLiveStatus.text = "Restricted setting"
                binding.tvPermissionLiveStatus.setTextColor(getColor(R.color.sg_error))
                if (showToast) {
                    Toast.makeText(this, "Open App info → ⋮ menu → Allow restricted settings, then enable.", Toast.LENGTH_LONG).show()
                }
            }
            AccessibilityUtils.ProtectionState.DISABLED -> {
                binding.tvPermissionLiveStatus.text = "Not enabled yet"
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
