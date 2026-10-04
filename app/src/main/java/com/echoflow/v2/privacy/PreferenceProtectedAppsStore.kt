package com.echoflow.v2.privacy

import android.content.Context

/** Small Android preference store; backups are disabled by the existing manifest. */
class PreferenceProtectedAppsStore(context: Context) : ProtectedAppsStore {
    private val preferences = context.applicationContext.getSharedPreferences("v2_protected_apps", Context.MODE_PRIVATE)
    override fun read(): Set<String> = preferences.getStringSet("packages", emptySet()).orEmpty().toSet()
    @android.annotation.SuppressLint("UseKtx") // Require the synchronous commit result; do not add KTX/apply.
    override fun write(packages: Set<String>): Boolean = preferences.edit().putStringSet("packages", packages.toSet()).commit()
}
