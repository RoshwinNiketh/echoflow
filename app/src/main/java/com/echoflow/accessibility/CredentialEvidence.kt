package com.echoflow.accessibility

/** Capture-scoped flags only. General accessibility redaction is not password evidence.
 * No hint, resource identifier, label or field value is retained here or serialized.
 */
data class CredentialEvidence(val platformPassword: Boolean,
    val otpEntry: Boolean = false, val authenticationEntry: Boolean = false,
    val paymentEntry: Boolean = false, val authenticationIdentifier: Boolean = false)

/** Bounded, generic credential metadata interpretation. Never inspect editable field values. */
object CredentialMetadataClassifier {
    private val camelCase = Regex("([a-z])([A-Z])")
    private val separators = Regex("[_\\s-]+")
    private fun normalized(value: String?): String = value.orEmpty().take(160)
        .replace(camelCase, "$1 $2").lowercase(java.util.Locale.ROOT)
        .replace(separators, " ").trim().trimEnd(':', '.', '?')
    private val otp = Regex("^(\\d digit )?(otp|one time (password|code)|verification code|authentication code)( (input|field|entry))?$")
    private val authentication = Regex("^(password|passcode|security pin|login pin)( (input|field|entry))?$")
    private val payment = Regex("^(upi pin|cvv|cvc|card security code|card number)( (input|field|entry))?$")
    private val identifier = Regex("^(email( address)?|phone( number)?|mobile( number)?)( (input|field|entry))?$")
    private val prompt = Regex("^(please )?(enter|type|provide|confirm|verify) (your |the |an? )?")
    private val resourcePrefix = Regex("^(et|edit|edt|input|field) ")
    private val otpPrompt = Regex("^(please )?(enter|type|provide|confirm|verify) (your |the |an? )?(otp|one time (password|code)|verification code|authentication code)\\b")
    private val authPrompt = Regex("^(please )?(enter|type|provide|confirm|verify) (your |the |an? )?(password|passcode|security pin|login pin)\\b")
    private val payPrompt = Regex("^(please )?(enter|type|provide|confirm|verify) (your |the |an? )?(upi pin|cvv|cvc|card security code|card number)\\b")
    private fun field(value: String?, expression: Regex): Boolean {
        val label = normalized(value)
        return expression.matches(label) || expression.matches(label.replaceFirst(prompt, ""))
    }
    fun fieldMetadata(platformPassword: Boolean, hint: String?, resourceId: String?): CredentialEvidence {
        val labels = listOf(hint, normalized(resourceId?.substringAfterLast('/')).replaceFirst(resourcePrefix, ""))
        return CredentialEvidence(platformPassword,
            otpEntry = labels.any { field(it, otp) }, authenticationEntry = labels.any { field(it, authentication) },
            paymentEntry = labels.any { field(it, payment) }, authenticationIdentifier = labels.any { field(it, identifier) })
    }
    fun fieldLabel(value: String?): CredentialEvidence = fieldMetadata(false, value, null)
    fun otpPrompt(value: String?): Boolean = otpPrompt.containsMatchIn(normalized(value))
    fun authenticationPrompt(value: String?): Boolean =
        authPrompt.containsMatchIn(normalized(value)) || normalized(value) in setOf(
            "biometric authentication", "confirm your identity", "verify your identity",
            "confirm with fingerprint", "authenticate with fingerprint", "authenticate with face")
    fun paymentPrompt(value: String?): Boolean =
        payPrompt.containsMatchIn(normalized(value)) || normalized(value) in setOf(
            "confirm payment", "authorize payment", "approve payment", "payment authentication", "confirm transaction")
    fun authenticationTitle(value: String?): Boolean = normalized(value) in setOf("sign in", "log in", "login")
}
