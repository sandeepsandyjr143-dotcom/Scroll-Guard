package com.scrollguard

import android.content.Context
import android.content.Intent
import com.scrollguard.nearby.FamilyLinkMode
import com.scrollguard.nearby.FamilyLinkStore
import com.scrollguard.nearby.NearbyChild
import com.scrollguard.nearby.NearbyParentStore

/**
 * One routing rule for every Family entry point (Home card, Settings row, onboarding), so the
 * removed Family tab's behaviour is not duplicated with drift: Nearby (no cloud) unless this
 * device is already paired through the remote (Firebase) flow.
 */
object FamilyNavigation {

    fun entryIntent(context: Context): Intent {
        val useNearby = NearbyParentStore.all(context).isNotEmpty() ||
            NearbyChild.isPaired(context) ||
            FamilyLinkStore.mode(context) != FamilyLinkMode.REMOTE ||
            !ParentalControlState.isPaired
        val target = if (useNearby) NearbyFamilyActivity::class.java else ParentalControlActivity::class.java
        return Intent(context, target)
    }

    /** A short, truthful status line from local pairing state only (no network call). */
    fun statusLine(context: Context): String {
        val children = NearbyParentStore.all(context).size
        return when {
            NearbyChild.isPaired(context) -> context.getString(R.string.home_family_child_nearby)
            children > 0 -> context.resources.getQuantityString(R.plurals.home_family_parent_nearby, children, children)
            ParentalControlState.isPaired && ParentalControlState.role == "child" ->
                context.getString(R.string.home_family_child_remote)
            ParentalControlState.isPaired -> context.getString(R.string.home_family_parent_remote)
            else -> context.getString(R.string.home_family_not_set_up)
        }
    }
}
