package com.echoflow

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory

/**
 * Debug builds only. The provider logs a locally generated debug secret to logcat; it must be registered
 * in the Firebase console and is never stored in source. Missing Firebase configuration stays AI-unavailable.
 */
internal object DebugAppCheck {
    fun install(context: Context) {
        if (FirebaseApp.getApps(context).isEmpty()) return
        FirebaseAppCheck.getInstance().installAppCheckProviderFactory(DebugAppCheckProviderFactory.getInstance())
    }
}
