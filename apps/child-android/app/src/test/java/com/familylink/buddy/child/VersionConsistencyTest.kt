package com.familylink.buddy.child

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class VersionConsistencyTest {

    private fun resolveRepoRoot(): File {
        val candidates = listOf(
            File("../../.."),
            File("../.."),
            File(".."),
            File(".")
        )
        return candidates
            .map { it.canonicalFile }
            .firstOrNull {
                File(it, "README.md").isFile &&
                    File(it, "apps/parent-flutter/pubspec.yaml").isFile
            }
            ?: error("Could not locate repository root from ${System.getProperty("user.dir")}")
    }

    @Test
    fun testVersionMatchesAcrossChildParentUpdaterWebAndReadme() {
        val repoRoot = resolveRepoRoot()

        val pubspecText = File(repoRoot, "apps/parent-flutter/pubspec.yaml").readText()
        val pubspecMatch = Regex("""(?m)^version:\s*(\d+\.\d+\.\d+)\+(\d+)\s*$""").find(pubspecText)
        assertNotNull("pubspec.yaml must declare version: X.Y.Z+N", pubspecMatch)
        val versionName = pubspecMatch!!.groupValues[1]
        val buildNumber = pubspecMatch.groupValues[2]

        // 1. Child Android build.gradle.kts
        val gradleText = File(repoRoot, "apps/child-android/app/build.gradle.kts").readText()
        val gradleCode = Regex("""versionCode\s*=\s*(\d+)""").find(gradleText)?.groupValues?.get(1)
        val gradleName = Regex("""versionName\s*=\s*"([^"]+)"""").find(gradleText)?.groupValues?.get(1)
        assertEquals("Child versionName must match pubspec.yaml", versionName, gradleName)
        assertEquals("Child versionCode must match pubspec.yaml build number", buildNumber, gradleCode)

        // 2. Parent Flutter UpdaterService.currentVersion (single Dart source of truth)
        val updaterText = File(
            repoRoot,
            "apps/parent-flutter/lib/updater/updater_service.dart"
        ).readText()
        val updaterVersion = Regex("""static\s+const\s+String\s+currentVersion\s*=\s*'([^']+)'""")
            .find(updaterText)?.groupValues?.get(1)
        assertEquals("UpdaterService.currentVersion must match pubspec.yaml", versionName, updaterVersion)

        val updaterClassStart = updaterText.indexOf("class UpdaterService")
        assertTrue("Expected class UpdaterService in updater_service.dart", updaterClassStart >= 0)
        val updaterClassBody = updaterText
            .substring(updaterClassStart)
            .lines()
            .filterNot { it.trimStart().startsWith("//") }
            .joinToString("\n")
        val hardcodedVersions = Regex("""['"]v?\d+\.\d+\.\d+['"]|FamilyLinkBuddy-Parent/\d+\.\d+\.\d+""")
            .findAll(updaterClassBody)
            .map { it.value }
            .toList()
        assertEquals(
            "UpdaterService must declare the version literal only once (currentVersion)",
            listOf("'$versionName'"),
            hardcodedVersions
        )

        // 3. README.md active version markers
        val readmeText = File(repoRoot, "README.md").readText()
        assertTrue(
            "README.md badge must reference v$versionName",
            readmeText.contains("Version-v$versionName-")
        )
        assertTrue(
            "README.md What's New header must reference latest: **v$versionName**",
            readmeText.contains("(latest: **v$versionName**)")
        )
        assertTrue(
            "README.md download heading must reference v$versionName",
            readmeText.contains("Download Pre-Compiled Release Artifacts (v$versionName)")
        )

        // 4. Built Web PWA version.json
        val webVersionFile = File(repoRoot, "build/parent-app-web/version.json")
        assertTrue("build/parent-app-web/version.json must exist", webVersionFile.isFile)
        val webJson = JSONObject(webVersionFile.readText())
        assertEquals("Web version.json version must match pubspec.yaml", versionName, webJson.optString("version"))
        assertEquals("Web version.json build_number must match pubspec.yaml", buildNumber, webJson.optString("build_number"))
    }
}
