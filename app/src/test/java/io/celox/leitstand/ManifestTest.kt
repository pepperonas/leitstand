package io.celox.leitstand

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * What Leitstand may do lives in the manifest, and what leaves the phone in a backup lives in the
 * two backup rule files. Both pinned here so a change cannot slip in unnoticed.
 */
class ManifestTest {

    private val main = File("src/main").takeIf { it.exists() } ?: File("app/src/main")
    private val manifest = File(main, "AndroidManifest.xml").readText()

    private val permissions =
        Regex("""<uses-permission\s+android:name="([^"]+)"""").findAll(manifest).map { it.groupValues[1] }.toSet()

    /**
     * What the built APK requests: the merged manifest, libraries included (WorkManager brings its
     * own). Its path comes from the test config AGP generates for Robolectric.
     */
    private val merged: String by lazy {
        val props = java.util.Properties()
        javaClass.classLoader!!.getResourceAsStream("com/android/tools/test_config.properties")!!.use(props::load)
        val path = props.getProperty("android_merged_manifest") ?: error("no merged manifest in test_config.properties")
        val file = File(path).takeIf { it.exists() } ?: File("app", path)
        file.readText()
    }

    private fun permissionsOf(xml: String) =
        Regex("""<uses-permission\s+android:name="([^"]+)"""").findAll(xml).map { it.groupValues[1] }.toSet()

    private val expectedPermissions = setOf(
        // SSH to the user's own servers; the update check and download.
        "android.permission.INTERNET",
        // Handing the verified update to Android's installer.
        "android.permission.REQUEST_INSTALL_PACKAGES",
        // "Version x is available" — asked when the check is switched on by hand, or once when an
        // update is first offered on the host list.
        "android.permission.POST_NOTIFICATIONS",
        // WorkManager (the daily check) merges these in; declared so the source lists them too.
        "android.permission.ACCESS_NETWORK_STATE",
        "android.permission.WAKE_LOCK",
        // SessionService keeps open SSH shells and active agent checks connected in background.
        "android.permission.FOREGROUND_SERVICE",
        "android.permission.FOREGROUND_SERVICE_SPECIAL_USE",
        // Voice recordings attached to a prompt, asked on first use.
        "android.permission.RECORD_AUDIO",
    )

    /** WorkManager's own addition, present in the APK although not declared here. */
    private val mergedByWorkManager = setOf(
        "android.permission.RECEIVE_BOOT_COMPLETED",
        // androidx.biometric, for the optional app lock: normal permissions, no prompt, only the
        // right to show Android's own fingerprint dialog.
        "android.permission.USE_BIOMETRIC",
        "android.permission.USE_FINGERPRINT",
    )

    @Test
    fun noInternetLessManifest() {
        assertTrue("an SSH client without INTERNET cannot connect", "android.permission.INTERNET" in permissions)
    }

    @Test
    fun exactlyTheExpectedPermissions() {
        assertEquals(expectedPermissions, permissions)
    }

    /**
     * The APK requests exactly these. Aside: the app's own signature permission AndroidX core adds
     * for unexported dynamic receivers, and REORDER_TASKS, which compose ui-test-manifest brings into
     * the unit-test variant of the merged manifest only (absent from the debug and release APK).
     */
    @Test
    fun exactlyTheExpectedPermissionsInTheBuiltApk() {
        val aside = setOf("io.celox.leitstand.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION", "android.permission.REORDER_TASKS")
        assertEquals(expectedPermissions + mergedByWorkManager, permissionsOf(merged) - aside)
    }

    /**
     * Silent self-updates would need this; the app must never ask for it (every update goes
     * through Android's confirmation). The gateway does not call setRequireUserAction either.
     */
    @Test
    fun neverInstallsWithoutTheUser() {
        val p = "android.permission.UPDATE_PACKAGES_WITHOUT_USER_ACTION"
        assertTrue(p !in permissions && p !in permissionsOf(merged))
        val gateway = File(main, "java/io/celox/leitstand/update/AndroidInstallGateway.kt").readText()
        assertTrue(Regex("""setRequireUserAction\s*\(""").find(gateway) == null)
    }

    private fun activityBlock(): String =
        Regex("""<activity\b[\s\S]*?</activity>""").find(manifest)?.value ?: error("no activity")

    /** The app is a share target for images and nothing else: one MIME filter, the three actions. */
    @Test
    fun shareTargetAcceptsImagesOnly() {
        val activity = activityBlock()
        val mimeTypes = Regex("""<data\s+android:mimeType="([^"]+)"""").findAll(manifest).map { it.groupValues[1] }.toList()
        assertEquals(listOf("image/*"), mimeTypes)
        assertEquals("no other <data> element (scheme, host, ...)", 1, Regex("""<data\b""").findAll(manifest).count())
        val actions = Regex("""<action\s+android:name="([^"]+)"""").findAll(activity).map { it.groupValues[1] }.toSet()
        assertEquals(
            setOf("android.intent.action.MAIN", "android.intent.action.SEND", "android.intent.action.SEND_MULTIPLE"),
            actions,
        )
        assertEquals("one share filter, one launcher filter", 2, Regex("""<intent-filter>""").findAll(activity).count())
        assertEquals("one activity", 1, Regex("""<activity\b""").findAll(manifest).count())
    }

    /**
     * The update's receivers: the installer's result and "the app was replaced". Neither may be
     * reachable by other apps, and the second listens for nothing but its own package's update.
     */
    @Test
    fun updateReceiversAreNotExported() {
        val all = Regex("""<receiver\b[\s\S]*?(?:/>|</receiver>)""").findAll(manifest).map { it.value }.toList()
        fun nameOf(block: String) = Regex("""android:name="([^"]+)"""").find(block)!!.groupValues[1]
        // The home-screen widget must be exported (the launcher's host sends to it): it hears
        // only the widget update and draws counts, nothing else.
        val widget = all.single { nameOf(it) == ".status.AgentWidget" }
        assertTrue(widget.contains("""android:exported="true""""))
        assertEquals(
            listOf("android.appwidget.action.APPWIDGET_UPDATE"),
            Regex("""<action\s+android:name="([^"]+)"""").findAll(widget).map { it.groupValues[1] }.toList(),
        )
        val receivers = all - widget
        val names = receivers.map(::nameOf)
        assertEquals(listOf(".notify.AgentReplyReceiver", ".update.InstallResultReceiver", ".update.PackageReplacedReceiver"), names)
        receivers.forEach { assertTrue("exported: $it", it.contains("""android:exported="false"""")) }
        // The answer buttons of agent notifications: no intent filter, only our own PendingIntents reach it.
        assertTrue(!receivers[0].contains("<intent-filter"))
        val replaced = receivers[2]
        assertEquals(
            listOf("android.intent.action.MY_PACKAGE_REPLACED"),
            Regex("""<action\s+android:name="([^"]+)"""").findAll(replaced).map { it.groupValues[1] }.toList(),
        )
        val services = Regex("""<service\b[\s\S]*?(?:/>|</service>)""").findAll(manifest).map { it.value }.toList()
        // The Quick Settings tile is exported, but only the system can bind it.
        val tile = services.single { it.contains("""android:name=".status.AgentTileService"""") }
        assertTrue(tile.contains("""android:permission="android.permission.BIND_QUICK_SETTINGS_TILE""""))
        assertEquals(
            listOf("android.service.quicksettings.action.QS_TILE"),
            Regex("""<action\s+android:name="([^"]+)"""").findAll(tile).map { it.groupValues[1] }.toList(),
        )
        assertEquals("SessionService and the tile", 2, services.size)
        val service = (services - tile).single()
        assertTrue(service.contains("""android:name=".session.SessionService""""))
        assertTrue(service.contains("""android:exported="false""""))
        assertTrue(service.contains("""android:foregroundServiceType="specialUse""""))
        val providers = Regex("""<provider\b[\s\S]*?(?:/>|</provider>)""").findAll(manifest).map { it.value }.toList()
        assertEquals("only the FileProvider for fetched files", 1, providers.size)
    }

    /**
     * The one provider shares files fetched by the Files screen: unexported, readable only through
     * a per-intent grant, and limited to cache/remote-files and the photo a camera app is writing for us
     * — never the database or the vault.
     */
    @Test
    fun fileProviderExposesOnlyFetchedFiles() {
        val provider = Regex("""<provider\b[\s\S]*?</provider>""").find(manifest)!!.value
        assertTrue(provider.contains("""android:name="androidx.core.content.FileProvider""""))
        assertTrue(provider.contains("""android:authorities="${'$'}{applicationId}.files""""))
        assertTrue(provider.contains("""android:exported="false""""))
        assertTrue(provider.contains("""android:grantUriPermissions="true""""))
        assertTrue(provider.contains("""android:resource="@xml/file_paths""""))
        val paths = File(main, "res/xml/file_paths.xml").readText()
        val entries = Regex("""<([a-z-]+-path)\s+name="[^"]+"\s+path="([^"]*)"""").findAll(paths).map { it.groupValues[1] to it.groupValues[2] }.toList()
        assertEquals(listOf("cache-path" to "${io.celox.leitstand.files.FileCache.DIR}/", "cache-path" to "${io.celox.leitstand.images.PHOTOS_DIR}/"), entries)
    }

    /** The phone's camera app takes the photo. Declaring the permission would make Android refuse even that until it is granted. */
    @Test
    fun noCameraPermission() {
        assertTrue("permission.CAMERA" !in manifest)
        assertTrue("permission.CAMERA" !in merged)
    }

    /** In the built APK too: our receivers stay unexported after merging. */
    @Test
    fun updateReceiversAreNotExportedInTheBuiltApk() {
        for (name in listOf("io.celox.leitstand.notify.AgentReplyReceiver", "io.celox.leitstand.update.InstallResultReceiver", "io.celox.leitstand.update.PackageReplacedReceiver")) {
            val block = Regex("""<receiver\b[^>]*android:name="${Regex.escape(name)}"[^>]*>""").find(merged)?.value
                ?: error("$name missing in merged manifest")
            assertTrue("exported: $block", block.contains("""android:exported="false""""))
        }
    }

    @Test
    fun backupRulesAreWiredUp() {
        assertTrue(manifest.contains("""android:dataExtractionRules="@xml/data_extraction_rules""""))
        assertTrue(manifest.contains("""android:fullBackupContent="@xml/backup_rules""""))
    }

    /**
     * Encrypted private keys live in the database; the vault (its key-wrapping state) in its own
     * shared preferences and files. A backup would carry them off the device — and could not even
     * be decrypted elsewhere, because the AndroidKeyStore key never leaves the phone.
     */
    @Test
    fun backupExcludesSecrets() {
        val extraction = File(main, "res/xml/data_extraction_rules.xml").readText()
        val legacy = File(main, "res/xml/backup_rules.xml").readText()

        fun excludes(xml: String, domain: String, path: String) =
            Regex("""<exclude\s+domain="$domain"\s+path="${Regex.escape(path)}"\s*/>""").containsMatchIn(xml)

        // data_extraction_rules has two sections; both must exclude the secrets.
        for (section in listOf("cloud-backup", "device-transfer")) {
            val body = Regex("""<$section[^>]*>([\s\S]*?)</$section>""").find(extraction)?.groupValues?.get(1)
                ?: error("data_extraction_rules.xml has no <$section>")
            assertSecrets(section) { domain, path -> excludes(body, domain, path) }
        }
        assertSecrets("backup_rules.xml") { domain, path -> excludes(legacy, domain, path) }
    }

    private fun assertSecrets(where: String, excludes: (String, String) -> Boolean) {
        val expected = listOf(
            "database" to StorageNames.DATABASE,
            "database" to "${StorageNames.DATABASE}-wal",
            "database" to "${StorageNames.DATABASE}-shm",
            // Rollback journal: Room falls back from WAL to TRUNCATE on low-RAM devices.
            "database" to "${StorageNames.DATABASE}-journal",
            "database" to StorageNames.LEDGER,
            "database" to "${StorageNames.LEDGER}-wal",
            "database" to "${StorageNames.LEDGER}-shm",
            "database" to "${StorageNames.LEDGER}-journal",
            "sharedpref" to "${StorageNames.VAULT_PREFS}.xml",
            "sharedpref" to "${StorageNames.BACKUP_PREFS}.xml",
            "file" to "${StorageNames.VAULT_DIR}/",
        )
        for ((domain, path) in expected) {
            assertTrue("$where does not exclude $domain/$path", excludes(domain, path))
        }
    }

    @Test
    fun databaseIsCalledLeitstandDb() {
        assertEquals("leitstand.db", StorageNames.DATABASE)
    }
}
