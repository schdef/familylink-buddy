package com.familylink.buddy.child

import com.familylink.buddy.child.data.AppInterceptionResult
import com.familylink.buddy.child.data.AppLimitsManager
import com.familylink.buddy.child.data.AppRules
import com.familylink.buddy.child.data.CategoryConfig
import com.familylink.buddy.child.data.PauseModeState
import com.familylink.buddy.child.service.WifiAccessibilityHelperService
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLimitsLogicTest {

    @Test
    fun testBlacklistMatching() {
        val manager = AppLimitsManager()
        val rules = AppRules(
            blacklistedPackages = setOf(
                "com.google.android.apps.chromecast.app",
                "com.android.settings"
            )
        )
        manager.updateRules(rules)

        // 1. Blacklisted app with custom name
        val resultGoogleHome = manager.onPackageChanged("com.google.android.apps.chromecast.app", "Google Home")
        assertTrue(resultGoogleHome is AppInterceptionResult.BlockedBlacklist)
        val blockedGoogleHome = resultGoogleHome as AppInterceptionResult.BlockedBlacklist
        assertEquals("com.google.android.apps.chromecast.app", blockedGoogleHome.packageName)
        assertEquals("Google Home", blockedGoogleHome.appName)
        assertEquals("Google Home ist auf diesem Tablet gesperrt", blockedGoogleHome.message)
        assertNull(manager.activeCategoryId)

        // 2. Blacklisted app with fallback package name
        val resultSettings = manager.onPackageChanged("com.android.settings", null)
        assertTrue(resultSettings is AppInterceptionResult.BlockedBlacklist)
        val blockedSettings = resultSettings as AppInterceptionResult.BlockedBlacklist
        assertEquals("com.android.settings ist auf diesem Tablet gesperrt", blockedSettings.message)
        assertNull(manager.activeCategoryId)

        // 3. Allowed app
        val resultAllowed = manager.onPackageChanged("com.example.calculator", "Taschenrechner")
        assertTrue(resultAllowed is AppInterceptionResult.Allowed)
        assertNull(manager.activeCategoryId)
    }

    @Test
    fun testCategoryUsageAccumulation() {
        val manager = AppLimitsManager()
        val gameCategory = CategoryConfig(
            id = "games",
            name = "Spiele",
            dailyMinutes = 30,
            packages = setOf("com.roblox.client", "com.supercell.brawlstars")
        )
        val rules = AppRules(categories = listOf(gameCategory))
        manager.updateRules(rules)

        // Open Roblox
        val result = manager.onPackageChanged("com.roblox.client", "Roblox")
        assertTrue(result is AppInterceptionResult.Allowed)
        assertEquals("games", (result as AppInterceptionResult.Allowed).activeCategoryId)
        assertEquals("games", manager.activeCategoryId)

        // Ticking when screen is interactive
        for (i in 1..10) {
            val tickResult = manager.onTick(isScreenInteractive = true)
            assertTrue(tickResult is AppInterceptionResult.None)
        }
        assertEquals(10L, manager.getCategoryUsageSeconds("games"))

        // Ticking when screen is off/non-interactive should NOT accumulate
        for (i in 1..5) {
            val tickResult = manager.onTick(isScreenInteractive = false)
            assertTrue(tickResult is AppInterceptionResult.None)
        }
        assertEquals(10L, manager.getCategoryUsageSeconds("games"))

        // Launcher active should pause category accumulation
        manager.onSystemOrLauncherActive("com.google.android.apps.nexuslauncher")
        assertNull(manager.activeCategoryId)

        for (i in 1..5) {
            manager.onTick(isScreenInteractive = true)
        }
        assertEquals(10L, manager.getCategoryUsageSeconds("games"))

        // Switch to Brawl Stars in same category -> resumes and shares pool
        val resultBrawl = manager.onPackageChanged("com.supercell.brawlstars", "Brawl Stars")
        assertTrue(resultBrawl is AppInterceptionResult.Allowed)
        assertEquals("games", manager.activeCategoryId)

        for (i in 1..15) {
            manager.onTick(isScreenInteractive = true)
        }
        assertEquals(25L, manager.getCategoryUsageSeconds("games"))
    }

    @Test
    fun testLimitEnforcementWhenUsageReachesLimit() {
        val manager = AppLimitsManager()
        val gameCategory = CategoryConfig(
            id = "games",
            name = "Spiele",
            dailyMinutes = 2, // 120 seconds
            packages = setOf("com.roblox.client")
        )
        manager.updateRules(AppRules(categories = listOf(gameCategory)))

        val openResult = manager.onPackageChanged("com.roblox.client", "Roblox")
        assertTrue(openResult is AppInterceptionResult.Allowed)

        // Tick 119 seconds -> should remain allowed
        for (i in 1..119) {
            val tickResult = manager.onTick(isScreenInteractive = true)
            assertTrue(tickResult is AppInterceptionResult.None)
        }
        assertEquals(119L, manager.getCategoryUsageSeconds("games"))

        // 120th tick -> reached limit!
        val reachedResult = manager.onTick(isScreenInteractive = true)
        assertTrue(reachedResult is AppInterceptionResult.BlockedCategoryLimit)
        val blockedLimit = reachedResult as AppInterceptionResult.BlockedCategoryLimit
        assertEquals("games", blockedLimit.categoryId)
        assertEquals("Spiele", blockedLimit.categoryName)
        assertEquals("Zeitlimit für 'Spiele' heute aufgebraucht", blockedLimit.message)
        assertNull(manager.activeCategoryId)

        // Subsequent attempt to open Roblox immediately returns BlockedCategoryLimit
        val reattemptResult = manager.onPackageChanged("com.roblox.client", "Roblox")
        assertTrue(reattemptResult is AppInterceptionResult.BlockedCategoryLimit)
        val blockedReattempt = reattemptResult as AppInterceptionResult.BlockedCategoryLimit
        assertEquals("Zeitlimit für 'Spiele' heute aufgebraucht", blockedReattempt.message)
        assertNull(manager.activeCategoryId)
    }

    @Test
    fun testBonusMinutesExtension() {
        val manager = AppLimitsManager()
        val gameCategory = CategoryConfig(
            id = "games",
            name = "Spiele",
            dailyMinutes = 2, // 120 seconds
            packages = setOf("com.roblox.client")
        )
        manager.updateRules(AppRules(categories = listOf(gameCategory)))

        // Pre-fill usage to limit (120 seconds)
        manager.setCategoryUsageSeconds("games", 120L)

        // Attempting to open is blocked
        val blockedAttempt = manager.onPackageChanged("com.roblox.client", "Roblox")
        assertTrue(blockedAttempt is AppInterceptionResult.BlockedCategoryLimit)

        // Parent grants 15 bonus minutes
        manager.addBonusMinutes("games", 15)
        assertEquals(15, manager.getBonusMinutes("games"))

        // Now total allowed is (2 + 15) * 60 = 1020 seconds
        val allowedAttempt = manager.onPackageChanged("com.roblox.client", "Roblox")
        assertTrue(allowedAttempt is AppInterceptionResult.Allowed)
        assertEquals("games", manager.activeCategoryId)

        // Tick 899 more seconds (120 + 899 = 1019s)
        for (i in 1..899) {
            val tickResult = manager.onTick(isScreenInteractive = true)
            assertTrue(tickResult is AppInterceptionResult.None)
        }
        assertEquals(1019L, manager.getCategoryUsageSeconds("games"))

        // Next tick reaches 1020s -> limit reached again
        val finalBlock = manager.onTick(isScreenInteractive = true)
        assertTrue(finalBlock is AppInterceptionResult.BlockedCategoryLimit)
        assertEquals("Zeitlimit für 'Spiele' heute aufgebraucht", (finalBlock as AppInterceptionResult.BlockedCategoryLimit).message)
    }

    @Test
    fun testMidnightDateChangeReset() {
        var testDate = "2026-11-04"
        val manager = AppLimitsManager(currentDateProvider = { testDate })

        val gameCategory = CategoryConfig(
            id = "games",
            name = "Spiele",
            dailyMinutes = 5,
            packages = setOf("com.roblox.client")
        )
        manager.updateRules(AppRules(categories = listOf(gameCategory)))

        // Day 1: usage and bonus accumulated
        manager.setCategoryUsageSeconds("games", 300L) // 5 min exhausted
        manager.addBonusMinutes("games", 10)
        assertEquals(300L, manager.getCategoryUsageSeconds("games"))
        assertEquals(10, manager.getBonusMinutes("games"))

        // Same day reset check returns false
        assertFalse(manager.checkMidnightReset())

        // Rollover to next day at midnight
        testDate = "2026-11-05"
        val resetOccurred = manager.checkMidnightReset()
        assertTrue(resetOccurred)

        // Usage and bonus must be completely reset
        assertEquals(0L, manager.getCategoryUsageSeconds("games"))
        assertEquals(0, manager.getBonusMinutes("games"))

        // Opening Roblox on the new day is allowed from fresh 0 usage
        val resultNextDay = manager.onPackageChanged("com.roblox.client", "Roblox")
        assertTrue(resultNextDay is AppInterceptionResult.Allowed)
        assertEquals("games", manager.activeCategoryId)
    }

    @Test
    fun testMidnightResetPersistsClearedStateToPreferences() {
        val fakePrefs = FakeSharedPreferences()
        var testDate = "2026-12-12"
        val manager = AppLimitsManager(currentDateProvider = { testDate })
        val gameCategory = CategoryConfig(
            id = "games",
            name = "Spiele",
            dailyMinutes = 30,
            packages = setOf("com.zeptolab.ctr.ads")
        )
        manager.updateRules(AppRules(categories = listOf(gameCategory)), fakePrefs)
        manager.setCategoryUsageSeconds("games", 780L)
        manager.setPackageUsageSeconds("com.zeptolab.ctr.ads", 780L)
        manager.addBonusMinutes("games", 10, fakePrefs)
        manager.adjustGlobalTimeBankDelta(-5, fakePrefs)

        testDate = "2026-12-13"
        assertTrue(manager.checkMidnightReset(fakePrefs))

        // Reload into a brand-new manager from persisted prefs -> reset must survive process restart
        val reloaded = AppLimitsManager(currentDateProvider = { testDate })
        reloaded.loadFromPreferences(fakePrefs)
        assertEquals("2026-12-13", fakePrefs.getString("key_last_date", null))
        assertEquals(0L, reloaded.getCategoryUsageSeconds("games"))
        assertEquals(0L, reloaded.getPackageUsageSeconds("com.zeptolab.ctr.ads"))
        assertEquals(0, reloaded.getBonusMinutes("games"))
        assertEquals(0, reloaded.getGlobalTimeBankDeltaMinutes())
        assertEquals(1, reloaded.getRules().categories.size)
    }

    @Test
    fun testAppRulesSerializationAndDeserialization() {
        val original = AppRules(
            blacklistedPackages = setOf("com.google.android.apps.chromecast.app", "com.android.settings"),
            categories = listOf(
                CategoryConfig(
                    id = "games",
                    name = "Spiele",
                    dailyMinutes = 45,
                    packages = setOf("com.roblox.client", "com.supercell.brawlstars"),
                    icon = "sports_esports"
                ),
                CategoryConfig(
                    id = "streaming",
                    name = "Video",
                    dailyMinutes = 30,
                    packages = setOf("com.google.android.youtube"),
                    icon = "play_circle"
                )
            ),
            bonusMinutes = mapOf("games" to 15, "streaming" to 0)
        )

        // 1. Map roundtrip
        val map = original.toMap()
        val deserializedFromMap = AppRules.fromMap(map)
        assertEquals(original.blacklistedPackages, deserializedFromMap.blacklistedPackages)
        assertEquals(original.categories.size, deserializedFromMap.categories.size)
        assertEquals(original.categories[0].name, deserializedFromMap.categories[0].name)
        assertEquals(original.categories[0].dailyMinutes, deserializedFromMap.categories[0].dailyMinutes)
        assertEquals(original.bonusMinutes, deserializedFromMap.bonusMinutes)

        // 2. JSON roundtrip
        val jsonStr = original.toJson()
        val deserializedFromJson = AppRules.fromJson(jsonStr)
        assertEquals(original.blacklistedPackages, deserializedFromJson.blacklistedPackages)
        assertEquals(original.categories.size, deserializedFromJson.categories.size)
        assertEquals(original.categories[1].packages, deserializedFromJson.categories[1].packages)
        assertEquals(original.bonusMinutes, deserializedFromJson.bonusMinutes)

        // 3. Test dailyLimitMinutes alias
        val mapWithAlias: Map<String, Any?> = mapOf(
            "categories" to listOf(
                mapOf(
                    "id" to "learning",
                    "name" to "Lernen",
                    "dailyLimitMinutes" to 60,
                    "packages" to listOf("de.anton.app")
                )
            )
        )
        val rulesFromAlias = AppRules.fromMap(mapWithAlias)
        assertEquals(60, rulesFromAlias.categories[0].dailyMinutes)
    }

    @Test
    fun testAppNotInAnyCategoryDoesNotAccumulateUsage() {
        val manager = AppLimitsManager()
        val gameCategory = CategoryConfig(
            id = "games",
            name = "Spiele",
            dailyMinutes = 20,
            packages = setOf("com.roblox.client")
        )
        manager.updateRules(AppRules(categories = listOf(gameCategory)))

        // Open an educational app not in any category
        val result = manager.onPackageChanged("de.anton.app", "Anton")
        assertTrue(result is AppInterceptionResult.Allowed)
        assertNull((result as AppInterceptionResult.Allowed).activeCategoryId)
        assertNull(manager.activeCategoryId)

        // Ticking should not increment games
        for (i in 1..20) {
            val tickResult = manager.onTick(isScreenInteractive = true)
            assertTrue(tickResult is AppInterceptionResult.None)
        }
        assertEquals(0L, manager.getCategoryUsageSeconds("games"))
    }

    @Test
    fun testMultipleCategoriesIndependentLimits() {
        val manager = AppLimitsManager()
        val rules = AppRules(
            categories = listOf(
                CategoryConfig(
                    id = "games",
                    name = "Spiele",
                    dailyMinutes = 1, // 60s
                    packages = setOf("com.roblox.client")
                ),
                CategoryConfig(
                    id = "video",
                    name = "Videos",
                    dailyMinutes = 2, // 120s
                    packages = setOf("com.google.android.youtube")
                )
            )
        )
        manager.updateRules(rules)

        // Exhaust games limit (60s)
        manager.onPackageChanged("com.roblox.client", "Roblox")
        for (i in 1..60) {
            manager.onTick(isScreenInteractive = true)
        }
        assertEquals(60L, manager.getCategoryUsageSeconds("games"))
        assertEquals(0L, manager.getCategoryUsageSeconds("video"))

        // Roblox is now blocked
        val robloxAttempt = manager.onPackageChanged("com.roblox.client", "Roblox")
        assertTrue(robloxAttempt is AppInterceptionResult.BlockedCategoryLimit)

        // But YouTube in "video" category remains allowed!
        val ytAttempt = manager.onPackageChanged("com.google.android.youtube", "YouTube")
        assertTrue(ytAttempt is AppInterceptionResult.Allowed)
        assertEquals("video", manager.activeCategoryId)

        // Video can accumulate independently
        for (i in 1..30) {
            manager.onTick(isScreenInteractive = true)
        }
        assertEquals(30L, manager.getCategoryUsageSeconds("video"))
        assertEquals(60L, manager.getCategoryUsageSeconds("games"))
    }

    @Test
    fun testGoogleSearchBoxBlacklistInterception() {
        val manager = AppLimitsManager()
        val rules = AppRules(
            blacklistedPackages = setOf(
                com.familylink.buddy.child.data.InstalledAppsManager.GOOGLE_SEARCH_PACKAGE
            )
        )
        manager.updateRules(rules)

        val result = manager.onPackageChanged(
            com.familylink.buddy.child.data.InstalledAppsManager.GOOGLE_SEARCH_PACKAGE,
            "Google"
        )
        assertTrue(result is AppInterceptionResult.BlockedBlacklist)
        val blocked = result as AppInterceptionResult.BlockedBlacklist
        assertEquals(com.familylink.buddy.child.data.InstalledAppsManager.GOOGLE_SEARCH_PACKAGE, blocked.packageName)
        assertEquals("Google", blocked.appName)
        assertEquals("Google ist auf diesem Tablet gesperrt", blocked.message)
    }

    @Test
    fun testExcludedAllowedAppsFiltering() {
        val ownPkg = "com.familylink.buddy.child"

        // Allowed / essential apps must be excluded from blockable list
        assertTrue(com.familylink.buddy.child.data.InstalledAppsManager.isAllowedExcludedApp(null, "com.spotify.music", ownPackage = ownPkg))
        assertTrue(com.familylink.buddy.child.data.InstalledAppsManager.isAllowedExcludedApp(null, "com.familylink.buddy.child", ownPackage = ownPkg))
        assertTrue(com.familylink.buddy.child.data.InstalledAppsManager.isAllowedExcludedApp(null, "com.android.settings", ownPackage = ownPkg))
        assertTrue(com.familylink.buddy.child.data.InstalledAppsManager.isAllowedExcludedApp(null, "com.google.android.settings", ownPackage = ownPkg))
        assertTrue(com.familylink.buddy.child.data.InstalledAppsManager.isAllowedExcludedApp(null, "com.android.dialer", ownPackage = ownPkg))
        assertTrue(com.familylink.buddy.child.data.InstalledAppsManager.isAllowedExcludedApp(null, "com.google.android.dialer", ownPackage = ownPkg))
        assertTrue(com.familylink.buddy.child.data.InstalledAppsManager.isAllowedExcludedApp(null, "com.samsung.android.dialer", ownPackage = ownPkg))
        assertTrue(com.familylink.buddy.child.data.InstalledAppsManager.isAllowedExcludedApp(null, "com.android.phone", ownPackage = ownPkg))
        assertTrue(com.familylink.buddy.child.data.InstalledAppsManager.isAllowedExcludedApp(null, "com.android.systemui", ownPackage = ownPkg))

        // Standard games/apps and Google Search must NOT be excluded (they are blockable)
        assertFalse(com.familylink.buddy.child.data.InstalledAppsManager.isAllowedExcludedApp(null, "com.roblox.client", ownPackage = ownPkg))
        assertFalse(com.familylink.buddy.child.data.InstalledAppsManager.isAllowedExcludedApp(null, "com.mojang.minecraftpe", ownPackage = ownPkg))
        assertFalse(com.familylink.buddy.child.data.InstalledAppsManager.isAllowedExcludedApp(null, "com.google.android.youtube", ownPackage = ownPkg))
        assertFalse(com.familylink.buddy.child.data.InstalledAppsManager.isAllowedExcludedApp(null, "com.google.android.googlequicksearchbox", ownPackage = ownPkg))
    }

    @Test
    fun testRulesPersistenceAndImmediateSave() {
        val fakePrefs = FakeSharedPreferences()
        val manager = AppLimitsManager()

        val rules = AppRules(
            blacklistedPackages = setOf("com.tiktok.android"),
            bonusMinutes = mapOf("cat_games" to 15)
        )
        // updateRules saves to prefs immediately
        manager.updateRules(rules, fakePrefs)

        // Verify stored in prefs
        assertTrue(fakePrefs.map.containsKey("key_rules_json"))

        // New manager instance loading from prefs
        val newManager = AppLimitsManager()
        newManager.loadFromPreferences(fakePrefs)
        assertEquals(setOf("com.tiktok.android"), newManager.getRules().blacklistedPackages)
        assertEquals(15, newManager.getBonusMinutes("cat_games"))
    }

    @Test
    fun testToggleAppBlacklistAtomicAddAndRemove() {
        val fakePrefs = FakeSharedPreferences()
        val manager = AppLimitsManager()
        manager.updateRules(AppRules(blacklistedPackages = setOf("com.android.settings")), fakePrefs)

        // 1. Atomic block of Roblox
        val updated1 = manager.toggleAppBlacklist("com.roblox.client", isBlocked = true, prefs = fakePrefs)
        assertTrue(updated1.contains("com.roblox.client"))
        assertTrue(updated1.contains("com.android.settings"))
        assertEquals(setOf("com.android.settings", "com.roblox.client"), manager.getRules().blacklistedPackages)

        // Verify saved to preferences
        val reloadedManager = AppLimitsManager()
        reloadedManager.loadFromPreferences(fakePrefs)
        assertTrue(reloadedManager.getRules().blacklistedPackages.contains("com.roblox.client"))

        // 2. Atomic unblock of Roblox
        val updated2 = manager.toggleAppBlacklist("com.roblox.client", isBlocked = false, prefs = fakePrefs)
        assertFalse(updated2.contains("com.roblox.client"))
        assertTrue(updated2.contains("com.android.settings"))
        assertEquals(setOf("com.android.settings"), manager.getRules().blacklistedPackages)
    }

    @Test
    fun testMultiParentParallelAppBlockingWithoutOverwrites() {
        val fakePrefs = FakeSharedPreferences()
        val manager = AppLimitsManager()
        manager.updateRules(AppRules(), fakePrefs)

        // Parent 1 blocks Roblox
        val parent1Result = manager.toggleAppBlacklist("com.roblox.client", isBlocked = true, prefs = fakePrefs)
        assertEquals(setOf("com.roblox.client"), parent1Result)

        // Parent 2 concurrently blocks TikTok
        val parent2Result = manager.toggleAppBlacklist("com.zhiliaoapp.musically", isBlocked = true, prefs = fakePrefs)
        assertEquals(setOf("com.roblox.client", "com.zhiliaoapp.musically"), parent2Result)

        // Both blocked packages persist safely
        val currentRules = manager.getRules().blacklistedPackages
        assertTrue(currentRules.contains("com.roblox.client"))
        assertTrue(currentRules.contains("com.zhiliaoapp.musically"))

        // Parent 1 unblocks Roblox -> TikTok MUST still remain blocked
        val parent1UnblockResult = manager.toggleAppBlacklist("com.roblox.client", isBlocked = false, prefs = fakePrefs)
        assertFalse(parent1UnblockResult.contains("com.roblox.client"))
        assertTrue(parent1UnblockResult.contains("com.zhiliaoapp.musically"))
        assertEquals(setOf("com.zhiliaoapp.musically"), manager.getRules().blacklistedPackages)
    }

    @Test
    fun testToggleAppBlacklistInterceptsActiveApp() {
        val manager = AppLimitsManager()
        manager.updateRules(AppRules())

        // Child is currently playing Brawl Stars
        val openResult = manager.onPackageChanged("com.supercell.brawlstars", "Brawl Stars")
        assertTrue(openResult is AppInterceptionResult.Allowed)
        assertEquals("com.supercell.brawlstars", manager.activePackageName)

        // Parent instantly blocks Brawl Stars
        manager.toggleAppBlacklist("com.supercell.brawlstars", isBlocked = true)

        // Immediate subsequent evaluation must block it
        val blockedResult = manager.onPackageChanged("com.supercell.brawlstars", "Brawl Stars")
        assertTrue(blockedResult is AppInterceptionResult.BlockedBlacklist)
        val blockedBlacklist = blockedResult as AppInterceptionResult.BlockedBlacklist
        assertEquals("com.supercell.brawlstars", blockedBlacklist.packageName)
    }

    @Test
    fun testSharedPoolWithPerAppMaxCaps() {
        val fakePrefs = FakeSharedPreferences()
        val manager = AppLimitsManager()
        val pkgCutTheRope = "com.zeptolab.ctr.ads"
        val pkgBilliard = "com.miniclip.eightballpool"
        val pkgShips = "com.example.ships"

        val gamesPool = CategoryConfig(
            id = "games_pool",
            name = "Games",
            dailyMinutes = 30,
            packages = setOf(pkgCutTheRope, pkgBilliard, pkgShips),
            perAppLimitsMinutes = mapOf(
                pkgCutTheRope to 15,
                pkgBilliard to 15,
                pkgShips to 15
            )
        )
        manager.updateRules(AppRules(categories = listOf(gamesPool)), fakePrefs)

        // 1. Play Cut the Rope for 15 minutes (900 seconds) -> hits per-app cap at 900th tick
        val openCtr = manager.onPackageChanged(pkgCutTheRope, "Cut the Rope")
        assertTrue(openCtr is AppInterceptionResult.Allowed)

        for (i in 1..899) {
            assertTrue(manager.onTick(isScreenInteractive = true) is AppInterceptionResult.None)
        }
        val ctrCapReached = manager.onTick(isScreenInteractive = true)
        assertTrue(ctrCapReached is AppInterceptionResult.BlockedAppLimit)
        val blockedCtr = ctrCapReached as AppInterceptionResult.BlockedAppLimit
        assertEquals(pkgCutTheRope, blockedCtr.packageName)
        assertEquals("Cut the Rope", blockedCtr.appName)
        assertEquals("games_pool", blockedCtr.categoryId)
        assertEquals(15, blockedCtr.appLimitMinutes)
        assertEquals(900L, manager.getPackageUsageSeconds(pkgCutTheRope))
        assertEquals(900L, manager.getCategoryUsageSeconds("games_pool"))

        // Re-opening Cut the Rope stays blocked by per-app limit
        assertTrue(manager.onPackageChanged(pkgCutTheRope, "Cut the Rope") is AppInterceptionResult.BlockedAppLimit)

        // 2. Billiard & Ships remain allowed from the remaining 15m of the 30m shared pool
        val openBilliard = manager.onPackageChanged(pkgBilliard, "Billiard")
        assertTrue(openBilliard is AppInterceptionResult.Allowed)
        for (i in 1..600) { // 10 minutes
            assertTrue(manager.onTick(isScreenInteractive = true) is AppInterceptionResult.None)
        }
        assertEquals(600L, manager.getPackageUsageSeconds(pkgBilliard))
        assertEquals(1500L, manager.getCategoryUsageSeconds("games_pool"))

        // 3. Switch to Ships for final 5 minutes (300 seconds) -> cumulative reaches 30m (1800s) -> BlockedCategoryLimit!
        val openShips = manager.onPackageChanged(pkgShips, "Ships")
        assertTrue(openShips is AppInterceptionResult.Allowed)
        for (i in 1..299) {
            assertTrue(manager.onTick(isScreenInteractive = true) is AppInterceptionResult.None)
        }
        val poolExhausted = manager.onTick(isScreenInteractive = true)
        assertTrue(poolExhausted is AppInterceptionResult.BlockedCategoryLimit)
        assertEquals("games_pool", (poolExhausted as AppInterceptionResult.BlockedCategoryLimit).categoryId)
        assertEquals(1800L, manager.getCategoryUsageSeconds("games_pool"))

        // Now Billiard (even though it only used 10m of its 15m cap) is blocked because shared pool is 0
        assertTrue(manager.onPackageChanged(pkgBilliard, "Billiard") is AppInterceptionResult.BlockedCategoryLimit)
    }

    @Test
    fun testNegativeAndPositiveBonusAndGlobalTimeBankDeltaClamping() {
        val fakePrefs = FakeSharedPreferences()
        var testDate = "2026-11-29"
        val manager = AppLimitsManager(currentDateProvider = { testDate })
        val pkg = "com.zeptolab.ctr.ads"
        val gamesPool = CategoryConfig(
            id = "games",
            name = "Spiele",
            dailyMinutes = 30,
            packages = setOf(pkg)
        )
        manager.updateRules(AppRules(categories = listOf(gamesPool)), fakePrefs)
        assertEquals(30, manager.getEffectiveCategoryLimitMinutes(gamesPool))

        // Negative global Time Bank deduction (-10m -> effective 20m)
        manager.adjustGlobalTimeBankDelta(-10, fakePrefs)
        assertEquals(-10, manager.getGlobalTimeBankDeltaMinutes())
        assertEquals(20, manager.getEffectiveCategoryLimitMinutes(gamesPool))

        // Positive category bonus (+15m -> effective 35m)
        manager.addBonusMinutes("games", 15, fakePrefs)
        assertEquals(15, manager.getBonusMinutes("games"))
        assertEquals(35, manager.getEffectiveCategoryLimitMinutes(gamesPool))

        // Large negative deduction clamps effective limit >= 0 (not negative)
        manager.addBonusMinutes("games", -100, fakePrefs)
        assertEquals(-85, manager.getBonusMinutes("games"))
        assertEquals(0, manager.getEffectiveCategoryLimitMinutes(gamesPool))
        assertTrue(manager.onPackageChanged(pkg, "Cut the Rope") is AppInterceptionResult.BlockedCategoryLimit)

        // Verify persistence and reload
        val reloaded = AppLimitsManager(currentDateProvider = { testDate })
        reloaded.loadFromPreferences(fakePrefs)
        assertEquals(-10, reloaded.getGlobalTimeBankDeltaMinutes())
        assertEquals(-85, reloaded.getBonusMinutes("games"))
        assertEquals(0, reloaded.getEffectiveCategoryLimitMinutes(gamesPool))

        // Verify midnight rollover resets globalTimeBankDeltaMinutes, bonusMinutes, and packageUsageTodaySeconds
        manager.setPackageUsageSeconds(pkg, 420L)
        testDate = "2026-11-30"
        assertTrue(manager.checkMidnightReset())
        assertEquals(0, manager.getGlobalTimeBankDeltaMinutes())
        assertEquals(0, manager.getBonusMinutes("games"))
        assertEquals(0L, manager.getPackageUsageSeconds(pkg))
        assertEquals(30, manager.getEffectiveCategoryLimitMinutes(gamesPool))
    }

    @Test
    fun testPerAppLimitsSerializationRoundtripAndBackwardCompatibility() {
        val original = AppRules(
            categories = listOf(
                CategoryConfig(
                    id = "games",
                    name = "Spiele",
                    dailyMinutes = 30,
                    packages = setOf("com.a", "com.b"),
                    perAppLimitsMinutes = mapOf("com.a" to 15)
                )
            )
        )
        val parsedJson = AppRules.fromJson(original.toJson())
        assertEquals(mapOf("com.a" to 15), parsedJson.categories[0].perAppLimitsMinutes)

        val parsedMap = AppRules.fromMap(original.toMap())
        assertEquals(mapOf("com.a" to 15), parsedMap.categories[0].perAppLimitsMinutes)

        // Backward-compatibility when perAppLimitsMinutes field is absent
        val legacyJson = """{"blacklistedPackages":[],"categories":[{"id":"legacy","name":"Legacy","dailyMinutes":45,"packages":["com.legacy"]}],"bonusMinutes":{}}"""
        val parsedLegacy = AppRules.fromJson(legacyJson)
        assertEquals(1, parsedLegacy.categories.size)
        assertTrue(parsedLegacy.categories[0].perAppLimitsMinutes.isEmpty())
    }

    @Test
    fun testFlutterPackageNamesIconNameAndPerCategoryBonusCompatibility() {
        val flutterPayload = """
            {
              "blacklistedPackages": ["com.blocked"],
              "categories": [
                {
                  "id": "cat-games",
                  "name": "Spiele",
                  "packageNames": ["com.zeptolab.ctr.ads", "com.miniclip.eightballpool"],
                  "dailyLimitMinutes": 30,
                  "bonusMinutes": 10,
                  "perAppLimitsMinutes": {"com.zeptolab.ctr.ads": 15},
                  "iconName": "sports_esports"
                }
              ]
            }
        """.trimIndent()

        val parsed = AppRules.fromJson(flutterPayload)
        assertEquals(1, parsed.categories.size)
        val cat = parsed.categories[0]
        assertEquals(setOf("com.zeptolab.ctr.ads", "com.miniclip.eightballpool"), cat.packages)
        assertEquals(30, cat.dailyMinutes)
        assertEquals("sports_esports", cat.icon)
        assertEquals(mapOf("com.zeptolab.ctr.ads" to 15), cat.perAppLimitsMinutes)
        assertEquals(10, parsed.bonusMinutes["cat-games"])

        // Serialized JSON emits both packages/packageNames and icon/iconName
        val emittedJson = org.json.JSONObject(parsed.toJson())
        val emittedCat = emittedJson.getJSONArray("categories").getJSONObject(0)
        assertEquals(2, emittedCat.getJSONArray("packages").length())
        assertEquals(2, emittedCat.getJSONArray("packageNames").length())
        assertEquals("sports_esports", emittedCat.getString("icon"))
        assertEquals("sports_esports", emittedCat.getString("iconName"))
        assertEquals(15, emittedCat.getJSONObject("perAppLimitsMinutes").getInt("com.zeptolab.ctr.ads"))
    }

    @Test
    fun testPerAppCapLargerThanEffectivePoolAndResetDailyUsage() {
        val fakePrefs = FakeSharedPreferences()
        val manager = AppLimitsManager()
        val pkgA = "com.example.a"
        val pool = CategoryConfig(
            id = "pool",
            name = "Games",
            dailyMinutes = 30,
            packages = setOf(pkgA),
            perAppLimitsMinutes = mapOf(pkgA to 45) // individual cap > pool cap
        )
        manager.updateRules(AppRules(categories = listOf(pool)), fakePrefs)

        // Deduct 15m -> pool effective becomes 15m (< 45m app cap)
        manager.adjustGlobalTimeBankDelta(-15, fakePrefs)
        assertEquals(15, manager.getEffectiveCategoryLimitMinutes(pool))

        assertTrue(manager.onPackageChanged(pkgA, "App A") is AppInterceptionResult.Allowed)
        for (i in 1..899) {
            assertTrue(manager.onTick(isScreenInteractive = true) is AppInterceptionResult.None)
        }
        // 900th tick hits pool limit (15m) even though app cap is 45m
        assertTrue(manager.onTick(isScreenInteractive = true) is AppInterceptionResult.BlockedCategoryLimit)

        // Reset clears usage, bonus, and global delta
        manager.resetDailyUsageAndBonuses(fakePrefs)
        assertEquals(0L, manager.getCategoryUsageSeconds("pool"))
        assertEquals(0L, manager.getPackageUsageSeconds(pkgA))
        assertEquals(0, manager.getGlobalTimeBankDeltaMinutes())
        assertEquals(30, manager.getEffectiveCategoryLimitMinutes(pool))
    }

    @Test
    fun testComputeSyncedFamilyTimeDataClearsWhenLastCategoryDeleted() {
        val manager = AppLimitsManager()
        val pkgA = "com.example.a"
        val pool = CategoryConfig(
            id = "pool",
            name = "Games",
            dailyMinutes = 30,
            packages = setOf(pkgA),
            perAppLimitsMinutes = mapOf(pkgA to 15)
        )
        manager.updateRules(AppRules(categories = listOf(pool)))
        val populated = com.familylink.buddy.child.data.FamilyTimeRepository.computeSyncedFamilyTimeData(
            appLimitsManager = manager,
            clearWhenEmpty = true
        )
        assertEquals(30, populated.totalLimitMinutes)
        assertEquals(30, populated.totalRemainingMinutes)
        assertEquals(1, populated.appUsages.size)

        // Parent deletes the last category via /set_app_rules -> empty rules with clearWhenEmpty = true
        manager.updateRules(AppRules(categories = emptyList()))
        val cleared = com.familylink.buddy.child.data.FamilyTimeRepository.computeSyncedFamilyTimeData(
            appLimitsManager = manager,
            clearWhenEmpty = true,
            fallbackData = populated
        )
        assertEquals(0, cleared.totalLimitMinutes)
        assertEquals(0, cleared.totalRemainingMinutes)
        assertEquals(0, cleared.baseLimitMinutes)
        assertEquals(0, cleared.timeBankDeltaMinutes)
        assertTrue(cleared.appUsages.isEmpty())

        // With clearWhenEmpty = false (e.g. mock fallback mode), fallbackData is preserved
        val preserved = com.familylink.buddy.child.data.FamilyTimeRepository.computeSyncedFamilyTimeData(
            appLimitsManager = manager,
            clearWhenEmpty = false,
            fallbackData = populated
        )
        assertEquals(30, preserved.totalLimitMinutes)
    }

    @Test
    fun testUpdateRulesOnActiveForegroundBlacklistedAndLoweredLimits() {
        val prefs = FakeSharedPreferences()
        val manager = AppLimitsManager()
        val pkg = "com.roblox.client"
        val initialCat = CategoryConfig(
            id = "games",
            name = "Games",
            dailyMinutes = 30,
            packages = setOf(pkg),
            perAppLimitsMinutes = mapOf(pkg to 20)
        )
        manager.updateRules(AppRules(categories = listOf(initialCat)), prefs)
        assertTrue(manager.onPackageChanged(pkg, "Roblox") is AppInterceptionResult.Allowed)

        // Accumulate 10 minutes (600s)
        manager.setCategoryUsageSeconds("games", 600L)
        manager.setPackageUsageSeconds(pkg, 600L)

        // 1. Lower per-app cap to 5m (300s <= 600s) while foreground is active -> BlockedAppLimit
        val loweredAppCap = manager.updateRules(
            AppRules(categories = listOf(initialCat.copy(perAppLimitsMinutes = mapOf(pkg to 5)))),
            prefs
        )
        assertTrue(loweredAppCap is AppInterceptionResult.BlockedAppLimit)
        assertNull(manager.activeCategoryId)

        // 2. Lower category dailyMinutes to 5m (300s <= 600s) without per-app cap -> BlockedCategoryLimit
        val loweredCatCap = manager.updateRules(
            AppRules(categories = listOf(initialCat.copy(dailyMinutes = 5, perAppLimitsMinutes = emptyMap()))),
            prefs
        )
        assertTrue(loweredCatCap is AppInterceptionResult.BlockedCategoryLimit)
        assertNull(manager.activeCategoryId)

        // 3. Blacklist active foreground app -> BlockedBlacklist
        val blacklisted = manager.updateRules(
            AppRules(blacklistedPackages = setOf(pkg), categories = listOf(initialCat)),
            prefs
        )
        assertTrue(blacklisted is AppInterceptionResult.BlockedBlacklist)
        assertNull(manager.activeCategoryId)
    }

    @Test
    fun testBonusAndGlobalDeltaZeroNoOpAndNegativeDeltaBlocksActiveForeground() {
        val prefs = FakeSharedPreferences()
        val manager = AppLimitsManager()
        val pkg = "com.roblox.client"
        val cat = CategoryConfig(id = "games", name = "Games", dailyMinutes = 20, packages = setOf(pkg))
        manager.updateRules(AppRules(categories = listOf(cat)), prefs)
        assertTrue(manager.onPackageChanged(pkg, "Roblox") is AppInterceptionResult.Allowed)
        manager.setCategoryUsageSeconds("games", 600L) // 10 minutes used

        // Zero bonus and zero global delta are strict no-ops
        assertTrue(manager.addBonusMinutes("games", 0, prefs) is AppInterceptionResult.None)
        assertEquals(0, manager.getBonusMinutes("games"))
        assertTrue(manager.adjustGlobalTimeBankDelta(0, prefs) is AppInterceptionResult.None)
        assertEquals(0, manager.getGlobalTimeBankDeltaMinutes())
        assertEquals("games", manager.activeCategoryId)

        // Negative category bonus (-10m) lowers effective limit to 10m == 600s used -> BlockedCategoryLimit
        val catNegRes = manager.addBonusMinutes("games", -10, prefs)
        assertTrue(catNegRes is AppInterceptionResult.BlockedCategoryLimit)
        assertNull(manager.activeCategoryId)

        // Restore with +10m bonus -> allowed again (effective 20m > 10m used)
        assertTrue(manager.addBonusMinutes("games", 10, prefs) is AppInterceptionResult.Allowed)
        assertEquals("games", manager.activeCategoryId)

        // Negative global Time Bank delta (-10m) lowers effective limit to 10m == 600s used -> BlockedCategoryLimit
        val globalNegRes = manager.adjustGlobalTimeBankDelta(-10, prefs)
        assertTrue(globalNegRes is AppInterceptionResult.BlockedCategoryLimit)
        assertNull(manager.activeCategoryId)
    }

    @Test
    fun testBlankAppNameZeroDailyMinutesNegativeClampingAndDefensiveGetters() {
        val manager = AppLimitsManager()
        val pkg = "com.example.zero"
        val zeroCat = CategoryConfig(id = "zero", name = "Zero", dailyMinutes = 0, packages = setOf(pkg))
        manager.updateRules(AppRules(categories = listOf(zeroCat)))

        // Blank appName falls back to packageName; dailyMinutes == 0 blocks immediately
        val res = manager.onPackageChanged(pkg, "   ")
        assertEquals(pkg, manager.activeAppName)
        assertTrue(res is AppInterceptionResult.BlockedCategoryLimit)
        assertTrue(manager.onTick(isScreenInteractive = true) is AppInterceptionResult.None)

        // dailyMinutes == 0 with +1m bonus allows 60s then blocks on tick 60
        manager.addBonusMinutes("zero", 1)
        assertEquals("zero", manager.activeCategoryId)
        for (i in 1..59) {
            assertTrue(manager.onTick(isScreenInteractive = true) is AppInterceptionResult.None)
        }
        assertTrue(manager.onTick(isScreenInteractive = true) is AppInterceptionResult.BlockedCategoryLimit)

        // Negative usage setters clamp to 0
        manager.setCategoryUsageSeconds("zero", -42L)
        manager.setPackageUsageSeconds(pkg, -99L)
        assertEquals(0L, manager.getCategoryUsageSeconds("zero"))
        assertEquals(0L, manager.getPackageUsageSeconds(pkg))

        // Defensive map getters return independent snapshots
        manager.setCategoryUsageSeconds("zero", 15L)
        manager.setPackageUsageSeconds(pkg, 15L)
        val catSnapshot = manager.getAllCategoryUsageSeconds()
        val pkgSnapshot = manager.getAllPerAppUsageSeconds()
        val bonusSnapshot = manager.getAllBonusMinutes()

        manager.setCategoryUsageSeconds("zero", 99L)
        manager.setPackageUsageSeconds(pkg, 99L)
        manager.addBonusMinutes("zero", 5)

        assertEquals(15L, catSnapshot["zero"])
        assertEquals(15L, pkgSnapshot[pkg])
        assertEquals(1, bonusSnapshot["zero"])
    }

    @Test
    fun testLoadFromPreferencesDayRolloverAndCorruptJson() {
        val prefs = FakeSharedPreferences()
        var currentDate = "2026-12-12"
        val rules = AppRules(
            blacklistedPackages = setOf("com.blocked"),
            categories = listOf(CategoryConfig(id = "games", name = "Games", dailyMinutes = 30, packages = setOf("com.game")))
        )

        // Populate prefs for yesterday with corrupt usage/bonus JSON
        prefs.edit()
            .putString("key_rules_json", rules.toJson())
            .putString("key_last_date", "2026-12-12")
            .putString("key_category_usage", "{corrupt json")
            .putString("key_package_usage", "not json")
            .putString("key_bonus_minutes", "{bad")
            .putInt("key_global_time_bank_delta", 12)
            .apply()

        // Same day load tolerates corrupt JSON maps safely
        val sameDayManager = AppLimitsManager(currentDateProvider = { currentDate })
        sameDayManager.loadFromPreferences(prefs)
        assertEquals(setOf("com.blocked"), sameDayManager.getRules().blacklistedPackages)
        assertTrue(sameDayManager.getAllCategoryUsageSeconds().isEmpty())
        assertTrue(sameDayManager.getAllPerAppUsageSeconds().isEmpty())
        assertTrue(sameDayManager.getAllBonusMinutes().isEmpty())
        assertEquals(12, sameDayManager.getGlobalTimeBankDeltaMinutes())

        // Rollover day load resets usage, bonus, and global delta and persists new date
        sameDayManager.setCategoryUsageSeconds("games", 100L)
        sameDayManager.setPackageUsageSeconds("com.game", 100L)
        sameDayManager.addBonusMinutes("games", 5, prefs)
        currentDate = "2026-12-13"

        val nextDayManager = AppLimitsManager(currentDateProvider = { currentDate })
        nextDayManager.loadFromPreferences(prefs)
        assertEquals(setOf("com.blocked"), nextDayManager.getRules().blacklistedPackages)
        assertEquals(0L, nextDayManager.getCategoryUsageSeconds("games"))
        assertEquals(0L, nextDayManager.getPackageUsageSeconds("com.game"))
        assertEquals(0, nextDayManager.getBonusMinutes("games"))
        assertEquals(0, nextDayManager.getGlobalTimeBankDeltaMinutes())
        assertEquals("2026-12-13", prefs.getString("key_last_date", null))
    }

    @Test
    fun testCategoryConfigAndAppRulesEdgeParsing() {
        // CategoryConfig.fromMap edge cases
        val fromMap = CategoryConfig.fromMap(
            mapOf(
                "id" to "cat_1",
                "dailyLimitMinutes" to 25,
                "packages" to listOf("com.a", "", "   ", null),
                "packageNames" to listOf("com.b", " "),
                "icon" to "   ",
                "iconName" to "",
                "perAppLimitsMinutes" to mapOf("com.a" to 0, "com.b" to -5, "com.c" to 12)
            )
        )
        assertEquals("cat_1", fromMap.id)
        assertEquals("cat_1", fromMap.name) // fallback to id
        assertEquals(25, fromMap.dailyMinutes)
        assertEquals(setOf("com.a", "com.b"), fromMap.packages)
        assertNull(fromMap.icon)
        assertEquals(mapOf("com.c" to 12), fromMap.perAppLimitsMinutes)

        // CategoryConfig.fromJsonObject edge cases
        val jsonObj = org.json.JSONObject(
            """
            {
              "id": "cat_2",
              "dailyMinutes": 40,
              "packages": ["com.x", "   "],
              "packageNames": ["com.y", ""],
              "icon": null,
              "iconName": "star",
              "perAppLimitsMinutes": {"com.x": 0, "com.y": -3, "com.z": 10}
            }
            """.trimIndent()
        )
        val fromJson = CategoryConfig.fromJsonObject(jsonObj)
        assertEquals("cat_2", fromJson.id)
        assertEquals("cat_2", fromJson.name)
        assertEquals(40, fromJson.dailyMinutes)
        assertEquals(setOf("com.x", "com.y"), fromJson.packages)
        assertEquals("star", fromJson.icon) // null "icon" falls back to "iconName"
        assertEquals(mapOf("com.z" to 10), fromJson.perAppLimitsMinutes)

        val blankIcons = CategoryConfig.fromJsonObject(
            org.json.JSONObject().put("id", "cat_blank").put("icon", "  ").put("iconName", "")
        )
        assertNull(blankIcons.icon)

        val iconNameOnly = CategoryConfig.fromJsonObject(
            org.json.JSONObject().put("id", "cat_3").put("iconName", "videogame_asset")
        )
        assertEquals("videogame_asset", iconNameOnly.icon)

        // AppRules.fromJson blank & invalid
        assertEquals(AppRules(), AppRules.fromJson(""))
        assertEquals(AppRules(), AppRules.fromJson("   "))
        assertEquals(AppRules(), AppRules.fromJson("{not valid json"))

        // AppRules.fromMap per-category bonusMinutes fallback when top-level bonusMinutes is absent
        val rulesFromMapFallback = AppRules.fromMap(
            mapOf(
                "categories" to listOf(
                    mapOf("id" to "games", "name" to "Games", "dailyMinutes" to 30, "bonusMinutes" to 15),
                    mapOf("id" to "video", "name" to "Video", "dailyMinutes" to 20, "bonusMinutes" to "5")
                )
            )
        )
        assertEquals(mapOf("games" to 15, "video" to 5), rulesFromMapFallback.bonusMinutes)
    }

    @Test
    fun testCategoryTimeWindowSameDayOvernightDisabledAndEqualBoundaries() {
        // 1. Disabled window allows all minutes of day
        val disabledCat = CategoryConfig(
            id = "games",
            name = "Spiele",
            dailyMinutes = 30,
            timeWindowEnabled = false,
            allowedStartHour = 15,
            allowedStartMinute = 0,
            allowedEndHour = 19,
            allowedEndMinute = 0
        )
        assertTrue(disabledCat.isWithinAllowedTimeWindow(0))
        assertTrue(disabledCat.isWithinAllowedTimeWindow(14 * 60 + 59))
        assertTrue(disabledCat.isWithinAllowedTimeWindow(19 * 60))

        // 2. Same-day window 15:00 - 19:00 -> half-open [900, 1140)
        val sameDayCat = disabledCat.copy(timeWindowEnabled = true)
        assertEquals("15:00 \u2013 19:00", sameDayCat.formatAllowedTimeWindow())
        assertFalse(sameDayCat.isWithinAllowedTimeWindow(14 * 60 + 59)) // 14:59
        assertTrue(sameDayCat.isWithinAllowedTimeWindow(15 * 60))       // 15:00
        assertTrue(sameDayCat.isWithinAllowedTimeWindow(18 * 60 + 59))  // 18:59
        assertFalse(sameDayCat.isWithinAllowedTimeWindow(19 * 60))      // 19:00

        // 3. Overnight window 18:00 - 08:00
        val overnightCat = CategoryConfig(
            id = "games",
            name = "Spiele",
            dailyMinutes = 30,
            timeWindowEnabled = true,
            allowedStartHour = 18,
            allowedStartMinute = 0,
            allowedEndHour = 8,
            allowedEndMinute = 0
        )
        assertEquals("18:00 \u2013 08:00", overnightCat.formatAllowedTimeWindow())
        assertFalse(overnightCat.isWithinAllowedTimeWindow(17 * 60 + 59)) // 17:59
        assertTrue(overnightCat.isWithinAllowedTimeWindow(18 * 60))       // 18:00
        assertTrue(overnightCat.isWithinAllowedTimeWindow(23 * 60 + 59))  // 23:59
        assertTrue(overnightCat.isWithinAllowedTimeWindow(0))             // 00:00
        assertTrue(overnightCat.isWithinAllowedTimeWindow(7 * 60 + 59))   // 07:59
        assertFalse(overnightCat.isWithinAllowedTimeWindow(8 * 60))       // 08:00
        assertFalse(overnightCat.isWithinAllowedTimeWindow(12 * 60))      // 12:00

        // 4. Equal start and end (15:00 - 15:00) treats window as unrestricted
        val equalWindowCat = sameDayCat.copy(allowedEndHour = 15, allowedEndMinute = 0)
        assertTrue(equalWindowCat.isWithinAllowedTimeWindow(0))
        assertTrue(equalWindowCat.isWithinAllowedTimeWindow(15 * 60))
        assertTrue(equalWindowCat.isWithinAllowedTimeWindow(23 * 60 + 59))
    }

    @Test
    fun testCategoryTimeWindowSerializationAndLegacyDefaults() {
        val configured = CategoryConfig(
            id = "games",
            name = "Spiele",
            dailyMinutes = 45,
            packages = setOf("com.roblox.client"),
            timeWindowEnabled = true,
            allowedStartHour = 14,
            allowedStartMinute = 30,
            allowedEndHour = 18,
            allowedEndMinute = 15
        )
        val rules = AppRules(categories = listOf(configured))

        val fromJson = AppRules.fromJson(rules.toJson())
        assertEquals(1, fromJson.categories.size)
        assertEquals(configured, fromJson.categories[0])

        val fromMap = AppRules.fromMap(rules.toMap())
        assertEquals(1, fromMap.categories.size)
        assertEquals(configured, fromMap.categories[0])

        // Legacy JSON missing time window keys defaults to false, 15:00 - 19:00
        val legacyJson = """
            {
              "blacklistedPackages": [],
              "categories": [
                {
                  "id": "games",
                  "name": "Spiele",
                  "dailyMinutes": 45,
                  "packages": ["com.roblox.client"]
                }
              ]
            }
        """.trimIndent()
        val legacyCat = AppRules.fromJson(legacyJson).categories[0]
        assertFalse(legacyCat.timeWindowEnabled)
        assertEquals(15, legacyCat.allowedStartHour)
        assertEquals(0, legacyCat.allowedStartMinute)
        assertEquals(19, legacyCat.allowedEndHour)
        assertEquals(0, legacyCat.allowedEndMinute)

        // Clamping out-of-range hour/minute values on parse
        val clamped = CategoryConfig.fromMap(
            mapOf(
                "id" to "games",
                "name" to "Spiele",
                "dailyMinutes" to 30,
                "timeWindowEnabled" to true,
                "allowedStartHour" to -3,
                "allowedStartMinute" to 75,
                "allowedEndHour" to 29,
                "allowedEndMinute" to -10
            )
        )
        assertEquals(0, clamped.allowedStartHour)
        assertEquals(59, clamped.allowedStartMinute)
        assertEquals(23, clamped.allowedEndHour)
        assertEquals(0, clamped.allowedEndMinute)
    }

    @Test
    fun testTimeWindowEnforcementPriorityMidPlayKickoutAndBonusDoesNotBypass() {
        var nowMinutes = 14 * 60 + 59 // 14:59
        val manager = AppLimitsManager(
            currentDateProvider = { "2026-12-14" },
            currentMinutesOfDayProvider = { nowMinutes }
        )
        val gamesCat = CategoryConfig(
            id = "games",
            name = "Spiele",
            dailyMinutes = 30,
            packages = setOf("com.roblox.client"),
            perAppLimitsMinutes = mapOf("com.roblox.client" to 10),
            timeWindowEnabled = true,
            allowedStartHour = 15,
            allowedStartMinute = 0,
            allowedEndHour = 19,
            allowedEndMinute = 0
        )
        manager.updateRules(AppRules(categories = listOf(gamesCat)))
        // Pre-exhaust per-app & category limits to verify outside-window takes priority
        manager.setPackageUsageSeconds("com.roblox.client", 600L)
        manager.setCategoryUsageSeconds("games", 1800L)

        // 1. At 14:59 -> BlockedOutsideTimeWindow takes priority over app/category limits
        val beforeWindow = manager.onPackageChanged("com.roblox.client", "Roblox")
        assertTrue(beforeWindow is AppInterceptionResult.BlockedOutsideTimeWindow)
        val blockedBefore = beforeWindow as AppInterceptionResult.BlockedOutsideTimeWindow
        assertEquals("games", blockedBefore.categoryId)
        assertEquals("Spiele", blockedBefore.categoryName)
        assertEquals("15:00 \u2013 19:00", blockedBefore.allowedWindow)
        assertEquals("Spiele ist nur von 15:00 \u2013 19:00 erlaubt", blockedBefore.message)
        assertNull(manager.activeCategoryId)

        // 2. Granting bonus minutes or Time Bank delta while outside window does NOT bypass
        val bonusRes = manager.addBonusMinutes("games", 30)
        assertTrue(bonusRes is AppInterceptionResult.BlockedOutsideTimeWindow)
        val bankRes = manager.adjustGlobalTimeBankDelta(15)
        assertTrue(bankRes is AppInterceptionResult.BlockedOutsideTimeWindow)
        assertNull(manager.activeCategoryId)

        // 3. Reset usage and advance clock to 18:59 -> app opens and ticks normally
        manager.setPackageUsageSeconds("com.roblox.client", 0L)
        manager.setCategoryUsageSeconds("games", 0L)
        nowMinutes = 18 * 60 + 59
        assertTrue(manager.onPackageChanged("com.roblox.client", "Roblox") is AppInterceptionResult.Allowed)
        assertEquals("games", manager.activeCategoryId)
        assertEquals(AppInterceptionResult.None, manager.onTick(isScreenInteractive = true))
        assertEquals(1L, manager.getCategoryUsageSeconds("games"))
        assertEquals(1L, manager.getPackageUsageSeconds("com.roblox.client"))

        // 4. Mid-play crosses 19:00 -> onTick immediately returns BlockedOutsideTimeWindow without adding seconds
        nowMinutes = 19 * 60
        val midPlayKickout = manager.onTick(isScreenInteractive = true)
        assertTrue(midPlayKickout is AppInterceptionResult.BlockedOutsideTimeWindow)
        assertNull(manager.activeCategoryId)
        assertEquals(1L, manager.getCategoryUsageSeconds("games"))
        assertEquals(1L, manager.getPackageUsageSeconds("com.roblox.client"))
    }

    @Test
    fun testCategoryConfigDailyLimitsByDayJsonAndMapRoundTripAndValidation() {
        val original = CategoryConfig(
            id = "cat-games",
            name = "Games",
            dailyMinutes = 30,
            packages = setOf("com.example.game"),
            icon = "sports_esports",
            perAppLimitsMinutes = mapOf("com.example.game" to 15),
            timeWindowEnabled = true,
            allowedStartHour = 14,
            allowedStartMinute = 30,
            allowedEndHour = 19,
            allowedEndMinute = 0,
            dailyLimitsByDay = mapOf(
                1 to 30,
                2 to 30,
                3 to 0,
                4 to 30,
                5 to 45,
                6 to 60,
                7 to 60
            )
        )

        // JSON round-trip (preserving v1.2.5 time window fields alongside dailyLimitsByDay)
        val jsonObj = original.toJsonObject()
        val emittedByDay = jsonObj.getJSONObject("dailyLimitsByDay")
        assertEquals(30, emittedByDay.getInt("1"))
        assertEquals(0, emittedByDay.getInt("3"))
        assertEquals(60, emittedByDay.getInt("6"))
        assertEquals(60, emittedByDay.getInt("7"))
        assertTrue(jsonObj.getBoolean("timeWindowEnabled"))
        assertEquals(14, jsonObj.getInt("allowedStartHour"))
        assertEquals(30, jsonObj.getInt("allowedStartMinute"))

        val parsedFromJson = CategoryConfig.fromJsonObject(jsonObj)
        assertEquals(original, parsedFromJson)
        assertEquals(0, parsedFromJson.limitMinutesForDay(3))
        assertEquals(60, parsedFromJson.limitMinutesForDay(6))

        // Map round-trip
        val map = original.toMap()
        val parsedFromMap = CategoryConfig.fromMap(map)
        assertEquals(original, parsedFromMap)

        // Validation: invalid keys, negative values, non-numeric values ignored; >1440 clamped to 1440
        val dirtyJson = org.json.JSONObject(
            """
            {
              "id": "cat-dirty",
              "name": "Dirty",
              "dailyMinutes": 25,
              "packages": ["com.example.a"],
              "dailyLimitsByDay": {
                "0": 30,
                "1": 0,
                "2": -15,
                "3": "abc",
                "4": true,
                "5": null,
                "6": 2000,
                "7": 90,
                "8": 60,
                "foo": 45
              }
            }
            """.trimIndent()
        )
        val sanitizedJsonCat = CategoryConfig.fromJsonObject(dirtyJson)
        assertEquals(mapOf(1 to 0, 6 to 1440, 7 to 90), sanitizedJsonCat.dailyLimitsByDay)
        assertEquals(0, sanitizedJsonCat.limitMinutesForDay(1))
        assertEquals(25, sanitizedJsonCat.limitMinutesForDay(2)) // fallback because -15 ignored
        assertEquals(1440, sanitizedJsonCat.limitMinutesForDay(6))
        assertEquals(90, sanitizedJsonCat.limitMinutesForDay(7))

        // Same validation via fromMap (accepts Int keys, guards Double/Float isFinite(), clamps >1440 & Long)
        val dirtyMap: Map<String, Any?> = mapOf(
            "id" to "cat-dirty-map",
            "name" to "Dirty Map",
            "dailyMinutes" to 0,
            "dailyLimitsByDay" to mapOf(
                0 to 30,
                1 to 0,
                "2" to -5,
                "3" to Double.NaN,
                "4" to Double.POSITIVE_INFINITY,
                "5" to Float.NEGATIVE_INFINITY,
                "6" to 1800,
                "7" to Long.MAX_VALUE,
                "8" to 40,
                "bar" to 20
            )
        )
        val sanitizedMapCat = CategoryConfig.fromMap(dirtyMap)
        assertEquals(0, sanitizedMapCat.dailyMinutes)
        assertEquals(mapOf(1 to 0, 6 to 1440, 7 to 1440), sanitizedMapCat.dailyLimitsByDay)

        // sanitizeDailyLimitsByDay companion helper
        val sanitizedDirect = CategoryConfig.sanitizeDailyLimitsByDay(
            mapOf(0 to 10, 1 to 0, 2 to -5, 6 to 2000, 7 to 90, 8 to 15)
        )
        assertEquals(mapOf(1 to 0, 6 to 1440, 7 to 90), sanitizedDirect)

        // Backward compatibility when dailyLimitsByDay is omitted
        val legacyJson = org.json.JSONObject(
            """{"id":"legacy","name":"Legacy","dailyMinutes":40,"packages":["com.legacy"]}"""
        )
        val legacyCat = CategoryConfig.fromJsonObject(legacyJson)
        assertTrue(legacyCat.dailyLimitsByDay.isEmpty())
        for (day in 1..7) {
            assertEquals(40, legacyCat.limitMinutesForDay(day))
        }

        // Direct Kotlin construction clamping parity with Flutter (.clamp(0, 1440))
        val outOfRangeCat = CategoryConfig(
            id = "clamped",
            name = "Clamped",
            dailyMinutes = 2000,
            dailyLimitsByDay = mapOf(1 to -10, 2 to 5000)
        )
        assertEquals(0, outOfRangeCat.limitMinutesForDay(1))
        assertEquals(1440, outOfRangeCat.limitMinutesForDay(2))
        assertEquals(1440, outOfRangeCat.limitMinutesForDay(3)) // fallback dailyMinutes=2000 clamped to 1440

        val negativeFallbackCat = CategoryConfig(
            id = "neg-fallback",
            name = "Negative Fallback",
            dailyMinutes = -25
        )
        assertEquals(0, negativeFallbackCat.limitMinutesForDay(4))
    }

    @Test
    fun testPerDayLimitsWeekdayVsWeekendEnforcement() {
        var currentDayOfWeek = 1 // Monday
        val manager = AppLimitsManager(currentDayOfWeekProvider = { currentDayOfWeek })
        val games = CategoryConfig(
            id = "games",
            name = "Games",
            dailyMinutes = 30,
            packages = setOf("com.example.game"),
            dailyLimitsByDay = mapOf(
                1 to 30, 2 to 30, 3 to 30, 4 to 30, 5 to 30,
                6 to 60, 7 to 60
            )
        )
        manager.updateRules(AppRules(categories = listOf(games)))

        // Monday (30 min = 1800s)
        assertEquals(30, manager.getBaseDailyLimitMinutes(games))
        assertEquals(30, manager.getEffectiveCategoryLimitMinutes(games))
        manager.setCategoryUsageSeconds("games", 1799L)
        assertTrue(manager.onPackageChanged("com.example.game", "Game") is AppInterceptionResult.Allowed)
        assertTrue(manager.onTick(isScreenInteractive = true) is AppInterceptionResult.BlockedCategoryLimit)

        // Saturday (60 min = 3600s)
        currentDayOfWeek = 6
        assertEquals(60, manager.getBaseDailyLimitMinutes(games))
        assertEquals(60, manager.getEffectiveCategoryLimitMinutes(games))
        // 1800s used is still under 3600s on Saturday -> Allowed
        assertTrue(manager.onPackageChanged("com.example.game", "Game") is AppInterceptionResult.Allowed)
        manager.setCategoryUsageSeconds("games", 3599L)
        assertTrue(manager.onTick(isScreenInteractive = true) is AppInterceptionResult.BlockedCategoryLimit)

        // Sunday (60 min) via setDayOfWeekProvider
        manager.setDayOfWeekProvider { 7 }
        assertEquals(7, manager.getCurrentIsoDayOfWeek())
        assertEquals(60, manager.getBaseDailyLimitMinutes(games))
    }

    @Test
    fun testZeroMinuteDayImmediateBlockAndBonusOrTimeBankUnblock() {
        // 1. Unblock via category bonus minutes
        val bonusManager = AppLimitsManager(currentDayOfWeekProvider = { 3 }) // Wednesday
        val games = CategoryConfig(
            id = "games",
            name = "Games",
            dailyMinutes = 30,
            packages = setOf("com.example.game"),
            dailyLimitsByDay = mapOf(3 to 0)
        )
        bonusManager.updateRules(AppRules(categories = listOf(games)))

        assertEquals(0, bonusManager.getBaseDailyLimitMinutes(games))
        assertEquals(0, bonusManager.getEffectiveCategoryLimitMinutes(games))

        // Immediate block at 0s usage
        val blocked = bonusManager.onPackageChanged("com.example.game", "Game")
        assertTrue(blocked is AppInterceptionResult.BlockedCategoryLimit)
        assertNull(bonusManager.activeCategoryId)

        // Parent grants +15 bonus minutes -> unblocked!
        val afterBonus = bonusManager.addBonusMinutes("games", 15)
        assertTrue(afterBonus is AppInterceptionResult.Allowed)
        assertEquals(15, bonusManager.getEffectiveCategoryLimitMinutes(games))

        for (i in 1..899) {
            assertTrue(bonusManager.onTick(isScreenInteractive = true) is AppInterceptionResult.None)
        }
        assertTrue(bonusManager.onTick(isScreenInteractive = true) is AppInterceptionResult.BlockedCategoryLimit)

        // 2. Unblock via global Time Bank positive delta
        val timeBankManager = AppLimitsManager(currentDayOfWeekProvider = { 3 })
        timeBankManager.updateRules(AppRules(categories = listOf(games)))
        assertTrue(timeBankManager.onPackageChanged("com.example.game", "Game") is AppInterceptionResult.BlockedCategoryLimit)

        val afterTimeBank = timeBankManager.adjustGlobalTimeBankDelta(10)
        assertTrue(afterTimeBank is AppInterceptionResult.Allowed)
        assertEquals(10, timeBankManager.getEffectiveCategoryLimitMinutes(games))
    }

    @Test
    fun testMidnightRolloverFromFridayToSaturdayUpdatesPerDayLimit() {
        // Verify ISO weekday parsing directly
        assertEquals(5, AppLimitsManager.resolveIsoDayOfWeek("2026-03-06")) // Friday
        assertEquals(6, AppLimitsManager.resolveIsoDayOfWeek("2026-03-07")) // Saturday
        assertEquals(7, AppLimitsManager.resolveIsoDayOfWeek("2026-03-08")) // Sunday
        assertEquals(1, AppLimitsManager.resolveIsoDayOfWeek("2026-03-09")) // Monday
        // Invalid date strings safely fall back into 1..7 without throwing
        assertTrue(AppLimitsManager.resolveIsoDayOfWeek("not-a-date") in 1..7)
        assertTrue(AppLimitsManager.resolveIsoDayOfWeek("2026-02-30") in 1..7)
        assertTrue(AppLimitsManager.resolveIsoDayOfWeek("2026-03-06extra") in 1..7)

        var testDate = "2026-03-06" // Friday
        val manager = AppLimitsManager(currentDateProvider = { testDate })
        val games = CategoryConfig(
            id = "games",
            name = "Games",
            dailyMinutes = 30,
            packages = setOf("com.example.game"),
            dailyLimitsByDay = mapOf(
                1 to 30, 2 to 30, 3 to 30, 4 to 30, 5 to 30,
                6 to 60, 7 to 60
            )
        )
        manager.updateRules(AppRules(categories = listOf(games)))

        // Friday: 30m limit exhausted
        assertEquals(30, manager.getBaseDailyLimitMinutes(games))
        manager.setCategoryUsageSeconds("games", 1800L)
        assertTrue(manager.onPackageChanged("com.example.game", "Game") is AppInterceptionResult.BlockedCategoryLimit)

        // Midnight rollover to Saturday 2026-03-07 -> usage resets and 60m Saturday limit applies
        testDate = "2026-03-07"
        assertTrue(manager.checkMidnightReset())
        assertEquals(0L, manager.getCategoryUsageSeconds("games"))
        assertEquals(60, manager.getBaseDailyLimitMinutes(games))
        assertEquals(60, manager.getEffectiveCategoryLimitMinutes(games))

        assertTrue(manager.onPackageChanged("com.example.game", "Game") is AppInterceptionResult.Allowed)
        // Playing 35 minutes (2100s) is allowed on Saturday (exceeds Friday's 30m, below Saturday's 60m)
        manager.setCategoryUsageSeconds("games", 2100L)
        assertTrue(manager.onPackageChanged("com.example.game", "Game") is AppInterceptionResult.Allowed)
        // Reaches 60m (3600s) -> blocked
        manager.setCategoryUsageSeconds("games", 3599L)
        assertTrue(manager.onTick(isScreenInteractive = true) is AppInterceptionResult.BlockedCategoryLimit)
    }

    @Test
    fun testComputeSyncedFamilyTimeDataUsesTodayPerDayLimit() {
        var testDate = "2026-03-07" // Saturday (ISO 6)
        val manager = AppLimitsManager(currentDateProvider = { testDate })
        val games = CategoryConfig(
            id = "games",
            name = "Games",
            dailyMinutes = 30,
            packages = setOf("com.example.game"),
            dailyLimitsByDay = mapOf(
                1 to 30, 2 to 30, 3 to 0, 4 to 30, 5 to 30,
                6 to 60, 7 to 60
            )
        )
        manager.updateRules(AppRules(categories = listOf(games)))

        // Saturday without bonus: baseLimit=60, effective=60, delta=0 (NOT +30!)
        val satSynced = com.familylink.buddy.child.data.FamilyTimeRepository.computeSyncedFamilyTimeData(
            appLimitsManager = manager
        )
        assertEquals(60, satSynced.baseLimitMinutes)
        assertEquals(60, satSynced.totalLimitMinutes)
        assertEquals(60, satSynced.totalRemainingMinutes)
        assertEquals(0, satSynced.timeBankDeltaMinutes)

        // Add +15 bonus and 10m usage -> base=60, effective=75, remaining=65, delta=15
        manager.addBonusMinutes("games", 15)
        manager.setCategoryUsageSeconds("games", 600L)
        val satWithBonus = com.familylink.buddy.child.data.FamilyTimeRepository.computeSyncedFamilyTimeData(
            appLimitsManager = manager
        )
        assertEquals(60, satWithBonus.baseLimitMinutes)
        assertEquals(75, satWithBonus.totalLimitMinutes)
        assertEquals(65, satWithBonus.totalRemainingMinutes)
        assertEquals(15, satWithBonus.timeBankDeltaMinutes)

        // Roll over to Wednesday 2026-03-11 (ISO 3 -> 0m day) with +10 global Time Bank delta
        testDate = "2026-03-11"
        manager.adjustGlobalTimeBankDelta(10)
        val wedSynced = com.familylink.buddy.child.data.FamilyTimeRepository.computeSyncedFamilyTimeData(
            appLimitsManager = manager
        )
        assertEquals(0, wedSynced.baseLimitMinutes)
        assertEquals(10, wedSynced.totalLimitMinutes)
        assertEquals(10, wedSynced.totalRemainingMinutes)
        assertEquals(10, wedSynced.timeBankDeltaMinutes)
    }

    @Test
    fun testPerDayLimitsInteractHarmoniouslyWithAllowedTimeWindow() {
        var testDate = "2026-03-11" // Wednesday (ISO 3 -> 0m day)
        var nowMinutes = 14 * 60 // 14:00 (outside 15:00-19:00)
        val manager = AppLimitsManager(
            currentDateProvider = { testDate },
            currentMinutesOfDayProvider = { nowMinutes }
        )
        val games = CategoryConfig(
            id = "games",
            name = "Spiele",
            dailyMinutes = 30,
            packages = setOf("com.example.game"),
            timeWindowEnabled = true,
            allowedStartHour = 15,
            allowedStartMinute = 0,
            allowedEndHour = 19,
            allowedEndMinute = 0,
            dailyLimitsByDay = mapOf(3 to 0, 6 to 60)
        )
        manager.updateRules(AppRules(categories = listOf(games)))

        // 1. Outside time window on 0-minute day -> BlockedOutsideTimeWindow takes priority
        assertTrue(manager.onPackageChanged("com.example.game", "Game") is AppInterceptionResult.BlockedOutsideTimeWindow)

        // 2. Inside time window (16:00) on 0-minute day -> BlockedCategoryLimit
        nowMinutes = 16 * 60
        assertTrue(manager.onPackageChanged("com.example.game", "Game") is AppInterceptionResult.BlockedCategoryLimit)

        // 3. Bonus minutes unblock on 0-minute day while inside window
        assertTrue(manager.addBonusMinutes("games", 15) is AppInterceptionResult.Allowed)

        // 4. Leaving time window (19:00) immediately blocks even with bonus minutes remaining
        nowMinutes = 19 * 60
        assertTrue(manager.onTick(isScreenInteractive = true) is AppInterceptionResult.BlockedOutsideTimeWindow)

        // 5. Roll over to Saturday (60m) at 16:00 -> allowed up to 60m
        testDate = "2026-03-14" // Saturday (ISO 6)
        nowMinutes = 16 * 60
        assertTrue(manager.checkMidnightReset())
        assertEquals(60, manager.getBaseDailyLimitMinutes(games))
        assertTrue(manager.onPackageChanged("com.example.game", "Game") is AppInterceptionResult.Allowed)
    }

    @Test
    fun testPauseModeStateJsonSummaryAndCountdownFormatting() {
        val start = 1735123456000L
        val end = start + 30 * 60_000L // 30 min = 1800s
        val state = PauseModeState(
            isActive = true,
            label = "  Dinner  ",
            preset = "DINNER",
            startsAtMillis = start,
            endsAtMillis = end,
            allowLearningApps = false
        )

        assertTrue(state.isCurrentlyActive(start))
        assertEquals(1800L, state.remainingSeconds(start))
        assertEquals(1800L, state.remainingSeconds(start + 1L)) // ceil rounding: 1799.999s -> 1800s
        assertEquals(1799L, state.remainingSeconds(start + 1000L))
        assertEquals("30:00", PauseModeState.formatCountdown(1800L))
        assertEquals("1:05:09", PauseModeState.formatCountdown(3909L))

        val json = state.toJsonObject(start)
        assertTrue(json.getBoolean("isActive"))
        assertEquals("Dinner", json.getString("label"))
        assertEquals("dinner", json.getString("preset"))
        assertEquals(start, json.getLong("startsAtMillis"))
        assertEquals(end, json.getLong("endsAtMillis"))
        assertEquals(1800L, json.getLong("remainingSeconds"))
        assertFalse(json.getBoolean("allowLearningApps"))

        val summary = JSONObject()
        state.appendSummaryTo(summary, start + 60_000L)
        assertTrue(summary.getBoolean("pauseActive"))
        assertEquals("Dinner", summary.getString("pauseLabel"))
        assertEquals("dinner", summary.getString("pausePreset"))
        assertEquals(end, summary.getLong("pauseEndsAtMillis"))
        assertEquals(1740L, summary.getLong("pauseRemainingSeconds"))
        assertFalse(summary.getBoolean("pauseAllowLearning"))

        // Once clock reaches endsAtMillis, both JSON and summary report inactive
        assertFalse(state.isCurrentlyActive(end))
        assertEquals(0L, state.remainingSeconds(end))
        val expiredJson = state.toJsonObject(end)
        assertFalse(expiredJson.getBoolean("isActive"))
        assertEquals("", expiredJson.getString("label"))
        assertEquals("custom", expiredJson.getString("preset"))
        assertEquals(0L, expiredJson.getLong("remainingSeconds"))

        val expiredSummary = JSONObject()
        state.appendSummaryTo(expiredSummary, end + 5000L)
        assertFalse(expiredSummary.getBoolean("pauseActive"))
        assertEquals("", expiredSummary.getString("pauseLabel"))
        assertEquals("custom", expiredSummary.getString("pausePreset"))
        assertEquals(0L, expiredSummary.getLong("pauseEndsAtMillis"))
        assertEquals(0L, expiredSummary.getLong("pauseRemainingSeconds"))
        assertFalse(expiredSummary.getBoolean("pauseAllowLearning"))
    }

    @Test
    fun testPauseModeActivationPersistenceExpiryAndClear() {
        var now = 1_735_123_456_000L
        val prefs = FakeSharedPreferences()
        val manager = AppLimitsManager(currentDateProvider = { "2026-12-25" })
        manager.setTimeMillisProvider { now }

        val longLabel = "A".repeat(80)
        val activated = manager.activatePauseMode(
            durationMinutes = 999, // clamped to 720
            label = "  $longLabel  ",
            preset = "dinner",
            allowLearningApps = false,
            prefs = prefs
        )
        assertTrue(activated.isActive)
        assertEquals(60, activated.label.length)
        assertEquals("dinner", activated.preset)
        assertEquals(now, activated.startsAtMillis)
        assertEquals(now + 720 * 60_000L, activated.endsAtMillis)
        assertFalse(activated.allowLearningApps)

        // Restore into a fresh manager from SharedPreferences
        val restored = AppLimitsManager(currentDateProvider = { "2026-12-25" })
        restored.setTimeMillisProvider { now + 60_000L }
        restored.loadFromPreferences(prefs)
        val restoredState = restored.getPauseModeState()
        assertTrue(restoredState.isCurrentlyActive(now + 60_000L))
        assertEquals("dinner", restoredState.preset)
        assertEquals(activated.endsAtMillis, restoredState.endsAtMillis)

        // Advance clock past endsAtMillis -> auto-clears!
        now = activated.endsAtMillis
        restored.setTimeMillisProvider { now }
        val expiredState = restored.getPauseModeState(prefs)
        assertFalse(expiredState.isActive)
        assertEquals(0L, expiredState.remainingSeconds(now))
        assertFalse(prefs.getBoolean("key_pause_active", true))

        // Re-activate and manually clear via clearPauseMode()
        now = 1_735_200_000_000L
        restored.setTimeMillisProvider { now }
        restored.activatePauseMode(30, "Homework", "homework", true, prefs)
        assertTrue(restored.getPauseModeState().isCurrentlyActive(now))
        val cleared = restored.clearPauseMode(prefs)
        assertFalse(cleared.isActive)
        assertFalse(restored.getPauseModeState().isActive)
        assertFalse(prefs.getBoolean("key_pause_active", true))
    }

    @Test
    fun testPauseModeEnforcementBlocksGamesAndRespectsLearningAppsFlag() {
        var now = 1_735_123_456_000L
        val manager = AppLimitsManager(currentDateProvider = { "2026-12-25" })
        manager.setTimeMillisProvider { now }

        val gamesCat = CategoryConfig(
            id = "cat-games",
            name = "Games",
            dailyMinutes = 30,
            packages = setOf("com.roblox.client")
        )
        val learningCat = CategoryConfig(
            id = "cat-learning",
            name = "Learning",
            dailyMinutes = 60,
            packages = setOf("com.duolingo"),
            icon = "school"
        )
        val studyCat = CategoryConfig(
            id = "cat-custom-study",
            name = "Hausaufgaben & Schule",
            dailyMinutes = 45,
            packages = setOf("com.anton.app")
        )
        manager.updateRules(AppRules(categories = listOf(gamesCat, learningCat, studyCat)))

        // Start playing Roblox before pause mode is activated
        assertTrue(manager.onPackageChanged("com.roblox.client", "Roblox") is AppInterceptionResult.Allowed)
        assertEquals(AppInterceptionResult.None, manager.onTick(isScreenInteractive = true))
        assertEquals(1L, manager.getCategoryUsageSeconds("cat-games"))

        // Activate Homework Pause Mode with allowLearningApps = true
        manager.activatePauseMode(
            durationMinutes = 45,
            label = "Homework",
            preset = PauseModeState.PRESET_HOMEWORK,
            allowLearningApps = true
        )

        // Next tick while Roblox is still foreground immediately returns BlockedPauseMode WITHOUT accumulating usage!
        val tickBlocked = manager.onTick(isScreenInteractive = true)
        assertTrue(tickBlocked is AppInterceptionResult.BlockedPauseMode)
        val blockedInfo = tickBlocked as AppInterceptionResult.BlockedPauseMode
        assertEquals("Homework", blockedInfo.label)
        assertEquals("homework", blockedInfo.preset)
        assertEquals(45, blockedInfo.remainingMinutes)
        assertTrue(blockedInfo.allowLearningApps)
        assertEquals(1L, manager.getCategoryUsageSeconds("cat-games"))
        assertNull(manager.activeCategoryId)

        // Switching to Spotify or uncategorized entertainment app is also blocked
        val spotifyBlocked = manager.onPackageChanged("com.spotify.music", "Spotify")
        assertTrue(spotifyBlocked is AppInterceptionResult.BlockedPauseMode)

        // Learning apps in cat-learning AND keyword-matched learning category are ALLOWED
        assertTrue(manager.isPackageAllowedInLearningMode("com.duolingo"))
        assertTrue(manager.isPackageAllowedInLearningMode("com.anton.app"))
        assertFalse(manager.isPackageAllowedInLearningMode("com.roblox.client"))

        val duoAllowed = manager.onPackageChanged("com.duolingo", "Duolingo")
        assertTrue(duoAllowed is AppInterceptionResult.Allowed)
        assertEquals("cat-learning", (duoAllowed as AppInterceptionResult.Allowed).activeCategoryId)
        assertEquals(AppInterceptionResult.None, manager.onTick(isScreenInteractive = true))
        assertEquals(1L, manager.getCategoryUsageSeconds("cat-learning"))

        val antonAllowed = manager.onPackageChanged("com.anton.app", "Anton")
        assertTrue(antonAllowed is AppInterceptionResult.Allowed)

        // Switch to Dinner Pause Mode with allowLearningApps = false -> learning apps are NOW blocked!
        manager.activatePauseMode(
            durationMinutes = 30,
            label = "Dinner",
            preset = PauseModeState.PRESET_DINNER,
            allowLearningApps = false
        )
        val duoBlockedAtDinner = manager.onPackageChanged("com.duolingo", "Duolingo")
        assertTrue(duoBlockedAtDinner is AppInterceptionResult.BlockedPauseMode)
        assertEquals("Dinner", (duoBlockedAtDinner as AppInterceptionResult.BlockedPauseMode).label)
        assertFalse(duoBlockedAtDinner.allowLearningApps)

        // Expire pause mode -> Roblox is allowed again!
        now += 30 * 60_000L
        val robloxAfterExpiry = manager.onPackageChanged("com.roblox.client", "Roblox")
        assertTrue(robloxAfterExpiry is AppInterceptionResult.Allowed)
    }

    @Test
    fun testEssentialPauseExemptPackagesBlocksSpotifyAndAllowsSystemEssentials() {
        val ownPkg = "com.familylink.buddy.child"

        // Strictly essential packages ARE exempt during Pause Mode
        assertTrue(WifiAccessibilityHelperService.isEssentialPauseExemptPackage(ownPkg, ownPkg))
        assertTrue(WifiAccessibilityHelperService.isEssentialPauseExemptPackage("com.sec.android.app.launcher", ownPkg))
        assertTrue(WifiAccessibilityHelperService.isEssentialPauseExemptPackage("com.google.android.apps.nexuslauncher", ownPkg))
        assertTrue(WifiAccessibilityHelperService.isEssentialPauseExemptPackage("com.android.systemui", ownPkg))
        assertTrue(WifiAccessibilityHelperService.isEssentialPauseExemptPackage("com.android.settings", ownPkg))
        assertTrue(WifiAccessibilityHelperService.isEssentialPauseExemptPackage("com.google.android.dialer", ownPkg))
        assertTrue(WifiAccessibilityHelperService.isEssentialPauseExemptPackage("com.android.phone", ownPkg))
        assertTrue(WifiAccessibilityHelperService.isEssentialPauseExemptPackage("com.android.server.telecom", ownPkg))
        assertTrue(WifiAccessibilityHelperService.isEssentialPauseExemptPackage("com.android.emergency", ownPkg))
        assertTrue(WifiAccessibilityHelperService.isEssentialPauseExemptPackage("com.samsung.android.incallui", ownPkg))
        assertTrue(WifiAccessibilityHelperService.isEssentialPauseExemptPackage("com.google.android.contacts", ownPkg))
        assertTrue(
            WifiAccessibilityHelperService.isEssentialPauseExemptPackage(
                packageName = "org.custom.phoneapp",
                ownPackageName = ownPkg,
                defaultDialerPackage = "org.custom.phoneapp"
            )
        )

        // Spotify and entertainment/game apps are explicitly NOT exempt during Pause Mode!
        assertFalse(WifiAccessibilityHelperService.isEssentialPauseExemptPackage("com.spotify.music", ownPkg))
        assertFalse(WifiAccessibilityHelperService.isEssentialPauseExemptPackage("com.google.android.youtube", ownPkg))
        assertFalse(WifiAccessibilityHelperService.isEssentialPauseExemptPackage("com.roblox.client", ownPkg))
        assertFalse(WifiAccessibilityHelperService.isEssentialPauseExemptPackage("com.duolingo", ownPkg))
    }

    private class FakeSharedPreferences : android.content.SharedPreferences {
        val map = mutableMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = map
        override fun getString(key: String?, defValue: String?): String? = (map[key] as? String) ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = (map[key] as? MutableSet<String>) ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = (map[key] as? Int) ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = (map[key] as? Long) ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = (map[key] as? Float) ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = (map[key] as? Boolean) ?: defValue
        override fun contains(key: String?): Boolean = map.containsKey(key)
        override fun edit(): android.content.SharedPreferences.Editor = FakeEditor(this)
        override fun registerOnSharedPreferenceChangeListener(listener: android.content.SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: android.content.SharedPreferences.OnSharedPreferenceChangeListener?) {}

        class FakeEditor(private val prefs: FakeSharedPreferences) : android.content.SharedPreferences.Editor {
            private val temp = mutableMapOf<String, Any?>()
            override fun putString(key: String?, value: String?) = apply { temp[key ?: ""] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { temp[key ?: ""] = values }
            override fun putInt(key: String?, value: Int) = apply { temp[key ?: ""] = value }
            override fun putLong(key: String?, value: Long) = apply { temp[key ?: ""] = value }
            override fun putFloat(key: String?, value: Float) = apply { temp[key ?: ""] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { temp[key ?: ""] = value }
            override fun remove(key: String?) = apply { temp.remove(key ?: "") }
            override fun clear() = apply { temp.clear() }
            override fun commit(): Boolean { prefs.map.putAll(temp); return true }
            override fun apply() { prefs.map.putAll(temp) }
        }
    }
}
