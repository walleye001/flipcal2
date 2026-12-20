package com.evdeman.flip2calendar

import android.content.Context
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import java.io.File
import java.util.Properties
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

@RunWith(RobolectricTestRunner::class)
class BackupPrivacyTest {
    @Test
    @Config(sdk = [29])
    fun legacyBackupExcludesAccountAndFeedDataButKeepsDeviceDatabase() {
        val context = RuntimeEnvironment.getApplication()
        val scheme = ReflectionHelpers.callStaticMethod<Any>(
            Class.forName("android.app.backup.FullBackup"), "getBackupScheme",
            ClassParameter.from(Context::class.java, context)
        )
        assertSensitiveDataExcluded(context, scheme)
    }

    @Test
    @Config(sdk = [31])
    fun cloudBackupAndDeviceTransferExcludeAccountAndFeedData() {
        val context = RuntimeEnvironment.getApplication()
        // Robolectric does not populate the API-31 extraction-rules field from the manifest.
        val config = Properties().apply {
            requireNotNull(BackupPrivacyTest::class.java.getResourceAsStream("/com/android/tools/test_config.properties"))
                .use(::load)
        }
        val manifest = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(File(config.getProperty("android_merged_manifest")))
        val application = manifest.getElementsByTagName("application").item(0) as Element
        val resource = application.getAttributeNS("http://schemas.android.com/apk/res/android", "dataExtractionRules")
        val rules = context.resources.getIdentifier(resource.removePrefix("@xml/"), "xml", context.packageName)
        assertTrue("Merged manifest must reference valid extraction rules", rules != 0)
        ReflectionHelpers.setField(context.applicationInfo, "dataExtractionRulesRes", rules)
        for (operation in listOf(0, 1)) {
            val scheme = ReflectionHelpers.callStaticMethod<Any>(
                Class.forName("android.app.backup.FullBackup"), "getBackupScheme",
                ClassParameter.from(Context::class.java, context),
                ClassParameter.from(Int::class.javaPrimitiveType!!, operation)
            )
            assertSensitiveDataExcluded(context, scheme)
        }
    }

    private fun assertSensitiveDataExcluded(context: Context, scheme: Any) {
        val storage = ReflectionHelpers.callInstanceMethod<Context>(
            context, "createCredentialProtectedStorageContext"
        )
        val excludes = ReflectionHelpers.callInstanceMethod<Set<Any>>(
            scheme, "maybeParseAndGetCanonicalExcludePaths"
        ).map { ReflectionHelpers.callInstanceMethod<String>(it, "getPath") }
        fun isExcluded(file: File): Boolean {
            val path = file.canonicalPath.replace('\\', '/')
            return excludes.any {
                val excluded = it.replace('\\', '/').trimEnd('/')
                path == excluded || path.startsWith("$excluded/")
            }
        }
        fun preferencesPath(name: String): File =
            ReflectionHelpers.callInstanceMethod(storage, "getSharedPreferencesPath",
                ClassParameter.from(String::class.java, name))
        assertTrue(isExcluded(preferencesPath(MainActivity.PREFS_NAME)))
        assertTrue(isExcluded(preferencesPath(IcsFeedRepository.PREFS_NAME)))
        assertTrue(isExcluded(File(storage.filesDir, "google-event-snapshot.json")))
        assertFalse(isExcluded(storage.getDatabasePath("local-calendar.db")))
    }
}
