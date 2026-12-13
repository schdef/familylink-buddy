package com.familylink.buddy.child

import com.familylink.buddy.child.data.AppInterceptionResult
import com.familylink.buddy.child.data.AppLimitsManager
import com.familylink.buddy.child.data.AppRules
import com.familylink.buddy.child.data.CategoryConfig
import com.familylink.buddy.child.data.ForegroundAppTracker
import com.familylink.buddy.child.data.ForegroundWindowCandidate
import com.familylink.buddy.child.data.UsageEventSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ForegroundAppTrackerTest {

    private val ownPkg = "com.familylink.buddy.child"
    private val launcherPkgs = setOf("com.android.launcher3", "com.sec.android.app.launcher")
    private val isLauncher: (String) -> Boolean = { launcherPkgs.contains(it) }

    @Test
    fun testTransientOverlayPackageDetection() {
        assertTrue(ForegroundAppTracker.isTransientOverlayPackage("com.android.systemui"))
        assertTrue(ForegroundAppTracker.isTransientOverlayPackage("com.google.android.inputmethod.latin"))
        assertTrue(ForegroundAppTracker.isTransientOverlayPackage("com.touchtype.swiftkey"))
        assertTrue(ForegroundAppTracker.isTransientOverlayPackage("com.samsung.android.honeyboard"))
        assertTrue(ForegroundAppTracker.isTransientOverlayPackage("com.android.inputmethod.latin"))
        assertTrue(ForegroundAppTracker.isTransientOverlayPackage("com.android.permissioncontroller"))
        assertTrue(ForegroundAppTracker.isTransientOverlayPackage("com.google.android.permissioncontroller"))
        assertTrue(ForegroundAppTracker.isTransientOverlayPackage("com.google.android.packageinstaller"))
        assertTrue(ForegroundAppTracker.isTransientOverlayPackage("com.android.packageinstaller"))
        assertTrue(ForegroundAppTracker.isTransientOverlayPackage("com.google.android.gms"))
        assertTrue(ForegroundAppTracker.isTransientOverlayPackage("com.samsung.android.game.gametools"))

        assertFalse(ForegroundAppTracker.isTransientOverlayPackage(null))
        assertFalse(ForegroundAppTracker.isTransientOverlayPackage(""))
        assertFalse(ForegroundAppTracker.isTransientOverlayPackage("   "))
        assertFalse(ForegroundAppTracker.isTransientOverlayPackage("com.roblox.client"))
        assertFalse(ForegroundAppTracker.isTransientOverlayPackage("com.google.android.youtube"))
        assertFalse(ForegroundAppTracker.isTransientOverlayPackage("com.android.launcher3"))
    }

    @Test
    fun testResolveEffectiveForegroundKeepsGameWhenTransientOverlayIsFocused() {
        val windows = listOf(
            ForegroundWindowCandidate("com.android.systemui", isActive = true, isFocused = true),
            ForegroundWindowCandidate("com.google.android.gms", isActive = false, isFocused = true),
            ForegroundWindowCandidate("com.roblox.client", isActive = false, isFocused = false)
        )

        val resolved = ForegroundAppTracker.resolveEffectiveForegroundPackage(
            windowCandidates = windows,
            rootWindowPkg = "com.android.systemui",
            usageStatsPkg = "com.android.launcher3",
            ownPackageName = ownPkg,
            isLauncher = isLauncher
        )

        assertEquals("com.roblox.client", resolved)
    }

    @Test
    fun testResolveEffectiveForegroundPrefersActiveFocusedAppOverInactiveLauncher() {
        val windows = listOf(
            ForegroundWindowCandidate("com.android.launcher3", isActive = false, isFocused = false),
            ForegroundWindowCandidate("com.roblox.client", isActive = true, isFocused = true)
        )

        val resolved = ForegroundAppTracker.resolveEffectiveForegroundPackage(
            windowCandidates = windows,
            rootWindowPkg = "com.roblox.client",
            usageStatsPkg = null,
            ownPackageName = ownPkg,
            isLauncher = isLauncher
        )

        assertEquals("com.roblox.client", resolved)
    }

    @Test
    fun testResolveEffectiveForegroundReturnsLauncherWhenChildExitsToHome() {
        val windows = listOf(
            ForegroundWindowCandidate("com.android.launcher3", isActive = true, isFocused = true),
            ForegroundWindowCandidate("com.roblox.client", isActive = false, isFocused = false)
        )

        val resolved = ForegroundAppTracker.resolveEffectiveForegroundPackage(
            windowCandidates = windows,
            rootWindowPkg = "com.android.launcher3",
            usageStatsPkg = "com.roblox.client",
            ownPackageName = ownPkg,
            isLauncher = isLauncher
        )

        assertEquals("com.android.launcher3", resolved)
    }

    @Test
    fun testResolveEffectiveForegroundFallsBackToRootAndUsageStatsWhenWindowsOnlyTransient() {
        val transientOnly = listOf(
            ForegroundWindowCandidate("com.google.android.inputmethod.latin", isActive = true, isFocused = true)
        )

        assertEquals(
            "com.roblox.client",
            ForegroundAppTracker.resolveEffectiveForegroundPackage(
                windowCandidates = transientOnly,
                rootWindowPkg = "com.roblox.client",
                usageStatsPkg = "com.google.android.youtube",
                ownPackageName = ownPkg,
                isLauncher = isLauncher
            )
        )

        assertEquals(
            "com.google.android.youtube",
            ForegroundAppTracker.resolveEffectiveForegroundPackage(
                windowCandidates = transientOnly,
                rootWindowPkg = "com.android.systemui",
                usageStatsPkg = "com.google.android.youtube",
                ownPackageName = ownPkg,
                isLauncher = isLauncher
            )
        )

        assertNull(
            ForegroundAppTracker.resolveEffectiveForegroundPackage(
                windowCandidates = transientOnly,
                rootWindowPkg = "com.android.systemui",
                usageStatsPkg = "com.google.android.gms",
                ownPackageName = ownPkg,
                isLauncher = isLauncher
            )
        )
    }

    @Test
    fun testExtractLatestForegroundFromUsageEventsChronologicalAndResumedTracking() {
        // Out-of-order timestamps + transient SystemUI event after game resumed
        val eventsWithOverlay = listOf(
            UsageEventSnapshot("com.android.systemui", ForegroundAppTracker.EVENT_ACTIVITY_RESUMED, 3000L),
            UsageEventSnapshot("com.roblox.client", ForegroundAppTracker.EVENT_ACTIVITY_RESUMED, 2000L),
            UsageEventSnapshot("com.android.launcher3", ForegroundAppTracker.EVENT_ACTIVITY_PAUSED, 1900L)
        )
        assertEquals(
            "com.roblox.client",
            ForegroundAppTracker.extractLatestForegroundFromUsageEvents(eventsWithOverlay, ownPkg, isLauncher)
        )

        // Child exits game to launcher
        val exitToHome = listOf(
            UsageEventSnapshot("com.roblox.client", ForegroundAppTracker.EVENT_ACTIVITY_RESUMED, 1000L),
            UsageEventSnapshot("com.roblox.client", ForegroundAppTracker.EVENT_ACTIVITY_PAUSED, 5000L),
            UsageEventSnapshot("com.android.launcher3", ForegroundAppTracker.EVENT_ACTIVITY_RESUMED, 5050L)
        )
        assertEquals(
            "com.android.launcher3",
            ForegroundAppTracker.extractLatestForegroundFromUsageEvents(exitToHome, ownPkg, isLauncher)
        )

        // Nested overlay/activity in another app paused -> still-resumed game wins
        val nestedApp = listOf(
            UsageEventSnapshot("com.roblox.client", ForegroundAppTracker.EVENT_ACTIVITY_RESUMED, 1000L),
            UsageEventSnapshot("com.google.android.youtube", ForegroundAppTracker.EVENT_ACTIVITY_RESUMED, 2000L),
            UsageEventSnapshot("com.google.android.youtube", ForegroundAppTracker.EVENT_ACTIVITY_STOPPED, 3000L)
        )
        assertEquals(
            "com.roblox.client",
            ForegroundAppTracker.extractLatestForegroundFromUsageEvents(nestedApp, ownPkg, isLauncher)
        )

        // Transient pause without another non-transient resume falls back to latest resumed
        val transientPause = listOf(
            UsageEventSnapshot("com.roblox.client", ForegroundAppTracker.EVENT_ACTIVITY_RESUMED, 1000L),
            UsageEventSnapshot("com.roblox.client", ForegroundAppTracker.EVENT_ACTIVITY_PAUSED, 2000L),
            UsageEventSnapshot("com.google.android.gms", ForegroundAppTracker.EVENT_ACTIVITY_RESUMED, 2050L)
        )
        assertEquals(
            "com.roblox.client",
            ForegroundAppTracker.extractLatestForegroundFromUsageEvents(transientPause, ownPkg, isLauncher)
        )

        assertNull(
            ForegroundAppTracker.extractLatestForegroundFromUsageEvents(emptyList(), ownPkg, isLauncher)
        )
    }

    @Test
    fun testCategoryTimerKeepsTickingThroughTransientOverlaysAndPausesOnHome() {
        val manager = AppLimitsManager { "2026-12-13" }
        manager.updateRules(
            AppRules(
                categories = listOf(
                    CategoryConfig(
                        id = "games",
                        name = "Games",
                        dailyMinutes = 1,
                        packages = setOf("com.roblox.client")
                    )
                )
            )
        )

        // Game opens
        val openResult = manager.onPackageChanged("com.roblox.client", "Roblox")
        assertTrue(openResult is AppInterceptionResult.Allowed)
        assertEquals("games", manager.activeCategoryId)

        // Tick 30 seconds while game is active
        repeat(30) {
            assertEquals(AppInterceptionResult.None, manager.onTick(isScreenInteractive = true))
        }
        assertEquals(30L, manager.getCategoryUsageSeconds("games"))

        // Transient overlay (IME/SystemUI) appears; ForegroundAppTracker resolves back to Roblox
        assertTrue(ForegroundAppTracker.isTransientOverlayPackage("com.google.android.inputmethod.latin"))
        val resolvedDuringOverlay = ForegroundAppTracker.resolveEffectiveForegroundPackage(
            windowCandidates = listOf(
                ForegroundWindowCandidate("com.google.android.inputmethod.latin", isActive = true, isFocused = true),
                ForegroundWindowCandidate("com.roblox.client", isActive = false, isFocused = false)
            ),
            rootWindowPkg = "com.google.android.inputmethod.latin",
            usageStatsPkg = null,
            ownPackageName = ownPkg,
            isLauncher = isLauncher
        )
        assertEquals("com.roblox.client", resolvedDuringOverlay)
        assertEquals("games", manager.activeCategoryId)

        // Tick 29 more seconds -> 59s total
        repeat(29) {
            assertEquals(AppInterceptionResult.None, manager.onTick(isScreenInteractive = true))
        }
        assertEquals(59L, manager.getCategoryUsageSeconds("games"))

        // Child exits to Home -> pauses timer
        val resolvedHome = ForegroundAppTracker.resolveEffectiveForegroundPackage(
            windowCandidates = listOf(
                ForegroundWindowCandidate("com.android.launcher3", isActive = true, isFocused = true)
            ),
            rootWindowPkg = "com.android.launcher3",
            usageStatsPkg = null,
            ownPackageName = ownPkg,
            isLauncher = isLauncher
        )
        assertEquals("com.android.launcher3", resolvedHome)
        manager.onSystemOrLauncherActive(resolvedHome)
        assertNull(manager.activeCategoryId)
        assertEquals(AppInterceptionResult.None, manager.onTick(isScreenInteractive = true))
        assertEquals(59L, manager.getCategoryUsageSeconds("games"))

        // Child re-opens Roblox -> 60th second hits category limit!
        manager.onPackageChanged("com.roblox.client", "Roblox")
        val limitHit = manager.onTick(isScreenInteractive = true)
        assertTrue(limitHit is AppInterceptionResult.BlockedCategoryLimit)
        assertEquals(60L, manager.getCategoryUsageSeconds("games"))
    }

    @Test
    fun testExtractLatestForegroundDoesNotResurrectPausedOrStoppedApps() {
        val pausedOnly = listOf(
            UsageEventSnapshot("com.zeptolab.ctr.ads", ForegroundAppTracker.EVENT_ACTIVITY_RESUMED, 1000L),
            UsageEventSnapshot("com.zeptolab.ctr.ads", ForegroundAppTracker.EVENT_ACTIVITY_PAUSED, 5000L)
        )
        assertNull(
            ForegroundAppTracker.extractLatestForegroundFromUsageEvents(pausedOnly, ownPkg, isLauncher)
        )

        val pausedThenStopped = listOf(
            UsageEventSnapshot("com.zeptolab.ctr.ads", ForegroundAppTracker.EVENT_ACTIVITY_RESUMED, 1000L),
            UsageEventSnapshot("com.zeptolab.ctr.ads", ForegroundAppTracker.EVENT_ACTIVITY_PAUSED, 5000L),
            UsageEventSnapshot("com.zeptolab.ctr.ads", ForegroundAppTracker.EVENT_ACTIVITY_STOPPED, 5500L)
        )
        assertNull(
            ForegroundAppTracker.extractLatestForegroundFromUsageEvents(pausedThenStopped, ownPkg, isLauncher)
        )

        // Overlay appeared briefly after pause, then underlying game stopped -> must NOT resurrect
        val overlayThenStopped = listOf(
            UsageEventSnapshot("com.zeptolab.ctr.ads", ForegroundAppTracker.EVENT_ACTIVITY_RESUMED, 1000L),
            UsageEventSnapshot("com.zeptolab.ctr.ads", ForegroundAppTracker.EVENT_ACTIVITY_PAUSED, 2000L),
            UsageEventSnapshot("com.google.android.gms", ForegroundAppTracker.EVENT_ACTIVITY_RESUMED, 2050L),
            UsageEventSnapshot("com.zeptolab.ctr.ads", ForegroundAppTracker.EVENT_ACTIVITY_STOPPED, 3000L)
        )
        assertNull(
            ForegroundAppTracker.extractLatestForegroundFromUsageEvents(overlayThenStopped, ownPkg, isLauncher)
        )

        // Transient overlay events alone never resolve to a foreground app
        val transientEventsOnly = listOf(
            UsageEventSnapshot("com.android.systemui", ForegroundAppTracker.EVENT_ACTIVITY_RESUMED, 1000L),
            UsageEventSnapshot("com.google.android.gms", ForegroundAppTracker.EVENT_ACTIVITY_RESUMED, 2000L)
        )
        assertNull(
            ForegroundAppTracker.extractLatestForegroundFromUsageEvents(transientEventsOnly, ownPkg, isLauncher)
        )
    }

    @Test
    fun testResolveEffectiveForegroundDoesNotReturnInactiveBackgroundAppWithoutActiveOverlay() {
        // Inactive/unfocused game window alone (e.g. Recents/background) must return null
        val inactiveGameOnly = listOf(
            ForegroundWindowCandidate("com.zeptolab.ctr.ads", isActive = false, isFocused = false)
        )
        assertNull(
            ForegroundAppTracker.resolveEffectiveForegroundPackage(
                windowCandidates = inactiveGameOnly,
                rootWindowPkg = null,
                usageStatsPkg = null,
                ownPackageName = ownPkg,
                isLauncher = isLauncher
            )
        )

        // Inactive transient overlay does NOT qualify as active/focused overlay holding focus
        val inactiveOverlayAndGame = listOf(
            ForegroundWindowCandidate("com.google.android.gms", isActive = false, isFocused = false),
            ForegroundWindowCandidate("com.zeptolab.ctr.ads", isActive = false, isFocused = false)
        )
        assertNull(
            ForegroundAppTracker.resolveEffectiveForegroundPackage(
                windowCandidates = inactiveOverlayAndGame,
                rootWindowPkg = "com.android.systemui",
                usageStatsPkg = null,
                ownPackageName = ownPkg,
                isLauncher = isLauncher
            )
        )

        // Inactive game alongside inactive launcher returns launcher (not the game)
        val inactiveGameAndLauncher = listOf(
            ForegroundWindowCandidate("com.zeptolab.ctr.ads", isActive = false, isFocused = false),
            ForegroundWindowCandidate("com.android.launcher3", isActive = false, isFocused = false)
        )
        assertEquals(
            "com.android.launcher3",
            ForegroundAppTracker.resolveEffectiveForegroundPackage(
                windowCandidates = inactiveGameAndLauncher,
                rootWindowPkg = null,
                usageStatsPkg = null,
                ownPackageName = ownPkg,
                isLauncher = isLauncher
            )
        )
    }
}
