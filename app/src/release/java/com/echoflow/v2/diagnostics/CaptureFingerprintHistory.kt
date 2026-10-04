package com.echoflow.v2.diagnostics

import com.echoflow.v2.model.VisualPerceptionResult

/** Release has no history or fingerprint computation. */
internal class CaptureFingerprintHistory {
    fun record(result: VisualPerceptionResult) = Unit
    fun clear() = Unit
    fun describe(calibrateProtocol: Boolean = false) = "Fingerprint comparison unavailable in release"
}
