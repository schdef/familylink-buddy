package com.familylink.buddy.child.data

/**
 * Detects whether a foreground or accessibility event represents an unauthorized attempt
 * by the child to modify or disable accessibility services, remove permissions,
 * or uninstall FamilyLink Buddy.
 */
object AntiTamperDetector {

    private val SETTINGS_PACKAGES = setOf(
        "com.android.settings",
        "com.google.android.settings",
        "com.google.android.settings.intelligence",
        "com.miui.securitycenter",
        "com.samsung.android.app.telephonyui",
        "com.coloros.safecenter",
        "com.huawei.systemmanager"
    )

    private val SYSTEMUI_PACKAGES = setOf(
        "com.android.systemui",
        "com.miui.systemui",
        "com.samsung.android.systemui"
    )

    private val MOBILE_DATA_EXCLUSION_KEYWORDS = listOf(
        "mobile data",
        "mobile daten",
        "cellular",
        "mobilfunk",
        "mobildaten",
        "sim-karte",
        "sim card",
        "sim ",
        "roaming",
        "5g",
        "lte"
    )

    private val WIFI_OR_AIRPLANE_KEYWORDS = listOf(
        "wi-fi",
        "wifi",
        "wlan",
        "airplane",
        "flugmodus",
        "flight mode"
    )

    private val INTERNET_PANEL_KEYWORDS = listOf(
        "internet"
    )

    /**
     * Checks if a package belongs to Android System Settings or manufacturer security centers.
     */
    fun isSettingsApp(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        val lower = packageName.lowercase()
        return SETTINGS_PACKAGES.contains(lower) || lower.endsWith(".settings")
    }

    /**
     * Checks if a package belongs to System UI (Quick Settings / Connectivity Panel).
     */
    fun isSystemUiPackage(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        val lower = packageName.lowercase()
        return SYSTEMUI_PACKAGES.contains(lower) || lower.endsWith(".systemui")
    }

    /**
     * Determines whether the given window / event state indicates an attempt to modify
     * or disable accessibility services or force stop / uninstall the FamilyLink Buddy app.
     */
    fun isAccessibilityOrSettingsTamperAttempt(
        packageName: String?,
        className: String? = null,
        windowTexts: List<String> = emptyList()
    ): Boolean {
        if (!isSettingsApp(packageName)) return false

        val cls = className?.lowercase() ?: ""
        val isAccessibilityClass = cls.contains("accessibility") ||
                cls.contains("toggleservice") ||
                cls.contains("installedservices")

        val combinedText = windowTexts.joinToString(" ").lowercase()
        val mentionsAccessibility = combinedText.contains("bedienungshilfe") ||
                combinedText.contains("accessibility") ||
                combinedText.contains("barrierefreiheit") ||
                combinedText.contains("eingabehilfe")

        val mentionsOurApp = combinedText.contains("familylink") ||
                combinedText.contains("buddy") ||
                combinedText.contains("wifiaccessibility")

        val mentionsDisableOrUninstall = combinedText.contains("deinstallieren") ||
                combinedText.contains("uninstall") ||
                combinedText.contains("stoppen erzwingen") ||
                combinedText.contains("force stop") ||
                combinedText.contains("deaktivieren") ||
                combinedText.contains("disable") ||
                combinedText.contains("ausschalten")

        // Block if user is in an accessibility settings class
        if (isAccessibilityClass) {
            return true
        }

        // Block if user is looking at accessibility settings referencing our service
        if (mentionsAccessibility && mentionsOurApp) {
            return true
        }

        // Block if user is in app info settings trying to disable / uninstall our app
        if (mentionsOurApp && mentionsDisableOrUninstall) {
            return true
        }

        // Block if in a settings sub-page explicitly dealing with accessibility
        if (mentionsAccessibility && cls.contains("subsettings")) {
            return true
        }

        return false
    }

    /**
     * Evaluates whether anti-tamper action should be executed.
     * Takes into account PIN configuration and temporary parent unlock status.
     */
    fun shouldEnforceTamperProtection(
        packageName: String?,
        className: String? = null,
        windowTexts: List<String> = emptyList(),
        isPinConfigured: Boolean,
        isParentUnlocked: Boolean
    ): Boolean {
        if (!isPinConfigured) return false
        if (isParentUnlocked) return false
        return isAccessibilityOrSettingsTamperAttempt(packageName, className, windowTexts)
    }

    /**
     * Determines whether an event inside System Settings or SystemUI represents a targeted
     * attempt to toggle Wi-Fi / WLAN / Internet panel or Airplane Mode / Flugmodus.
     *
     * Explicitly excludes Mobile Data / Cellular toggles and general notification shade browsing.
     */
    fun isWifiOrAirplaneTamperAttempt(
        packageName: String?,
        className: String? = null,
        windowTexts: List<String> = emptyList(),
        eventTexts: List<String> = emptyList(),
        isViewClicked: Boolean = false
    ): Boolean {
        val inSettings = isSettingsApp(packageName)
        val inSystemUi = isSystemUiPackage(packageName)
        if (!inSettings && !inSystemUi) return false

        val cls = className?.lowercase() ?: ""
        val combinedEvent = eventTexts.joinToString(" ").lowercase().trim()
        val combinedWindow = windowTexts.joinToString(" ").lowercase().trim()

        // If user clicked something specifically labeled as Mobile Data / Cellular, never block it.
        if (combinedEvent.isNotEmpty() && containsAny(combinedEvent, MOBILE_DATA_EXCLUSION_KEYWORDS) &&
            !containsAny(combinedEvent, WIFI_OR_AIRPLANE_KEYWORDS)
        ) {
            return false
        }

        // In SystemUI: never block general notification shade scrolling/viewing.
        // Only intercept explicit tile clicks or the dedicated Internet connectivity panel.
        if (inSystemUi) {
            val isInternetPanelClass = cls.contains("internetdialog") ||
                    cls.contains("wifi") ||
                    cls.contains("airplane") ||
                    cls.contains("flightmode")
            if (isViewClicked) {
                if (containsAny(combinedEvent, WIFI_OR_AIRPLANE_KEYWORDS)) return true
                if (containsAny(combinedEvent, INTERNET_PANEL_KEYWORDS) &&
                    !containsAny(combinedEvent, MOBILE_DATA_EXCLUSION_KEYWORDS)
                ) {
                    return true
                }
                return false
            }
            if (isInternetPanelClass) {
                return true
            }
            return false
        }

        // In Settings: check class name for Wi-Fi / Airplane / Internet connectivity screens
        val isConnectivitySettingsClass = cls.contains("wifisettings") ||
                cls.contains("networkprovider") ||
                cls.contains("internetpanel") ||
                cls.contains("connectivity") ||
                cls.contains("airplane") ||
                cls.contains("flightmode")

        // Never block Mobile Data sub-pages if clearly labeled as cellular/mobile data without Wi-Fi/airplane focus
        val isPureMobileDataClass = cls.contains("mobilenetwork") ||
                cls.contains("cellular") ||
                cls.contains("simsettings") ||
                cls.contains("apnsettings")
        if (isPureMobileDataClass && !containsAny(combinedEvent, WIFI_OR_AIRPLANE_KEYWORDS)) {
            return false
        }

        if (isViewClicked) {
            if (containsAny(combinedEvent, WIFI_OR_AIRPLANE_KEYWORDS)) return true
            if (containsAny(combinedEvent, INTERNET_PANEL_KEYWORDS) &&
                !containsAny(combinedEvent, MOBILE_DATA_EXCLUSION_KEYWORDS)
            ) {
                return true
            }
            // Also block clicking generic switch/toggle inside dedicated Wi-Fi or Airplane screen
            if (isConnectivitySettingsClass && combinedEvent.isEmpty() &&
                !containsAny(combinedWindow, MOBILE_DATA_EXCLUSION_KEYWORDS)
            ) {
                return true
            }
            return false
        }

        if (isConnectivitySettingsClass) {
            return true
        }

        // Check settings text when explicitly mentioning Wi-Fi or Airplane Mode without being pure mobile data page
        val hasWifiOrAirplaneText = containsAny(combinedEvent, WIFI_OR_AIRPLANE_KEYWORDS) ||
                (cls.contains("subsettings") && containsAny(combinedWindow, WIFI_OR_AIRPLANE_KEYWORDS))
        if (hasWifiOrAirplaneText) {
            val isMobileOnlyEvent = combinedEvent.isNotEmpty() &&
                    containsAny(combinedEvent, MOBILE_DATA_EXCLUSION_KEYWORDS) &&
                    !containsAny(combinedEvent, WIFI_OR_AIRPLANE_KEYWORDS)
            if (!isMobileOnlyEvent) {
                return true
            }
        }

        return false
    }

    /**
     * Evaluates whether Always-On Wi-Fi Lock should intercept a Settings / SystemUI event.
     *
     * Respects parent unlock, active automated Wi-Fi panel toggle, and bedtime/manual parent blocks.
     */
    fun shouldEnforceWifiLockProtection(
        packageName: String?,
        className: String? = null,
        windowTexts: List<String> = emptyList(),
        eventTexts: List<String> = emptyList(),
        isViewClicked: Boolean = false,
        wifiLockEnabled: Boolean,
        isParentUnlocked: Boolean,
        isAutomatedTogglePending: Boolean,
        isBedtimeOrManualParentBlocked: Boolean
    ): Boolean {
        if (!wifiLockEnabled) return false
        if (isParentUnlocked) return false
        if (isAutomatedTogglePending) return false
        if (isBedtimeOrManualParentBlocked) return false
        return isWifiOrAirplaneTamperAttempt(
            packageName = packageName,
            className = className,
            windowTexts = windowTexts,
            eventTexts = eventTexts,
            isViewClicked = isViewClicked
        )
    }

    private fun containsAny(text: String, keywords: List<String>): Boolean {
        if (text.isEmpty()) return false
        return keywords.any { text.contains(it) }
    }
}
