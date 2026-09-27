package com.echoflow

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Build
import android.content.pm.ApplicationInfo
import android.view.View
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.view.accessibility.AccessibilityManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.echoflow.accessibility.AccessibilityObservation
import com.echoflow.accessibility.AccessibilitySessionState
import com.echoflow.accessibility.EchoFlowAccessibilityService
import com.echoflow.accessibility.SnapshotPolicies
import com.echoflow.accessibility.OverlayProxyControl
import com.echoflow.recording.TeachingRecording
import com.echoflow.recording.RecordingState

class MainActivity : Activity() {
    private val sessions = AccessibilityObservation.sessions
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private lateinit var summary: TextView
    private lateinit var target: EditText
    private lateinit var start: Button
    private lateinit var recordingSummary: TextView
    private lateinit var teachingDiagnostics: TextView
    private lateinit var proxySummary: TextView
    private lateinit var armProxy: Button
    private val recorder by lazy { TeachingRecording.get(packageName) }
    private val refresh = object : Runnable {
        override fun run() { render(); handler.postDelayed(this, 500) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val padding = (24 * resources.displayMetrics.density).toInt()
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding, padding, padding)
            addView(TextView(this@MainActivity).apply {
                setText(R.string.bootstrap_message)
                textSize = 18f
            })
            target = EditText(this@MainActivity).apply {
                setHint(R.string.target_package_hint)
                inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                setSingleLine(true)
                isSaveEnabled = false
                importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            }
            addView(target)
            start = Button(this@MainActivity).apply {
                setText(R.string.start_observation)
                setOnClickListener {
                    try {
                        require(serviceEnabled() && target.text.toString() != packageName)
                        sessions.start(target.text.toString())
                        target.error = null
                    } catch (_: IllegalArgumentException) {
                        target.error = getString(R.string.invalid_target)
                    }
                    render()
                }
            }
            addView(start)
            addView(Button(this@MainActivity).apply {
                setText(R.string.stop_observation)
                setOnClickListener { sessions.stop(); render() }
            })
            status = TextView(this@MainActivity)
            summary = TextView(this@MainActivity)
            addView(status)
            addView(summary)
            addView(Button(this@MainActivity).apply {
                setText(R.string.start_teaching)
                setOnClickListener { recorder.start(); render() }
            })
            addView(Button(this@MainActivity).apply {
                setText(R.string.stop_teaching)
                setOnClickListener { recorder.stop(); render() }
            })
            recordingSummary = TextView(this@MainActivity)
            addView(recordingSummary)
            teachingDiagnostics = TextView(this@MainActivity)
            addView(teachingDiagnostics)
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                visibility = if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) View.VISIBLE else View.GONE
                val optIn = CheckBox(this@MainActivity).apply {
                    setText(R.string.proxy_opt_in); isChecked = false; isSaveEnabled = false
                }
                addView(optIn)
                addView(TextView(this@MainActivity).apply { setText(R.string.proxy_instructions) })
                armProxy = Button(this@MainActivity).apply {
                    setText(R.string.proxy_arm)
                    setOnClickListener {
                        if (optIn.isChecked) { optIn.isChecked = false; OverlayProxyControl.request(true) }
                        render()
                    }
                }
                addView(armProxy)
                addView(Button(this@MainActivity).apply {
                    setText(R.string.proxy_cancel)
                    setOnClickListener { OverlayProxyControl.request(false); render() }
                })
                proxySummary = TextView(this@MainActivity)
                addView(proxySummary)
            })
            addView(Button(this@MainActivity).apply {
                setText(R.string.open_accessibility_settings)
                setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            })
        }
        setContentView(ScrollView(this).apply { addView(content) })
    }

    override fun onResume() { super.onResume(); handler.post(refresh) }
    override fun onPause() { handler.removeCallbacks(refresh); super.onPause() }

    private fun serviceEnabled(): Boolean {
        val manager = getSystemService(ACCESSIBILITY_SERVICE) as AccessibilityManager
        val expected = ComponentName(this, EchoFlowAccessibilityService::class.java)
        return manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).any {
            val info = it.resolveInfo.serviceInfo
            ComponentName(info.packageName, info.name) == expected
        }
    }

    private fun render() {
        val proxy = OverlayProxyControl.view()
        armProxy.isEnabled = Build.VERSION.SDK_INT >= 30 && OverlayProxyControl.available() && !proxy.busy
        proxySummary.text = getString(R.string.proxy_diagnostics, proxy.display())
        val enabled = serviceEnabled()
        start.isEnabled = enabled
        val state = sessions.state()
        val sessionText = when (state) {
            AccessibilitySessionState.Idle -> getString(R.string.session_idle)
            is AccessibilitySessionState.Active -> getString(R.string.session_active, state.sessionId, state.targetPackage)
        }
        status.text = getString(R.string.observation_status, enabled.toString(), sessionText)
        val repository = sessions.repository.read()
        val result = repository.latestResult
        val snapshot = repository.currentSnapshot ?: repository.latestSuccessfulSnapshot
        summary.text = if (snapshot == null) {
            getString(R.string.no_snapshot, result?.status?.name ?: "NONE",
                repository.latestSuccessfulSnapshot?.snapshotId ?: "NONE")
        } else {
            val m = snapshot.metrics
            getString(R.string.snapshot_summary, result?.status?.name ?: "NONE", snapshot.snapshotId,
                snapshot.targetPackage, snapshot.capturedAtEpochMs.toString(),
                "${m.visitedNodeCount}/${m.normalizedCount}/${m.prunedCount}", m.traversalDurationMs.toString(),
                m.incompleteReasons.joinToString().ifEmpty { "NONE" },
                "${snapshot.screenSignature.anchorViewIds.size}/${snapshot.screenSignature.anchorLabels.size}",
                "${m.nodesWithResourceIds}/${m.nodesWithVisibleText}/${m.nodesWithContentDescriptions}/${m.actionableNodes}",
                m.maxDepthReached.toString(), snapshot.trigger.name,
                SnapshotPolicies.signatureFingerprint(snapshot.screenSignature)) + "\n" +
                getString(R.string.snapshot_currency, (repository.currentSnapshot === snapshot).toString())
        }
        val recording = recorder.view()
        val trace = recording.trace
        val header = getString(R.string.recording_summary, recording.state.name,
            trace?.actions?.size ?: 0, recording.pendingActionCount,
            if (recording.state == RecordingState.STOPPED) trace?.id ?: "NONE" else "NONE",
            recording.lastDiagnostic?.name ?: "NONE")
        val actionLines = trace?.actions.orEmpty().mapIndexed { index, action ->
            getString(R.string.recording_action, index + 1, action.action.name,
                action.target?.viewIdResourceName ?: "NONE", action.target?.className ?: "NONE",
                action.target?.clickable.toString(), action.target?.editable.toString(),
                (action.screenAfter != null).toString(), (action.target != null).toString())
        }
        recordingSummary.text = getString(R.string.recording_detail, header, actionLines.joinToString("\n"))
        val diagnostics = recording.eventDiagnostics
        teachingDiagnostics.text = getString(R.string.teaching_event_diagnostics,
            diagnostics.raw.entries.joinToString("  ") { "${it.key}=${it.value}" },
            diagnostics.context.entries.joinToString("  ") { "${it.key}=${it.value}" },
            diagnostics.pipelines.entries.joinToString("\n\n") { (trigger, counters) ->
                "$trigger\n" + counters.entries.chunked(4).joinToString("\n") { row ->
                    row.joinToString("  ") { "${it.key}=${it.value}" }
                }
            }, diagnostics.correlation.entries.chunked(3).joinToString("\n") { row ->
                row.joinToString("  ") { "${it.key}=${it.value}" }
            })
    }
}
