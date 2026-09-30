package com.echoflow.accessibility

import com.echoflow.recording.*
import org.junit.Assert.*
import org.junit.Test

/** Direct retry performs zero actions, so unavailable state means observe/wait, never cancel or act. */
class TeachingDirectRetrySnapshotGapTest {
    private var time=1_000L
    private val pkg="example.target"
    private val session=AccessibilitySessionState.Active("session",pkg,1)
    private val diagnostics=ObservationDiagnostics()
    private class Port:TeachingRelayPort {
        val relays=mutableListOf<(Boolean)->Unit>()
        var removals=0
        override fun removeOverlay():Boolean { removals++; return true }
        override fun relay(token:String,gesture:PhysicalGesture,completed:(Boolean)->Unit) { relays.add(completed) }
    }
    private val port=Port()
    private val teacher=TeachingCoordinator(port,{time},{time},diagnostics)
    private fun node(id:String="control",path:List<Int> = listOf(0))=UiNodeDescriptor(id,pkg,"Button","$pkg:id/$id",
        "Control",null,NodeBounds(30,30,200,100),true,true,false,false,false,true,path,selected=false,supportedActions=listOf(16))
    private fun snapshot(id:String="before-$time",nodes:List<UiNodeDescriptor> = listOf(node()),foreground:String=pkg,
        sid:String=session.sessionId,incomplete:Boolean=false):AccessibilitySnapshot {
        val m=SnapshotMetrics(1,nodes.size,nodes.size,nodes.size,1,true,incomplete,emptyList(),SnapshotTrigger.MANUAL_REQUEST,time,
            nodes.size,nodes.size,0,nodes.size,0)
        return AccessibilitySnapshot(id,sid,time,pkg,foreground,"Window",SnapshotTrigger.MANUAL_REQUEST,nodes,nodes,
            ScreenSignature(pkg,"Window",nodes.mapNotNull { it.viewIdResourceName },emptyList()),m)
    }
    private fun search()=snapshot("search-$time",listOf(node(),node("input",listOf(0,0)).copy(className="EditText",editable=true,
        focused=true,clickable=false,bounds=NodeBounds(40,40,180,90))))
    private val tap=PhysicalGesture(listOf(TouchPoint(100f,60f,0),TouchPoint(100f,60f,100)),GestureKind.TAP)
    private fun interrupted()=TeachingCoordinator::class.java.getDeclaredField("unresolved").apply { isAccessible=true }.getBoolean(teacher)

    /** Rejected transport (nothing applied) enters the zero-window direct retry; the service confirms removal. */
    private fun enterRetry():Long {
        if (!teacher.active) { teacher.start(session); teacher.snapshot(snapshot()) }
        assertTrue(teacher.gesture(tap,snapshot())); time+=80
        port.relays.last()(false)
        assertEquals(TeachingState.WAITING_DIRECT_RETRY,teacher.state)
        teacher.directRetryWindowsRemoved()
        return teacher.pendingSnapshotGeneration(teacher.token!!)!!
    }
    private fun poll(generation:Long,after:AccessibilitySnapshot?,ime:Boolean=false,foreign:Boolean=false)=
        teacher.pendingSnapshot(teacher.token!!,generation,session,after,ime,foreign)
    /** Mirrors the service loop: every null/partial capture in direct retry arrives via both poller and wake loop. */
    private fun gap(generation:Long) { time+=80; poll(generation,null); teacher.snapshot(null); poll(generation,snapshot(incomplete=true)) }

    @Test fun unavailableSnapshotsThenReturnVerifiesExactlyOnce() {
        val generation=enterRetry(); val relays=port.relays.size; val removals=port.removals
        repeat(20) { gap(generation) }
        assertEquals(TeachingState.WAITING_DIRECT_RETRY,teacher.state); assertEquals(DirectRetryEnd.ACTIVE,diagnostics.directRetry.end)
        assertEquals(0,teacher.count)
        time+=80; poll(generation,search(),true)
        assertEquals(1,teacher.count); assertEquals(TeachingState.ARMING,teacher.state); assertEquals("Ready",teacher.message)
        assertEquals(DirectRetryEnd.VERIFIED,diagnostics.directRetry.end); assertEquals(1_680L,diagnostics.directRetry.elapsedMs)
        assertEquals(1,diagnostics.directRetry.entries); assertTrue(diagnostics.directRetry.zeroWindowsConfirmed)
        assertEquals(TeachingTransportResult.VERIFIED,diagnostics.teachingTransport.lastTeachingTransportResult)
        repeat(3) { time++; poll(generation,search(),true); teacher.snapshot(search(),true) }
        assertEquals(1,teacher.count); assertEquals(relays,port.relays.size); assertTrue(port.removals>removals)
    }
    @Test fun unavailableForWholeWindowTimesOutIntoReviewWithoutActions() {
        val generation=enterRetry(); val start=time; val relays=port.relays.size
        while (time-start<4_000) { time+=80; poll(generation,null); poll(generation,snapshot(incomplete=true)) }
        assertEquals(DirectRetryEnd.TIMEOUT,diagnostics.directRetry.end)
        assertTrue(diagnostics.directRetry.elapsedMs in 4_000L..4_080L)
        assertEquals(TeachingReviewPath.DIRECT_TIMEOUT,diagnostics.directRetry.reviewPath)
        assertEquals(TeachingState.ARMING,teacher.state); assertEquals(1,teacher.count); assertEquals(relays,port.relays.size)
        assertFalse(interrupted())
        teacher.prepareReview()
        assertEquals(listOf(TeachingEffectReview(0)),teacher.effectReviews())
    }
    @Test fun temporaryRootUnavailableIsNotPackageChange() {
        val generation=enterRetry()
        repeat(5) { gap(generation) }
        assertEquals(DirectRetryEnd.ACTIVE,diagnostics.directRetry.end)
        assertEquals(TeachingReviewPath.NONE,diagnostics.directRetry.reviewPath)
        assertNotNull(teacher.directRetryGeneration(teacher.token!!))
    }
    @Test fun affirmativeForeignForegroundCancelsImmediately() {
        for (foreign in listOf<(Long)->Unit>({ poll(it,null,foreign=true) },{ poll(it,snapshot(foreground="example.other")) })) {
            if (teacher.active) teacher.stop()
            val generation=enterRetry(); time+=80; foreign(generation)
            assertEquals(DirectRetryEnd.PACKAGE_CHANGE,diagnostics.directRetry.end)
            assertEquals(TeachingState.PAUSED_FOREIGN_APP,teacher.state); assertEquals(0,teacher.count)
            assertNull(teacher.directRetryGeneration(teacher.token!!))
        }
    }
    @Test fun safetyGateDenialStillCancels() {
        val generation=enterRetry(); gap(generation)
        time+=80; poll(generation,snapshot(nodes=listOf(node().copy(text="Payment",selected=true))))
        assertEquals(DirectRetryEnd.SAFETY_CANCEL,diagnostics.directRetry.end)
        assertEquals(TeachingState.WAITING_FOR_TARGET,teacher.state); assertEquals(0,teacher.count)
    }
    @Test fun sessionOrTokenInvalidationStillCancels() {
        val generation=enterRetry(); gap(generation)
        time+=80; poll(generation,snapshot(sid="other-session"))
        assertEquals(DirectRetryEnd.STATE_CANCEL,diagnostics.directRetry.end); assertEquals(TeachingState.PAUSED_FOREIGN_APP,teacher.state)
        teacher.stop(); val next=enterRetry(); val token=teacher.token!!; gap(next)
        teacher.stop(); assertEquals(DirectRetryEnd.STATE_CANCEL,diagnostics.directRetry.end)
        time+=80; teacher.pendingSnapshot(token,next,session,search(),true); assertEquals(0,teacher.count)
    }
    @Test fun inFlightInteractionStillBlocksReview() {
        teacher.start(session); teacher.snapshot(snapshot())
        assertTrue(teacher.gesture(tap,snapshot())); time+=80
        assertTrue(teacher.relayDispatching(teacher.token!!,snapshot("dispatch")))
        val attempt=teacher.transportStarted(teacher.token!!,TeachingTransport.GESTURE)!!
        teacher.transportAccepted(teacher.token!!,attempt,true)
        assertThrows(IllegalStateException::class.java) { teacher.prepareReview() }
        time++; teacher.snapshot(snapshot(foreground="example.other")); port.relays.single()(true)
        assertTrue(interrupted()); assertThrows(IllegalArgumentException::class.java) { teacher.prepareReview() }
    }
    @Test fun zeroWindowRetryNeverRelaysOrReinstallsDuringGaps() {
        val generation=enterRetry(); val removals=port.removals; val relays=port.relays.size
        repeat(45) {
            gap(generation)
            assertEquals(TeachingState.WAITING_DIRECT_RETRY,teacher.state)
            // WAITING_DIRECT_RETRY never has a guard/Ready window; arm() only re-removes both owners.
            assertEquals(TeachingGuardMode.NONE,teachingGuardMode(teacher.active,teacher.state,false))
            assertFalse(teacher.gesture(tap,snapshot()))
            assertEquals(relays,port.relays.size); assertEquals(removals,port.removals)
            assertTrue(diagnostics.directRetry.zeroWindowsConfirmed)
        }
    }
}
