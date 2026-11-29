package com.familylink.buddy.child.data

data class AccessibilityNodeSnapshot(
    val id: Int,
    val className: String?,
    val text: String?,
    val contentDescription: String?,
    val isCheckable: Boolean,
    val isChecked: Boolean,
    val isClickable: Boolean,
    val children: List<AccessibilityNodeSnapshot> = emptyList()
)

enum class SwitchClickDecision {
    CLICK_AND_DISMISS,
    ALREADY_MATCHED_DISMISS,
    NONE
}

/**
 * Pure accessibility tree matcher for locating the Wi-Fi / WLAN toggle switch inside
 * Android Settings or SystemUI Internet Panels without matching unrelated switches
 * (e.g. Mobile data, Hotspot, Bluetooth) or switches inside non-settings apps.
 */
object WifiSwitchNodeMatcher {
    const val TARGET_STATE_NONE = 0
    const val TARGET_STATE_OFF = 1
    const val TARGET_STATE_ON = 2

    private val POSITIVE_WIFI_TERMS = listOf("wi-fi", "wlan", "wifi")

    private val EXCLUSION_TERMS = listOf(
        "mobile data",
        "mobilfunk",
        "cellular",
        "hotspot",
        "tethering",
        "bluetooth",
        "airplane",
        "flugmodus",
        "wi-fi calling",
        "wlan-anrufe",
        "automatically",
        "automatisch",
        "notify",
        "benachrichtigen",
        "assistant",
        "assistent"
    )

    fun isAllowedWifiSettingsPackage(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        val lower = packageName.lowercase()
        return lower == "com.android.systemui" ||
            AntiTamperDetector.isSettingsApp(lower) ||
            lower.endsWith(".settings") ||
            lower.contains(".settings.")
    }

    fun findWifiSwitchNodeId(root: AccessibilityNodeSnapshot): Int? {
        val allSwitches = mutableListOf<Pair<AccessibilityNodeSnapshot, List<AccessibilityNodeSnapshot>>>()
        val switchCountsById = mutableMapOf<Int, Int>()

        fun traverse(
            node: AccessibilityNodeSnapshot,
            ancestors: List<AccessibilityNodeSnapshot>
        ): Int {
            var count = if (isSwitchNode(node)) 1 else 0
            val nextAncestors = ancestors + node
            for (child in node.children) {
                count += traverse(child, nextAncestors)
            }
            switchCountsById[node.id] = count
            if (isSwitchNode(node)) {
                allSwitches.add(node to ancestors)
            }
            return count
        }

        traverse(root, emptyList())
        if (allSwitches.isEmpty()) return null

        // Pass 1: Match a switch whose own/row texts contain a Wi-Fi term and no exclusion term
        for ((switchNode, ancestors) in allSwitches) {
            val rowTexts = collectRowTexts(switchNode, ancestors, switchCountsById)
            val combined = rowTexts.joinToString(" ").lowercase()
            val hasPositive = POSITIVE_WIFI_TERMS.any { combined.contains(it) }
            val hasExcluded = EXCLUSION_TERMS.any { combined.contains(it) }
            if (hasPositive && !hasExcluded) {
                return switchNode.id
            }
        }

        // Pass 2: Fallback only if there is exactly 1 switch in the entire window and no exclusion term
        if (allSwitches.size == 1) {
            val (onlySwitch, ancestors) = allSwitches.first()
            val rowTexts = collectRowTexts(onlySwitch, ancestors, switchCountsById)
            val combined = rowTexts.joinToString(" ").lowercase()
            val hasExcluded = EXCLUSION_TERMS.any { combined.contains(it) }
            if (!hasExcluded) {
                return onlySwitch.id
            }
        }

        return null
    }

    fun decideSwitchAction(isChecked: Boolean, targetState: Int): SwitchClickDecision {
        return when (targetState) {
            TARGET_STATE_OFF -> {
                if (isChecked) SwitchClickDecision.CLICK_AND_DISMISS
                else SwitchClickDecision.ALREADY_MATCHED_DISMISS
            }
            TARGET_STATE_ON -> {
                if (!isChecked) SwitchClickDecision.CLICK_AND_DISMISS
                else SwitchClickDecision.ALREADY_MATCHED_DISMISS
            }
            else -> SwitchClickDecision.NONE
        }
    }

    private fun isSwitchNode(node: AccessibilityNodeSnapshot): Boolean {
        val cls = node.className?.lowercase() ?: ""
        return node.isCheckable ||
            cls.contains("switch") ||
            cls.contains("compoundbutton")
    }

    private fun collectRowTexts(
        switchNode: AccessibilityNodeSnapshot,
        ancestors: List<AccessibilityNodeSnapshot>,
        switchCountsById: Map<Int, Int>
    ): List<String> {
        val texts = mutableListOf<String>()
        collectSubtreeTexts(switchNode, texts, maxDepth = 2)

        // Walk up at most 2 ancestor levels (parent, grandparent), stopping if an ancestor
        // contains more than 1 switch node (meaning it spans multiple rows like Mobile data + Wi-Fi).
        var rowRoot: AccessibilityNodeSnapshot? = null
        val maxUp = minOf(2, ancestors.size)
        for (offset in 1..maxUp) {
            val candidate = ancestors[ancestors.size - offset]
            val switchCount = switchCountsById[candidate.id] ?: 0
            if (switchCount <= 1) {
                rowRoot = candidate
            } else {
                break
            }
        }

        if (rowRoot != null) {
            collectSubtreeTexts(rowRoot, texts, maxDepth = 4)
        }
        return texts
    }

    private fun collectSubtreeTexts(
        node: AccessibilityNodeSnapshot,
        out: MutableList<String>,
        maxDepth: Int
    ) {
        if (maxDepth < 0) return
        node.text?.takeIf { it.isNotBlank() }?.let { out.add(it) }
        node.contentDescription?.takeIf { it.isNotBlank() }?.let { out.add(it) }
        if (maxDepth == 0) return
        for (child in node.children) {
            collectSubtreeTexts(child, out, maxDepth - 1)
        }
    }
}
