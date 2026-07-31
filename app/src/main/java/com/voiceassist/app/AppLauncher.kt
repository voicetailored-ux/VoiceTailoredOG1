package com.voiceassist.app

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager

/**
 * Lets Tailor open any installed app by its spoken name ("open Spotify,"
 * "open my texts," "open the camera") rather than only apps it has
 * specific knowledge of. Matching is by visible app label since that's
 * what a user actually says — not by package name, which nobody speaks.
 */
object AppLauncher {

    /** Returns feedback to speak back to the user. */
    fun launch(context: Context, spokenAppName: String): String {
        val pm = context.packageManager
        val candidates = pm.getInstalledApplications(PackageManager.GET_META_DATA)
            .filter { pm.getLaunchIntentForPackage(it.packageName) != null }

        val target = findBestMatch(pm, candidates, spokenAppName)
            ?: return "I couldn't find an app called \"$spokenAppName\" on this phone."

        val intent = pm.getLaunchIntentForPackage(target.packageName)
            ?: return "I found $spokenAppName but couldn't open it."

        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        return "Opening ${pm.getApplicationLabel(target)}."
    }

    private fun findBestMatch(
        pm: PackageManager,
        candidates: List<ApplicationInfo>,
        spokenAppName: String
    ): ApplicationInfo? {
        val query = spokenAppName.trim().lowercase()
        val labeled = candidates.map { it to pm.getApplicationLabel(it).toString().lowercase() }

        // Exact match first, then "label contains query" or "query contains
        // label" for things like "open my texts" matching "Messages" via
        // common nicknames would need a synonym map — starting simple here.
        labeled.firstOrNull { (_, label) -> label == query }?.let { return it.first }
        labeled.firstOrNull { (_, label) -> label.contains(query) || query.contains(label) }?.let { return it.first }
        return null
    }
}
