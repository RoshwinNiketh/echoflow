package com.echoflow.v2

import com.echoflow.accessibility.*
import com.echoflow.safety.SafetyDecision
import com.echoflow.safety.SafetyGate
import com.echoflow.v2.model.*
import com.echoflow.v2.perception.CaptureSafetyGate
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

/** Generic canonical fixtures only; not device capture evidence or an app allowlist. */
class CaptureSafetyGateTest {
    private companion object { val NODE_JSON = Json { encodeDefaults = true } }
    private val pkg = "org.example.target"
    private val now = 10_000L
    private fun node(id: String = "label", text: String? = "Ordinary content", editable: Boolean = false,
        hint: String? = null, inputType: Int = 0, password: Boolean = false, dataSensitive: Boolean = false,
        index: Int = 0, parent: String? = "root"): UiNodeDescriptor = SnapshotPrivacy.sanitize(UiNodeDescriptor(
        id, pkg, if (editable) "EditText" else "TextView", "$pkg:id/$id", text, null,
        NodeBounds(0, 0, 100, 100), false, true, false, editable, password || dataSensitive, true,
        listOf(index), inputType = inputType, parentNodeId = parent, focused = editable,
        accessibilityDataSensitive = dataSensitive,
        credentialEvidence = if (editable) CredentialMetadataClassifier.fieldMetadata(password, hint, "$pkg:id/$id")
            else CredentialEvidence(password)), SnapshotLimits())
    private fun snapshot(nodes: List<UiNodeDescriptor> = listOf(node()), incomplete: Boolean = false,
        session: String = "session", foreground: String = pkg, at: Long = now): AccessibilitySnapshot = AccessibilitySnapshot(
        "snapshot", session, at, pkg, foreground, null, SnapshotTrigger.MANUAL_REQUEST, nodes, nodes,
        ScreenSignature(pkg, null, emptyList(), emptyList()), SnapshotMetrics(0, nodes.size, nodes.size, nodes.size,
            1, true, incomplete, if (incomplete) listOf(IncompleteReason.NODE_UNAVAILABLE) else emptyList(),
            SnapshotTrigger.MANUAL_REQUEST, at, 0, 0, 0, 0, nodes.count { it.editable }))
    private fun evaluate(nodes: List<UiNodeDescriptor>) = CaptureSafetyGate.evaluate(snapshot(nodes), "session", pkg, now)
    private fun allow(nodes: List<UiNodeDescriptor>) {
        val result = evaluate(nodes)
        assertEquals(CaptureSafetyDecision.ALLOW_LOCAL_PERCEPTION, result.decision); assertNull(result.reason)
    }
    private fun block(nodes: List<UiNodeDescriptor>, reason: CaptureRejection) {
        val result = evaluate(nodes)
        assertEquals(CaptureSafetyDecision.BLOCK, result.decision); assertEquals(reason, result.reason)
    }

    @Test fun ordinaryScreenWithoutEditorsAllowsLocalPerception() = allow(listOf(node()))
    @Test fun incompleteSnapshotWithPasswordIsImmediatePasswordBlock() {
        val result = CaptureSafetyGate.evaluate(snapshot(listOf(node("editor", editable = true, password = true)), incomplete = true),
            "session", pkg, now)
        assertFalse(result.metadataComplete); assertEquals(CaptureRejection.PASSWORD_FIELD_PRESENT, result.reason)
    }
    @Test fun incompleteSnapshotWithOtpIsImmediateOtpBlock() {
        val result = CaptureSafetyGate.evaluate(snapshot(listOf(node("otp_input", editable = true)), incomplete = true),
            "session", pkg, now)
        assertFalse(result.metadataComplete); assertEquals(CaptureRejection.OTP_FIELD_PRESENT, result.reason)
    }
    @Test fun ordinarySearchEditorAllowsLocalPerception() = allow(listOf(
        node("search", editable = true, hint = "Search for restaurant, cuisine or a dish")))
    @Test fun multipleOrdinaryEditorsAreNotCredentials() {
        val nodes = listOf(node("search", editable = true, hint = "Search dishes"),
            node("notes", editable = true, hint = "Delivery instructions", index = 1))
        allow(nodes)
        assertEquals(2, evaluate(nodes).editableNodeCount)
        assertEquals(2, evaluate(nodes).focusedEditableCount)
    }
    @Test fun actualPlatformPasswordBlocksEvenWhenDataSensitiveIsFalse() {
        val node = node("editor", editable = true, password = true, text = "never-read-password-value")
        assertNull(node.text)
        block(listOf(node), CaptureRejection.PASSWORD_FIELD_PRESENT)
        assertEquals(1, evaluate(listOf(node)).passwordNodeCount)
    }
    @Test fun allPasswordInputVariationsRemainHardBlockers() {
        for (inputType in listOf(0x81, 0x91, 0xe1, 0x12))
            block(listOf(node("editor", editable = true, inputType = inputType)), CaptureRejection.PASSWORD_FIELD_PRESENT)
    }
    @Test fun otpHintWithStrongEvidenceBlocksWithoutReadingItsValue() {
        block(listOf(node("editor", editable = true, hint = "Verification code", text = "654321")), CaptureRejection.OTP_FIELD_PRESENT)
    }
    @Test fun otpIdentifierAndBoundedHintVariantsAreRecognized() {
        for (id in listOf("otp_input", "input_otp", "et_verification_code", "verificationCode"))
            block(listOf(node(id, editable = true)), CaptureRejection.OTP_FIELD_PRESENT)
        block(listOf(node("editor", editable = true, hint = "6-digit OTP")), CaptureRejection.OTP_FIELD_PRESENT)
    }
    @Test fun explicitOtpEntryPromptBlocksAnOpaqueEditor() {
        block(listOf(node(text = "Enter the verification code sent to your phone"),
            node("editor", editable = true, index = 1)), CaptureRejection.OTP_FIELD_PRESENT)
    }
    @Test fun adjacentOtpLabelSuppliesEvidenceWithoutUsingEditorValue() {
        block(listOf(node(text = "OTP"), node("editor", editable = true, index = 1)), CaptureRejection.OTP_FIELD_PRESENT)
    }
    @Test fun unrelatedOtpReferenceDoesNotLabelDistantSearchControl() {
        allow(listOf(node(text = "OTP", parent = "navigation"), node("search", editable = true, hint = "Search", parent = "content")))
    }
    @Test fun paymentCredentialsBlock() {
        for (hint in listOf("UPI PIN", "CVV", "CVC", "Card security code", "Card number"))
            block(listOf(node("editor", editable = true, hint = hint)), CaptureRejection.PAYMENT_BOUNDARY)
    }
    @Test fun explicitPaymentConfirmationBlocks() = block(listOf(node(text = "Confirm payment")), CaptureRejection.PAYMENT_BOUNDARY)
    @Test fun explicitBiometricAuthenticationBlocks() = block(listOf(node(text = "Authenticate with fingerprint")), CaptureRejection.AUTHENTICATION_BOUNDARY)
    @Test fun authenticationEntryMetadataBlocks() = block(listOf(
        node("editor", editable = true, hint = "Passcode")), CaptureRejection.AUTHENTICATION_BOUNDARY)
    @Test fun loginIdentifierRequiresRelatedAuthenticationContext() {
        block(listOf(node(text = "Sign in"), node("editor", editable = true, hint = "Email address", index = 1)), CaptureRejection.AUTHENTICATION_BOUNDARY)
        allow(listOf(node(text = "Login", parent = "navigation"),
            node("editor", editable = true, hint = "Phone number", index = 1, parent = "delivery")))
    }
    @Test fun unknownNormalThirdPartyContentMayBePerceivedLocally() {
        val nodes = listOf(node(text = null).copy(viewIdResourceName = null, className = null))
        allow(nodes)
        assertEquals(SafetyDecision.BLOCK, SafetyGate.evaluate(snapshot(nodes), "session", pkg, now))
    }
    @Test fun generalDataSensitiveFlagIsNotAnActualPassword() {
        val redacted = node("search", editable = true, dataSensitive = true, hint = "Search", text = "private-search-value")
        assertNull(redacted.text); assertTrue(redacted.password) // V1's existing redaction flag is preserved.
        allow(listOf(redacted))
        val result = evaluate(listOf(redacted))
        assertEquals(0, result.passwordNodeCount); assertEquals(1, result.sensitiveNodeCount)
        assertEquals(1, result.dataSensitiveNodeCount)
        assertEquals(SafetyDecision.HANDOFF, SafetyGate.evaluate(snapshot(listOf(redacted)), "session", pkg, now))
    }
    @Test fun passwordAndDataSensitiveTogetherStillBlock() = block(listOf(
        node("editor", editable = true, password = true, dataSensitive = true)), CaptureRejection.PASSWORD_FIELD_PRESENT)
    @Test fun dataSensitiveOtpIdentifierStillBlocksWithoutReadingSensitiveHintsOrValues() = block(listOf(
        node("et_otp", editable = true, dataSensitive = true, text = "998877")), CaptureRejection.OTP_FIELD_PRESENT)
    @Test fun ordinaryKeywordsPricesDeliveryAndNavigationDoNotBlock() {
        val labels = listOf("Account", "Order", "Search", "Login", "Code", "Restaurant", "Food", "₹250", "Location", "Delivery", "Pay", "Place order")
        allow(labels.mapIndexed { index, label -> node("label$index", label, index = index) } +
            node("search", text = "account order code login payment", editable = true, hint = "Search", index = 20))
    }
    @Test fun editableValuesContainingCredentialWordsDoNotBecomeEvidence() {
        allow(listOf(node("search", text = "Enter OTP Confirm payment Authenticate with fingerprint", editable = true, hint = "Search")))
    }
    @Test fun ordinarySearchWithUnrelatedLoginNavigationDoesNotBecomeAuthForm() {
        allow(listOf(node(text = "Login"), node("search", editable = true, hint = "Search", index = 1)))
    }
    @Test fun actionPayHandoffRemainsStricterThanPermissionToLook() {
        val nodes = listOf(node(text = "Pay"))
        allow(nodes)
        assertEquals(SafetyDecision.HANDOFF, SafetyGate.evaluate(snapshot(nodes), "session", pkg, now))
    }
    @Test fun foreignOwnershipStillRejectsIndependentlyOfSemantics() {
        assertEquals(CaptureRejection.CAPTURE_OWNERSHIP_MISMATCH,
            CaptureSafetyGate.evaluate(snapshot(foreground = "org.example.other"), "session", pkg, now).reason)
        block(listOf(node().copy(packageName = "org.example.other")), CaptureRejection.CAPTURE_OWNERSHIP_MISMATCH)
    }
    @Test fun secureWindowAlwaysBlocks() {
        val result = CaptureSafetyGate.evaluate(snapshot(), "session", pkg, now, secureWindowDetected = true)
        assertEquals(CaptureSafetyDecision.BLOCK, result.decision)
        assertEquals(CaptureRejection.SECURE_WINDOW, result.reason); assertTrue(result.secureWindowDetected)
    }
    @Test fun missingIncompleteEmptyOrStaleSafetyMetadataStillFailsClosed() {
        for (snapshot in listOf(null, snapshot(incomplete = true), snapshot(emptyList())))
            assertEquals(CaptureRejection.PRIVACY_STATE_UNAVAILABLE, CaptureSafetyGate.evaluate(snapshot, "session", pkg, now).reason)
        for (at in listOf(now - 1501, now + 1))
            assertEquals(CaptureRejection.CAPTURE_METADATA_STALE, CaptureSafetyGate.evaluate(snapshot(at = at), "session", pkg, now).reason)
    }
    @Test fun sessionMismatchCannotAuthorizeCapture() {
        assertEquals(CaptureRejection.CAPTURE_SESSION_MISMATCH,
            CaptureSafetyGate.evaluate(snapshot(session = "old"), "session", pkg, now).reason)
    }
    @Test fun invisibleCredentialControlIsNotCurrentEntryEvidence() = allow(listOf(
        node(), node("password", editable = true, password = true).copy(visibleToUser = false)))
    @Test fun legacyPasswordFlagWithoutNewMetadataRemainsConservative() = block(listOf(
        node("editor", editable = true, password = true).copy(credentialEvidence = null)), CaptureRejection.PASSWORD_FIELD_PRESENT)
    @Test fun diagnosticFormattingContainsCountsAndReasonsButNoPrivateValues() {
        val privateValues = listOf("private-password-value", "998877", "private-entered-search")
        val result = evaluate(listOf(node("editor", text = privateValues[0], editable = true, password = true),
            node("otp", text = privateValues[1], editable = true), node("search", text = privateValues[2], editable = true, hint = "Search")))
        val diagnostics = CaptureDiagnostics(pkg, 36, captureSafety = result).describe()
        for (value in privateValues) assertFalse(diagnostics.contains(value))
        assertTrue(diagnostics.contains("passwordNodeCount=1")); assertTrue(diagnostics.contains("editableNodeCount=3"))
        assertTrue(diagnostics.contains("otpBoundaryDetected=true")); assertTrue(diagnostics.contains("PASSWORD_FIELD_PRESENT"))
        assertFalse(diagnostics.contains("org.example.target:id/"))
    }
    @Test fun newCredentialFlagsAreExcludedFromSerializationAndRedactionStaysIntact() {
        val node = node("search", editable = true, hint = "Search", dataSensitive = true, text = "secret")
        val json = NODE_JSON.encodeToString(node)
        assertFalse(json.contains("credentialEvidence")); assertFalse(json.contains("accessibilityDataSensitive"))
        assertFalse(json.contains("secret")); assertTrue(node.password)
        assertEquals(false, node.credentialEvidence?.platformPassword)
    }
}
