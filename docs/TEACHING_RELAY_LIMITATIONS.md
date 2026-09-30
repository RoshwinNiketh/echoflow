# Bounded teaching relay guard

After a valid physical ACTION_UP, teaching enters FORWARDING_GESTURE and installs
a touchable service-owned accessibility overlay showing `Processing… do not touch`. An 80 ms
Handler delay lets the original teaching overlay removal settle. During this
delay, the processing overlay intercepts touches without recording or forwarding
them. After the delay, the service checks the exact teaching token, attempt
generation, session, target snapshot, IME, magnification and unchanged SafetyGate.
Only ALLOW permits injection. The processing overlay is removed synchronously and
its absence checked immediately before dispatchGesture.

TAP transport first prefers one deterministically credible current ACTION_CLICK
node. It must still correspond to an original demonstrated candidate, expose the
action, and pass exact token/session/package and SafetyGate checks. The shared
service-side bounded path reacquisition helper is used by both teaching and the
existing action adapter. The descriptor is revalidated immediately before
performAction; platform handles are released synchronously and never leave the
service adapter. This ephemeral transport selection is not persisted as a selector.
An actionable leaf contained by all other actionable ancestors can be unique;
competing actionable peers force gesture fallback. No app-specific labels or IDs
participate in the policy.

Accepted ACTION_CLICK waits for semantic verification and never also injects a
gesture. Rejected ACTION_CLICK or unavailable reacquisition can fall back once to
the original physical gesture after fresh authorization. Unsafe/current-state
validation failure does not fall back. Uncertain platform exceptions do not cause
a second transport. Semantic transport temporarily removes the guard as well,
reinstalling it immediately after performAction returns. No new 80 ms delay is
added to fallback within the same pending attempt.

Fallback TAP transport uses 60 ms. Long presses retain their captured duration within
500–2,000 ms; swipes retain their bounded captured path and duration within
20–2,000 ms. Geometry remains ephemeral service transport data.

## Unavoidable platform input gap

Android routes accessibility-injected gestures through normal touch target
selection. A touchable guard would intercept the injected gesture itself.
Therefore the guard must be absent from just before dispatch until its completion
or cancellation callback. Physical touches can reach the app in this interval;
they may cancel injection or influence the UI. Continuous physical exclusion and
perfect attribution during injection are impossible with this mechanism. The gap
includes platform dispatch and callback latency, not merely the stroke duration.
The 80 ms settling period is guarded; it is not an additional unguarded wait after
the processing guard is removed. Device validation is needed to establish whether
this ordering improves relay acceptance in practice.

The service reinstalls `Processing… do not touch` immediately in the callback before delivering
completion to the coordinator or capturing the AFTER state. WAITING_AFTER stays
guarded. Guard touches are consumed without creating new demonstrations. An
action requires a usable exact-target snapshot captured strictly after the
same transport's dispatch start, observed within its pending window, and attributable
evidence. TeachingEffectVerifier returns VERIFIED, NOT_YET or
FAILED_OR_UNATTRIBUTED. CLICK and LONG_CLICK require selected/checked/focus or
enabled/action transitions on the same unambiguously matched target; activation
of a related or spatially contained focused editable (with IME activation as
additional evidence); or loss of the actionable target plus changed application
window class or substantial new resource-ID context. CLICK verification
also supports opening a dedicated editor outside the old card's bounds:
BEFORE has no visible ordinary focused editor, AFTER has exactly one visible,
enabled, non-sensitive focused editor absent as the same semantic node in BEFORE,
and the original target loses actionability, the application window class changes,
or the same substantial resource-ID threshold is met. New editor evidence requires
SafetyGate ALLOW; ambiguous or sensitive editor navigation fails closed. IME
activation is reported when newly visible, otherwise EDITABLE_FOCUSED. Existing
generation, dispatch freshness, deadline and exactly-once recording rules apply.
Structural navigation
requires at least three newly visible IDs and either at least two lost IDs or
new IDs numbering at least half the old context (minimum three). Labels, ads,
unrelated bounds/focus, small node-count drift and callback acceptance alone do
not verify clicks. Duplicate resource matches cannot be presumed disappeared.
If one candidate is specifically activated it is selected; verified transitions
with multiple plausible candidates retain human review. Scroll transport remains
a gesture and verification uses changes inside the demonstrated viewport.

## Fast effects before the callback

After accepted transport completes, WAITING_AFTER actively captures the exact
target every 80 ms through the service Handler while the processing guard stays
present. It shares one cancellable polling timer with WAITING_DIRECT_RETRY.
Each task rechecks the exact token, pending generation and session; usable target
snapshots require SafetyGate ALLOW before reaching the unchanged effect verifier.
Dispatch-start observation and capture boundaries still apply. The last interval
is shortened to the remaining attempt budget: normal verification ends at the
existing three-second deadline measured from the physical attempt, without
requiring another accessibility event. NOT_YET keeps polling; verification,
stop, session/package invalidation or safety boundaries cancel it. Event and poll
evidence share the same generation and exactly-once recording path. A completed
TAP timeout enters one bounded direct physical retry before review fallback and never
reinjects. Rejected transport uses the same direct physical retry behavior.

The coordinator tracks monotonic dispatchStartedAt, dispatchAcceptedAt and
callbackCompletedAt, plus a dispatch-start epoch boundary for canonical capture
timestamps. Start is marked immediately before the platform transport call,
after authorization and descriptor checks. The verification baseline then stays
frozen. Snapshots from the settle period cannot become AFTER evidence. Capture
timestamps must exceed the dispatch-start boundary and monotonic observation must
follow start; equal epoch milliseconds conservatively wait for another capture.

Only one additional pending normalized snapshot is retained. Newer usable target
observations replace unverified candidates; attributable evidence survives newer
unrelated churn. A specifically resolved candidate can replace an ambiguous one.
Each candidate carries the exact token, generation, session, observation time and
IME visibility. SafetyGate validates it at observation. The immutable candidate
is memory-only; no history, logs, persistence or AI projection is added.

dispatchGesture returning true immediately publishes ACCEPTED and stores its
acceptance time, without recording an action. Completion/cancellation remain
distinct from acceptance. The completion callback first restores the guard, then
obtains one immediate current target capture. Missing, incomplete, foreign or
blocked current state invalidates pending evidence. Successful completion can
then verify the buffered fast effect or that immediate capture against the frozen
baseline, without needing another UI event. Evidence already validated during the
attempt need not become stale merely because callback latency exceeds the normal
capture freshness window; the current callback capture still goes through the
unchanged SafetyGate. Strict TeachingEffectVerifier rules are re-evaluated before
recording. Exactly one action may be recorded, only after successful completion.

Cancellation, rejection, timeout, stop and session/package invalidation clear the
buffer and timing markers. Rejected semantic transport clears its candidate
before the permitted gesture fallback begins. Stale generations cannot accept,
complete or record an attempt. No candidate alone authorizes dispatch or recording.
The physical-input gap and possibility of a user touch influencing the UI during
injection remain; buffering does not establish perfect provenance.

One attempt has a 3,000 ms deadline measured from forwarding, including settling
and injection. The existing bounded service capture loop checks the deadline;
recovery occurs on the next observation, or a callback at/after the deadline.
Rejected/completed-unverified TAP attempts may enter the bounded direct physical
retry below. Other relay failures discard pending evidence, retain earlier
verified steps and restore the teaching overlay with `Ready` and
`Tap was not applied. Please try this step again.` There is no automatic injection retry.
The retry failure indication remains with Ready until another physical gesture begins;
ordinary capture refreshes and resuming the same target do not erase it.
Removal failure remains a safety error. Stop, invalid session, foreign package
and incomplete/missing observations remove guards and invalidate pending callbacks.
Neither a stale callback nor a delayed capture can credit an expired attempt.

JVM tests validate coordinator transitions, generations, capture timestamps, fast-effect buffering,
timer cancellation and timing bounds. They do not validate Android input routing,
overlay interception or physical relay reliability. T1–T14 and B1–B3 remain
NOT TESTED; JVM coverage is not F1–F8 runtime evidence.

Replay, selectors, SafetyGate, Flow schema, Firebase and cross-app behavior are
unchanged. No touch coordinates, snapshots, raw UI text or new status diagnostics
are logged or persisted by this change.

Advanced diagnostics additionally show lastTeachingTransport (NONE, ACTION_CLICK,
GESTURE, DIRECT_PHYSICAL_RETRY), lastTeachingTransportResult (ACCEPTED, REJECTED, VERIFIED,
EFFECT_UNVERIFIED, RETRY) and lastTeachingVerification (TARGET_STATE_CHANGE,
EDITABLE_FOCUSED, IME_ACTIVATED, NAVIGATION_TRANSITION, AMBIGUOUS_VERIFIED, NONE).
The boolean effectObservedBeforeCallback reports whether the successful evidence
was observed before the callback. No timestamps are exposed. These enum/boolean
values are process-local, with no text, geometry, selector data
or serialization/persistence contract. RETRY is the final timeout/rejection status;
EFFECT_UNVERIFIED indicates an observed pending AFTER state lacking attribution.

## One pass-through retry window after a failed TAP

Normal teaching remains semantic ACTION_CLICK when deterministically available,
then gesture relay if semantic transport is unavailable/rejected. After a TAP is
rejected or completed without a verified effect by the three-second deadline, teaching
can enter WAITING_DIRECT_RETRY. It requires the original complete teaching state
to have passed SafetyGate when captured and a current exact-target ALLOW state.
The original BEFORE canonical snapshot, at most 16 credible hit candidates and
TAP kind remain in one pending intent. No raw touch point/path is retained. A new
attempt generation invalidates old transport callbacks and buffered effects.

Every EchoFlow accessibility overlay is removed, including Ready/Processing and
the separate handoff banner. Both owners must confirm removal before polling;
removal failure stops teaching. No non-touchable instruction banner, Toast or
dialog replaces them. The handoff banner is suppressed while teaching is active.
The absence of all EchoFlow banners is the cue to tap the intended control directly.
During this one bounded four-second window the user
may physically tap the same intended control more than once. Teaching interception
stays off throughout the window, and incoming unchanged snapshots do not restart
it or cycle Ready/Processing overlays. EchoFlow cannot observe those raw MotionEvents and does not read
event source text or manufacture a new gesture. No performAction or
dispatchGesture is issued in this state; additional overlay teaching gestures
are rejected.

The service schedules captures at 80 ms through its existing cancellable Handler
timer. The ordinary service/event capture paths can also supply fresh observations.
Only captures after direct-retry entry, in the same token/generation/session and
exact foreground target, are eligible. Each capture requires SafetyGate ALLOW;
BLOCK/HANDOFF (including sensitive credential/payment state), foreign package,
missing/incomplete observation or session invalidation cancels the pending retry
and poll. An originally completed safe tap remains eligible for the existing review
retention on boundary/departure; rejected transport alone does not gain that privilege.
Success still requires the unchanged TeachingEffectVerifier
against ORIGINAL BEFORE and the preserved candidates. No timing/callback or
arbitrary text/feed/count churn alone establishes success.

Verified effect records exactly one semantic action for the original intent,
publishes DIRECT_PHYSICAL_RETRY / VERIFIED and the actual evidence enum, clears
retry evidence and restores normal ARMING/Ready through existing overlay gates.
Earlier verified actions remain intact. The failed injection and direct retry
are not separate recorded actions. Multiple physical attempts belong to this one
semantic intent and cannot start another taught action while the window is open.
Verification ends pass-through immediately and restores normal teaching arming
through its existing safety/IME gates. After 4,000 ms from direct-retry entry,
one NEEDS_USER_CONFIRMATION item is retained from the original safe semantic intent,
without claiming verification, and normal ARMING resumes with:
`Effect not verified automatically — confirm this step during review.`
This review notice persists until the next teaching gesture. There is only one
direct window per failed intent. Deadline eligibility is monotonic; removal occurs
when the scheduled capture checks it, subject to main-loop/capture latency.
Long presses/swipes and a missing transport callback do not enter this fallback.
Existing foreign-interruption review restrictions are retained.

This fallback is generic and explicitly authorized by the user. It does not prove
how many raw physical taps occurred, that the same control was tapped, or that a
delayed injected response could not contribute. Semantic attribution and the
instruction mitigate this uncertainty; perfect physical provenance is not claimed.
No extra snapshot history, geometry logs, storage, AI calls,
selectors, SafetyGate rules, Flow schema, Firebase or cross-app changes are added.
Physical reliability and T1–T14/B1–B3 remain NOT TESTED.

## Zero-window hypothesis triage — 2026-09-30

Code inspection confirmed that the previous direct-retry path created a full-screen
FLAG_NOT_TOUCHABLE accessibility window. Removing it tests an obscured-touch hypothesis;
it does not establish that the target app uses that protection. Android documents
[obscured-touch filtering and accessibilityDataSensitive](https://developer.android.com/privacy-and-security/risks/tapjacking).
Accessibility node capabilities cannot prove a target View's touch-filter setting.

Advanced diagnostics retain one bounded capability report for the original touch's
canonical hit candidates and actionable ancestors: counts and at most 16 boolean
records per group (ACTION_CLICK, clickable, enabled, visible, and API 34+
accessibilityDataSensitive; null means unavailable). No labels, IDs, paths or bounds
are included. Sensitivity metadata is transient and excluded from descriptor codecs.
This report never grants action permission. No isAccessibilityTool override was added.

Teaching already considers supported clickable ancestors among original hit candidates.
Replay previously reacquired only the selected node. Its click transport can now use
one uniquely supported, containing canonical ancestor if the selected leaf lacks
ACTION_CLICK. Multiple supported ancestors do not select a semantic transport.
Fresh SafetyGate approval and current selected/transport descriptor validation remain
mandatory; the chosen platform node is refreshed and checked immediately before action.

Smallest physical test: install the current debug APK without clearing app data; start
teaching on a safe item detail screen, demonstrate Add-to-Cart once, and if all EchoFlow
banners disappear, tap that same control directly during the four-second interval.
Stop tapping as soon as the app responds or Ready returns. Inspect Advanced diagnostics:
lastTeachingTransport=DIRECT_PHYSICAL_RETRY distinguishes this interval from normal
injection. The live arm reason is DIRECT_RETRY_ZERO_WINDOWS during that interval;
it changes when teaching rearms or the user returns to EchoFlow. Record whether the control responded, verification enum/result,
and exactly one added demonstrated action. On no effect, the failure banner should
appear only after the interval. Record device/OS, target version, date, repetitions,
base commit plus uncommitted build, and redacted diagnostic evidence.

The first installed zero-window build was physically tried by the owner on OnePlus
15R / Android 16 / OxygenOS 16.0.10 / Zomato 19.9.0. Add-to-Cart did not respond;
no zero-overlay interval was observed. Reported diagnostics were ACTION_CLICK / RETRY /
NONE, candidateCount=5, actionableAncestorCount=1, and the effect-review message.
Count after was 6, before/delta unknown; repetitions were not supplied. This exposed
the early retainCompletedTap return that bypassed direct retry, not an obscured-touch result.

The follow-up diagnostic build moves direct retry ahead of that early review return.
Completed-but-unverified TAPs now wait four seconds for direct physical verification
before retaining one review item; rejected TAPs also retain review after direct timeout.
Positive verification records one automatic action instead. Original completion
provenance is preserved for safe review on boundary/departure, and old callback
generations remain invalidated. Replay, SafetyGate and the verifier are unchanged
by this follow-up. If direct tapping succeeds but verification does
not, the next issue is effect attribution; if it fails even with zero EchoFlow windows,
do not claim an overlay cause. Physical validation is pending.

Validation for this triage build: JDK 21, checked-in wrapper tasks
`:app:testDebugUnitTest :app:assembleDebug :app:lintDebug` all succeeded;
478 JVM tests, zero failures/errors/skips; lint zero errors and two dependency-version
warnings; `git diff --check` passed. These are not physical evidence. The debug APK
was installed successfully with `adb install -r`, preserving app data. Base commit:
`39142881111212abcd9880c23614439a1db8c5af` plus the uncommitted working tree.
First build APK SHA-256: `642E0B07E200A365037ECFD729072FABC1220D723D764FE33B59D77698D4A9A6`.
Follow-up APK SHA-256: `FBAA91D3B37D72E5C2FD603623AB0E8CBD391C6D356F0006689D26C692D2BA56`.
No device settings or target app data were changed by this validation pass.

## Explicit human confirmation of a completed TAP effect

### Retry lifecycle diagnostic follow-up

The owner subsequently reported action count 3 and ACTION_CLICK / RETRY / NONE
with the review message after returning to EchoFlow; candidate count 9, actionable
ancestor count 3. These values do not identify the exit path. Inspection found
intentional early retention on missing/incomplete snapshots, foreign target,
SafetyGate non-ALLOW, explicit review, and retry ineligibility. Direct entry already
sets DIRECT_PHYSICAL_RETRY immediately; normal completion does not restore ACTION_CLICK,
but a later semantic tap can overwrite the last-transport field.

Advanced diagnostics now includes one memory-only `directRetry` record, reset on
new teaching session and retained across later taps/return to EchoFlow:
`entries`, `end`, `zeroWindowsConfirmed`, `elapsedMs`, `reviewPath`.
`end` is NOT_ENTERED, ACTIVE, VERIFIED, TIMEOUT, PACKAGE_CHANGE, SAFETY_CANCEL or
STATE_CANCEL. Physical test (one Zomato run, uncommitted diagnostic build) showed
STATE_CANCEL/SNAPSHOT_UNAVAILABLE at ~1454 ms. Because direct retry performs zero
actions, a missing/incomplete target capture inside it now means wait-and-observe until
the 4 s deadline (TIMEOUT, retained for review), not STATE_CANCEL. PACKAGE_CHANGE needs
affirmative evidence: a present foreground root of another package (TargetWindowOwner)
or a snapshot naming one; a missing root is never a package change. Session/token
invalidation remains STATE_CANCEL and SafetyGate denial remains SAFETY_CANCEL. The
same observe-only rule applies to FORWARDING_GESTURE/WAITING_AFTER within the existing
3 s bound: a gap discards pre-gap buffered evidence, performs no action, and is not an
interruption. At the deadline a completed tap takes the normal ladder (direct retry if
current state is safe, otherwise RETRY_INELIGIBLE review); a transport with no trustworthy
completion is still an interruption that blocks review. This tolerance is not
physically re-tested yet. `zeroWindowsConfirmed` is set only after both service overlay owners confirm
removal; it is not an independent WindowManager/compositor measurement.
`reviewPath` names SNAPSHOT_UNAVAILABLE, PACKAGE_CHANGE, SAFETY_CANCEL,
EXPLICIT_REVIEW, RETRY_INELIGIBLE or DIRECT_TIMEOUT (NONE before retention).
The last interval record survives later transports; the review path names the latest
retained review item. No UI text, geometry, identities, history or disk codec is added.

This instrumentation changes no retry eligibility, verifier, replay, SafetyGate,
selector, Gemini or persistence policy. For the next physical test, note `entries`
before/after the intended tap and report the whole `directRetry` line plus transport
diagnostics. Entry count zero identifies a bypass; an entry with a short cancellation
identifies interruption; TIMEOUT with confirmed window removal establishes that the
service ran the intended interval. Physical obscured-touch causality remains unproven.
Diagnostic build SHA-256:
`C9A43CA6FF418D2D00DD35C43B63881949F24D7C5BB2C43CCA0013F5287E7A02`.
Required wrapper tests/build/lint passed; 482 JVM tests, no failures/errors/skips.
These checks are not Samsung physical evidence.

An accepted, completed TAP that reaches the normal three-second deadline without
automatic effect verification first enters direct retry when the current target is safe.
If that four-second interval also expires unverified, it retains one NEEDS_USER_CONFIRMATION action based on
its original complete target state and mandatory dispatch-time SafetyGate ALLOW.
The same finalization runs at boundary detection, package departure/missing capture,
or entry to review. A successful platform completion marker is sufficient even
when the service's immediate AFTER capture precedes the coordinator callback.
In-flight/cancelled transport and unfinished text edits remain genuine interruptions
that block review. Ready/boundary-ready departure and retained review items do not
set the global interruption flag. It preserves at most
16 original semantic candidates, structural summaries without labels, and bounded
target-review context. Candidate/context geometry is zeroed; no gesture, platform
handle or additional snapshot is retained. This evidence is process-local and has
no disk/network codec. The normal current observation stays transient as before.

Teaching returns to ARMING/Ready with:
`Effect not verified automatically — confirm this step during review.`
The user can continue teaching. RETRY/NONE remains the automatic diagnostic result;
the attempt is never automatically promoted to success. At Stop Teaching, each
pending effect asks whether the demonstrated tap performed the intended action.
YES explicitly marks USER_CONFIRMED, DISCARD removes that step, and CANCEL REVIEW /
RE-TEACH clears teaching evidence. Target ambiguity is resolved separately after
effect confirmation. Every pending effect and target must be resolved before
compilation; discarding all actions cannot produce an empty saved flow.

Review items stay interleaved with automatically verified clicks and settled text
in the original sequence; the displayed action count includes both. Unsafe or
foreign AFTER nodes never enter retained intent evidence; a safe structural AFTER
summary is optional. Explicitly user-confirmed steps may compile without machine
AFTER proof. The last target structural context still supplies the chosen ordinary
completion or USER_HANDOFF terminal condition after returning to EchoFlow.
The unchanged Flow validator still requires a postcondition context. Only an
explicitly USER_CONFIRMED step lacking an AFTER summary uses the next demonstrated
BEFORE context, or the final structural context when no following step exists.
That context is a runtime expectation, not a claim of verified teaching effect.

Only compiled semantic steps are persisted. Neither effect flags nor teaching
evidence/provenance is added to the Flow schema. Machine-verified steps retain their
existing path. Rejected transport, missing completion and genuine interruption
cannot become implicitly confirmed steps. Unsafe original states still cannot
authorize transport. Retaining an ordinary completed tap at a payment/auth boundary
does not authorize a new action there. SafetyGate, automatic
TeachingEffectVerifier and replay postconditions remain unchanged: human confirmation
is a teaching assertion and cannot authorize or verify replay effects. Physical
validation, including T1–T14/B1–B3, remains NOT TESTED.
