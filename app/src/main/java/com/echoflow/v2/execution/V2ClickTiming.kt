package com.echoflow.v2.execution

/** One scheduled attempt, with a human handoff interval and a separate bounded verification budget. */
internal object V2ClickTiming {
    const val RETURN_DELAY_MS = 5_000L
    const val MAX_ARM_AGE_MS = 10_000L
    fun scheduledFailure(elapsedMs: Long): ClickFailure? =
        if (elapsedMs in RETURN_DELAY_MS..MAX_ARM_AGE_MS) null else ClickFailure.DEADLINE_EXPIRED
}
