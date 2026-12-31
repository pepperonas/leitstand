package io.celox.leitstand.ui.images

import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.celox.leitstand.images.PHOTOS_DIR
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** The camera app is a stand-in that writes to the address it is given, as a real one does. */
@RunWith(AndroidJUnit4::class)
class TakePhotoTest {
    @get:Rule val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val dir = File(context.cacheDir, PHOTOS_DIR)
    private val got = mutableListOf<List<Uri>>()
    private var missing = false
    private var code = 0
    private var target: Uri? = null
    private val registry = object : ActivityResultRegistry() {
        override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
            if (missing) throw ActivityNotFoundException()
            assertTrue(contract is ActivityResultContracts.TakePicture)
            code = requestCode
            target = input as Uri
        }
    }
    private val owner = object : ActivityResultRegistryOwner { override val activityResultRegistry = registry }
    private val restore = StateRestorationTester(compose)

    /**
     * FileProvider keeps its path strategy in a static map, built from the first context's cache
     * dir; every Robolectric test gets a fresh data dir, so a strategy from an earlier test would
     * point elsewhere. On a device there is one cache dir for the process.
     */
    @org.junit.Before
    fun forgetFileProviderStrategies() {
        val f = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache")
        f.isAccessible = true
        synchronized(f.get(null)!!) { (f.get(null) as HashMap<*, *>).clear() }
    }

    @After fun tearDown() { dir.deleteRecursively() }

    private fun open() {
        restore.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                AttachButton(enabled = true, onImages = { got += it }, onFiles = {}, contentDescription = "clip")
            }
        }
        compose.onNodeWithContentDescription("clip").performClick()
        compose.onNodeWithTag(ATTACH_MENU_PHOTO_TAG).performClick()
        compose.waitForIdle()
    }

    private fun shoot() = context.contentResolver.openOutputStream(target!!)!!.use { it.write(byteArrayOf(1, 2, 3)) }
    private fun back(taken: Boolean) { compose.runOnUiThread { registry.dispatchResult(code, taken) }; compose.waitForIdle() }

    @Test fun thePhotoIsHandedOver() {
        open()
        assertEquals("content", target!!.scheme)
        shoot()
        back(true)
        val file = File(got.single().single().path!!)
        assertEquals("file", got.single().single().scheme)
        assertEquals(dir.canonicalFile, file.canonicalFile.parentFile)
        assertEquals(3L, file.length())
    }

    @Test fun cancellingLeavesNothingBehind() {
        open()
        shoot()
        back(false)
        assertTrue(got.isEmpty())
        assertEquals(0, dir.listFiles()!!.size)
    }

    @Test fun anEmptyPhotoIsNone() {
        open()
        back(true)
        assertTrue(got.isEmpty())
    }

    @Test fun thePhotoArrivesAlthoughTheAppWasEndedBehindTheCamera() {
        open()
        shoot()
        restore.emulateSavedInstanceStateRestore()
        back(true)
        assertEquals(1, got.size)
    }

    @Test fun aPhoneWithoutACameraAppDoesNotCrash() {
        missing = true
        open()
        assertEquals("No camera app found.", org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
        assertTrue(got.isEmpty())
    }
}
