package com.scrollguard.protection

import androidx.test.core.app.ApplicationProvider
import com.scrollguard.R
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * The Privacy Centre / Settings links must point at the canonical routes on
 * https://minutemine.sahix.in/ and each must have a page at the root of the website source
 * (docs/website), so a renamed or deleted page fails here rather than in a reviewer's browser.
 * The old /minutemine/... routes (used by earlier builds and shared links) must keep working
 * through permanent redirects, without a loop back to /minutemine.
 */
@RunWith(RobolectricTestRunner::class)
class PublicLinksTest {
    private val base = "https://minutemine.sahix.in/"
    private val site = listOf(File("../docs/website"), File("docs/website")).first { File(it, "vercel.json").isFile }
    private val pages = mapOf("/" to "index", "/privacy" to "privacy", "/data-deletion" to "data-deletion",
        "/terms" to "terms", "/support" to "support")

    @Test fun everyInAppLinkIsHttpsOnTheCanonicalSiteAndHasASourcePage() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val links = mapOf(
            R.string.ui_privacy_policy_url to "privacy",
            R.string.ui_terms_url to "terms",
            R.string.ui_support_url to "support",
            R.string.ui_data_deletion_url to "data-deletion",
        )
        links.forEach { (res, page) ->
            assertEquals(base + page, ctx.getString(res))
            val html = File(site, "$page.html")
            assertTrue("missing website page ${html.path}", html.isFile)
            assertTrue("$page.html has no <h1>", html.readText().contains("<h1>"))
        }
    }

    @Test fun legacyRoutesRedirectPermanentlyWithoutALoop() {
        val redirects = JSONObject(File(site, "vercel.json").readText()).getJSONArray("redirects")
        val rules = (0 until redirects.length()).map { redirects.getJSONObject(it) }
        rules.forEach { r ->
            assertTrue("redirect ${r.getString("source")} must be permanent", r.getBoolean("permanent"))
            assertFalse("nothing may redirect to /minutemine (loop)", r.getString("destination").startsWith("/minutemine"))
            assertFalse("the homepage must not redirect", r.getString("source") == "/")
        }
        fun resolve(path: String): String {
            for (r in rules) {
                val src = r.getString("source"); val dst = r.getString("destination")
                if (src.endsWith("/:path*")) {
                    val prefix = src.removeSuffix("/:path*")
                    if (path == prefix) return "/"
                    if (path.startsWith("$prefix/")) return dst.replace(":path*", path.removePrefix("$prefix/"))
                } else if (src == path) return dst
            }
            return path
        }
        mapOf("/minutemine" to "/", "/privacy-policy" to "/privacy", "/minutemine/privacy" to "/privacy",
            "/minutemine/privacy-policy" to "/privacy", "/minutemine/data-deletion" to "/data-deletion",
            "/minutemine/terms" to "/terms", "/minutemine/support" to "/support",
            "/minutemine/minutemine.css" to "/minutemine.css").forEach { (old, expected) ->
            assertEquals(old, expected, resolve(old))
        }
        pages.keys.forEach { assertEquals("canonical route $it must not redirect", it, resolve(it)) }
    }

    @Test fun everyPageLinksOnlyToExistingRoutesAndAnchorsAndIsCanonical() {
        val idPattern = Regex("id=\"([^\"]+)\"")
        val ids = pages.values.associateWith { idPattern.findAll(File(site, "$it.html").readText()).map { m -> m.groupValues[1] }.toSet() }
        pages.forEach { (route, page) ->
            val html = File(site, "$page.html").readText()
            assertTrue("$page canonical", html.contains("<link rel=\"canonical\" href=\"https://minutemine.sahix.in$route\">"))
            assertFalse("$page must not load scripts", html.contains("<script"))
            assertTrue("$page stylesheet", html.contains("href=\"/minutemine.css\""))
            Regex("href=\"(/[^\"]*)\"").findAll(html).map { it.groupValues[1] }.filter { it != "/minutemine.css" }.forEach { href ->
                val path = href.substringBefore('#'); val anchor = href.substringAfter('#', "")
                val target = pages[path] ?: throw AssertionError("$page links to unknown route $href")
                if (anchor.isNotEmpty()) assertTrue("$page → $href anchor", anchor in ids.getValue(target))
            }
            Regex("href=\"#([^\"]+)\"").findAll(html).forEach { assertTrue("$page #${it.groupValues[1]}", it.groupValues[1] in ids.getValue(page)) }
        }
        assertTrue(File(site, "minutemine.css").isFile)
    }
}
