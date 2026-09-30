package com.echoflow.accessibility

import com.echoflow.recording.*
import com.echoflow.util.EchoFlowJson
import kotlinx.serialization.encodeToString
import kotlinx.serialization.SerializationException
import kotlinx.serialization.serializer
import org.junit.Assert.*
import org.junit.Test

class ZeroOverlayTransportTest {
    private val pkg = "example.target"
    private fun node(path: List<Int>, click: Boolean = true) = UiNodeDescriptor("private-node",pkg,"Button",
        "$pkg:id/private_resource","Private label",null,NodeBounds(30,30,200,100),click,true,false,false,false,true,
        path,supportedActions=if (click) listOf(16) else emptyList(),accessibilityDataSensitive=false)
    private fun snapshot(nodes: List<UiNodeDescriptor>, incomplete: Boolean = false): AccessibilitySnapshot {
        val metrics = SnapshotMetrics(1,nodes.size,nodes.size,nodes.size,2,true,incomplete,
            if (incomplete) listOf(IncompleteReason.NODE_LIMIT) else emptyList(),SnapshotTrigger.MANUAL_REQUEST,1000,0,0,0,0,0)
        return AccessibilitySnapshot("snapshot","session",1000,pkg,pkg,"Window",SnapshotTrigger.MANUAL_REQUEST,
            nodes,nodes,ScreenSignature(pkg,"Window",emptyList(),emptyList()),metrics)
    }
    @Test fun bothWindowsAreAbsentBeforePollingAndRepeatedEntryCannotRecreateThem() {
        var teaching = true; var handoff = true; var polls = 0
        repeat(50) {
            assertTrue(TeachingDirectWindow.enter({ teaching=false; true },{ handoff=false; true },{
                assertFalse(teaching); assertFalse(handoff); polls++
            }))
        }
        assertEquals(50,polls)
    }
    @Test fun eitherRemovalFailurePreventsPollingButStillAttemptsBothOwners() {
        for ((first,second) in listOf(false to true,true to false,false to false)) {
            var removals=0
            assertFalse(TeachingDirectWindow.enter({ removals++; first },{ removals++; second },{ fail("Must not poll") }))
            assertEquals(2,removals)
        }
    }
    @Test fun unsupportedLeafUsesOneSupportedAncestorForTeachingAndReplay() {
        val leaf=node(listOf(0,0),false); val parent=node(listOf(0)); val state=snapshot(listOf(parent,leaf))
        assertEquals(parent,ClickTransportResolver.target(leaf,state))
        val tap=PhysicalGesture(listOf(TouchPoint(100f,60f,0),TouchPoint(100f,60f,100)),GestureKind.TAP)
        assertEquals(parent,TeachingTransportPolicy.clickTarget(tap,state))
    }
    @Test fun supportedLeafKeepsItsOwnAction() {
        val leaf=node(listOf(0,0)); val parent=node(listOf(0))
        assertEquals(leaf,ClickTransportResolver.target(leaf,snapshot(listOf(parent,leaf))))
    }
    @Test fun multipleSupportedAncestorsDoNotGuess() {
        val leaf=node(listOf(0,0),false)
        assertNull(ClickTransportResolver.target(leaf,snapshot(listOf(node(emptyList()),node(listOf(0)),leaf))))
    }
    @Test fun unrelatedPeerAndUnsupportedAncestorCannotSupplyTransport() {
        val leaf=node(listOf(0,0),false)
        assertNull(ClickTransportResolver.target(leaf,snapshot(listOf(node(listOf(1)),node(listOf(0),false),leaf))))
    }
    @Test fun unsafeInvisibleDisabledOrOutOfBoundsAncestorCannotSupplyTransport() {
        val leaf=node(listOf(0,0),false); val parent=node(listOf(0))
        for (invalid in listOf(parent.copy(password=true),parent.copy(accessibilityDataSensitive=true),
            parent.copy(enabled=false),parent.copy(visibleToUser=false),parent.copy(packageName="foreign.app"),
            parent.copy(bounds=NodeBounds(40,40,50,50)))) {
            assertNull(ClickTransportResolver.target(leaf,snapshot(listOf(invalid,leaf))))
        }
    }
    @Test fun incompleteCaptureMissingOrSensitiveSelectedNodeFailsClosed() {
        val leaf=node(listOf(0,0),false); val parent=node(listOf(0))
        assertNull(ClickTransportResolver.target(leaf,snapshot(listOf(parent,leaf),true)))
        assertNull(ClickTransportResolver.target(leaf,snapshot(listOf(parent))))
        val sensitive=leaf.copy(accessibilityDataSensitive=true)
        assertNull(ClickTransportResolver.target(sensitive,snapshot(listOf(parent,sensitive))))
    }
    @Test fun diagnosticsHaveBoundedBooleanCapabilitiesAndNoPrivateContent() {
        val leaves=(0..39).map { node(listOf(0,it),false) }; val parent=node(listOf(0))
        val result=TeachingCandidateDiagnostic.from(leaves,listOf(parent)+leaves)
        assertEquals(40,result.candidateCount); assertEquals(1,result.actionableAncestorCount)
        assertEquals(16,result.candidates.size); assertEquals(1,result.ancestors.size)
        assertFalse(result.candidates.first().actionClick); assertTrue(result.ancestors.first().actionClick)
        assertFalse(result.toString().contains("private",ignoreCase=true)); assertFalse(result.toString().contains(pkg))
        assertFalse(result.toString().contains("bounds",ignoreCase=true))
        assertThrows(SerializationException::class.java) { serializer<TeachingCandidateDiagnostic>() }
        assertThrows(SerializationException::class.java) { serializer<TeachingNodeCapability>() }
    }
    @Test fun apiSensitivityMetadataNeverEntersDescriptorCodec() {
        val encoded=EchoFlowJson.format.encodeToString(node(listOf(0)).copy(accessibilityDataSensitive=true))
        assertFalse(encoded.contains("accessibilityDataSensitive"))
        val unavailable=TeachingCandidateDiagnostic.from(listOf(node(listOf(0)).copy(accessibilityDataSensitive=null)),emptyList())
        assertNull(unavailable.candidates.single().accessibilityDataSensitive)
    }
}
