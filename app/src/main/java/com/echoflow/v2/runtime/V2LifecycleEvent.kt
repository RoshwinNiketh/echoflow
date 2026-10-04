package com.echoflow.v2.runtime

/** Scalar lifecycle diagnostics only. Never node content, image data, coordinates or request JSON. */
internal data class V2LifecycleEvent(val event: String, val source: String, val runId: Long,
    val targetPackage: String?, val foregroundPackage: String?, val windowGeneration: Long,
    val hasCompletedGraph: Boolean, val hasActionableGraph: Boolean,
    val invalidationReason: String? = null, val uiReason: String? = null) {
    fun line(): String {
        fun pkg(value: String?) = value?.takeIf { it.length <= 255 && it.matches(Regex("[A-Za-z0-9_.]+")) } ?: "UNKNOWN"
        return "event=$event source=$source runId=$runId targetPackage=${pkg(targetPackage)} " +
            "foregroundPackage=${pkg(foregroundPackage)} windowGeneration=$windowGeneration " +
            "hasCompletedGraph=$hasCompletedGraph hasActionableGraph=$hasActionableGraph " +
            "invalidationReason=${invalidationReason ?: "NONE"} uiReason=${uiReason ?: "NONE"}"
    }
}
