package com.example.profilebrowser

import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LogicTest {
    private fun proxy(type: ProxyType = ProxyType.HTTP, host: String = "proxy.test", port: Int = 8080) =
        ProxySettings(type, host, port)

    @Test fun addressesBecomeUrls() {
        assertEquals("https://example.com", UrlInput.toUrl(" example.com "))
        assertEquals("https://example.com:8443/a?b=c", UrlInput.toUrl("example.com:8443/a?b=c"))
        assertEquals("http://example.com", UrlInput.toUrl("http://example.com"))
        assertEquals("HTTPS://Example.com", UrlInput.toUrl("HTTPS://Example.com"))
    }

    @Test fun localServersUseHttp() {
        assertEquals("http://localhost:3000/login", UrlInput.toUrl("localhost:3000/login"))
        assertEquals("http://192.168.1.20:8080", UrlInput.toUrl("192.168.1.20:8080"))
        assertEquals("http://[::1]:3000", UrlInput.toUrl("[::1]:3000"))
    }

    @Test fun otherTextBecomesASearch() {
        assertEquals("https://duckduckgo.com/?q=what+is+example.com", UrlInput.toUrl("what is example.com"))
        assertTrue(UrlInput.toUrl("javascript:alert(1)").startsWith("https://duckduckgo.com/"))
        assertTrue(UrlInput.toUrl("file:///sdcard/a").startsWith("https://duckduckgo.com/"))
        assertEquals("about:blank", UrlInput.toUrl(""))
    }

    @Test fun proxyRules() {
        assertEquals("http://proxy.test:8080", proxy().toRule())
        assertEquals("socks://proxy.test:1080", proxy(ProxyType.SOCKS5, port = 1080).toRule())
        assertEquals("https://[2001:db8::1]:443", proxy(ProxyType.HTTPS, "2001:db8::1", 443).toRule())
    }

    @Test fun proxyValidation() {
        assertNull(proxy().validationError())
        assertNull(proxy(host = "2001:db8::1").validationError())
        for (bad in listOf("", "http://proxy.test", "proxy.test:80", "user@proxy.test", "a b")) {
            assertNotNull(bad, proxy(host = bad).validationError())
        }
        assertNotNull(proxy(port = 0).validationError())
        assertNotNull(proxy(port = 65536).validationError())
        assertNotNull(proxy(ProxyType.SOCKS5).copy(username = "u").validationError())
        assertNotNull(proxy(ProxyType.SOCKS5).copy(password = "p").validationError())
    }

    @Test fun duplicateCopiesSettingsButGetsFreshPrivateStorageAndNoBrowsingData() {
        val original = BrowserProfile(
            name = "Work",
            startUrl = "https://example.com",
            proxy = proxy(),
            bookmarks = listOf(Bookmark("Saved", "https://saved.example")),
            history = listOf(HistoryEntry("https://visited.example", 123L)),
            blockedTrackerRequests = 9,
            blockedTrackerHosts = listOf("tracker.example"),
            fingerprintSnapshot = listOf(FingerprintValue("Platform", "Android")),
            fingerprintSnapshotAt = 456L,
        )
        val data = AppData().upsert(original).duplicate(original.id)
        val copy = data.profiles.last()
        assertNotEquals(original.id, copy.id)
        assertNotEquals(original.storageId, copy.storageId)
        assertEquals("Work copy", copy.name)
        assertEquals(original.startUrl, copy.startUrl)
        assertEquals(original.proxy, copy.proxy)
        assertEquals(original.device, copy.device)
        assertEquals(original.fingerprint, copy.fingerprint)
        assertTrue(copy.bookmarks.isEmpty())
        assertTrue(copy.history.isEmpty())
        assertEquals(0L, copy.blockedTrackerRequests)
        assertTrue(copy.blockedTrackerHosts.isEmpty())
        assertTrue(copy.fingerprintSnapshot.isEmpty())
        assertEquals(0L, copy.fingerprintSnapshotAt)
        assertEquals(original.storageId, data.profiles.first().storageId)
    }

    @Test fun duplicateNamesAreMadeUniqueAndUnknownProfilesAreIgnored() {
        val first = BrowserProfile(name = "Work")
        val second = BrowserProfile(name = "Work copy")
        val data = AppData().upsert(first).upsert(second).duplicate(first.id)
        assertEquals("Work copy 2", data.profiles.last().name)
        assertEquals(data.profiles.size, data.duplicate("missing").profiles.size)
    }

    @Test fun profilesGetSeparateStorage() {
        assertNotEquals(BrowserProfile(name = "A").storageId, BrowserProfile(name = "A").storageId)
    }

    @Test fun editingKeepsStorageAndOrder() {
        val a = BrowserProfile(name = "A")
        val b = BrowserProfile(name = "B")
        val data = AppData().upsert(a).upsert(b).upsert(a.copy(name = "A2"))
        assertEquals(listOf("A2", "B"), data.profiles.map { it.name })
        assertEquals(a.storageId, data.profiles[0].storageId)
    }

    @Test fun resetSwapsStorageAndQueuesTheOldOne() {
        val a = BrowserProfile(name = "A", proxy = proxy())
        val data = AppData().upsert(a).reset(a.id)
        assertNotEquals(a.storageId, data.profiles.single().storageId)
        assertEquals(a.proxy, data.profiles.single().proxy)
        assertEquals(setOf(a.storageId), data.pendingErase)
        assertTrue(data.erased(setOf(a.storageId)).pendingErase.isEmpty())
    }

    @Test fun removeQueuesStorageForErasure() {
        val a = BrowserProfile(name = "A")
        val data = AppData().upsert(a).remove(a.id).remove("unknown")
        assertTrue(data.profiles.isEmpty())
        assertEquals(setOf(a.storageId), data.pendingErase)
    }

    @Test fun onlyNewerReleasesAreOffered() {
        val apk = ReleaseAsset("ProfileBrowser.apk", "https://github.com/a.apk", 5)
        val release = Release("v12", listOf(ReleaseAsset("notes.txt", "https://github.com/n", 1), apk))
        assertEquals(apk, release.updateFor(11))
        assertNull(release.updateFor(12))
        assertNull(release.updateFor(13))
        assertNull(Release("v12").updateFor(11))
        assertNull(release.copy(tag = "beta").updateFor(1))
        assertNull(Release("v12", listOf(apk.copy(url = "http://x/a.apk"))).updateFor(11))
    }

    @Test fun devicePresets() {
        val real = "Mozilla/5.0 (Linux; Android 15; X; wv) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Version/4.0 Chrome/143.0.7000.1 Mobile Safari/537.36"
        assertNull(DevicePreset.THIS_PHONE.userAgent(real))
        assertNull(DevicePreset.THIS_PHONE.pageScript())
        assertEquals(
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/143.0.0.0 Safari/537.36",
            DevicePreset.WINDOWS_CHROME.userAgent(real),
        )
        assertTrue(DevicePreset.PIXEL_8.userAgent(real)!!.endsWith("Chrome/143.0.0.0 Mobile Safari/537.36"))
        assertTrue(DevicePreset.IPHONE.userAgent(real)!!.contains("iPhone"))
        assertTrue(DevicePreset.MAC_CHROME.pageScript()!!.contains("'width=1440'"))
    }

    @Test fun presetsAreDistinctAndOldNamesStillExist() {
        assertEquals(DevicePreset.entries.size, DevicePreset.entries.map { it.label + it.detail }.toSet().size)
        for (saved in listOf(
            "THIS_PHONE", "PIXEL_8", "GALAXY_S24", "GALAXY_TAB", "IPHONE", "IPAD",
            "WINDOWS_CHROME", "WINDOWS_EDGE", "MAC_CHROME",
        )) DevicePreset.valueOf(saved)
    }

    @Test fun profilesSavedBeforePresetsStillLoad() {
        val old = """{"profiles":[{"id":"1","name":"A","storageId":"p_1"}]}"""
        val profile = kotlinx.serialization.json.Json.decodeFromString<AppData>(old).profiles.single()
        assertEquals(DevicePreset.THIS_PHONE, profile.device)
        assertEquals("p_1", profile.storageId)
    }

    @Test fun bookmarksAreSavedPerProfileAndDuplicateUrlsAreReplaceable() {
        val bookmark = Bookmark("Example", "https://example.com")
        val profile = BrowserProfile(name = "A", bookmarks = listOf(bookmark))
        val decoded = kotlinx.serialization.json.Json.decodeFromString<AppData>(
            kotlinx.serialization.json.Json.encodeToString(AppData().upsert(profile))
        )
        assertEquals(listOf(bookmark), decoded.profiles.single().bookmarks)
        assertTrue(BrowserProfile(name = "B").bookmarks.isEmpty())
    }

    @Test fun historyIsSavedPerProfileAndOldProfilesStillLoad() {
        val visit = HistoryEntry("https://example.com", 1234L)
        val profile = BrowserProfile(name = "A", history = listOf(visit))
        val decoded = kotlinx.serialization.json.Json.decodeFromString<AppData>(
            kotlinx.serialization.json.Json.encodeToString(AppData().upsert(profile))
        )
        assertEquals(listOf(visit), decoded.profiles.single().history)
        assertTrue(BrowserProfile(name = "B").history.isEmpty())
        val old = """{"profiles":[{"id":"1","name":"A","storageId":"p_1"}]}"""
        assertTrue(kotlinx.serialization.json.Json.decodeFromString<AppData>(old).profiles.single().history.isEmpty())
    }

    @Test fun privacyProtectionsDefaultToEnabledAndCanBeChangedPerProfile() {
        val profile = BrowserProfile(name = "Private")
        assertTrue(profile.blockTrackers)
        assertTrue(profile.blockThirdPartyCookies)
        val relaxed = profile.copy(blockTrackers = false, blockThirdPartyCookies = false)
        assertTrue(!relaxed.blockTrackers)
        assertTrue(!relaxed.blockThirdPartyCookies)
    }

    @Test fun olderSavedProfilesKeepPrivacyProtectionDefaults() {
        val old = """{"profiles":[{"id":"1","name":"A","storageId":"p_1"}]}"""
        val profile = kotlinx.serialization.json.Json.decodeFromString<AppData>(old).profiles.single()
        assertTrue(profile.blockTrackers)
        assertTrue(profile.blockThirdPartyCookies)
    }

    @Test fun fingerprintConfigurationValidatesAndDefaultsToNativeValues() {
        val defaults = FingerprintConfig()
        assertNull(defaults.validationError())
        assertNull(FingerprintConfig(languageTag = "en-AU", timeZoneId = "Australia/Melbourne", hardwareConcurrency = 8, deviceMemoryGb = 8).validationError())
        assertNotNull(FingerprintConfig(languageTag = "not a valid tag!").validationError())
        assertNotNull(FingerprintConfig(timeZoneId = "Mars/Olympus").validationError())
        assertNotNull(FingerprintConfig(hardwareConcurrency = 129).validationError())
        assertNotNull(FingerprintConfig(deviceMemoryGb = 65).validationError())
        assertNotNull(FingerprintConfig(customUserAgent = "UA\r\nInjected: yes").validationError())
    }

    @Test fun fingerprintSettingsAreSavedPerProfileAndOldProfilesStillLoad() {
        val config = FingerprintConfig(
            customUserAgent = "ExampleBrowser/1.0",
            languageTag = "en-AU",
            timeZoneId = "Australia/Melbourne",
            hardwareConcurrency = 8,
            deviceMemoryGb = 8,
        )
        val profile = BrowserProfile(name = "A", fingerprint = config)
        assertEquals(config, profile.fingerprint)
        val old = """{"profiles":[{"id":"1","name":"A","storageId":"p_1"}]}"""
        val decoded = kotlinx.serialization.json.Json.decodeFromString<AppData>(old).profiles.single()
        assertEquals(FingerprintConfig(), decoded.fingerprint)
    }

    @Test fun fingerprintSnapshotsPersistSeparatelyPerProfileAndOldProfilesLoad() {
        val snapshot = listOf(
            FingerprintValue("Platform", "Linux armv8l"),
            FingerprintValue("Timezone", "Australia/Melbourne"),
        )
        val profile = BrowserProfile(name = "A", fingerprintSnapshot = snapshot, fingerprintSnapshotAt = 1234L)
        val decoded = kotlinx.serialization.json.Json.decodeFromString<AppData>(
            kotlinx.serialization.json.Json.encodeToString(AppData().upsert(profile))
        ).profiles.single()
        assertEquals(snapshot, decoded.fingerprintSnapshot)
        assertEquals(1234L, decoded.fingerprintSnapshotAt)
        assertTrue(BrowserProfile(name = "B").fingerprintSnapshot.isEmpty())
        val old = """{"profiles":[{"id":"1","name":"A","storageId":"p_1"}]}"""
        val oldProfile = kotlinx.serialization.json.Json.decodeFromString<AppData>(old).profiles.single()
        assertTrue(oldProfile.fingerprintSnapshot.isEmpty())
        assertEquals(0L, oldProfile.fingerprintSnapshotAt)
    }

    @Test fun trackerReportsAccumulatePerProfileAndKeepUniqueHosts() {
        val profile = BrowserProfile(name = "A")
            .recordTrackerBlocks(3, listOf("Tracker.Example", "ads.example"))
            .recordTrackerBlocks(2, listOf("tracker.example", "pixel.example"))
        assertEquals(5L, profile.blockedTrackerRequests)
        assertEquals(listOf("tracker.example", "ads.example", "pixel.example"), profile.blockedTrackerHosts)
        assertEquals(0L, BrowserProfile(name = "B").blockedTrackerRequests)
    }

    @Test fun oldProfilesLoadWithEmptyTrackerReports() {
        val old = """{"profiles":[{"id":"1","name":"A","storageId":"p_1"}]}"""
        val profile = kotlinx.serialization.json.Json.decodeFromString<AppData>(old).profiles.single()
        assertEquals(0L, profile.blockedTrackerRequests)
        assertTrue(profile.blockedTrackerHosts.isEmpty())
    }

    @Test fun trackerProtectionBlocksKnownTrackerHosts() {
        assertTrue(TrackerProtection.shouldBlock("https://www.google-analytics.com/collect?v=1"))
        assertTrue(TrackerProtection.shouldBlock("https://connect.facebook.net/en_US/fbevents.js"))
        assertTrue(TrackerProtection.shouldBlock("https://sub.hotjar.com/script.js"))
    }

    @Test fun trackerProtectionDoesNotBlockLookalikeOrOrdinaryHosts() {
        assertTrue(!TrackerProtection.shouldBlock("https://example.com/page"))
        assertTrue(!TrackerProtection.shouldBlock("https://notgoogle-analytics.com/collect"))
        assertTrue(!TrackerProtection.shouldBlock("https://google-analytics.com.example.org/collect"))
        assertTrue(!TrackerProtection.shouldBlock("not a url"))
    }

    @Test fun temporaryProfilesAreRemovedAfterRestartAndQueuedForErasure() {
        val regular = BrowserProfile(name = "Regular")
        val temporary = BrowserProfile(name = "Incognito", incognito = true)
        val cleaned = AppData().upsert(regular).upsert(temporary).removeTemporaryProfiles()
        assertEquals(listOf(regular), cleaned.profiles)
        assertTrue(temporary.storageId in cleaned.pendingErase)
    }

    @Test fun websitePermissionDefaultsAreSafeAndProfileSpecific() {
        val first = BrowserProfile(name = "A")
        val second = first.copy(name = "B", permissions = ProfilePermissions(camera = true, downloads = false))
        assertTrue(!first.permissions.camera)
        assertTrue(!first.permissions.microphone)
        assertTrue(!first.permissions.location)
        assertTrue(first.permissions.downloads)
        assertTrue(second.permissions.camera)
        assertTrue(!second.permissions.downloads)
    }

    @Test fun encryptedBackupRoundTripsSettingsBookmarksAndOptionalHistory() {
        val profile = BrowserProfile(
            name = "Client profile",
            startUrl = "https://example.com",
            proxy = proxy(),
            bookmarks = listOf(Bookmark("Saved", "https://saved.example")),
            history = listOf(HistoryEntry("https://visited.example", 123L)),
            permissions = ProfilePermissions(camera = true, downloads = false),
        )
        val source = AppData().upsert(profile)
        val encrypted = ProfileBackup.export(source, "correct horse".toCharArray(), includeHistory = true)
        assertTrue(!encrypted.toString(Charsets.ISO_8859_1).contains("Client profile"))
        val imported = ProfileBackup.import(encrypted, "correct horse".toCharArray()).single()
        assertEquals(profile.name, imported.name)
        assertEquals(profile.bookmarks, imported.bookmarks)
        assertEquals(profile.history, imported.history)
        assertEquals(profile.proxy, imported.proxy)
        assertEquals(profile.permissions, imported.permissions)

        val withoutHistory = ProfileBackup.export(source, "another pass".toCharArray(), includeHistory = false)
        val importedWithoutHistory = ProfileBackup.import(withoutHistory, "another pass".toCharArray()).single()
        assertTrue(importedWithoutHistory.history.isEmpty())
        assertEquals(profile.bookmarks, importedWithoutHistory.bookmarks)
    }

    @Test fun backupRestoreUsesFreshProfileAndWebStorageIds() {
        val original = BrowserProfile(name = "Existing")
        val imported = ProfileBackup.import(
            ProfileBackup.export(AppData().upsert(original), "safe-password".toCharArray(), false),
            "safe-password".toCharArray(),
        )
        val merged = ProfileBackup.merge(AppData().upsert(original), imported)
        assertEquals(2, merged.profiles.size)
        assertNotEquals(original.id, merged.profiles.last().id)
        assertNotEquals(original.storageId, merged.profiles.last().storageId)
        assertEquals("Existing (2)", merged.profiles.last().name)
    }

    @Test fun wrongBackupPasswordIsRejected() {
        val blob = ProfileBackup.export(AppData().upsert(BrowserProfile(name = "A")), "correct-password".toCharArray(), false)
        val error = runCatching { ProfileBackup.import(blob, "wrong-password".toCharArray()) }.exceptionOrNull()
        assertNotNull(error)
    }

    @Test fun sitePermissionOriginsAreNormalisedAndRejectNonWebSchemes() {
        assertEquals("https://example.com", SitePermissionRule.normaliseOrigin("https://Example.com/path?q=1"))
        assertEquals("https://example.com:8443", SitePermissionRule.normaliseOrigin("https://EXAMPLE.com:8443/login"))
        assertEquals("http://example.com:8080", SitePermissionRule.normaliseOrigin("http://example.com:8080/"))
        assertNull(SitePermissionRule.normaliseOrigin("file:///sdcard/test"))
        assertNull(SitePermissionRule.normaliseOrigin("javascript:alert(1)"))
        assertNull(SitePermissionRule.normaliseOrigin("not a url"))
    }

    @Test fun sitePermissionRulesDenyByDefaultAndGrantOnlyNamedCapabilities() {
        val rule = SitePermissionRule("https://example.com", camera = true)
        assertTrue(rule.allows("camera"))
        assertTrue(!rule.allows("microphone"))
        assertTrue(!rule.allows("location"))
        assertTrue(!rule.allows("clipboard"))
        assertTrue(!SitePermissionRule("https://other.example").allows("camera"))
    }

    @Test fun sitePermissionRulesPersistPerProfileAndOldProfilesRemainCompatible() {
        val rules = listOf(
            SitePermissionRule("https://camera.example", camera = true),
            SitePermissionRule("https://maps.example", location = true),
        )
        val profile = BrowserProfile(name = "A", sitePermissions = rules)
        val decoded = kotlinx.serialization.json.Json.decodeFromString<AppData>(
            kotlinx.serialization.json.Json.encodeToString(AppData().upsert(profile))
        ).profiles.single()
        assertEquals(rules, decoded.sitePermissions)
        assertTrue(BrowserProfile(name = "B").sitePermissions.isEmpty())
        val old = """{"profiles":[{"id":"1","name":"A","storageId":"p_1"}]}"""
        assertTrue(kotlinx.serialization.json.Json.decodeFromString<AppData>(old).profiles.single().sitePermissions.isEmpty())
    }

    @Test fun profilesCanBeOrganisedIntoIndependentGroups() {
        val work = BrowserProfile(name = "Client A", profileGroup = "Work")
        val personal = BrowserProfile(name = "Email", profileGroup = "Personal")
        val data = AppData().upsert(work).upsert(personal)
        assertEquals(listOf("Work", "Personal"), data.profiles.map { it.profileGroup })
        assertNotEquals(data.profiles[0].storageId, data.profiles[1].storageId)
    }

    @Test fun profileGroupSurvivesSerializationAndEncryptedBackup() {
        val profile = BrowserProfile(name = "Shop", profileGroup = "Shopping")
        val decoded = kotlinx.serialization.json.Json.decodeFromString<AppData>(
            kotlinx.serialization.json.Json.encodeToString(AppData().upsert(profile))
        )
        assertEquals("Shopping", decoded.profiles.single().profileGroup)
        val restored = ProfileBackup.import(
            ProfileBackup.export(AppData().upsert(profile), "group-password".toCharArray(), false),
            "group-password".toCharArray(),
        ).single()
        assertEquals("Shopping", restored.profileGroup)
        val old = """{"profiles":[{"id":"1","name":"Old","storageId":"p_1"}]}"""
        assertEquals("General", kotlinx.serialization.json.Json.decodeFromString<AppData>(old).profiles.single().profileGroup)
    }

    @Test fun savedBrowsingSessionsPersistInProfilesAndEncryptedBackups() {
        val saved = SavedBrowserSession(
            name = "Work research",
            tabs = listOf(
                SavedBrowserTab("Mail", "https://mail.example"),
                SavedBrowserTab("Docs", "https://docs.example"),
            ),
            activeTabIndex = 1,
            savedAt = 456L,
        )
        val profile = BrowserProfile(name = "Work", savedSessions = listOf(saved))
        val decoded = kotlinx.serialization.json.Json.decodeFromString<AppData>(
            kotlinx.serialization.json.Json.encodeToString(AppData().upsert(profile))
        ).profiles.single()
        assertEquals(listOf(saved), decoded.savedSessions)
        val restored = ProfileBackup.import(
            ProfileBackup.export(AppData().upsert(profile), "session-password".toCharArray(), false),
            "session-password".toCharArray(),
        ).single()
        assertEquals(listOf(saved), restored.savedSessions)
    }

    @Test fun oldProfilesLoadWithoutSavedSessionsAndDuplicatesStartWithoutThem() {
        val old = """{"profiles":[{"id":"old","name":"Old","storageId":"p_old"}]}"""
        val decoded = kotlinx.serialization.json.Json.decodeFromString<AppData>(old)
        assertTrue(decoded.profiles.single().savedSessions.isEmpty())
        val profile = BrowserProfile(
            name = "Research",
            savedSessions = listOf(SavedBrowserSession(name = "Reading", tabs = listOf(SavedBrowserTab("Page", "https://example.com")))),
        )
        val duplicate = AppData().upsert(profile).duplicate(profile.id).profiles.last()
        assertTrue(duplicate.savedSessions.isEmpty())
        assertTrue(duplicate.assignedDomains.isEmpty())
    }

    @Test fun domainRoutingNormalisesDomainsAndMatchesSubdomains() {
        assertEquals("example.com", DomainRouting.normaliseDomain("HTTPS://Example.COM/path"))
        assertTrue(DomainRouting.matches("mail.example.com", "example.com"))
        assertTrue(DomainRouting.matches("example.com", "example.com"))
        assertTrue(!DomainRouting.matches("notexample.com", "example.com"))
        assertTrue(!DomainRouting.matches("example.org", "example.com"))
    }

    @Test fun domainRoutingSelectsOnlyAnotherAssignedProfile() {
        val work = BrowserProfile(name = "Work", assignedDomains = listOf("work.example.com"))
        val personal = BrowserProfile(name = "Personal")
        assertEquals(work.id, DomainRouting.profileForUrl(listOf(work, personal), "https://mail.work.example.com/inbox", personal.id)?.id)
        assertNull(DomainRouting.profileForUrl(listOf(work, personal), "https://other.example.com", personal.id))
        assertNull(DomainRouting.profileForUrl(listOf(work, personal), "https://mail.work.example.com", work.id))
    }

    @Test fun customTrackerRulesAllowOverridesAndBlockSubdomains() {
        assertTrue(TrackerProtection.shouldBlock("https://ads.custom.example/script.js", listOf("custom.example")))
        assertTrue(!TrackerProtection.shouldBlock("https://ads.custom.example/script.js", listOf("custom.example"), listOf("ads.custom.example")))
        assertTrue(!TrackerProtection.shouldBlock("https://ordinary.example/page", listOf("ads.example")))
    }

    @Test fun domainAssignmentsParseCommaSeparatedDomainsAndRejectInvalidEntries() {
        assertEquals(listOf("example.com", "docs.example.org"), DomainRouting.parseAssignments("Example.com, https://docs.example.org/path"))
        assertNull(DomainRouting.parseAssignments("example.com, not a domain"))
    }
}
