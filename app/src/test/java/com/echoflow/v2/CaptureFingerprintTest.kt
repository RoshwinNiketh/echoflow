package com.echoflow.v2

import com.echoflow.v2.diagnostics.*
import com.echoflow.v2.model.*
import com.echoflow.v2.spatial.SpatialGraphStage
import org.junit.Assert.*
import org.junit.Test

class CaptureFingerprintTest {
    private fun result(label: String = "Add", x: Int = 10): VisualPerceptionResult.Success {
        val graph = SpatialGraphFixtures.graph(listOf(
            SpatialGraphFixtures.element(4, VisualRect(x, 200, x + 100, 230), label),
            SpatialGraphFixtures.element(8, VisualRect(10, 300, 110, 330), "Synthetic item name")))
        val spatial = SpatialGraphStage().build(graph, 1) as VisualPerceptionResult.Success
        val base = CaptureDiagnostics("org.example.target", 35, chosenWindowType = 1,
            transport = "DISPLAY_CROP_API_34_PLUS",
            captureSafety = CaptureSafetyDiagnostics(decision = CaptureSafetyDecision.ALLOW_LOCAL_PERCEPTION, metadataComplete = true))
        val d = base.copy(maskSummary = CaptureMaskSummary.create(base, graph, emptyList()))
        return spatial.copy(diagnostics = d)
    }
    private fun f(r: VisualPerceptionResult = result()) = CaptureFingerprintComputer.compute(r).value!!

    @Test fun runtimeComparisonIsReadOnlyManualOnlyAndRejectsLateCallbacks() {
        val runtime = com.echoflow.v2.runtime.VisualPerceptionRuntime()
        val callbacks = mutableListOf<(VisualPerceptionResult) -> Unit>()
        var calls = 0
        runtime.port = object : com.echoflow.v2.runtime.VisualPerceptionPort {
            override fun captureOnce(targetPackage: String, callback: (VisualPerceptionResult) -> Unit) {
                calls++; callbacks += callback
            }
            override fun cancel() { calls++ }
        }
        runtime.captureOnce("org.example.target")
        assertFalse(runtime.clearDebugFingerprintHistory())
        assertTrue(runtime.debugFingerprintComparison().contains("in progress"))
        callbacks[0](result().copy(run = PerceptionRunDiagnostics()))
        val report = runtime.debugFingerprintComparison()
        assertTrue(report.contains("Capture 1")); assertFalse(report.contains("Synthetic"))
        repeat(3) { assertEquals(report, runtime.debugFingerprintComparison()) }
        assertEquals(1, calls)
        runtime.captureForAgent("org.example.target", result().diagnostics!!, {}, {})
        callbacks[1](result().copy(run = PerceptionRunDiagnostics()))
        callbacks[0](result().copy(run = PerceptionRunDiagnostics()))
        assertEquals(report, runtime.debugFingerprintComparison())
        assertEquals(2, calls)
        assertTrue(runtime.clearDebugFingerprintHistory())
        assertFalse(runtime.debugFingerprintComparison().contains("Capture 1"))
        runtime.close()
    }

    @Test fun stableAnchorsNormalizeCaseWhitespaceAndUnicodeCompatibility() {
        for (text in listOf(" Add ", "ADD", "ＡＤＤ")) assertEquals("add", StableAnchorClassifier.classify(text).anchor)
        assertEquals("view cart", StableAnchorClassifier.classify(" View   CART ").anchor)
    }
    @Test fun digitsIncludingUnicodeAndCompatibilityDigitsAreExcluded() {
        for (text in listOf("Add 2", "١٢ items", "one １", "Add ²", "10:45", "₹99", "3.5", "50%")) {
            assertNull(StableAnchorClassifier.classify(text).anchor)
            assertEquals(StableAnchorClassifier.Exclusion.DIGITS, StableAnchorClassifier.classify(text).excluded)
        }
    }
    @Test fun currencyPercentageTimeAndSpelledCountExpressionsAreExcluded() {
        for (text in listOf("₹", "$", "€", "%"))
            assertEquals(StableAnchorClassifier.Exclusion.CURRENCY, StableAnchorClassifier.classify(text).excluded)
        for (text in listOf("two items", "one", "qty", "minutes", "AM", "today", "INR", "Rs", "rupees"))
            assertEquals(StableAnchorClassifier.Exclusion.TIME_OR_COUNT, StableAnchorClassifier.classify(text).excluded)
    }
    @Test fun unknownNamesMixedAnchorsAndOverlongContentAreExcluded() {
        for (text in listOf("Synthetic restaurant", "Synthetic product", "add synthetic product", "", "add!", "offers from synthetic restaurant"))
            assertNull(StableAnchorClassifier.classify(text).anchor)
        assertEquals(StableAnchorClassifier.Exclusion.LIMIT, StableAnchorClassifier.classify("x".repeat(161)).excluded)
    }
    @Test fun volatileTextDoesNotBecomeHashInputOrHistoryContent() {
        val first = f(result("₹123")); val second = f(result("₹987"))
        assertEquals(first.hash, second.hash); assertEquals(0, first.anchorCount)
        assertEquals(f(result("Synthetic restaurant A")).hash, f(result("Synthetic restaurant B")).hash)
        val history = CaptureFingerprintHistory(); history.record(result("SECRET_PRIVATE_SENTINEL"))
        assertFalse(history.describe().contains("SECRET_PRIVATE_SENTINEL"))
        assertFalse(history.snapshot().toString().contains("Synthetic item name"))
    }
    @Test fun stableAnchorIsWeightedWhileGeometryIsUnchanged() {
        val a = f(result("Add")); val b = f(result("Remove"))
        assertEquals(a.geometryHash, b.geometryHash); assertNotEquals(a.anchorHash, b.anchorHash)
        val score = CaptureFingerprintComputer.score(a, b)!!
        assertEquals(1.0, score.elements, 0.0); assertEquals(1.0, score.groups, 0.0)
        assertEquals(0.0, score.anchors, 0.0); assertEquals(.75, score.total, 0.000001)
    }
    @Test fun localElementAndGroupIdsAndOrderingDoNotAffectHash() {
        val a = result(); val graph = a.graph.copy(elements = a.graph.elements.reversed().map { it.copy(id = it.id + 40) })
        val b = a.copy(graph = graph, spatialGraph = a.spatialGraph!!.copy(visualGraph = graph,
            groups = a.spatialGraph.groups.reversed().map { it.copy(id = it.id + 20, memberIds = it.memberIds.reversed().map { id -> id + 40 }) }))
        assertEquals(f(a).hash, f(b).hash)
    }
    @Test fun layoutChangeAffectsHashAndScoresAreSymmetric() {
        val a = f(); val b = f(result(x = 300))
        assertNotEquals(a.geometryHash, b.geometryHash)
        assertEquals(CaptureFingerprintComputer.score(a, b), CaptureFingerprintComputer.score(b, a))
        assertTrue(CaptureFingerprintComputer.score(a, b)!!.total < 1.0)
        assertEquals(1.0, CaptureFingerprintComputer.score(a, a)!!.total, 0.000001)
    }
    @Test fun unavailableFieldsPrivacyAndIncompleteGraphsAreNotInvented() {
        val a = result()
        val cases = listOf(a.copy(diagnostics = null), a.copy(spatialGraph = null),
            a.copy(diagnostics = a.diagnostics!!.copy(chosenWindowType = null)),
            a.copy(diagnostics = a.diagnostics!!.copy(captureSafety = CaptureSafetyDiagnostics())),
            a.copy(graph = a.graph.copy(truncatedElements = 1)),
            a.copy(diagnostics = a.diagnostics!!.copy(maskedWindowCount = 1)),
            a.copy(diagnostics = a.diagnostics!!.copy(transport = "WINDOW_API_34_PLUS")),
            a.copy(spatialGraph = a.spatialGraph!!.copy(groups = emptyList())))
        cases.forEach { assertNull(CaptureFingerprintComputer.compute(it).value) }
    }
    @Test fun differentPackageOrWindowTypeCannotScoreAsSameAndMasksMustMatch() {
        val a = f()
        assertEquals(0.0, CaptureFingerprintComputer.score(a, a.copy(packageHash = "other"))!!.total, 0.0)
        assertEquals(0.0, CaptureFingerprintComputer.score(a, a.copy(windowType = 3))!!.total, 0.0)
        assertNull(CaptureFingerprintComputer.score(a, a.copy(maskHash = "other")))
        assertEquals(.75, CaptureFingerprintComputer.score(f(result("unrecognized")), f(result("unrecognized")))!!.total, .000001)
    }
    @Test fun historyIsBoundedResettableAndFailuresCannotReuseOldFingerprint() {
        val history = CaptureFingerprintHistory()
        repeat(13) { history.record(result()) }
        assertEquals(12, history.snapshot().size); assertEquals(2, history.snapshot().first().slot)
        history.record(VisualPerceptionResult.Failure(PerceptionFailure.TARGET_CHANGED, "PRIVATE_FAILURE_MESSAGE"))
        assertNull(history.snapshot().last().fingerprint.value)
        assertFalse(history.describe().contains("PRIVATE_FAILURE_MESSAGE")); assertTrue(history.describe().contains("REFUSE:TARGET_CHANGED"))
        assertEquals("INCOMPLETE_NO_THRESHOLD", FingerprintCalibration.calibrate(listOf(1.0), listOf(.2), false).status)
        history.clear(); assertTrue(history.snapshot().isEmpty())
        history.record(result()); assertEquals(1, history.snapshot().single().slot)
    }
    @Test fun calibrationReportsGapCandidateOnlyWhenClearAndComplete() {
        val c = FingerprintCalibration.calibrate(listOf(.98, .99, 1.0), listOf(.5, .6, .7), true)
        assertNotNull(c.threshold); assertEquals(.84, c.threshold!!, .000001)
        assertEquals(listOf(.98, .99, 1.0), c.same); assertEquals(listOf(.5, .6, .7), c.different)
        assertNull(FingerprintCalibration.calibrate(c.same, c.different, false).threshold)
    }
    @Test fun overlappingOrNarrowGapIsInadequateAndNeverGetsThreshold() {
        for (diff in listOf(listOf(.99), listOf(.975))) {
            val c = FingerprintCalibration.calibrate(listOf(.98, 1.0), diff, true)
            assertEquals("INADEQUATE_NO_CLEAR_MARGIN", c.status); assertNull(c.threshold)
        }
    }
    @Test fun protocolLabelsTreatScrollAndSelectionAsSameInPrimaryAndWithholdThemInBaseline() {
        val primary = FingerprintProtocolLabels.pairs(1..5)
        assertEquals(10, primary.count { it.same }); assertEquals(11, primary.count { !it.same })
        assertTrue(primary.single { it.first == 4 && it.second == 5 }.same)
        assertTrue(primary.filter { it.first <= 5 && it.second <= 5 }.all { it.same })
        assertTrue(primary.filter { it.second >= 6 }.all { !it.same })
        val baseline = FingerprintProtocolLabels.pairs(1..3)
        assertEquals(3, baseline.count { it.same }); assertEquals(7, baseline.count { !it.same })
        assertTrue(baseline.none { it.first in 4..5 || it.second in 4..5 })
        assertFalse(baseline.single { it.first == 6 && it.second == 7 }.same)
    }
    @Test fun bothViewsReportPassFailAndExplicitProvisionalN7Threshold() {
        val history = CaptureFingerprintHistory()
        repeat(5) { history.record(result()) }
        history.record(result("Remove", 300)); history.record(result("Done", 600))
        val report = history.describe(true)
        assertTrue(report.contains("1-3-only view (4/5 excluded)"))
        assertTrue(report.contains("1-5 view (PRIMARY; scroll/selection invariant)"))
        assertEquals(2, Regex("separationCheck=PASS n=7").findAll(report).count())
        assertEquals(2, Regex("provisional, n=7").findAll(report).count())
        assertTrue(report.contains("same-state n=10")); assertTrue(report.contains("different-state n=11"))
    }

    @Test fun identicalDifferentSheetsMakeBothProtocolViewsInadequate() {
        val history = CaptureFingerprintHistory()
        repeat(7) { history.record(result()) }
        val report = history.describe(calibrateProtocol = true)
        assertTrue(report.contains("same-state n=3")); assertTrue(report.contains("different-state n=7"))
        assertTrue(report.contains("same-state n=10")); assertTrue(report.contains("different-state n=11"))
        assertTrue(report.contains("INADEQUATE_NO_CLEAR_MARGIN")); assertTrue(report.contains("candidateThreshold=NONE"))
        assertTrue(history.describe().contains("Calibration NOT REQUESTED"))
    }
    @Test fun refusedOrAnchorlessProtocolNeverCalibratesPartialEvidence() {
        for (refuse in listOf(false, true)) {
            val history = CaptureFingerprintHistory()
            repeat(6) { history.record(result()) }
            history.record(if (refuse) VisualPerceptionResult.Failure(PerceptionFailure.TARGET_CHANGED, "Fixture") else result("Unknown"))
            assertTrue(history.describe(true).contains("INCOMPLETE_NO_THRESHOLD"))
        }
    }
}
