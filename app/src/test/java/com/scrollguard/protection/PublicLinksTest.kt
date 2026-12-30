package com.scrollguard.protection

import androidx.test.core.app.ApplicationProvider
import com.scrollguard.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The Privacy Centre / Settings links must point at pages that are actually deployed. The
 * sahix.in/minutemine paths returned 404 on 2026-12-28 (that site lives in a Vercel account this
 * project cannot reach), so 1.0 links to the verified sahix-minutemine Vercel deployment. Each
 * linked page must exist in the website source (docs/website/minutemine), so a renamed or deleted
 * page fails here rather than in a reviewer's browser.
 */
@RunWith(RobolectricTestRunner::class)
class PublicLinksTest {
    private val base = "https://sahix-minutemine.vercel.app/minutemine/"

    @Test fun everyInAppLinkIsHttpsOnTheDeployedSiteAndHasASourcePage() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val links = mapOf(
            R.string.ui_privacy_policy_url to "privacy-policy",
            R.string.ui_terms_url to "terms",
            R.string.ui_support_url to "support",
            R.string.ui_data_deletion_url to "data-deletion",
        )
        val site = listOf(java.io.File("../docs/website/minutemine"), java.io.File("docs/website/minutemine"))
            .first { it.isDirectory }
        links.forEach { (res, page) ->
            assertEquals(base + page, ctx.getString(res))
            val html = java.io.File(site, "$page.html")
            assertTrue("missing website page ${html.path}", html.isFile)
            assertTrue("$page.html has no <h1>", html.readText().contains("<h1>"))
        }
    }
}
