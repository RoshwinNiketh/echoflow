package com.echoflow.flow

/** Applied to disk imports, deterministic drafts, AI proposals and every run. */
object FlowValidator {
    fun errors(flow: Flow): List<String> = buildList {
        fun check(ok: Boolean, reason: String) { if (!ok) add(reason) }
        check(flow.schemaVersion == 3, "version")
        check(Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+").matches(flow.sourcePackage), "package")
        check(flow.id.isNotBlank() && flow.name.length in 1..160 && flow.canonicalUtterance.length in 1..500, "metadata")
        check(flow.concreteSteps.size in 1..200 && flow.slots.size <= 32, "bounds")
        val steps = flow.steps.map { it.id }.toSet()
        val slots = flow.slots.map { it.id }.toSet()
        val goals = flow.taskTemplate.goals.map { it.id }.toSet()
        check(steps.size == flow.steps.size && slots.size == flow.slots.size && goals.size == flow.taskTemplate.goals.size,
            "duplicate IDs")
        check((steps + slots + goals).size == steps.size + slots.size + goals.size, "colliding IDs")
        check((steps + slots + goals).all { it.isNotBlank() && it.length <= 100 }, "IDs")
        check(flow.taskTemplate.goals.size in 1..64 && flow.taskTemplate.terminalGoalId in goals, "terminal goal")
        fun value(v: SelectorValue?) { if (v is SelectorValue.SlotReference) check(v.slotId in slots, "slot reference") }
        fun criteria(c: NodeCriteria) {
            check(listOf(c.resourceId, c.text, c.contentDescription, c.className, c.semanticRole).any { it != null }, "empty criteria")
            value(c.resourceId); value(c.text); value(c.contentDescription)
            if (c.resourceId is SelectorValue.Literal) check(RESOURCE.matches(c.resourceId.value), "resource ID shape")
        }
        flow.slots.forEach { s ->
            check(!s.sensitive || s.demonstratedValue == null, "sensitive demonstrated value")
            check(s.boundStepIds.all { it in steps } && s.boundGoalIds.all { it in goals }, "binding reference")
            if (s.synthesis != SlotSynthesis.NONE) {
                check(s.boundGoalIds.isNotEmpty() && flow.taskTemplate.goals.any { g -> g.id in s.boundGoalIds &&
                    (g.predicate.value as? SelectorValue.SlotReference)?.slotId == s.id &&
                    (if (s.synthesis == SlotSynthesis.STEPPER) GenericSkill.ADJUST_NUMERIC_VALUE in g.allowedSkills else
                        g.allowedSkills.any { it in setOf(GenericSkill.SELECT_OPTION, GenericSkill.SELECT_DESTINATION) }) },
                    "realization requires a bound allowed goal")
            }
            check(s.demonstratedValue == null || s.demonstratedValue.length <= 160, "slot length")
            check(s.type != SlotType.NUMBER || s.demonstratedValue == null || s.demonstratedValue.toDoubleOrNull()?.isFinite() == true, "number")
            check(s.type != SlotType.CHOICE || s.demonstratedValue == null || s.choices.isEmpty() || s.demonstratedValue in s.choices, "choice")
        }
        flow.steps.forEach { s ->
            val refs = buildList {
                (s.input as? StepInput.SlotReference)?.let { add(it.slotId) }
                s.selectors.forEach { selector ->
                    listOfNotNull(selector.target, selector.container, selector.anchor?.criteria).forEach { c ->
                        listOfNotNull(c.resourceId, c.text, c.contentDescription).filterIsInstance<SelectorValue.SlotReference>().forEach { add(it.slotId) }
                    }
                }
            }.toSet()
            check(refs.all { id -> flow.slots.any { it.id == id && !it.sensitive && s.id in it.boundStepIds } }, "unsafe or inconsistent slot binding")
            check(if (s.binding == StepBinding.FIXED) refs.isEmpty() else refs.isNotEmpty(), "step binding")
            check(s.timeoutMs in 100..10_000 && s.action != ActionType.SCROLL_UNKNOWN, "action bounds")
            check(s.selectors.size <= 8 && (s.selectors.isNotEmpty() || s.action in setOf(ActionType.BACK, ActionType.WAIT)), "selectors")
            check(s.action != ActionType.SET_TEXT || s.input != null, "input required")
            check(s.expectedBefore != null, "precondition required")
            if (s.input is StepInput.SlotReference) check(s.input.slotId in slots && s.binding != StepBinding.FIXED, "input binding")
            s.selectors.forEach { selector ->
                check(selector.packageName == flow.sourcePackage, "selector package")
                check(selector.childIndexPath == null && selector.rung != SelectorRung.STRUCTURAL_PATH, "durable path forbidden")
                criteria(selector.target); selector.container?.let(::criteria); selector.anchor?.let { criteria(it.criteria) }
                check(selector.ordinal == null || (selector.ordinal in 0..100 && selector.container != null), "ordinal scope")
                check(selector.rung != SelectorRung.ORDINAL || selector.ordinal != null, "ordinal required")
                check(selector.rung != SelectorRung.ANCHORED || selector.anchor != null, "anchor required")
            }
            listOfNotNull(s.expectedBefore, s.expectedAfter).forEach {
                check(it.packageName == flow.sourcePackage && it.anchorLabels.isEmpty() &&
                    it.anchorViewIds.isNotEmpty() && it.anchorViewIds.all(RESOURCE::matches), "unsafe or ungrounded screen pattern")
            }
            check(s.expectedAfter != null, "postcondition required")
        }
        val byId = flow.taskTemplate.goals.associateBy { it.id }
        val visiting = mutableSetOf<String>(); val visited = mutableSetOf<String>()
        fun visit(id: String): Boolean {
            if (id in visited) return true
            if (!visiting.add(id)) return false
            val ok = byId[id]?.dependencies?.all { it in goals && visit(it) } == true
            visiting.remove(id); visited.add(id); return ok
        }
        flow.taskTemplate.goals.forEach { g ->
            value(g.predicate.value)
            g.insertion?.let { insertion ->
                check(insertion.beforeStepId in steps, "insertion step")
                check(insertion.pattern.packageName == flow.sourcePackage && insertion.pattern.anchorLabels.isEmpty() &&
                    insertion.pattern.anchorViewIds.isNotEmpty() && insertion.pattern.anchorViewIds.all(RESOURCE::matches), "insertion pattern")
                criteria(insertion.scope)
                check(insertion.scope.resourceId is SelectorValue.Literal, "insertion requires structural scope")
                check(g.predicate.value is SelectorValue.SlotReference && g.allowedSkills.all {
                    it in setOf(GenericSkill.ADJUST_NUMERIC_VALUE, GenericSkill.SELECT_OPTION, GenericSkill.SELECT_DESTINATION, GenericSkill.ASK_USER)
                }, "insertion skill")
            }
            check(g.allowedSkills.isNotEmpty() && g.allowedSkills.size <= GenericSkill.entries.size, "skill allowlist")
            check(visit(g.id), "cyclic or missing dependency")
        }
        val reachable = mutableSetOf<String>()
        fun reach(id: String) { if (reachable.add(id)) byId[id]?.dependencies?.forEach(::reach) }
        reach(flow.taskTemplate.terminalGoalId)
        check(flow.taskTemplate.goals.filterNot { it.optional }.all { it.id in reachable }, "unreachable required goal")
        check(flow.terminalCondition.pattern.packageName == flow.sourcePackage &&
            flow.terminalCondition.pattern.anchorViewIds.isNotEmpty() && flow.terminalCondition.pattern.anchorLabels.isEmpty() &&
            flow.terminalCondition.pattern.anchorViewIds.all(RESOURCE::matches), "terminal pattern")
    }
    fun requireValid(flow: Flow) { require(errors(flow).isEmpty()) { errors(flow).joinToString() } }
    private val RESOURCE = Regex("[A-Za-z][A-Za-z0-9_.]*:id/[A-Za-z][A-Za-z0-9_]*")
}
