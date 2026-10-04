package com.echoflow.v2

import com.echoflow.v2.planner.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class PlannerProtocolTest {
    private fun parse(raw: String?) = PlannerParser.parse(raw, PlannerTestFixture.validIds)
    private fun failed(raw: String?, expected: PlannerFailure) = assertEquals(PlannerResult.Failed(expected), parse(raw))

    @Test fun clickNineAccepted() {
        assertEquals(PlannerResult.Validated(PlannerProposal.Click(9)), parse("""{"action":"CLICK","elementId":9}"""))
    }
    @Test fun clickSeventeenIsStructurallyValidWithoutSemanticOverride() {
        assertEquals(PlannerResult.Validated(PlannerProposal.Click(17)), parse("""{"action":"CLICK","elementId":17}"""))
    }
    @Test fun nonexistentIdRejected() = failed("""{"action":"CLICK","elementId":99}""", PlannerFailure.INVALID_ELEMENT_ID)
    @Test fun unsupportedActionRejected() = failed("""{"action":"TYPE","elementId":9}""", PlannerFailure.UNSUPPORTED_ACTION)
    @Test fun malformedJsonAndMarkdownAndEmptyAreRejected() {
        for (raw in listOf(null, "", "not JSON", "{", "[]", "```json\n{\"action\":\"CLICK\",\"elementId\":9}\n```"))
            failed(raw, PlannerFailure.MALFORMED_RESPONSE)
    }
    @Test fun duplicateKeysIncludingEscapedKeysAreRejected() {
        failed("""{"action":"CLICK","elementId":9,"elementId":17}""", PlannerFailure.MALFORMED_RESPONSE)
        failed("""{"action":"CLICK","elementId":9,"\u0065lementId":17}""", PlannerFailure.MALFORMED_RESPONSE)
        assertEquals(PlannerResult.Validated(PlannerProposal.AskUser("Is \"action\": a label?")),
            parse("""{"action":"ASK_USER","message":"Is \"action\": a label?"}"""))
    }
    @Test fun coordinateFieldsRejectedForEveryAction() {
        for (raw in listOf("""{"action":"CLICK","elementId":9,"x":10,"y":20}""",
            """{"action":"CLICK","x":10,"y":20}""",
            """{"action":"SCROLL","direction":"DOWN","coordinates":[1,2]}""",
            """{"action":"ASK_USER","message":"Which item?","bounds":{}}""")) failed(raw, PlannerFailure.INVALID_FIELDS)
    }
    @Test fun scrollDownAndUpAccepted() {
        for (direction in ScrollDirection.entries) assertEquals(PlannerResult.Validated(PlannerProposal.Scroll(direction)),
            parse("""{"action":"SCROLL","direction":"${direction.name}"}"""))
    }
    @Test fun askUserAccepted() {
        assertEquals(PlannerResult.Validated(PlannerProposal.AskUser("Which item?")), parse("""{"action":"ASK_USER","message":"Which item?"}"""))
    }
    @Test fun wrongTypesAndOverflowAndFractionalIdsRejected() {
        for (value in listOf("\"9\"", "null", "true", "9.5", "2147483648", "{}"))
            failed("""{"action":"CLICK","elementId":$value}""", PlannerFailure.INVALID_ELEMENT_ID)
    }
    @Test fun extraFieldsAndMixedActionFieldsRejected() {
        for (raw in listOf("""{"action":"CLICK","elementId":9,"direction":"DOWN"}""",
            """{"action":"SCROLL","direction":"DOWN","message":"Hi"}""",
            """{"action":"ASK_USER","message":"Which?","elementId":9}""")) failed(raw, PlannerFailure.INVALID_FIELDS)
    }
    @Test fun missingAndWrongActionFieldsRejected() {
        failed("""{"elementId":9}""", PlannerFailure.MALFORMED_RESPONSE)
        failed("""{"action":true,"elementId":9}""", PlannerFailure.MALFORMED_RESPONSE)
        failed("""{"action":"CLICK"}""", PlannerFailure.INVALID_FIELDS)
        failed("""{"action":"SCROLL","direction":"LEFT"}""", PlannerFailure.INVALID_FIELDS)
    }
    @Test fun messagesAreBoundedPrivacyFilteredAndControlFree() {
        for (message in listOf("", " ", "a".repeat(161), "My password is private", "alice@example.org", "line\nline")) {
            val raw = buildJsonObject { put("action", "ASK_USER"); put("message", message) }.toString()
            failed(raw, PlannerFailure.INVALID_FIELDS)
        }
    }
    @Test fun oversizedResponseRejectedWithoutEchoingPayload() {
        val raw = "PRIVATE_PAYLOAD".repeat(200)
        failed(raw, PlannerFailure.MALFORMED_RESPONSE)
        assertFalse(parse(raw).describe().contains("PRIVATE_PAYLOAD"))
    }
    @Test fun fixtureIncludesExactSixIdsAndTwoDistinctGroups() {
        assertEquals(setOf(4, 6, 9, 13, 16, 17), PlannerTestFixture.validIds)
        val fixture = Json.parseToJsonElement(PlannerTestFixture.privacyFilteredJson()!!).jsonObject
        assertEquals("Add Margherita", fixture.getValue("goal").jsonPrimitive.content)
        val groups = fixture.getValue("groups").jsonArray
        assertEquals(3, groups[0].jsonObject.getValue("groupId").jsonPrimitive.int)
        assertEquals(4, groups[1].jsonObject.getValue("groupId").jsonPrimitive.int)
        assertFalse(fixture.toString().contains("bounds")); assertFalse(fixture.toString().contains("screenshot"))
    }
    @Test fun everyOutcomeClearlySaysNotExecuted() {
        for (result in listOf(parse("""{"action":"CLICK","elementId":9}"""),
            parse("""{"action":"SCROLL","direction":"DOWN"}"""),
            parse("""{"action":"ASK_USER","message":"Which?"}"""), parse("invalid")))
            assertTrue(result.describe().startsWith("V2 PLANNER — NOT EXECUTED"))
    }
}
