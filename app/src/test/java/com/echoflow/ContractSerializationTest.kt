package com.echoflow

import com.echoflow.ai.MatchIntentRequest
import com.echoflow.flow.*
import com.echoflow.intent.IntentDecision
import com.echoflow.replay.UiResolution
import com.echoflow.reporting.*
import com.echoflow.recording.RecordedAction
import com.echoflow.recording.RecordedTrace
import com.echoflow.accessibility.ScreenSignature
import com.echoflow.util.EchoFlowJson
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

class ContractSerializationTest {
    private val json = EchoFlowJson.format

    @Test fun matchParses() {
        assertEquals(IntentDecision.Match("pizza", mapOf("item" to "Margherita")),
            EchoFlowJson.parseIntent("""{"type":"MATCH","flowId":"pizza","slotValues":{"item":"Margherita"}}"""))
    }

    @Test fun clarifyPreservesPartialSlots() {
        val actual = EchoFlowJson.parseIntent("""{"type":"CLARIFY","flowId":"pizza","missingSlotIds":["restaurant"],"resolvedSlotValues":{"item":"Margherita"},"question":"Which restaurant?","candidateFlowIds":[]}""")
        assertEquals(clarification(), actual)
    }

    @Test fun unknownParses() {
        assertEquals(IntentDecision.Unknown("Offer teaching"),
            EchoFlowJson.parseIntent("""{"type":"UNKNOWN","reason":"Offer teaching"}"""))
    }

    @Test fun useNodeParses() {
        assertEquals(UiResolution.UseNode("s1", "n1", "Label"),
            EchoFlowJson.parseUiResolution("""{"type":"USE_NODE","snapshotId":"s1","nodeId":"n1","reason":"Label"}"""))
    }

    @Test fun askUserParses() {
        assertEquals(UiResolution.AskUser("Which row?"),
            EchoFlowJson.parseUiResolution("""{"type":"ASK_USER","question":"Which row?"}"""))
    }

    @Test fun unresolvedParses() {
        assertEquals(UiResolution.Unresolved("No safe candidate"),
            EchoFlowJson.parseUiResolution("""{"type":"UNRESOLVED","reason":"No safe candidate"}"""))
    }

    @Test fun anchoredSlotSelectorRoundTrips() {
        val selector = Selector(
            SelectorRung.ANCHORED, "example.food",
            target = NodeCriteria(text = SelectorValue.Literal("ADD"), semanticRole = "button"),
            container = NodeCriteria(resourceId = SelectorValue.Literal("example.food:id/menu_results")),
            anchor = SelectorAnchor(NodeCriteria(text = SelectorValue.SlotReference("item")), AnchorRelation.SAME_ROW),
        )
        val original = flow(listOf(Slot("item", "Menu item", SlotType.TEXT,
            demonstratedValue = "Margherita", boundStepIds = listOf("add"))), listOf(
            Step("add", ActionType.CLICK, StepRole.SELECTION, StepBinding.SLOT_BOUND, listOf(selector))))
        val encoded = json.encodeToString(original)
        assertEquals(original, json.decodeFromString<Flow>(encoded))
        assertTrue(encoded.contains("\"type\":\"SLOT\""))
        assertFalse(original.steps.single().requiresUserConfirmation)
    }

    @Test fun synthesizedSlotMetadataRoundTripsWithoutDemonstratedSteps() {
        val original = flow(listOf(
            Slot("quantity", "Count", SlotType.NUMBER, demonstratedValue = "1", synthesis = SlotSynthesis.STEPPER),
            Slot("address", "Saved address", SlotType.CHOICE, demonstratedValue = "Home",
                synthesis = SlotSynthesis.SELECTOR_ROW, choices = listOf("Home", "Work")),
        ))
        assertEquals(original, json.decodeFromString<Flow>(json.encodeToString(original)))
        assertTrue(original.slots.all { it.boundStepIds.isEmpty() })
    }

    @Test fun ordinalSelectorRoundTrips() {
        val selector = Selector(SelectorRung.ORDINAL, "example.shop",
            NodeCriteria(semanticRole = "result"),
            container = NodeCriteria(resourceId = SelectorValue.Literal("example.shop:id/results")), ordinal = 0)
        assertEquals(selector, json.decodeFromString<Selector>(json.encodeToString(selector)))
    }

    @Test fun unknownKeyRejected() {
        assertThrows(SerializationException::class.java) {
            EchoFlowJson.parseIntent("""{"type":"UNKNOWN","reason":"none","execute":true}""")
        }
    }

    @Test fun unknownDiscriminatorRejected() {
        assertThrows(SerializationException::class.java) {
            EchoFlowJson.parseUiResolution("""{"type":"EXECUTE","nodeId":"n1"}""")
        }
    }

    @Test fun missingRequiredFieldRejected() {
        assertThrows(SerializationException::class.java) {
            EchoFlowJson.parseIntent("""{"type":"MATCH","flowId":"pizza"}""")
        }
    }

    @Test fun boundaryCompletionRoundTripsWithUndispatchedStep() {
        val run = RunLog(id = "r1", flowId = "pizza", startedAtEpochMs = 1,
            endedAtEpochMs = 2, terminalState = TerminalState.COMPLETED_TO_BOUNDARY,
            reason = StopReason.CREDENTIAL_BOUNDARY, stoppedAtStepId = "payment",
            steps = listOf(RunStepLog("payment", 2, 2, StepState.NOT_DISPATCHED, StopReason.CREDENTIAL_BOUNDARY)))
        assertEquals(run, json.decodeFromString<RunLog>(json.encodeToString(run)))
    }

    @Test fun clarificationPauseRoundTripsWithContinuation() {
        val run = RunLog(id = "r1", flowId = "pizza", startedAtEpochMs = 1,
            endedAtEpochMs = 2, terminalState = TerminalState.ASKED_USER, steps = emptyList(),
            reason = StopReason.USER_CLARIFICATION, stoppedAtStepId = "choose",
            continuation = RunContinuation("choose", clarification()))
        assertEquals(run, json.decodeFromString<RunLog>(json.encodeToString(run)))
    }

    @Test fun matcherUsesCompactSummary() {
        val request = MatchIntentRequest("Find an item", listOf(FlowSummary(
            "search", "Search", "Search for an item", listOf("Find an item"),
            listOf(SlotSummary("query", "Search term", SlotType.TEXT, true, false,
                semanticRole = "query", demonstratedValue = "Sample item")), "example.shop")))
        val encoded = json.encodeToString(request)
        assertEquals(request, json.decodeFromString<MatchIntentRequest>(encoded))
        assertFalse(encoded.contains("selectors"))
        assertTrue(encoded.contains("Sample item"))
        assertTrue(encoded.contains("semanticRole"))
        assertTrue(encoded.contains("synthesis"))
        assertThrows(SerializationException::class.java) {
            json.decodeFromString<MatchIntentRequest>("""{"utterance":"Find","availableFlows":[${json.encodeToString(flow())}]}""")
        }
    }

    @Test fun oldFlowVersionRejected() {
        val old = json.encodeToString(flow()).replace("\"schemaVersion\":3", "\"schemaVersion\":1")
        assertThrows(IllegalArgumentException::class.java) { json.decodeFromString<Flow>(old) }
    }

    @Test fun traceV2RoundTripsUnknownScrollWithoutInventedDirection() {
        val trace = RecordedTrace(id = "trace", targetPackage = "example.app", startedAtEpochMs = 1,
            endedAtEpochMs = 2, actions = listOf(RecordedAction("a", 1, ActionType.SCROLL_UNKNOWN, null,
                ScreenSignature("example.app", "Window", listOf("id"), emptyList()))))
        assertEquals(trace, json.decodeFromString<RecordedTrace>(json.encodeToString(trace)))
        assertEquals(2, trace.schemaVersion)
    }

    @Test fun oldTraceVersionRequiresExplicitMigration() {
        val trace = RecordedTrace(id = "trace", targetPackage = "example.app", startedAtEpochMs = 1,
            endedAtEpochMs = 2, actions = emptyList())
        val old = json.encodeToString(trace).replace("\"schemaVersion\":2", "\"schemaVersion\":1")
        assertThrows(IllegalArgumentException::class.java) { json.decodeFromString<RecordedTrace>(old) }
    }

    private fun clarification() = IntentDecision.Clarify("Which restaurant?", "pizza",
        listOf("restaurant"), mapOf("item" to "Margherita"), emptyList())

    private fun flow(slots: List<Slot> = emptyList(), steps: List<Step> = emptyList()) = Flow(
        id = "pizza", name = "Order", description = "Food order", sourcePackage = "example.food",
        intentExamples = listOf("Order food"), slots = slots, concreteSteps = steps,
        canonicalUtterance = "Order food", taskTemplate = TaskTemplate(listOf(GoalNode("end",
            GoalPredicate(GoalKind.TASK_COMPLETE), allowedSkills = setOf(GenericSkill.ASK_USER))), "end"),
        terminalCondition = TerminalCondition(TerminalKind.USER_HANDOFF,
            ScreenSignature("example.food", null, listOf("boundary"), emptyList())))
}
