package com.echoflow.accessibility

/** Android InputType bit masks copied as constants to keep this policy plain-JVM testable. */
object SnapshotPrivacy {
    fun isSensitive(password: Boolean, inputType: Int?): Boolean {
        val value = inputType ?: 0
        val inputClass = value and 0xF
        val variation = value and 0xFF0
        return password || (inputClass == 1 && variation in setOf(0x80, 0x90, 0xE0)) ||
            (inputClass == 2 && variation == 0x10)
    }

    fun sanitize(node: UiNodeDescriptor, limits: SnapshotLimits): UiNodeDescriptor {
        val sensitive = isSensitive(node.password, node.inputType)
        return node.copy(
            text = if (sensitive) null else node.text?.take(limits.maxTextLength),
            contentDescription = if (sensitive) null else node.contentDescription?.take(limits.maxTextLength),
            password = sensitive,
            // Derive sibling context only after every node has been sanitized.
            siblingTexts = emptyList(),
            childIndexPath = frozen(node.childIndexPath),
            supportedActions = node.supportedActions?.let { frozen(it.take(limits.maxActionsPerNode).sorted().distinct()) },
        )
    }
}

object SnapshotPolicies {
    /** Comparison aid only, not an anonymization guarantee or durable screen identity. */
    fun signatureFingerprint(signature: ScreenSignature): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        fun add(value: String) {
            val bytes = value.toByteArray(Charsets.UTF_8)
            digest.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.size).array())
            digest.update(bytes)
        }
        add(signature.packageName)
        add(signature.windowClassName.orEmpty())
        add("resourceIds:${signature.anchorViewIds.size}")
        signature.anchorViewIds.forEach(::add)
        add("labels:${signature.anchorLabels.size}")
        signature.anchorLabels.forEach(::add)
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    fun withSiblingContext(nodes: List<UiNodeDescriptor>, limits: SnapshotLimits): Pair<List<UiNodeDescriptor>, Boolean> {
        val clean = nodes.map { SnapshotPrivacy.sanitize(it, limits) }
        val groups = clean.filter { it.parentNodeId != null }.groupBy { it.parentNodeId }
            .mapValues { (_, group) -> group.sortedWith(compareBy({ it.childIndexPath.lastOrNull() ?: -1 }, { it.nodeId })) }
        val positions = groups.values.flatMap { group -> group.mapIndexed { index, node -> node.nodeId to index } }.toMap()
        var limited = false
        val result = clean.map { node ->
            val group = groups[node.parentNodeId].orEmpty()
            val position = positions[node.nodeId] ?: 0
            // Nearest siblings first; lower index wins equal-distance ties. No subtree expansion.
            val nearby = sequence {
                for (distance in 1 until group.size) {
                    group.getOrNull(position - distance)?.let { yield(it) }
                    group.getOrNull(position + distance)?.let { yield(it) }
                }
            }
            val labels = nearby.filter { !it.password && it.visibleToUser }
                .mapNotNull { it.text?.takeIf(String::isNotBlank) ?: it.contentDescription?.takeIf(String::isNotBlank) }
                .distinct().take(limits.maxSiblingTexts + 1).toList()
            if (labels.size > limits.maxSiblingTexts) limited = true
            node.copy(siblingTexts = frozen(labels.take(limits.maxSiblingTexts)))
        }
        return frozen(result) to limited
    }

    /** Retain useful visible nodes and their observed ancestors to preserve container context. */
    fun prune(nodes: List<UiNodeDescriptor>): List<UiNodeDescriptor> {
        val byId = nodes.associateBy { it.nodeId }
        val retained = mutableSetOf<String>()
        for (node in nodes) {
            if (!node.visibleToUser || !(node.clickable || node.editable || node.scrollable ||
                    !node.text.isNullOrBlank() || !node.contentDescription.isNullOrBlank() ||
                    !node.viewIdResourceName.isNullOrBlank())) continue
            var current: UiNodeDescriptor? = node
            while (current != null && retained.add(current.nodeId)) current = byId[current.parentNodeId]
        }
        return frozen(nodes.filter { it.nodeId in retained })
    }

    fun signature(packageName: String, windowClass: String?, nodes: List<UiNodeDescriptor>, limits: SnapshotLimits): ScreenSignature {
        val visible = nodes.filter { it.visibleToUser && !SnapshotPrivacy.isSensitive(it.password, it.inputType) }
        val ids = visible.mapNotNull { it.viewIdResourceName?.takeIf(String::isNotBlank) }
            .distinct().sorted().take(limits.maxSignatureAnchors)
        val labels = visible.filterNot { it.editable }.flatMap { listOfNotNull(it.text, it.contentDescription) }
            .map(String::trim).filter { label ->
                label.isNotBlank() && label.length <= limits.maxSignatureLabelLength &&
                    label.any(Char::isLetter) && label.count(Char::isDigit) * 3 < label.length &&
                    !Regex("\\d{1,2}:\\d{2}").containsMatchIn(label)
            }.distinct().sorted().take(limits.maxSignatureAnchors)
        return ScreenSignature(packageName, windowClass, frozen(ids), frozen(labels))
    }
}
