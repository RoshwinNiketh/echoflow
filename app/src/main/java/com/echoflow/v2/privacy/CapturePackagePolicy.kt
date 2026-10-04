package com.echoflow.v2.privacy

import com.echoflow.v2.model.PerceptionFailure

/** Foreground ownership must come from current service window/root evidence, never event text. */
object CapturePackagePolicy {
    fun rejection(requested: String, foreground: String?, isProtected: (String) -> Boolean): PerceptionFailure? =
        if (isProtected(requested) || foreground?.let(isProtected) == true) PerceptionFailure.PROTECTED_APP else null
}
