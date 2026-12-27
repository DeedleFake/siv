package dev.deedles.simpleimageviewer

import android.content.Intent
import android.content.Intent.*
import android.content.pm.ActivityInfo.*
import android.net.Uri
import android.view.ViewConfiguration.getLongPressTimeout
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w800dp-h1280dp-mdpi")
class MainActivityTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun twoFingerMenu(dx: Float, dy: Float) {
        val c = Offset(400f, 640f)
        val gap = Offset(30f, 0f)
        rule.mainClock.autoAdvance = false
        rule.onRoot().performTouchInput { down(0, c - gap); down(1, c + gap) }
        rule.mainClock.advanceTimeBy(getLongPressTimeout() + 200L)
        rule.onRoot().performTouchInput {
            moveTo(0, c - gap + Offset(dx, dy))
            moveTo(1, c + gap + Offset(dx, dy))
            up(0); up(1)
        }
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
    }

    @Test fun optimalOrientationRequests() {
        assertEquals(SCREEN_ORIENTATION_SENSOR_LANDSCAPE, optimalOrientationRequest(1600, 900))
        assertEquals(SCREEN_ORIENTATION_SENSOR_PORTRAIT, optimalOrientationRequest(900, 1600))
        assertEquals(SCREEN_ORIENTATION_SENSOR_PORTRAIT, optimalOrientationRequest(1000, 1000))
        assertEquals(SCREEN_ORIENTATION_UNSPECIFIED, optimalOrientationRequest(0, 0))
        assertEquals(SCREEN_ORIENTATION_UNSPECIFIED, optimalOrientationRequest(0, 500))
    }

    @Test fun intentImageUriExtractsViewAndSend() {
        val uri = Uri.parse("file:///tmp/a.png")
        assertEquals(uri, Intent(ACTION_VIEW, uri).imageUri())
        assertEquals(uri, Intent(ACTION_SEND).putExtra(EXTRA_STREAM, uri).imageUri())
        assertNull(Intent(ACTION_MAIN).imageUri())
        assertNull(Intent("other").imageUri())
    }

    @Test fun mainActivityHandlesNewIntent() {
        val ctrl = Robolectric.buildActivity(MainActivity::class.java, Intent(ACTION_VIEW, Uri.parse("file:///a.png"))).setup()
        ctrl.newIntent(Intent(ACTION_VIEW, Uri.parse("file:///b.png")))
        assertEquals(Uri.parse("file:///b.png"), ctrl.get().intent.imageUri())
    }

    @Test fun emptyStateShowsPrompt() {
        rule.setContent { ImageViewerScreen(null, {}, { _, _ -> }) }
        rule.onNodeWithText("No image selected", substring = true).assertIsDisplayed()
    }

    @Test fun menuTogglesBrightnessAutoRotateAndCancels() {
        val orients = mutableListOf<Pair<Int, Int>>()
        rule.setContent { ImageViewerScreen(Uri.EMPTY, {}, { w, h -> orients += w to h }) }
        assertTrue(rule.activity.window.attributes.screenBrightness < 0f)
        twoFingerMenu(100f, 58f)
        assertEquals(1f, rule.activity.window.attributes.screenBrightness, 0.001f)
        twoFingerMenu(0f, 0f)
        assertEquals(1f, rule.activity.window.attributes.screenBrightness, 0.001f)
        assertTrue(orients.isEmpty())
        twoFingerMenu(100f, 58f)
        assertEquals(-1f, rule.activity.window.attributes.screenBrightness, 0.001f)
        twoFingerMenu(-100f, 58f)
        assertEquals(listOf(0 to 0), orients)
        twoFingerMenu(-100f, 58f)
        assertEquals(listOf(0 to 0), orients)
    }

    @Test fun recreatePreservesPickedUri() {
        val ctrl = Robolectric.buildActivity(MainActivity::class.java, Intent(ACTION_MAIN)).setup()
        val f = MainActivity::class.java.getDeclaredField("imageUri\$delegate").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (f.get(ctrl.get()) as androidx.compose.runtime.MutableState<Uri?>).value = Uri.parse("file:///picked.png")
        ctrl.recreate()
        @Suppress("UNCHECKED_CAST")
        assertEquals(Uri.parse("file:///picked.png"), (f.get(ctrl.get()) as androidx.compose.runtime.MutableState<Uri?>).value)
    }

    @Test fun nullUriResetsOrientation() {
        var uri by androidx.compose.runtime.mutableStateOf<Uri?>(Uri.EMPTY)
        val orients = mutableListOf<Pair<Int, Int>>()
        rule.setContent { ImageViewerScreen(uri, { uri = it }, { w, h -> orients += w to h }) }
        rule.runOnUiThread { uri = null }
        rule.waitForIdle()
        assertEquals(listOf(0 to 0), orients)
    }

    @Test fun launcherNewIntentPreservesActiveUri() {
        val f = MainActivity::class.java.getDeclaredField("imageUri\$delegate").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        fun state(a: MainActivity) = f.get(a) as androidx.compose.runtime.MutableState<Uri?>

        val viewUri = Uri.parse("file:///a.png")
        val viewCtrl = Robolectric.buildActivity(MainActivity::class.java, Intent(ACTION_VIEW, viewUri)).setup()
        viewCtrl.newIntent(Intent(ACTION_MAIN))
        assertEquals(viewUri, viewCtrl.get().intent.imageUri())
        assertEquals(viewUri, state(viewCtrl.get()).value)

        val pickedUri = Uri.parse("file:///picked.png")
        val mainCtrl = Robolectric.buildActivity(MainActivity::class.java, Intent(ACTION_MAIN)).setup()
        state(mainCtrl.get()).value = pickedUri
        mainCtrl.newIntent(Intent(ACTION_MAIN))
        assertEquals(pickedUri, state(mainCtrl.get()).value)
    }

    @Test fun loadErrorShowsPrompt() {
        rule.setContent { ImageViewerScreen(Uri.parse("file:///nonexistent/missing.png"), {}, { _, _ -> }) }
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithText("Unable to load image", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Unable to load image", substring = true).assertIsDisplayed()
    }

    @Test fun systemBarsRehiddenOnResumeAndWindowFocus() {
        val ctrl = Robolectric.buildActivity(MainActivity::class.java, Intent(ACTION_VIEW, Uri.parse("file:///a.png"))).setup()
        val ic = ctrl.get().window.insetsController!!
        val bars = android.view.WindowInsets.Type.systemBars()
        assertEquals(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE, ic.systemBarsBehavior)

        ic.systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_DEFAULT
        ic.show(bars)
        ctrl.pause().resume()
        assertEquals(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE, ic.systemBarsBehavior)

        ic.systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_DEFAULT
        ctrl.get().onWindowFocusChanged(false)
        assertEquals(android.view.WindowInsetsController.BEHAVIOR_DEFAULT, ic.systemBarsBehavior)
        ctrl.get().onWindowFocusChanged(true)
        assertEquals(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE, ic.systemBarsBehavior)
    }

    @Test
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun recreatePreservesOrientedAndUnlocksOnLoadError() {
        val restoration = androidx.compose.ui.test.junit4.StateRestorationTester(rule)
        val tmp = java.io.File.createTempFile("siv-orient-", ".png")
        val bi = java.awt.image.BufferedImage(16, 8, java.awt.image.BufferedImage.TYPE_INT_ARGB)
        javax.imageio.ImageIO.write(bi, "png", tmp)
        var currentUri by mutableStateOf<Uri?>(Uri.fromFile(tmp))
        val orients = mutableListOf<Pair<Int, Int>>()

        try {
            restoration.setContent {
                ImageViewerScreen(currentUri, { currentUri = it }, { ow, oh -> orients += ow to oh })
            }
            rule.waitUntil(timeoutMillis = 5_000) { orients.any { it.first > 0 && it.second > 0 } }
            assertEquals(16 to 8, orients.last())

            // Simulate recreation followed by loading a missing image: orientation must unlock to (0, 0).
            tmp.delete()
            currentUri = Uri.parse("file:///nonexistent/after-recreate.png")
            restoration.emulateSavedInstanceStateRestore()
            rule.waitUntil(timeoutMillis = 5_000) { orients.last() == (0 to 0) }
            assertEquals(0 to 0, orients.last())
        } finally {
            tmp.delete()
        }
    }
}
