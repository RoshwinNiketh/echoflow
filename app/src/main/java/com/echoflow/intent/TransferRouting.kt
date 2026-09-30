package com.echoflow.intent

import com.echoflow.flow.Flow
import com.echoflow.flow.GoalKind

enum class RunMode { SAME_APP_REPLAY, CROSS_APP_SEMANTIC }

/** App naming comes from the device launcher registry only; no app-specific mapping or deep link exists. */
object TransferRouting {
    private fun normalized(text: String) = text.lowercase(java.util.Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    /** The single launcher app whose whole label appears in the command; ambiguous or absent means null. */
    fun requestedPackage(utterance: String, launcherApps: Map<String, String>): String? {
        val words = " ${normalized(utterance)} "
        val hits = launcherApps.mapNotNull { (pkg, label) -> normalized(label).takeIf { it.isNotEmpty() && " $it " in words }?.let { pkg to it } }
        val longest = hits.maxOfOrNull { it.second.length } ?: return null
        return hits.filter { it.second.length == longest }.map { it.first }.distinct().singleOrNull()
    }

    /** Same app (or no app named) keeps deterministic ConcreteFlow replay; AI is only reachable for a different app. */
    fun mode(flow: Flow, requestedPackage: String?): RunMode =
        if (requestedPackage == null || requestedPackage == flow.sourcePackage) RunMode.SAME_APP_REPLAY else RunMode.CROSS_APP_SEMANTIC

    fun transferable(flow: Flow) = flow.taskTemplate.goals.any { it.predicate.kind == GoalKind.DESTINATION_OPENED }
}
