package com.echoflow.v2.model

enum class CaptureMode {
    WINDOW_API_34_PLUS, DISPLAY_API_30_33;
    companion object {
        fun forSdk(sdkInt: Int): CaptureMode? = when {
            sdkInt >= 34 -> WINDOW_API_34_PLUS
            sdkInt >= 30 -> DISPLAY_API_30_33
            else -> null
        }
    }
}
enum class ForegroundOwnership { TARGET, ECHOFLOW, FOREIGN, UNKNOWN, NONE }

enum class CaptureRejection {
    PROTECTED_APP,
    NO_WINDOWS, NO_TARGET_PACKAGE_WINDOW, MULTIPLE_UNRESOLVED_TARGET_WINDOWS,
    TARGET_WINDOW_DISAPPEARED, TARGET_NOT_FOREGROUND, INVALID_TARGET,
    TARGET_WINDOW_CHANGED, TARGET_GEOMETRY_CHANGED, DISPLAY_OCCLUSION_CHANGED, INVALID_WINDOW_GEOMETRY,
    DISPLAY_GEOMETRY_UNAVAILABLE, PLATFORM_METADATA_UNAVAILABLE,
    PRIVACY_STATE_UNAVAILABLE, PRIVACY_SENSITIVE, V1_SESSION_ACTIVE,
    PASSWORD_FIELD_PRESENT, OTP_FIELD_PRESENT, AUTHENTICATION_BOUNDARY, PAYMENT_BOUNDARY,
    CAPTURE_SESSION_MISMATCH, CAPTURE_OWNERSHIP_MISMATCH, CAPTURE_METADATA_STALE,
    BITMAP_GEOMETRY_MISMATCH, SECURE_WINDOW,
}

enum class WindowTransitionReason { SAME_TARGET_MODAL_ACCEPTED, SAFE_TARGET_WINDOW, FOREIGN_COVERING_WINDOW,
    UNKNOWN_COVERING_WINDOW, SAME_TARGET_WINDOW_UNSAFE, SECURE_WINDOW, PRIVACY_BLOCKED }
data class WindowStackDiagnostics(val topWindowSameTargetApp: Boolean = false, val coveringWindowCount: Int = 0,
    val sameTargetCoveringCount: Int = 0, val foreignCoveringCount: Int = 0, val unknownCoveringCount: Int = 0)

/** Ephemeral verified source of an actual crop mask; no content or persistent window identity. */
data class CaptureMaskContributor(val windowId: Int, val region: VisualRect)
data class CaptureClickableGeometry(val bounds: VisualRect)

/** Safe, process-local benchmark metadata. No node text, window titles or platform handles.
 * Deliberately excluded from the visual graph's compact JSON (window IDs are ephemeral).
 */
data class CaptureDiagnostics(
    val requestedPackage: String,
    val sdkInt: Int,
    val captureMode: CaptureMode? = CaptureMode.forSdk(sdkInt),
    val totalWindowCount: Int = 0,
    val applicationWindowCount: Int = 0,
    val matchingTargetWindowCount: Int = 0,
    val chosenWindowId: Int? = null,
    val chosenWindowType: Int? = null,
    val chosenWindowActive: Boolean? = null,
    val chosenWindowFocused: Boolean? = null,
    val chosenWindowBounds: VisualRect? = null,
    val displayBounds: VisualRect? = null,
    val rejectionReason: CaptureRejection? = null,
    val selectionReason: String? = null,
    val readinessChecks: Int = 0,
    val readinessWaitMs: Long = 0,
    val capturedImageWidth: Int? = null,
    val capturedImageHeight: Int? = null,
    val geometry: CaptureGeometryDiagnostics? = null,
    val maskedWindowCount: Int = 0,
    val ocr: OcrDiagnostics = OcrDiagnostics(),
    val stability: StabilityDiagnostics = StabilityDiagnostics(),
    val startup: LaunchDiagnostics = LaunchDiagnostics(),
    val foregroundOwnership: ForegroundOwnership = ForegroundOwnership.NONE,
    val captureSafety: CaptureSafetyDiagnostics = CaptureSafetyDiagnostics(),
    val windowStack: WindowStackDiagnostics = WindowStackDiagnostics(),
    val transport: String? = null,
    val displayBufferWidth: Int? = null,
    val displayBufferHeight: Int? = null,
    val maskedRegions: List<VisualRect> = emptyList(),
    val maskContributors: List<CaptureMaskContributor> = emptyList(),
    val maskSummary: CaptureMaskSummary? = null,
    val protectedApp: Boolean = false,
    val localCaptureAllowed: Boolean = false,
    val contentSafetyFailure: PerceptionFailure? = null,
) {
    fun withVerifiedMasks(contributors: List<CaptureMaskContributor>): CaptureDiagnostics = copy(
        maskContributors = contributors.toList(), maskedRegions = contributors.map { it.region }.distinct(),
        maskedWindowCount = contributors.map { it.windowId }.distinct().size)

    /** A fresh selector inventory has no knowledge of the already applied display-crop mask. */
    fun retainAppliedMasks(previous: CaptureDiagnostics?): CaptureDiagnostics =
        if (previous?.transport == "DISPLAY_CROP_API_34_PLUS")
            copy(maskContributors = previous.maskContributors, maskedRegions = previous.maskedRegions,
                maskedWindowCount = previous.maskedWindowCount, maskSummary = previous.maskSummary)
        else this
    fun hasConsistentMaskEvidence(): Boolean = maskedRegions == maskContributors.map { it.region }.distinct() &&
        maskedWindowCount == maskContributors.map { it.windowId }.distinct().size
    fun describe(): String = "User capture privacy: protected=$protectedApp localCaptureAllowed=$localCaptureAllowed\n" +
        "postCaptureFailure=${contentSafetyFailure ?: "NONE"}\nCapture mode: ${captureMode ?: "UNSUPPORTED_API"}" +
        "\nrequestedPackage=$requestedPackage\nsdkInt=$sdkInt" +
        "\ntotalWindowCount=$totalWindowCount\napplicationWindowCount=$applicationWindowCount" +
        "\nmatchingTargetWindowCount=$matchingTargetWindowCount\nchosenWindowId=$chosenWindowId" +
        "\nchosenWindowType=$chosenWindowType\nchosenWindowActive=$chosenWindowActive" +
        "\nchosenWindowFocused=$chosenWindowFocused\nchosenWindowBounds=$chosenWindowBounds" +
        "\ndisplayBounds=$displayBounds\nselectionReason=$selectionReason" +
        "\nrejectionReason=${rejectionReason ?: "NONE"}\nreadinessChecks=$readinessChecks" +
        "\nreadinessWaitMs=$readinessWaitMs\ncapturedImage=${capturedImageWidth ?: "?"}Ã—${capturedImageHeight ?: "?"}" +
        "\nmaskedWindowCount=$maskedWindowCount foregroundOwnership=$foregroundOwnership" +
        "\ntransport=$transport displayBufferWidth=$displayBufferWidth displayBufferHeight=$displayBufferHeight" +
        "\nmaskedRegions=$maskedRegions" +
        "\n\n${geometry?.describe() ?: "Geometry: NOT_CAPTURED"}" +
        "\n\n${captureSafety.describe()}" +
        "\n\n${startup.describe()}\n\n${stability.describe()}\n\n${ocr.describe()}"
}
