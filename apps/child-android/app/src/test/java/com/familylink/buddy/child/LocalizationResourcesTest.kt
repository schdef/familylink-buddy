package com.familylink.buddy.child

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class LocalizationResourcesTest {

    private fun resolveResDir(): File {
        val candidates = listOf(
            File("app/src/main/res"),
            File("src/main/res"),
            File("apps/child-android/app/src/main/res")
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate res directory from working dir ${System.getProperty("user.dir")}")
    }

    private data class ParsedStrings(
        val strings: Map<String, String>,
        val plurals: Map<String, Map<String, String>>
    )

    private fun parseStringsXml(file: File): ParsedStrings {
        assertTrue("Missing resource file: ${file.path}", file.exists())
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        doc.documentElement.normalize()

        val stringsMap = linkedMapOf<String, String>()
        val stringNodes = doc.getElementsByTagName("string")
        for (i in 0 until stringNodes.length) {
            val elem = stringNodes.item(i) as? Element ?: continue
            val name = elem.getAttribute("name")
            assertTrue("Empty <string> name in ${file.path}", name.isNotBlank())
            assertFalse("Duplicate <string name=\"$name\"> in ${file.path}", stringsMap.containsKey(name))
            stringsMap[name] = elem.textContent
        }

        val pluralsMap = linkedMapOf<String, Map<String, String>>()
        val pluralNodes = doc.getElementsByTagName("plurals")
        for (i in 0 until pluralNodes.length) {
            val elem = pluralNodes.item(i) as? Element ?: continue
            val name = elem.getAttribute("name")
            assertTrue("Empty <plurals> name in ${file.path}", name.isNotBlank())
            assertFalse("Duplicate <plurals name=\"$name\"> in ${file.path}", pluralsMap.containsKey(name))
            val items = linkedMapOf<String, String>()
            val itemNodes = elem.getElementsByTagName("item")
            for (j in 0 until itemNodes.length) {
                val itemElem = itemNodes.item(j) as? Element ?: continue
                val quantity = itemElem.getAttribute("quantity")
                items[quantity] = itemElem.textContent
            }
            pluralsMap[name] = items
        }

        return ParsedStrings(stringsMap, pluralsMap)
    }

    private fun extractPlaceholders(text: String): List<String> {
        val regex = Regex("%(\\d+\\$)?[sdfox]|%%")
        return regex.findAll(text).map { it.value }.toList().sorted()
    }

    @Test
    fun testAllStringAndPluralKeysHaveParityAcrossDefaultDeAndEn() {
        val resDir = resolveResDir()
        val defaultRes = parseStringsXml(File(resDir, "values/strings.xml"))
        val deRes = parseStringsXml(File(resDir, "values-de/strings.xml"))
        val enRes = parseStringsXml(File(resDir, "values-en/strings.xml"))

        assertEquals(
            "values/strings.xml and values-de/strings.xml must have identical <string> keys",
            defaultRes.strings.keys,
            deRes.strings.keys
        )
        assertEquals(
            "values/strings.xml and values-en/strings.xml must have identical <string> keys",
            defaultRes.strings.keys,
            enRes.strings.keys
        )
        assertEquals(
            "values/strings.xml and values-de/strings.xml must have identical <plurals> keys",
            defaultRes.plurals.keys,
            deRes.plurals.keys
        )
        assertEquals(
            "values/strings.xml and values-en/strings.xml must have identical <plurals> keys",
            defaultRes.plurals.keys,
            enRes.plurals.keys
        )

        // Ensure explicit German and default fallback values are synced 100%
        assertEquals(
            "values/strings.xml and values-de/strings.xml must stay synced",
            defaultRes.strings,
            deRes.strings
        )
        assertEquals(
            "values/strings.xml and values-de/strings.xml plurals must stay synced",
            defaultRes.plurals,
            deRes.plurals
        )
    }

    @Test
    fun testFormatPlaceholdersMatchAcrossAllLocales() {
        val resDir = resolveResDir()
        val defaultRes = parseStringsXml(File(resDir, "values/strings.xml"))
        val deRes = parseStringsXml(File(resDir, "values-de/strings.xml"))
        val enRes = parseStringsXml(File(resDir, "values-en/strings.xml"))

        for ((key, defaultVal) in defaultRes.strings) {
            val expected = extractPlaceholders(defaultVal)
            val deActual = extractPlaceholders(deRes.strings.getValue(key))
            val enActual = extractPlaceholders(enRes.strings.getValue(key))
            assertEquals("DE placeholder mismatch for '$key'", expected, deActual)
            assertEquals("EN placeholder mismatch for '$key'", expected, enActual)
        }

        for ((key, defaultItems) in defaultRes.plurals) {
            val deItems = deRes.plurals.getValue(key)
            val enItems = enRes.plurals.getValue(key)
            assertEquals("DE plural quantities mismatch for '$key'", defaultItems.keys, deItems.keys)
            assertEquals("EN plural quantities mismatch for '$key'", defaultItems.keys, enItems.keys)
            for ((qty, value) in defaultItems) {
                assertEquals(
                    "EN plural placeholder mismatch for '$key'[$qty]",
                    extractPlaceholders(value),
                    extractPlaceholders(enItems.getValue(qty))
                )
            }
        }
    }

    @Test
    fun testDefaultStringsAreGermanAndEnStringsAreEnglishWithoutMixedDenglisch() {
        val resDir = resolveResDir()
        val defaultStrings = parseStringsXml(File(resDir, "values/strings.xml")).strings
        val enStrings = parseStringsXml(File(resDir, "values-en/strings.xml")).strings

        // Default fallback (values/strings.xml) is German
        assertEquals("%1\$d Min. verbleibend", defaultStrings["widget_min_left"])
        assertEquals("Min.", defaultStrings["short_minute_unit"])
        assertEquals("k. A.", defaultStrings["volume_unavailable"])
        assertEquals("Kinder-Tablet", defaultStrings["default_child_device_name"])
        assertEquals("Verwendet den Hintergrunddienst", defaultStrings["main_sync_desc"])
        assertEquals("%1\$d Zeitguthaben", defaultStrings["time_bank_balance"])
        assertEquals("%1\$d Min. Start", defaultStrings["time_bank_task_start"])
        assertEquals("Kopplungs-QR-Code", defaultStrings["wizard_step4_qr_desc"])
        assertEquals("🎙️ Sprechen", defaultStrings["widget_preview_talk"])
        assertEquals("Synchronisiert: 12:00", defaultStrings["widget_preview_sync"])
        assertEquals("45 Min. verbleibend", defaultStrings["widget_preview_remaining_total"])
        assertEquals("Overlay schließen", defaultStrings["overlay_close_desc"])
        assertEquals("Overlay-Größe ändern", defaultStrings["overlay_resize_desc"])

        // Informal "du" in German update messages & no formal "Sie"
        val updateDescDe = defaultStrings.getValue("update_dialog_desc")
        val latestDescDe = defaultStrings.getValue("update_latest_desc")
        assertTrue(updateDescDe.contains("installiere", ignoreCase = true))
        assertFalse(updateDescDe.contains("Sie"))
        assertTrue(latestDescDe.startsWith("Du nutzt"))
        assertFalse(latestDescDe.contains("Sie"))

        // No leftover Denglisch / English leaks in audited German keys
        for ((key, value) in defaultStrings) {
            assertFalse("Denglisch leak in '$key': $value", value.contains("Foreground-Service"))
            assertFalse("Denglisch leak in '$key': $value", value.contains("Time Coins"))
            assertFalse("Denglisch leak in '$key': $value", value.contains("Pairing QR-Code"))
            assertFalse("Keep-Alive leak in '$key': $value", value.contains("Keep-Alive"))
        }

        // English resource checks (values-en/strings.xml)
        assertEquals("%1\$d min left", enStrings["widget_min_left"])
        assertEquals("min", enStrings["short_minute_unit"])
        assertEquals("N/A", enStrings["volume_unavailable"])
        assertEquals("Child Tablet", enStrings["default_child_device_name"])
        assertEquals("Uses background service", enStrings["main_sync_desc"])
        assertEquals("%1\$d Time Coins", enStrings["time_bank_balance"])
        assertEquals("%1\$d min start", enStrings["time_bank_task_start"])
        assertEquals("Pairing QR Code", enStrings["wizard_step4_qr_desc"])
        assertEquals("🎙️ Talk", enStrings["widget_preview_talk"])
        assertEquals("Synced: 12:00", enStrings["widget_preview_sync"])
        assertEquals("45 min left", enStrings["widget_preview_remaining_total"])
        assertEquals("Close overlay", enStrings["overlay_close_desc"])
        assertEquals("Resize overlay", enStrings["overlay_resize_desc"])
    }

    @Test
    fun testOverlayCountdownLayoutUsesLocalizedDescriptionsAndButtons() {
        val resDir = resolveResDir()
        val overlayXml = File(resDir, "layout/overlay_countdown.xml").readText()

        assertTrue(overlayXml.contains("@+id/overlayButtonsContainer"))
        assertTrue(overlayXml.contains("@+id/closeOverlayButton"))
        assertTrue(overlayXml.contains("@+id/sizeToggleButton"))
        assertTrue(overlayXml.contains("@string/overlay_close_desc"))
        assertTrue(overlayXml.contains("@string/overlay_resize_desc"))
        assertTrue(overlayXml.contains("android:layout_toLeftOf=\"@id/overlayButtonsContainer\""))
    }

    @Test
    fun testWidgetPreviewLayoutUsesStringResourcesInsteadOfHardcodedText() {
        val resDir = resolveResDir()
        val previewXml = File(resDir, "layout/widget_preview.xml").readText()

        assertTrue(previewXml.contains("@string/widget_header"))
        assertTrue(previewXml.contains("@string/widget_preview_talk"))
        assertTrue(previewXml.contains("@string/widget_preview_sync"))
        assertTrue(previewXml.contains("@string/widget_preview_remaining_total"))
        assertTrue(previewXml.contains("@string/widget_preview_app1_remaining"))
        assertTrue(previewXml.contains("@string/widget_preview_app2_remaining"))

        assertFalse(previewXml.contains("🎙️ Sprechen"))
        assertFalse(previewXml.contains("Synchronisiert: 12:00"))
        assertFalse(previewXml.contains("45 Min. verbleibend"))
        assertFalse(previewXml.contains("15 Min. übrig"))
        assertFalse(previewXml.contains("40 Min. übrig"))
    }
}
