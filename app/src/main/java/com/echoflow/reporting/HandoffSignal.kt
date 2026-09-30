package com.echoflow.reporting

/** Notification only: this port has no action or input authority. */
fun interface HandoffSignalPort { fun showHandoff() }

object HandoffSignal {
    const val MESSAGE = "Your turn — payment or authentication requires you."
    fun notify(log: RunLog, port: HandoffSignalPort?) {
        if (log.terminalState == TerminalState.COMPLETED_TO_BOUNDARY || log.reason == StopReason.CREDENTIAL_BOUNDARY)
            port?.showHandoff()
    }
}
