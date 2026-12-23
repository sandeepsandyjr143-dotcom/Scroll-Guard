package com.scrollguard.ui.sleep

import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.scrollguard.R
import com.scrollguard.applyEdgeToEdge
import com.scrollguard.databinding.ActivitySleepOnboardingBinding

/**
 * Lightweight optional 3-slide education experience shown on first visit to Sleep Mode
 * (and revisit-able anytime from the Sleep info icon or Settings).
 */
class SleepOnboardingActivity : AppCompatActivity() {

    private data class Slide(val artRes: Int, val headlineRes: Int, val bodyRes: Int)

    private val slides = listOf(
        Slide(R.drawable.sleep_art_night_hero, R.string.sleep_onb_1_title, R.string.sleep_onb_1_body),
        Slide(R.drawable.sleep_art_night, R.string.sleep_onb_2_title, R.string.sleep_onb_2_body),
        Slide(R.drawable.sleep_art_sunrise, R.string.sleep_onb_3_title, R.string.sleep_onb_3_body)
    )

    private lateinit var binding: ActivitySleepOnboardingBinding
    private var index = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySleepOnboardingBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyEdgeToEdge(binding.root)

        binding.btnSkipOnboarding.setOnClickListener { completeAndClose() }
        binding.btnMaybeLater.setOnClickListener { completeAndClose() }
        binding.btnSlidePrimary.setOnClickListener {
            if (index < slides.lastIndex) {
                index++
                renderSlide()
            } else {
                completeAndClose()
            }
        }
        renderSlide()
    }

    private fun renderSlide() {
        val slide = slides[index]
        binding.ivSlideArt.setImageResource(slide.artRes)
        binding.tvSlideHeadline.setText(slide.headlineRes)
        binding.tvSlideBody.setText(slide.bodyRes)
        val isLast = index == slides.lastIndex
        binding.btnSlidePrimary.setText(if (isLast) R.string.sleep_onb_setup_cta else R.string.sleep_next)
        binding.btnMaybeLater.visibility = if (isLast) View.VISIBLE else View.INVISIBLE

        binding.layoutDots.removeAllViews()
        val density = resources.displayMetrics.density
        for (i in slides.indices) {
            val active = i == index
            val dot = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ((if (active) 22 else 8) * density).toInt(),
                    (8 * density).toInt()
                ).apply { marginEnd = (6 * density).toInt() }
                background = ContextCompat.getDrawable(this@SleepOnboardingActivity, R.drawable.bg_pill_badge)?.mutate()
                background?.setTint(
                    ContextCompat.getColor(
                        this@SleepOnboardingActivity,
                        if (active) R.color.sleep_accent else R.color.sleep_border
                    )
                )
            }
            binding.layoutDots.addView(dot)
        }
    }

    private fun completeAndClose() {
        SleepPreferencesStore.setOnboardingSeen(this, true)
        finish()
    }
}
