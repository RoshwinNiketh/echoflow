package com.echoflow.v2.privacy

/** Only user-selected package names persist; never observations, graphs, labels or images. */
interface ProtectedAppsStore {
    fun read(): Set<String>
    fun write(packages: Set<String>): Boolean
}
class ProtectedAppsRepository(private val store: ProtectedAppsStore) {
    private val listeners = mutableSetOf<() -> Unit>()
    private var packages = store.read().toSet()
    @Synchronized fun isProtected(packageName: String) = packageName in packages
    @Synchronized fun getProtectedPackages(): Set<String> = packages.toSet()
    @Synchronized fun addListener(listener: () -> Unit) { listeners.add(listener) }
    @Synchronized fun removeListener(listener: () -> Unit) { listeners.remove(listener) }
    fun setProtected(packageName: String, protected: Boolean) {
        require(packageName.length in 1..255 && packageName.matches(Regex("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+")))
        val notify = synchronized(this) {
            val next = if (protected) packages + packageName else packages - packageName
            if (next == packages) return
            check(store.write(next)) { "Protected apps preference could not be saved" }
            packages = next.toSet(); listeners.toList()
        }
        notify.forEach { it() }
    }
}
