package com.echoflow

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.*
import com.echoflow.accessibility.AccessibilityObservation
import com.echoflow.flow.*
import com.echoflow.intent.*
import com.echoflow.speech.VoiceInput
import com.echoflow.ai.GeminiAiProvider
import kotlinx.coroutines.*

// This prototype's UI is English-only; localization is separate from safety/runtime validation.
@android.annotation.SuppressLint("SetTextI18n")
class MainActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var runtime: EchoFlowRuntime
    private lateinit var command: EditText
    private lateinit var transcript: TextView
    private lateinit var status: TextView
    private lateinit var flows: LinearLayout
    private lateinit var voice: VoiceInput
    private var targetPackage: String? = null
    private var teachingCommand = ""
    private var clarification: IntentDecision.Clarify? = null
    private var draft: Flow? = null
    private val aiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var aiJob: Job? = null
    private var plannerJob: Job? = null
    private lateinit var plannerGoal: EditText
    private lateinit var executeClick: Button
    private lateinit var agentStatus: TextView
    private var seenClickReport: com.echoflow.v2.execution.ClickReport? = null
    private var intentGeneration = 0L
    private var visualDialog: AlertDialog? = null
    private var projectionDialog: AlertDialog? = null
    private val visualPreviewChanged: () -> Unit = {
        val changed = {
            visualDialog?.dismiss(); projectionDialog?.dismiss()
            val refusal = runtime.visualPerception.lastResult() as? com.echoflow.v2.model.VisualPerceptionResult.Failure
            if (refusal?.reason in setOf(com.echoflow.v2.model.PerceptionFailure.PROTECTED_APP,
                    com.echoflow.v2.model.PerceptionFailure.FRESH_PERCEPTION_REQUIRED)) {
                plannerJob?.cancel(); plannerJob = null
                transcript.text = runtime.visualPerception.describe()
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) changed() else handler.post { changed() }
    }
    private val refresh = object : Runnable {
        override fun run() { renderStatus(); handler.postDelayed(this, 500) }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try { runtime = EchoFlowRuntime.get(this) } catch (_: Exception) {
            setContentView(TextView(this).apply { text = "Saved data is invalid or uses an unsupported version. No automation started. Restore a reviewed backup or clear EchoFlow app storage in Android settings." }); return
        }
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 24, 24, 24) }
        fun label(text: String) = TextView(this).apply { this.text = text; layout.addView(this) }
        fun button(text: String, action: () -> Unit) { layout.addView(Button(this).apply { this.text = text; setOnClickListener { action() } }) }
        label("EchoFlow").textSize = 26f
        status = label("Ready")
        command = EditText(this).apply { hint = "Enter a command"; isSaveEnabled = false; importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS }
        layout.addView(command)
        transcript = label("Review your transcript before Run or Teach")
        voice = VoiceInput(this, { command.setText(it); transcript.text = it }, { transcript.text = it })
        button("Microphone — push to talk") {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) voice.start()
            else requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        }
        button("Run command") { route() }
        button("Teach this command") {
            if (runtime.v2Agent.active) { transcript.text = "Stop the V2 agent first"; return@button }
            if (runtime.actionPort == null) { transcript.text = "Enable EchoFlow accessibility first"; return@button }
            if (runtime.replay.active || runtime.semantic.active || runtime.teaching.active) { transcript.text = "Cancel or stop the current session first"; return@button }
            teachingCommand = command.text.toString().trim()
            if (teachingCommand.isBlank()) { transcript.text = "Enter or speak a command first"; return@button }
            chooseApp { pkg ->
                targetPackage = pkg
                val session = AccessibilityObservation.sessions.start(pkg)
                runtime.teaching.start(session); runtime.wake?.invoke(); launch(pkg)
            }
        }
        button("Stop Teaching — review") {
            if (!runtime.teaching.active) return@button
            AlertDialog.Builder(this).setTitle("Where did you stop?").setItems(arrayOf("Payment/authentication handoff", "Ordinary completion")) { _, which ->
                try { reviewTargets(if (which == 0) TerminalKind.USER_HANDOFF else TerminalKind.COMPLETION) }
                catch (e: IllegalArgumentException) { transcript.text = "Cannot compile safely: ${e.message}. Re-teach this flow." }
                catch (_: IllegalStateException) { transcript.text = "Wait for verified gesture/text effect, then stop teaching" }
            }.show()
        }
        button("Discard teaching") { runtime.teaching.stop(); draft = null; AccessibilityObservation.sessions.stop() }
        button("Cancel Run") { intentGeneration++; aiJob?.cancel(); runtime.replay.cancel(); runtime.semantic.cancel(); AccessibilityObservation.sessions.stop() }
        button("Try semantic transfer to another app") {
            if (runtime.v2Agent.active) { transcript.text = "Stop the V2 agent first"; return@button }
            if (runtime.replay.active || runtime.semantic.active || runtime.teaching.active || runtime.actionPort == null) return@button
            val decision = IntentRouter.exact(command.text.toString(), runtime.repository.list()) as? IntentDecision.Match
            if (decision == null) { transcript.text = "Select a known command with supplied slot values first"; return@button }
            val f = runtime.repository.get(decision.flowId)!!
            chooseApp { pkg ->
                if (pkg == f.sourcePackage) { transcript.text = "Select a different app for semantic transfer"; return@chooseApp }
                val s = AccessibilityObservation.sessions.start(pkg)
                runtime.semantic.start(f, s, decision.slotValues, command.text.toString()); targetPackage = pkg; runtime.wake?.invoke(); launch(pkg)
            }
        }
        button("Answer clarification") { answer() }
        button("Did the last run succeed?") { transcript.text = lastRun() }
        button("Open accessibility settings") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        label("Learned flows").textSize = 20f
        flows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }; layout.addView(flows)
        button("Advanced — diagnostics") {
            transcript.text = runtime.diagnostics.describe(runtime.teaching.state) + "\n" + com.echoflow.ai.AiDiagnostics.last.describe()
        }
        label("EchoFlow V2 — Visual Perception").textSize = 20f
        runtime.visualPerception.addPreviewListener(visualPreviewChanged)
        label("Waits for visual stability, then runs on-device OCR. Return here to inspect it.")
        plannerGoal = EditText(this).apply {
            hint = "Enter a V2 planning goal"; isSaveEnabled = false
            importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        }
        layout.addView(plannerGoal)
        if (BuildConfig.DEBUG) {
            label("Agent: at most 3 planner calls and 3 CLICKs, with no retries. Return once to the unchanged target app; Stop agent cancels future work.")
            button("V2 — Run bounded agent") {
                if (plannerJob?.isActive == true || !runtime.v2AgentPort.readyToStart || runtime.v2Agent.active) {
                    transcript.text = "Stop or finish the current V2 operation first"; return@button
                }
                val goal = plannerGoal.text.toString()
                chooseApp("Choose target for fresh bounded-agent perception") { pkg ->
                    runtime.v2Agent.start(goal, pkg)
                    transcript.text = runtime.v2Agent.status.describe() +
                        if (runtime.v2Agent.active) "\nReturn to the selected target through Recents within 8 seconds. Fresh perception runs before Gemini." else ""
                }
            }
            button("V2 — Stop agent") { runtime.v2Agent.stop(); transcript.text = runtime.v2Agent.status.describe() }
            agentStatus = label(runtime.v2Agent.status.describe()).apply { isSaveEnabled = false }
        }
        button("V2 — Plan current screen") { planCurrentScreen() }
        label("CLICK execution is separate. After arming, return to the target app within 5 seconds; one check and one tap at most.")
        executeClick = Button(this).apply {
            text = "V2 — Execute proposed CLICK"; isEnabled = false
            setOnClickListener {
                if (runtime.v2Agent.active) return@setOnClickListener
                runtime.v2Click.execute()
                transcript.text = runtime.v2Click.report?.describe().orEmpty() +
                    if (runtime.v2Click.busy) "\nReturn to the unchanged target screen within 5 seconds." else ""
                isEnabled = false
            }
        }
        layout.addView(executeClick)
        button("V2 — Protected apps") { protectedAppsDialog() }
        button("V2 — Capture app screen") { captureVisualApp() }
        if (BuildConfig.DEBUG) button("V2 — Inspect windows (no screenshot)") {
            if (runtime.v2Agent.active || runtime.visualPerception.isProcessing()) {
                transcript.text = "Stop the agent and wait for capture first"
            } else chooseApp("Choose app for DEBUG window inspection") { pkg ->
                runtime.visualPerception.port?.inspectWindowsForDebug(pkg)
                transcript.text = "Return through Recents within 4 seconds. DEBUG window/node metadata goes to EchoFlowV2Capture. No screenshot."
            }
        }
        button("V2 — Test Gemini planner") { testV2Planner() }
        button("V2 — Show planner projection") {
            projectionDialog?.dismiss()
            val content = TextView(this).apply {
                text = runtime.visualPerception.plannerProjection().describe()
                setPadding(24, 16, 24, 16); isSaveEnabled = false
                importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            }
            projectionDialog = AlertDialog.Builder(this).setTitle("V2 planner projection — LOCAL ONLY")
                .setView(ScrollView(this).apply { addView(content); isSaveEnabled = false })
                .setPositiveButton("Close", null).create().also { dialog ->
                    dialog.setOnDismissListener { content.text = ""; if (projectionDialog === dialog) projectionDialog = null }
                    dialog.show()
                }
        }
        if (BuildConfig.DEBUG) button("V2 — Last capture mask summary (read only)") {
            val summary = TextView(this).apply {
                text = runtime.visualPerception.debugMaskSummary()
                setPadding(24, 16, 24, 16); isSaveEnabled = false
                importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            }
            AlertDialog.Builder(this).setTitle("V2 capture masks — READ ONLY")
                .setView(ScrollView(this).apply { addView(summary); isSaveEnabled = false })
                .setPositiveButton("Close", null).create().also { dialog ->
                    dialog.setOnDismissListener { summary.text = "" }
                    dialog.show()
                }
        }
        if (BuildConfig.DEBUG) button("V2 — Compare capture fingerprints (read only)") {
            val summary = TextView(this).apply {
                text = runtime.visualPerception.debugFingerprintComparison()
                setPadding(24, 16, 24, 16); isSaveEnabled = false
                importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            }
            AlertDialog.Builder(this).setTitle("V2 fingerprints — RAM ONLY")
                .setView(ScrollView(this).apply { addView(summary); isSaveEnabled = false })
                .setPositiveButton("Score 7-slot protocol") { _, _ -> }
                .setNegativeButton("Close", null).create().also { dialog ->
                    dialog.setOnDismissListener { summary.text = "" }
                    dialog.show()
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        summary.text = runtime.visualPerception.debugFingerprintComparison(calibrateProtocol = true)
                    }
                }
        }
        if (BuildConfig.DEBUG) button("V2 — Clear fingerprint history (RAM only)") {
            val cleared = runtime.visualPerception.clearDebugFingerprintHistory()
            android.widget.Toast.makeText(this, if (cleared) "Fingerprint history cleared; next capture is slot 1"
                else "Wait for capture to finish", android.widget.Toast.LENGTH_SHORT).show()
        }
        button("V2 — Show last graph") {
            visualDialog?.dismiss()
            val preview = runtime.visualPerception.previewForDisplay()
            val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; isSaveEnabled = false }
            val image = ImageView(this).apply {
                adjustViewBounds = true; scaleType = ImageView.ScaleType.FIT_CENTER
                isSaveEnabled = false; contentDescription = "Memory-only V2 capture preview"
                setImageBitmap(preview)
            }
            if (preview != null) content.addView(image, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            val diagnostic = TextView(this).apply {
                text = runtime.visualPerception.describeForReview(); setPadding(24, 16, 24, 16)
                isSaveEnabled = false
                importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            }
            content.addView(diagnostic)
            visualDialog = AlertDialog.Builder(this).setTitle("V2 perception benchmark")
                .setView(ScrollView(this).apply { addView(content); isSaveEnabled = false })
                .setPositiveButton("Close", null).create().also { dialog ->
                    dialog.setOnDismissListener {
                        image.setImageDrawable(null); preview?.recycle()
                        if (visualDialog === dialog) visualDialog = null
                    }
                    dialog.show()
                }
        }
        setContentView(ScrollView(this).apply { addView(layout) }); renderFlows()
    }
    private fun testV2Planner() {
        if (runtime.v2Agent.active) { transcript.text = "Stop the V2 agent first"; return }
        if (plannerJob?.isActive == true) return
        runtime.v2Click.invalidate()
        transcript.text = "Testing V2 Gemini planner… NOT EXECUTED"
        plannerJob = aiScope.launch {
            val provider: com.echoflow.v2.planner.V2Planner = com.echoflow.v2.planner.V2GeminiPlanner(this@MainActivity)
            val result = withContext(Dispatchers.IO) { provider.testV2Planner() }
            transcript.text = result.describe()
        }
    }
    private fun planCurrentScreen() {
        if (runtime.v2Agent.active) { transcript.text = "Stop the V2 agent first"; return }
        if (plannerJob?.isActive == true) return
        runtime.v2Click.invalidate()
        val goal = plannerGoal.text.toString()
        val planner = com.echoflow.v2.planner.CurrentScreenPlanner(
            com.echoflow.v2.planner.V2GeminiPlanner(this), runtime.visualPerception::plannerProjection)
        transcript.text = "Planning current V2 screen… NOT EXECUTED"
        plannerJob = aiScope.launch {
            val result = withContext(Dispatchers.IO) { planner.plan(goal) }
            val validated = planner.revalidate(result)
            runtime.v2Click.offer(validated)
            transcript.text = validated.describe()
            executeClick.isEnabled = runtime.v2Click.canExecute()
        }
    }
    private fun route() {
        if (runtime.v2Agent.active) { transcript.text = "Stop the V2 agent first"; return }
        if (runtime.replay.active || runtime.semantic.active || runtime.teaching.active) { transcript.text = "Cancel or stop the current session first"; return }
        intentGeneration++; aiJob?.cancel()
        when (val decision = IntentRouter.exact(command.text.toString(), runtime.repository.list())) {
            is IntentDecision.Match -> startMatched(runtime.repository.get(decision.flowId)!!, decision.slotValues, command.text.toString())
            is IntentDecision.Unknown -> {
                clarification = null; transcript.text = "Matching command…"
                val ticket = intentGeneration
                val utterance = command.text.toString()
                aiJob = aiScope.launch {
                    val result = try {
                        IntentDispatch.resolve(utterance, runtime.repository.list(), GeminiAiProvider(this@MainActivity))
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { IntentDecision.Unknown("AI unavailable or request rejected; teach this command") }
                    if (ticket != intentGeneration || utterance != command.text.toString() || runtime.teaching.active || runtime.replay.active || runtime.semantic.active) return@launch
                    when (result) {
                        is IntentDecision.Match -> startMatched(runtime.repository.get(result.flowId)!!, result.slotValues, utterance)
                        is IntentDecision.Clarify -> { clarification = result; transcript.text = result.question }
                        is IntentDecision.Unknown -> transcript.text = result.reason
                    }
                }
            }
            is IntentDecision.Clarify -> { clarification = decision; transcript.text = decision.question }
        }
    }
    /** Same app keeps deterministic replay; a different launcher app named in the command uses semantic transfer. */
    private fun startMatched(flow: Flow, values: Map<String, String>, utterance: String) {
        val requested = TransferRouting.requestedPackage(utterance, launcherApps())
        if (TransferRouting.mode(flow, requested) == RunMode.SAME_APP_REPLAY) { runFlow(flow, values); return }
        if (runtime.actionPort == null) { transcript.text = "Enable accessibility first"; return }
        try {
            runtime.teaching.stop()
            val session = AccessibilityObservation.sessions.start(requested!!)
            runtime.semantic.start(flow, session, values, utterance)
            targetPackage = requested
            transcript.text = if (TransferRouting.transferable(flow)) "Cross-app semantic transfer: ${flow.sourcePackage} -> $requested"
                else "Cross-app transfer: this flow has no app-independent destination goal; re-teach it as one tap if needed"
            runtime.wake?.invoke(); launch(requested)
        } catch (_: IllegalArgumentException) { transcript.text = "Flow or slot validation failed; no run started" }
    }
    private fun launcherApps(): Map<String, String> =
        packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .filter { it.activityInfo.packageName != packageName }
            .associate { it.activityInfo.packageName to it.loadLabel(packageManager).toString() }
    private fun runFlow(flow: Flow, values: Map<String, String>) {
        if (runtime.actionPort == null) { transcript.text = "Enable accessibility first"; return }
        try {
            runtime.teaching.stop()
            targetPackage = flow.sourcePackage
            val session = AccessibilityObservation.sessions.start(flow.sourcePackage)
            runtime.replay.start(flow, session, values)
            runtime.wake?.invoke(); launch(flow.sourcePackage)
        } catch (_: IllegalArgumentException) { transcript.text = "Flow or slot validation failed; no run started" }
    }
    private fun answer() {
        val c = clarification ?: run { transcript.text = "For changed screens, restore the app and run again. No automatic resume is available yet."; return }
        if (c.flowId == null) {
            val candidates = c.candidateFlowIds.mapNotNull(runtime.repository::get)
            AlertDialog.Builder(this).setTitle(c.question).setItems(candidates.map { it.name }.toTypedArray()) { _, i ->
                command.setText(candidates[i].canonicalUtterance); clarification = null; route()
            }.show(); return
        }
        val input = EditText(this).apply { isSaveEnabled = false }
        val id = c.missingSlotIds.firstOrNull() ?: return
        AlertDialog.Builder(this).setTitle("Value for $id").setView(input).setNegativeButton("Cancel", null)
            .setPositiveButton("Use value") { _, _ ->
                val merged = c.resolvedSlotValues + (id to input.text.toString())
                when (val result = IntentRouter.validate(IntentDecision.Match(c.flowId, merged), runtime.repository.list())) {
                    is IntentDecision.Match -> { clarification = null; runFlow(runtime.repository.get(result.flowId)!!, result.slotValues) }
                    is IntentDecision.Clarify -> { clarification = result; transcript.text = result.question }
                    is IntentDecision.Unknown -> transcript.text = result.reason
                }
            }.show()
    }
    private fun review() {
        val f = draft ?: return
        val text = "Command: ${f.canonicalUtterance}\nApp: ${f.sourcePackage}\nSlots: ${f.slots.joinToString { it.id + "=" + it.demonstratedValue }}\nSteps:\n${f.steps.joinToString("\n") { describeStep(it) }}\nBoundary: ${f.terminalCondition.kind}\nGoals: ${f.taskTemplate.goals.joinToString { it.predicate.kind.name }}\nInspect all values before saving. No unresolved actions are accepted."
        AlertDialog.Builder(this).setTitle("Review learned flow").setMessage(text).setNegativeButton("Discard") { _, _ -> draft = null; AccessibilityObservation.sessions.stop() }
            .setPositiveButton("Save") { _, _ ->
                try { runtime.repository.save(f); draft = null; AccessibilityObservation.sessions.stop(); renderFlows(); transcript.text = "Flow saved" }
                catch (_: Exception) { transcript.text = "Save failed; reviewed draft retained" }
            }.show()
    }
    private fun describeStep(step: Step): String {
        val ordinal = step.selectors.firstOrNull { it.ordinal != null }
        val values = step.selectors.flatMap { listOfNotNull(it.target.text, it.target.contentDescription, it.anchor?.criteria?.text) }
        val variable = values.filterIsInstance<SelectorValue.SlotReference>().firstOrNull()
        val literal = values.filterIsInstance<SelectorValue.Literal>().firstOrNull()
        val target = when {
            ordinal != null -> "Result ${ordinal.ordinal!! + 1} in the observed collection"
            variable != null -> "Value from ${variable.slotId}"
            literal != null -> literal.value
            else -> (step.selectors.firstOrNull()?.target?.resourceId as? SelectorValue.Literal)?.value?.substringAfterLast('/')?.replace('_', ' ') ?: "System action"
        }
        return "${step.id}: ${step.action} — $target" + if (step.requiresUserConfirmation) " (confirmation required)" else ""
    }
    private fun reviewTargets(kind: TerminalKind) {
        val unresolved = runtime.teaching.prepareReview()
        AccessibilityObservation.sessions.stop()
        val effect = runtime.teaching.effectReviews().firstOrNull()
        if (effect != null) {
            AlertDialog.Builder(this).setTitle("Confirm effect of step ${effect.stepIndex + 1}")
                .setMessage("EchoFlow could not automatically verify this effect.\nDid this demonstrated action do what you intended?")
                .setPositiveButton("YES — CONFIRM STEP") { _, _ ->
                    try { runtime.teaching.confirmEffect(effect.stepIndex); reviewTargets(kind) }
                    catch (_: Exception) { transcript.text = "Step cannot be represented safely; cancel review and re-teach." }
                }
                .setNegativeButton("DISCARD STEP") { _, _ ->
                    runtime.teaching.discardEffect(effect.stepIndex)
                    if (runtime.teaching.count == 0) { runtime.teaching.stop(); draft = null; transcript.text = "No steps retained. Re-teach this flow." }
                    else reviewTargets(kind)
                }
                .setNeutralButton("CANCEL REVIEW / RE-TEACH") { _, _ -> runtime.teaching.stop(); draft = null; transcript.text = "Review cancelled. Re-teach this flow." }
                .setCancelable(false).show()
            return
        }
        val next = unresolved.firstOrNull()
        if (next == null) { draft = runtime.teaching.review(teachingCommand, kind); review(); return }
        AlertDialog.Builder(this).setTitle("Confirm demonstrated step ${next.stepIndex + 1}")
            .setItems(next.labels.toTypedArray()) { _, choice ->
                try { runtime.teaching.confirmTarget(next.stepIndex, choice); reviewTargets(kind) }
                catch (_: Exception) { transcript.text = "Target cannot be represented safely; re-teach this step" }
            }.setNegativeButton("Discard") { _, _ -> runtime.teaching.stop(); draft = null }
            .setCancelable(false).show()
    }
    private fun renderFlows() {
        flows.removeAllViews()
        runtime.repository.list().forEach { f ->
            flows.addView(Button(this).apply { text = f.name; setOnClickListener { command.setText(f.canonicalUtterance) }; setOnLongClickListener {
                AlertDialog.Builder(this@MainActivity).setTitle("Delete ${f.name}?").setNegativeButton("Cancel", null).setPositiveButton("Delete") { _, _ ->
                    try { runtime.repository.delete(f.id); renderFlows() } catch (_: Exception) { transcript.text = "Deletion failed" }
                }.show(); true
            } })
        }
    }
    private fun protectedAppsDialog() {
        val apps = packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .filter { it.activityInfo.packageName != packageName }.distinctBy { it.activityInfo.packageName }
        val labels = apps.associate { it.activityInfo.packageName to it.loadLabel(packageManager).toString() }
        val packages = (labels.keys + runtime.protectedApps.getProtectedPackages()).sortedBy { labels[it] ?: it }
        if (packages.isEmpty()) { transcript.text = "No launcher apps visible to Android"; return }
        AlertDialog.Builder(this).setTitle("V2 protected apps — never visually captured")
            .setMultiChoiceItems(packages.map { "${labels[it] ?: it}\n$it" }.toTypedArray(),
                packages.map { runtime.protectedApps.isProtected(it) }.toBooleanArray()) { dialog, index, protect ->
                try {
                    runtime.protectedApps.setProtected(packages[index], protect)
                    transcript.text = runtime.visualPerception.describe()
                } catch (_: IllegalStateException) {
                    (dialog as AlertDialog).listView.setItemChecked(index, runtime.protectedApps.isProtected(packages[index]))
                    transcript.text = "Protected-app preference was not saved; selection reverted"
                }
            }.setPositiveButton("Done", null).show()
    }
    private fun chooseApp(title: String = "Choose teaching app", selected: (String) -> Unit) {
        val apps = packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .filter { it.activityInfo.packageName != packageName }.distinctBy { it.activityInfo.packageName }.sortedBy { it.loadLabel(packageManager).toString() }
        AlertDialog.Builder(this).setTitle(title).setItems(apps.map { it.loadLabel(packageManager).toString() }.toTypedArray()) { _, i -> selected(apps[i].activityInfo.packageName) }.show()
    }
    private fun captureVisualApp() {
        if (runtime.v2Agent.active) { transcript.text = "Stop the V2 agent first"; return }
        if (runtime.visualPerception.port == null) { transcript.text = "Enable EchoFlow accessibility first"; return }
        if (runtime.visualPerception.isProcessing()) { transcript.text = "Wait for the current V2 capture"; return }
        if (runtime.replay.active || runtime.semantic.active || runtime.teaching.active ||
            AccessibilityObservation.sessions.state() is com.echoflow.accessibility.AccessibilitySessionState.Active) {
            transcript.text = "Cancel or stop the current V1 session first"; return
        }
        chooseApp("Choose app for one V2 OCR capture") { pkg ->
            if (!runtime.visualPerception.captureOnce(pkg)) {
                transcript.text = runtime.visualPerception.describe(); return@chooseApp
            }
            transcript.text = "V2 capture armed. Return to the unchanged target through Recents within 8 seconds. " +
                "Wait for capture, then return and tap V2 — Show last graph."
        }
    }
    private fun launch(pkg: String) {
        try { packageManager.getLaunchIntentForPackage(pkg)?.let(::startActivity) ?: run { transcript.text = "Open the selected app manually" } }
        catch (_: RuntimeException) { transcript.text = "Open the selected app manually" }
    }
    private fun lastRun(): String {
        val log = runtime.repository.lastRun() ?: return "No completed run report"
        return com.echoflow.reporting.RunReport.describe(log)
    }
    private fun renderStatus() {
        if (::executeClick.isInitialized) executeClick.isEnabled = !runtime.v2Agent.active && runtime.v2Click.canExecute()
        if (::agentStatus.isInitialized) agentStatus.text = runtime.v2Agent.status.describe()
        runtime.v2Click.report?.let { report ->
            if (report != seenClickReport) { seenClickReport = report; transcript.text = report.describe() }
        }
        status.text = "Accessibility: ${runtime.actionPort != null}\nTarget: ${targetPackage ?: "none"}\nTeaching: ${runtime.teaching.state} (${runtime.teaching.count} actions) ${runtime.teaching.message}\nRun: ${runtime.replay.state} ${runtime.replay.message}\nSemantic: ${if (runtime.semantic.active) "ACTIVE" else "IDLE"} ${runtime.semantic.message}\n${runtime.semantic.transfer.describe()}\n${com.echoflow.ai.AiDiagnostics.last.describe()}\n${lastRun()}\n${runtime.persistenceError ?: ""}"
    }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 1 && ::voice.isInitialized) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) voice.start() else transcript.text = "Microphone permission denied; text input remains available"
        }
    }
    override fun onResume() { super.onResume(); if (::status.isInitialized) handler.post(refresh) }
    override fun onPause() { handler.removeCallbacks(refresh); intentGeneration++; aiJob?.cancel(); plannerJob?.cancel(); if (::voice.isInitialized) voice.stop(); super.onPause() }
    override fun onDestroy() {
        if (::runtime.isInitialized && !runtime.v2Agent.active) runtime.v2Click.invalidate()
        visualDialog?.dismiss()
        projectionDialog?.dismiss()
        if (::runtime.isInitialized) runtime.visualPerception.removePreviewListener(visualPreviewChanged)
        aiScope.cancel(); if (::voice.isInitialized) voice.stop(); super.onDestroy()
    }
}
