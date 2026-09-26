package com.echoflow.flow

import kotlinx.serialization.Serializable

/** Semantic matching metadata only; omit UI selectors, traces and demonstrated values. */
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
)
