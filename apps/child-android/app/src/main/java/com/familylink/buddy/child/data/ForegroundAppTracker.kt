package com.familylink.buddy.child.data

/**
 * Snapshot of a `TYPE_APPLICATION` accessibility window used for pure JVM foreground resolution.
 */
data class ForegroundWindowCandidate(
    val packageName: String,
    val isActive: Boolean,
    val isFocused: Boolean
)

/**
 * Lightweight snapshot of an Android `UsageEvents.Event` for pure JVM foreground resolution.
 */
data class UsageEventSnapshot(
    val packageName: String,
    val eventType: Int,
    val timestamp: Long
)

/**
 * Pure helper resolving the actual foreground application package while ignoring transient
 * system overlays (notification shade, IME keyboards, permission dialogs, Play Games popups).
 */
object ForegroundAppTracker {

    const val EVENT_ACTIVITY_RESUMED = 1
    const val EVENT_ACTIVITY_PAUSED = 2
    const val EVENT_ACTIVITY_STOPPED = 23

    private val TRANSIENT_EXACT_PACKAGES = setOf(
        "com.android.systemui",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        "com.google.android.packageinstaller",
        "com.android.packageinstaller",
        "com.google.android.gms",
        "com.samsung.android.game.gametools"
    )

    private val TRANSIENT_IME_KEYWORDS = listOf(
        "inputmethod",
        "gboard",
        "swiftkey",
        "latinime",
        "honeyboard",
        "samsung.android.honeyboard"
    )

    /**
     * Returns true when [packageName] belongs to a transient overlay (SystemUI, IME, permission
     * prompt, installer, GMS/Play Games overlay, or Samsung Game Tools) that should not pause
     * or clear the active foreground category timer.
     */
    fun isTransientOverlayPackage(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        val normalized = packageName.trim().lowercase()
        if (TRANSIENT_EXACT_PACKAGES.contains(normalized)) return true
        return TRANSIENT_IME_KEYWORDS.any { normalized.contains(it) }
    }

    /**
     * Resolves the effective foreground package from live `TYPE_APPLICATION` accessibility windows,
     * falling back to [rootWindowPkg] and then [usageStatsPkg] when no non-transient app window
     * is available.
     */
    fun resolveEffectiveForegroundPackage(
        windowCandidates: List<ForegroundWindowCandidate>,
        rootWindowPkg: String?,
        usageStatsPkg: String?,
        ownPackageName: String,
        isLauncher: (String) -> Boolean
    ): String? {
        val nonTransientWindows = windowCandidates.filter {
            it.packageName.isNotBlank() && !isTransientOverlayPackage(it.packageName)
        }

        if (nonTransientWindows.isNotEmpty()) {
            val (homeOrOwn, appWindows) = nonTransientWindows.partition { candidate ->
                candidate.packageName == ownPackageName || isLauncher(candidate.packageName)
            }

            // Prefer active/focused non-launcher app windows first
            appWindows.firstOrNull { it.isFocused && it.isActive }?.let { return it.packageName }
            appWindows.firstOrNull { it.isFocused }?.let { return it.packageName }
            appWindows.firstOrNull { it.isActive }?.let { return it.packageName }

            // If launcher or our own app is explicitly active/focused with no active app window,
            // return it so the timer pauses when the child actually returns Home.
            homeOrOwn.firstOrNull { it.isFocused && it.isActive }?.let { return it.packageName }
            homeOrOwn.firstOrNull { it.isFocused || it.isActive }?.let { return it.packageName }

            // A transient overlay likely holds focus/active state over an underlying app window.
            appWindows.firstOrNull()?.let { return it.packageName }
            homeOrOwn.firstOrNull()?.let { return it.packageName }
        }

        val cleanRoot = rootWindowPkg?.trim()?.takeIf {
            it.isNotBlank() && !isTransientOverlayPackage(it)
        }
        if (cleanRoot != null) return cleanRoot

        return usageStatsPkg?.trim()?.takeIf {
            it.isNotBlank() && !isTransientOverlayPackage(it)
        }
    }

    /**
     * Processes [events] chronologically (`ACTIVITY_RESUMED=1`, `ACTIVITY_PAUSED=2`,
     * `ACTIVITY_STOPPED=23`) to find the most recently resumed non-transient package that has not
     * been paused/stopped after its resume, or the latest resumed non-transient package as fallback.
     */
    fun extractLatestForegroundFromUsageEvents(
        events: List<UsageEventSnapshot>,
        ownPackageName: String,
        isLauncher: (String) -> Boolean
    ): String? {
        if (events.isEmpty()) return null

        val sortedEvents = events
            .filter { it.packageName.isNotBlank() && !isTransientOverlayPackage(it.packageName) }
            .sortedWith(
                compareBy<UsageEventSnapshot> { it.timestamp }
                    .thenBy { snapshot ->
                        if (snapshot.packageName == ownPackageName || isLauncher(snapshot.packageName)) 0 else 1
                    }
            )

        if (sortedEvents.isEmpty()) return null

        val resumedOrder = LinkedHashSet<String>()
        var latestResumed: String? = null

        for (event in sortedEvents) {
            val pkg = event.packageName.trim()
            when (event.eventType) {
                EVENT_ACTIVITY_RESUMED -> {
                    resumedOrder.remove(pkg)
                    resumedOrder.add(pkg)
                    latestResumed = pkg
                }
                EVENT_ACTIVITY_PAUSED, EVENT_ACTIVITY_STOPPED -> {
                    resumedOrder.remove(pkg)
                }
            }
        }

        return resumedOrder.lastOrNull() ?: latestResumed
    }
}
