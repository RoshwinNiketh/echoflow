package com.echoflow.recording

import com.echoflow.accessibility.AccessibilitySessionState

/** Synchronous lifecycle notification; no Activity, Context or platform connection ownership. */
sealed class TeachingLifecycle {
    data class Started(val teachingId: String, val observation: AccessibilitySessionState.Active,
        val experimentalProbe: Boolean) : TeachingLifecycle()
    data class Stopped(val reason: TeachingStopReason) : TeachingLifecycle()
}
enum class TeachingStopReason { TEACHING_STOPPED, OBSERVATION_CHANGED }
fun interface TeachingListener { fun changed(event: TeachingLifecycle) }
