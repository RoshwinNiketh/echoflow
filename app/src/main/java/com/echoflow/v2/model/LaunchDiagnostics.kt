package com.echoflow.v2.model

enum class StartupState {
    LAUNCH_REQUESTED, WAIT_TARGET_PACKAGE_WINDOW, STARTUP_SETTLING, WATCHING_STABILITY,
    PROVISIONAL_STABLE, FINAL_STABLE, FINALIZING, COMPLETED, FAILED, CANCELLED,
}

/** Memory-only scalar launch diagnostics; window IDs are never durable identities. */
data class LaunchDiagnostics(
    val launchMode: String = "PACKAGE_LAUNCH", val launchWaitMs: Long = 0,
    val firstTargetWindowAtMs: Long? = null,
    val targetWindowGeneration: Long = 0, val targetWindowRebindCount: Int = 0,
    val previousWindowId: Int? = null, val currentWindowId: Int? = null,
    val windowBindingReason: String? = null,
    val staleCaptureCallbackCount: Int = 0, val invalidWindowRecoveryCount: Int = 0,
    val startupState: StartupState = StartupState.LAUNCH_REQUESTED,
    val provisionalStableCount: Int = 0, val provisionalStableAtMs: Long? = null,
    val stabilityConfirmationMs: Long = 750,
    val normalLaunchDeadlineMs: Long = 8_000,
    val confirmationGraceApplied: Boolean = false,
    val confirmationGraceDeadlineMs: Long? = null,
    val confirmationCompletedDuringGrace: Boolean = false,
    val launchTimeout: Boolean = false,
    val finalFrameGeneration: Long? = null, val finalFrameWindowId: Int? = null,
) {
    fun describe(): String = "Startup:\nlaunchMode=$launchMode startupState=$startupState launchWaitMs=$launchWaitMs" +
        "\nfirstTargetWindowAtMs=${firstTargetWindowAtMs ?: "NOT_OBSERVED"}" +
        "\ntargetWindowGeneration=$targetWindowGeneration targetWindowRebindCount=$targetWindowRebindCount" +
        "\npreviousWindowId=$previousWindowId currentWindowId=$currentWindowId windowBindingReason=$windowBindingReason" +
        "\nstaleCaptureCallbackCount=$staleCaptureCallbackCount invalidWindowRecoveryCount=$invalidWindowRecoveryCount" +
        "\nprovisionalStableCount=$provisionalStableCount provisionalStableAtMs=$provisionalStableAtMs" +
        " stabilityConfirmationMs=$stabilityConfirmationMs\nlaunchTimeout=$launchTimeout" +
        "\nnormalLaunchDeadlineMs=$normalLaunchDeadlineMs confirmationGraceApplied=$confirmationGraceApplied" +
        "\nconfirmationGraceDeadlineMs=$confirmationGraceDeadlineMs confirmationCompletedDuringGrace=$confirmationCompletedDuringGrace" +
        "\nfinalFrameGeneration=$finalFrameGeneration finalFrameWindowId=$finalFrameWindowId"
}
