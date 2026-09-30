package com.echoflow.flow

import kotlinx.serialization.Serializable

/** Minimized semantic metadata; safe reviewed values are supplied only by PrivacyProjection. */
@Serializable
data class FlowSummary(
    val id: String,
    val name: String,
    val canonicalUtterance: String,
    val paraphraseExamples: List<String>,
    val slots: List<SlotSummary>,
    val targetPackage: String? = null,
)

@Serializable
data class SlotSummary(
    val id: String,
    val description: String,
    val type: SlotType,
    val required: Boolean,
    val sensitive: Boolean,
    val semanticRole: String = "value",
    val synthesis: SlotSynthesis = SlotSynthesis.NONE,
    val demonstratedValue: String? = null,
)
