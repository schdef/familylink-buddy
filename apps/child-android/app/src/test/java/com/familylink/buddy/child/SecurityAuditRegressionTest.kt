package com.familylink.buddy.child

import com.familylink.buddy.child.data.PackageInstallerHelper
import com.familylink.buddy.child.data.UpdateManager
import com.familylink.buddy.child.service.LocalHttpServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

class SecurityAuditRegressionTest {

    // -------------------------------------------------------------------------
    // #27 Finding #1 & #2: PairingSecurityTest
    // -------------------------------------------------------------------------

    @Test
    fun pairingSecurity_getNeverDisclosesToken() {
        val decision = LocalHttpServer.evaluatePairRequest(
            method = "GET",
            storedToken = "secret-token-123",
            storedPairingCode = "482910",
            incomingAuthToken = null,
            requestedToken = null,
            providedPairingCode = null
        )
        assertEquals(200, decision.httpStatus)
        assertFalse(decision.includeToken)
        assertNull(decision.newTokenToPersist)
    }

    @Test
    fun pairingSecurity_postCannotOverwriteTokenWithoutCurrentToken() {
        val unauth = LocalHttpServer.evaluatePairRequest(
            method = "POST",
            storedToken = "secret-token-123",
            storedPairingCode = "482910",
            incomingAuthToken = null,
            requestedToken = "attacker-token",
            providedPairingCode = "482910"
        )
        assertEquals(401, unauth.httpStatus)
        assertFalse(unauth.includeToken)
        assertNull(unauth.newTokenToPersist)

        val wrongAuth = LocalHttpServer.evaluatePairRequest(
            method = "POST",
            storedToken = "secret-token-123",
            storedPairingCode = "482910",
            incomingAuthToken = "wrong-token",
            requestedToken = "attacker-token",
            providedPairingCode = null
        )
        assertEquals(401, wrongAuth.httpStatus)
        assertFalse(wrongAuth.includeToken)
        assertNull(wrongAuth.newTokenToPersist)

        val emptyStored = LocalHttpServer.evaluatePairRequest(
            method = "POST",
            storedToken = "",
            storedPairingCode = "482910",
            incomingAuthToken = null,
            requestedToken = "attacker-token",
            providedPairingCode = null
        )
        assertEquals(403, emptyStored.httpStatus)
        assertFalse(emptyStored.includeToken)
        assertNull(emptyStored.newTokenToPersist)

        val validRotate = LocalHttpServer.evaluatePairRequest(
            method = "POST",
            storedToken = "secret-token-123",
            storedPairingCode = "482910",
            incomingAuthToken = "secret-token-123",
            requestedToken = "rotated-token-456",
            providedPairingCode = null
        )
        assertEquals(200, validRotate.httpStatus)
        assertTrue(validRotate.includeToken)
        assertEquals("rotated-token-456", validRotate.newTokenToPersist)
    }

    @Test
    fun pairingSecurity_postRequiresValidPairingCodeOrTokenToReadToken() {
        val deniedNoCreds = LocalHttpServer.evaluatePairRequest(
            method = "POST",
            storedToken = "secret-token-123",
            storedPairingCode = "482910",
            incomingAuthToken = null,
            requestedToken = null,
            providedPairingCode = null
        )
        assertEquals(401, deniedNoCreds.httpStatus)
        assertFalse(deniedNoCreds.includeToken)

        val deniedWrongCode = LocalHttpServer.evaluatePairRequest(
            method = "POST",
            storedToken = "secret-token-123",
            storedPairingCode = "482910",
            incomingAuthToken = null,
            requestedToken = null,
            providedPairingCode = "000000"
        )
        assertEquals(401, deniedWrongCode.httpStatus)
        assertFalse(deniedWrongCode.includeToken)

        val okCode = LocalHttpServer.evaluatePairRequest(
            method = "POST",
            storedToken = "secret-token-123",
            storedPairingCode = "482910",
            incomingAuthToken = null,
            requestedToken = null,
            providedPairingCode = "482910"
        )
        assertEquals(200, okCode.httpStatus)
        assertTrue(okCode.includeToken)

        val okToken = LocalHttpServer.evaluatePairRequest(
            method = "POST",
            storedToken = "secret-token-123",
            storedPairingCode = "482910",
            incomingAuthToken = "secret-token-123",
            requestedToken = null,
            providedPairingCode = null
        )
        assertEquals(200, okToken.httpStatus)
        assertTrue(okToken.includeToken)
    }

    // -------------------------------------------------------------------------
    // #27 Finding #3: CorsSecurityTest
    // -------------------------------------------------------------------------

    @Test
    fun corsSecurity_disallowsWildcardAndExternalOriginsAllowsLoopbackOnly() {
        assertNull(LocalHttpServer.resolveAllowedCorsOrigin(null))
        assertNull(LocalHttpServer.resolveAllowedCorsOrigin("*"))
        assertNull(LocalHttpServer.resolveAllowedCorsOrigin("https://evil.example"))
        assertNull(LocalHttpServer.resolveAllowedCorsOrigin("http://192.168.1.50:8080"))
        assertNull(LocalHttpServer.resolveAllowedCorsOrigin("http://localhost.evil.com"))
        assertEquals("http://localhost:3000", LocalHttpServer.resolveAllowedCorsOrigin("http://localhost:3000"))
        assertEquals("http://127.0.0.1:8080", LocalHttpServer.resolveAllowedCorsOrigin("http://127.0.0.1:8080"))

        assertFalse(LocalHttpServer.SSE_RESPONSE_HEADERS.contains("Access-Control-Allow-Origin"))
        assertFalse(LocalHttpServer.SSE_RESPONSE_HEADERS.contains("*"))

        val loopbackSse = LocalHttpServer.buildSseResponseHeaders("http://localhost:5173")
        assertTrue(loopbackSse.contains("Access-Control-Allow-Origin: http://localhost:5173"))
        assertTrue(loopbackSse.contains("Vary: Origin"))
    }

    // -------------------------------------------------------------------------
    // #27 Finding #4 & #11: UploadSecurityTest
    // -------------------------------------------------------------------------

    @Test
    fun uploadSecurity_validatesContentLengthAndSignatureDigests() {
        assertEquals(411, LocalHttpServer.validateUploadContentLength(null).httpStatus)
        assertEquals(411, LocalHttpServer.validateUploadContentLength("").httpStatus)
        assertEquals(411, LocalHttpServer.validateUploadContentLength("0").httpStatus)
        assertEquals(411, LocalHttpServer.validateUploadContentLength("-5").httpStatus)
        assertEquals(411, LocalHttpServer.validateUploadContentLength("abc").httpStatus)
        assertEquals(400, LocalHttpServer.validateUploadContentLength("${512 * 1024}").httpStatus)
        assertEquals(413, LocalHttpServer.validateUploadContentLength("${51L * 1024L * 1024L}").httpStatus)

        val valid = LocalHttpServer.validateUploadContentLength("${20L * 1024L * 1024L}")
        assertTrue(valid.isValid)
        assertEquals(20L * 1024L * 1024L, valid.contentLength)

        assertFalse(PackageInstallerHelper.hasMatchingSigningDigests(emptySet(), setOf("abc")))
        assertFalse(PackageInstallerHelper.hasMatchingSigningDigests(setOf("abc"), emptySet()))
        assertFalse(PackageInstallerHelper.hasMatchingSigningDigests(setOf("abc"), setOf("def")))
        assertTrue(PackageInstallerHelper.hasMatchingSigningDigests(setOf("abc", "123"), setOf("123", "abc")))
    }

    // -------------------------------------------------------------------------
    // #27 Finding #5: DownloadUrlAllowlistTest
    // -------------------------------------------------------------------------

    @Test
    fun downloadUrlAllowlist_permitsOnlyRepoHttpsAndCdnHosts() {
        assertTrue(
            UpdateManager.isAllowedDownloadUrl(
                "https://github.com/schdef/familylink-buddy/releases/download/v1.2.15/child-app-release.apk"
            )
        )
        assertTrue(
            UpdateManager.isAllowedDownloadUrl(
                "https://raw.githubusercontent.com/schdef/familylink-buddy/main/build/child-app-release.apk"
            )
        )
        assertTrue(
            UpdateManager.isAllowedDownloadUrl(
                "https://objects.githubusercontent.com/github-production-release-asset-123/asset.apk"
            )
        )
        assertTrue(
            UpdateManager.isAllowedDownloadUrl(
                "https://release-assets.githubusercontent.com/asset/child-app-release.apk"
            )
        )

        assertFalse(UpdateManager.isAllowedDownloadUrl("http://github.com/schdef/familylink-buddy/releases/latest"))
        assertFalse(UpdateManager.isAllowedDownloadUrl("https://evil.example/child.apk"))
        assertFalse(UpdateManager.isAllowedDownloadUrl("https://github.com/other/repo/releases/download/v1/child.apk"))
        assertFalse(UpdateManager.isAllowedDownloadUrl("https://user:pass@github.com/schdef/familylink-buddy/app.apk"))
        assertFalse(UpdateManager.isAllowedDownloadUrl("https://github.com/schdef/familylink-buddy/../other/repo/app.apk"))

        val untrustedBody = JSONObject().put("downloadUrl", "https://evil.example/malware.apk")
        assertEquals(
            UpdateManager.FALLBACK_DOWNLOAD_URL,
            LocalHttpServer.parseDownloadUrl(untrustedBody, emptyMap())
        )
    }

    // -------------------------------------------------------------------------
    // #27 Finding #6: AuthFailOpenTest
    // -------------------------------------------------------------------------

    @Test
    fun authFailClosed_rejectsProtectedPathsWhenStoredTokenIsEmpty() {
        val protectedPaths = listOf(
            "/volume_report",
            "/lock_screen",
            "/upload_update",
            "/trigger_update",
            "/set_app_rules",
            "/set_tamper_policy"
        )
        protectedPaths.forEach { path ->
            assertFalse("$path must fail closed on empty token", LocalHttpServer.isAuthorizedRequest(path, "", null))
            assertFalse("$path must fail closed on blank token", LocalHttpServer.isAuthorizedRequest(path, "   ", "   "))
            assertFalse("$path must fail closed on attacker token when empty", LocalHttpServer.isAuthorizedRequest(path, "", "any"))
        }
        assertTrue(LocalHttpServer.isAuthorizedRequest("/status", "", null))
        assertTrue(LocalHttpServer.isAuthorizedRequest("/pair", "", null))
    }

    // -------------------------------------------------------------------------
    // #27 Finding #7: LogRedactionTest
    // -------------------------------------------------------------------------

    @Test
    fun logRedaction_stripsQueryStringTokens() {
        assertEquals(
            "GET /volume_report HTTP/1.1",
            LocalHttpServer.sanitizeRequestLineForLog("GET /volume_report?token=SUPER_SECRET_123 HTTP/1.1")
        )
        assertEquals(
            "POST /pair HTTP/1.1",
            LocalHttpServer.sanitizeRequestLineForLog("POST /pair?token=abc&pairingCode=123456 HTTP/1.1")
        )
        assertEquals(
            "GET /status HTTP/1.1",
            LocalHttpServer.sanitizeRequestLineForLog("GET /status HTTP/1.1")
        )
        assertEquals("", LocalHttpServer.sanitizeRequestLineForLog(""))
    }

    // -------------------------------------------------------------------------
    // #27 Finding #10: PairRateLimitTest
    // -------------------------------------------------------------------------

    @Test
    fun pairRateLimiter_limitsPerIpTo3AttemptsPer30Seconds() {
        var now = 10_000L
        val limiter = LocalHttpServer.Companion.PairRateLimiter(maxAttempts = 3, windowMs = 30_000L) { now }

        assertTrue(limiter.allowAttempt("192.168.1.10"))
        assertTrue(limiter.allowAttempt("192.168.1.10"))
        assertTrue(limiter.allowAttempt("192.168.1.10"))
        assertFalse(limiter.allowAttempt("192.168.1.10"))

        // Independent IP is unaffected
        assertTrue(limiter.allowAttempt("192.168.1.11"))

        // After 30s window elapses, attempts are permitted again
        now += 30_001L
        assertTrue(limiter.allowAttempt("192.168.1.10"))
    }

    // -------------------------------------------------------------------------
    // #27 Finding #12: PairingCodeFormatTest
    // -------------------------------------------------------------------------

    @Test
    fun pairingCodeFormat_producesSixDigitNumericCodes() {
        assertEquals("------", formatPairingCode(null))
        assertEquals("------", formatPairingCode(""))
        assertEquals("007412", formatPairingCode("007412"))

        val derivedUuid = formatPairingCode("550e8400-e29b-41d4-a716-446655440000")
        assertTrue(Regex("^\\d{6}$").matches(derivedUuid))
        assertEquals(derivedUuid, formatPairingCode("550e8400-e29b-41d4-a716-446655440000"))

        val derivedOther = formatPairingCode("ab12cd99")
        assertTrue(Regex("^\\d{6}$").matches(derivedOther))
        assertNotEquals("AB12CD", derivedOther)
    }

    // -------------------------------------------------------------------------
    // #27 Finding #4 & #9: ReceiverExportManifestTest
    // -------------------------------------------------------------------------

    @Test
    fun manifestSecurity_receiversNotExportedAndSilentInstallPermissionRemoved() {
        val manifestFile = File("src/main/AndroidManifest.xml")
        assertTrue("Expected manifest at ${manifestFile.absolutePath}", manifestFile.exists())

        val doc = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
        }.newDocumentBuilder().parse(manifestFile)

        val permissions = doc.getElementsByTagName("uses-permission")
        for (i in 0 until permissions.length) {
            val el = permissions.item(i) as Element
            val name = el.getAttributeNS("http://schemas.android.com/apk/res/android", "name")
            assertNotEquals(
                "UPDATE_PACKAGES_WITHOUT_USER_ACTION must be removed",
                "android.permission.UPDATE_PACKAGES_WITHOUT_USER_ACTION",
                name
            )
        }

        val receivers = doc.getElementsByTagName("receiver")
        val exportedByName = mutableMapOf<String, String>()
        for (i in 0 until receivers.length) {
            val el = receivers.item(i) as Element
            val name = el.getAttributeNS("http://schemas.android.com/apk/res/android", "name")
            val exported = el.getAttributeNS("http://schemas.android.com/apk/res/android", "exported")
            exportedByName[name] = exported
        }
        assertEquals("false", exportedByName[".service.BedtimeScheduleReceiver"])
        assertEquals("false", exportedByName[".service.AlarmClockReceiver"])
    }
}
