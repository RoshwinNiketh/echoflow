package com.echoflow

import android.app.Application

/** Only process-level setup. FirebaseInitProvider has already initialized Firebase before onCreate. */
class EchoFlowApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // Must precede any Firebase AI request. The debug provider exists only in the debug source set.
        if (BuildConfig.DEBUG) DebugAppCheck.install(this)
    }
}
