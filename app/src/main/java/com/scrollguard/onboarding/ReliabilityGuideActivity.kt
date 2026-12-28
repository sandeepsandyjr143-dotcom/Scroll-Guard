package com.scrollguard.onboarding

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.scrollguard.R
import com.scrollguard.applyEdgeToEdge
import com.scrollguard.databinding.ActivityReliabilityGuideBinding

/**
 * Device-specific background reliability checklist backed by [DeviceGuideCatalog.reliabilitySteps].
 * MinuteMine cannot inspect most OEM battery/autostart/recents-lock toggles, so every row is a
 * manual self-check — never marked "done" automatically.
 */
class ReliabilityGuideActivity : AppCompatActivity() {

    private lateinit var binding: ActivityReliabilityGuideBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityReliabilityGuideBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyEdgeToEdge(binding.root)

        binding.toolbar.setNavigationOnClickListener { finish() }

        val family = DeviceGuideCatalog.familyFor(this)
        binding.tvReliabilityDevice.text = "${family.displayName} • ${DeviceGuideCatalog.detectedDeviceSummary()}"

        val steps = DeviceGuideCatalog.reliabilitySteps(family)
        val density = resources.displayMetrics.density
        val textPrimary = ContextCompat.getColor(this, R.color.sg_text_primary)
        val textMuted = ContextCompat.getColor(this, R.color.sg_text_muted)
        val orangeTint = ContextCompat.getColorStateList(this, R.color.mm_orange)

        val prefs = getSharedPreferences("mm_reliability_checklist", MODE_PRIVATE)
        steps.forEachIndexed { idx, line ->
            val isCaveat = idx == steps.lastIndex
            if (isCaveat) {
                val note = TextView(this).apply {
                    text = line
                    textSize = 12f
                    setTextColor(textMuted)
                    setPadding((8 * density).toInt(), (10 * density).toInt(), (8 * density).toInt(), (4 * density).toInt())
                }
                binding.layoutReliabilitySteps.addView(note)
            } else {
                val key = "${family.name}_step_$idx"
                val cb = CheckBox(this).apply {
                    text = line
                    textSize = 14f
                    setTextColor(textPrimary)
                    buttonTintList = orangeTint
                    isChecked = prefs.getBoolean(key, false)
                    minHeight = (48 * density).toInt()
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = (6 * density).toInt() }
                    setOnCheckedChangeListener { v, checked ->
                        v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        prefs.edit().putBoolean(key, checked).apply()
                    }
                }
                binding.layoutReliabilitySteps.addView(cb)
            }
        }

        binding.btnOpenAppInfo.setOnClickListener {
            runCatching {
                startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                        .setData(Uri.fromParts("package", packageName, null))
                )
            }
        }
        binding.btnReliabilityDone.setOnClickListener { finish() }
    }
}
