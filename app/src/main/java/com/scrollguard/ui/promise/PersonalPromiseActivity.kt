package com.scrollguard.ui.promise

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.snackbar.Snackbar
import com.scrollguard.R
import com.scrollguard.applyEdgeToEdge
import com.scrollguard.databinding.ActivityPersonalPromiseBinding

/**
 * Optional "Future Me" personal promise screen.
 * Saved strictly on-device in private app preferences.
 */
class PersonalPromiseActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPersonalPromiseBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPersonalPromiseBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyEdgeToEdge(binding.root)

        binding.toolbar.setNavigationOnClickListener { finish() }

        val existing = PersonalPromiseStore.get(this)
        if (!existing.isNullOrEmpty()) {
            binding.etPromiseInput.setText(existing)
            binding.etPromiseInput.setSelection(existing.length)
            binding.btnDeletePromise.visibility = View.VISIBLE
        }
        updateCharCount(existing?.length ?: 0)

        binding.etPromiseInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = updateCharCount(s?.length ?: 0)
        })

        binding.btnSavePromise.setOnClickListener {
            val text = binding.etPromiseInput.text?.toString().orEmpty().trim()
            if (text.isEmpty()) {
                Snackbar.make(binding.root, R.string.promise_empty_hint, Snackbar.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (PersonalPromiseStore.save(this, text)) {
                it.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                finish()
            } else {
                Snackbar.make(binding.root, R.string.error_generic_retry, Snackbar.LENGTH_SHORT).show()
            }
        }

        binding.btnSkipPromise.setOnClickListener { finish() }

        binding.btnDeletePromise.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle(R.string.promise_delete_title)
                .setMessage(R.string.promise_delete_body)
                .setPositiveButton(R.string.delete) { _, _ ->
                    PersonalPromiseStore.clear(this)
                    finish()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    private fun updateCharCount(len: Int) {
        binding.tvPromiseCharCount.text = "$len / ${PersonalPromiseStore.MAX_CHARS}"
    }
}
