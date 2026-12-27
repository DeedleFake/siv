package dev.deedles.simpleimageviewer.ui

import android.content.Context
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.SystemClock
import android.view.MotionEvent
import android.view.Surface.*
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewConfiguration.getLongPressTimeout
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.*
import dev.deedles.simpleimageviewer.ui.DisplayRotation.*
import dev.deedles.simpleimageviewer.ui.Orientation.*
import dev.deedles.simpleimageviewer.ui.Turn.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w1280dp-h1280dp-mdpi")
class ViewerUiTest {
    @get:Rule val rule = createComposeRule()
    private val port = Size(900f, 1600f)
    private val land = Size(1600f, 900f)
    private var w by mutableStateOf(1280)
    private var h by mutableStateOf(800)
    private var img by mutableStateOf<Size?>(port)
    private var auto by mutableStateOf(true)
    private var rot by mutableStateOf(Rotation0)
    private var uri by mutableStateOf(Uri.EMPTY)

    private fun showViewer() {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            Box(Modifier.size(w.dp, h.dp)) {
                ZoomableAsyncImage(uri, { _, _ -> }, Modifier.rotateToFit(img, auto, rot).fillMaxSize())
            }
        }
        rule.mainClock.advanceTimeBy(1000)
    }

    private fun node() = rule.onNodeWithContentDescription("Image being viewed").fetchSemanticsNode()
    private fun bounds() = node().boundsInRoot
    private fun settle() = rule.mainClock.advanceTimeBy(3000)
    private fun change(f: () -> Unit) { rule.runOnUiThread { f(); Snapshot.sendApplyNotifications() }; rule.mainClock.advanceTimeBy(100) }
    private fun assertFilled(rotated: Boolean) {
        assertEquals(if (rotated) IntSize(h, w) else IntSize(w, h), node().size)
        val b = bounds()
        assertEquals(Rect(0f, 0f, w.toFloat(), h.toFloat()), Rect(b.left.toInt().toFloat(), b.top.toInt().toFloat(), b.right.toInt().toFloat(), b.bottom.toInt().toFloat()))
    }
    private fun marks() = rule.onNodeWithTag("s").fetchSemanticsNode().boundsInRoot.center to
        rule.onNodeWithTag("e").fetchSemanticsNode().boundsInRoot.center
    private fun assertCW(ww: Int, hh: Int) = assertEquals(Offset(ww - 5f, 5f) to Offset(ww - 5f, hh - 5f), marks())
    private fun assertCCW(ww: Int, hh: Int) = assertEquals(Offset(5f, hh - 5f) to Offset(5f, 5f), marks())
    private fun taps(pts: List<Offset>) = rule.onRoot().performTouchInput {
        pts.forEachIndexed { i, p -> if (i > 0) advanceEventTime(100); click(p) }
    }

    @Test fun rotateToFitDecisionMatrix() {
        val shaped = listOf(Portrait, Landscape)
        assertEquals(listOf(Landscape, Portrait, Square), listOf(Orientation.of(1600, 900), Orientation.of(900, 1600), Orientation.of(1000, 1000)))
        assertEquals(listOf(Landscape, Portrait, Square), listOf(Orientation.of(land), Orientation.of(port), Orientation.of(Size(1000f, 1000f))))
        for (im in shaped) for (wi in shaped) {
            assertEquals(im != wi, shouldRotateToFit(im, wi, true))
            assertFalse(shouldRotateToFit(im, wi, false))
        }
        assertEquals(DisplayRotation.entries, listOf(ROTATION_0, ROTATION_90, ROTATION_180, ROTATION_270).map(DisplayRotation::ofSurface))
        val landTurns = mapOf(Rotation0 to Clockwise, Rotation90 to CounterClockwise, Rotation180 to Clockwise, Rotation270 to Clockwise)
        val portTurns = mapOf(Rotation0 to CounterClockwise, Rotation90 to CounterClockwise, Rotation180 to Clockwise, Rotation270 to Clockwise)
        for (r in DisplayRotation.entries) {
            for (o in Orientation.entries) {
                assertNull(rotateToFitTurn(o, o, true, r))
                assertNull(rotateToFitTurn(null, o, true, r))
                assertFalse(shouldRotateToFit(Square, o, true))
                assertNull(rotateToFitTurn(Square, o, true, r))
                assertFalse(shouldRotateToFit(o, Square, true))
                assertNull(rotateToFitTurn(o, Square, true, r))
            }
            assertEquals(Square, naturalOrientation(Square, r))
            assertNull(rotateToFitTurn(Portrait, Landscape, false, r))
            assertNull(rotateToFitTurn(Landscape, Portrait, false, r))
            for (wi in shaped) {
                val win = if (r == Rotation0 || r == Rotation180) wi else wi.opposite!!
                assertEquals(wi, naturalOrientation(win, r))
                assertNotNull(rotateToFitTurn(win.opposite, win, true, r))
            }
            val lw = if (r == Rotation0 || r == Rotation180) Landscape else Portrait
            assertEquals(landTurns[r], rotateToFitTurn(lw.opposite, lw, true, r))
            val pw = lw.opposite!!
            assertEquals(portTurns[r], rotateToFitTurn(pw.opposite, pw, true, r))
        }
    }

    @Test fun displayRotationTracksLiveChanges() {
        var seen = Rotation0
        lateinit var view: View
        rule.setContent { view = LocalView.current; seen = rememberDisplayRotation() }
        assertEquals(Rotation0, seen)
        for ((sr, dr) in listOf(ROTATION_90 to Rotation90, ROTATION_180 to Rotation180, ROTATION_270 to Rotation270)) {
            rule.runOnUiThread { shadowOf(view.display).setRotation(sr) }
            rule.waitForIdle()
            assertEquals(dr, seen)
        }
    }

    @Test fun rotateToFitLayoutAndDynamicState() {
        img = null; showViewer(); assertFilled(false)
        change { img = port }; assertFilled(true)
        change { auto = false }; assertFilled(false)
        change { auto = true }; assertFilled(true)
        change { w = 800; h = 1280 }; assertFilled(false)
        change { img = land }; assertFilled(true)
        change { w = 1280; h = 800 }; assertFilled(false)
        change { img = Size(1000f, 1000f) }; assertFilled(false)
        change { w = 800; h = 1280 }; assertFilled(false)
        change { w = 1000; h = 1000; img = port }; assertFilled(false)
    }

    @Test fun rotateToFitTurnDirectionsAcrossAllRotations() {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            Box(Modifier.size(w.dp, h.dp)) {
                Box(Modifier.rotateToFit(img, true, rot).fillMaxSize()) {
                    Box(Modifier.size(10.dp).align(Alignment.TopStart).testTag("s"))
                    Box(Modifier.size(10.dp).align(Alignment.TopEnd).testTag("e"))
                }
            }
        }
        change { w = 800; h = 1280; img = land; rot = Rotation0 }; assertCCW(800, 1280)
        change { rot = Rotation180 }; assertCW(800, 1280)
        change { rot = Rotation90 }; assertCCW(800, 1280)
        change { rot = Rotation270 }; assertCW(800, 1280)
        change { rot = Rotation0 }; assertCCW(800, 1280)
        change { w = 1280; h = 800; img = port; rot = Rotation0 }; assertCW(1280, 800)
        change { rot = Rotation180 }; assertCW(1280, 800)
        change { rot = Rotation90 }; assertCCW(1280, 800)
        change { rot = Rotation270 }; assertCW(1280, 800)
        change { img = Size(1000f, 1000f); rot = Rotation0 }
        assertEquals(Offset(5f, 5f) to Offset(1275f, 5f), marks())
    }

    @Test fun rotatedDoubleTapAndDragStayInScreenSpace() {
        showViewer()
        for (ccw in listOf(false, true)) {
            if (ccw) change { w = 800; h = 1280; img = land }
            assertFilled(true)
            val mid = Offset(w / 2f, h / 2f)
            val tap = Offset(w - 100f, 100f)
            taps(listOf(tap, tap)); settle()
            val exp = tap + (mid - tap) * 3f
            assertEquals(exp.x, bounds().center.x, 2f)
            assertEquals(exp.y, bounds().center.y, 2f)
            assertEquals(3f, bounds().width / w, 0.02f)
            taps(listOf(mid, mid)); settle()
            assertEquals(1f, bounds().width / w, 0.02f)
            taps(listOf(mid, mid)); settle()
            val before = bounds().center
            rule.onRoot().performTouchInput { swipe(mid, mid + Offset(100f, -40f), 200) }; settle()
            val d = bounds().center - before
            assertTrue("x=${d.x}", d.x in 60f..110f)
            assertTrue("y=${d.y}", d.y in -50f..-15f)
            change { uri = Uri.parse("file:///reset-$ccw.png") }
            assertEquals(1f, bounds().width / w, 0.02f)
        }
    }

    @Test fun doubleTapSlopHoldPinchAndClamp() {
        var slop = 0f
        rule.mainClock.autoAdvance = false
        rule.setContent {
            slop = ViewConfiguration.get(LocalContext.current).scaledDoubleTapSlop.toFloat()
            ZoomableAsyncImage(uri, { _, _ -> }, Modifier.fillMaxSize())
        }
        val base = bounds().width
        val far = Offset(40f + slop + 60f, 120f)
        taps(listOf(Offset(40f, 60f), far))
        rule.mainClock.advanceTimeBy(100); assertEquals(base, bounds().width, 0.5f)
        taps(listOf(far + Offset(10f, 10f))); settle(); assertTrue(bounds().width > base * 2f)
        taps(listOf(Offset(640f, 640f), Offset(640f, 640f))); settle(); assertEquals(base, bounds().width, 1f)
        rule.onRoot().performTouchInput { click(Offset(100f, 100f)); advanceEventTime(100); down(Offset(100f, 100f)) }
        rule.mainClock.advanceTimeBy(getLongPressTimeout() * 3L)
        rule.onRoot().performTouchInput { advanceEventTime(getLongPressTimeout() * 3L); up() }
        assertEquals(base, bounds().width, 0.5f)
        rule.onRoot().performTouchInput { pinch(Offset(540f, 640f), Offset(740f, 640f), Offset(240f, 640f), Offset(1040f, 640f)) }
        settle()
        assertTrue("${bounds().width} vs $base", bounds().width > base * 1.5f)
        rule.onRoot().performTouchInput { swipe(Offset(640f, 640f), Offset(5640f, 640f), 100) }; settle()
        assertTrue("left=${bounds().left}", bounds().left <= 1f)
    }

    @Test fun radialMenuSlicesCancelAndSlopInvalidation() {
        val picked = mutableListOf<Int>()
        val c = Offset(640f, 640f); val gap = Offset(30f, 0f)
        rule.mainClock.autoAdvance = false
        rule.setContent { RadialMenu(items = (0..2).map { i -> RadialMenuItem("$i") { picked += i } }) { Box(Modifier.fillMaxSize()) } }
        for ((dx, dy) in listOf(0f to -100f, 100f to 58f, -100f to 58f, 0f to 0f)) {
            rule.onRoot().performTouchInput { down(0, c - gap); down(1, c + gap) }
            rule.mainClock.advanceTimeBy(getLongPressTimeout() + 200L)
            rule.onRoot().performTouchInput { moveTo(0, c - gap + Offset(dx, dy)); moveTo(1, c + gap + Offset(dx, dy)); up(0); up(1) }
            rule.mainClock.advanceTimeBy(300)
        }
        assertEquals(listOf(0, 1, 2), picked)
        rule.onRoot().performTouchInput { down(0, c - gap); down(1, c + gap); moveTo(0, c - gap + Offset(80f, 0f)) }
        rule.mainClock.advanceTimeBy(getLongPressTimeout() + 200L)
        rule.onRoot().performTouchInput { moveTo(0, c - gap + Offset(0f, -100f)); moveTo(1, c + gap + Offset(0f, -100f)); up(0); up(1) }
        assertEquals(listOf(0, 1, 2), picked)
    }

    @Test fun displayRotationIgnoresOtherDisplays() {
        var seen = Rotation0
        lateinit var view: View
        rule.setContent { view = LocalView.current; seen = rememberDisplayRotation() }
        val mgr = view.context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val global = DisplayManager::class.java.getDeclaredField("mGlobal").apply { isAccessible = true }.get(mgr)
        val listeners = global.javaClass.getDeclaredField("mDisplayListeners").apply { isAccessible = true }.get(global) as List<*>
        val dls = listeners.mapNotNull { w ->
            w?.javaClass?.declaredFields?.firstOrNull { DisplayManager.DisplayListener::class.java.isAssignableFrom(it.type) }
                ?.apply { isAccessible = true }?.get(w) as? DisplayManager.DisplayListener
        }
        dls.forEach(mgr::unregisterDisplayListener)
        shadowOf(view.display).setRotation(ROTATION_90)
        rule.runOnUiThread { dls.forEach { it.onDisplayChanged(999) } }
        rule.waitForIdle()
        assertEquals(Rotation0, seen)
        rule.runOnUiThread { dls.forEach { it.onDisplayChanged(view.display.displayId) } }
        rule.waitForIdle()
        assertEquals(Rotation90, seen)
        dls.forEach { mgr.registerDisplayListener(it, null) }
    }

    @Test fun doubleTapIgnoresMultiTouch() {
        rule.mainClock.autoAdvance = false
        rule.setContent { ZoomableAsyncImage(uri, { _, _ -> }, Modifier.fillMaxSize()) }
        val base = bounds().width
        rule.onRoot().performTouchInput {
            click(Offset(100f, 100f)); advanceEventTime(100)
            down(0, Offset(100f, 100f)); down(1, Offset(160f, 100f)); advanceEventTime(40); up(0); up(1)
        }
        settle(); assertEquals(1f, bounds().width / base, 0.02f)
        rule.onRoot().performTouchInput {
            down(0, Offset(300f, 300f)); down(1, Offset(360f, 300f)); advanceEventTime(40); up(0); up(1)
            advanceEventTime(100); click(Offset(300f, 300f))
        }
        settle(); assertEquals(1f, bounds().width / base, 0.02f)
    }

    @Test fun animationCancelledOnUriChangeAndResizeClamps() {
        showViewer()
        val base = bounds().width
        taps(listOf(Offset(640f, 400f), Offset(640f, 400f)))
        rule.mainClock.advanceTimeBy(100)
        change { uri = Uri.parse("file:///next.png") }; settle()
        assertEquals(1f, bounds().width / base, 0.02f)

        taps(listOf(Offset(100f, 400f), Offset(100f, 400f))); settle()
        change { w = 800; h = 1280 }
        assertTrue("left=${bounds().left}", bounds().left <= 1f)
        assertTrue("right=${bounds().right}", bounds().right >= 799f)
    }

    @Test fun animationCancelledByPinch() {
        rule.mainClock.autoAdvance = false
        rule.setContent { ZoomableAsyncImage(uri, { _, _ -> }, Modifier.fillMaxSize()) }
        val base = bounds().width
        taps(listOf(Offset(640f, 640f), Offset(640f, 640f)))
        rule.mainClock.advanceTimeBy(80)
        rule.onRoot().performTouchInput { pinch(Offset(440f, 640f), Offset(840f, 640f), Offset(540f, 640f), Offset(740f, 640f)) }
        val afterPinch = bounds().width / base
        settle()
        assertEquals(afterPinch, bounds().width / base, 0.05f)
    }

    @Test fun radialMenuSurvivesItemsChangeAndConsumesRelease() {
        var ver by mutableIntStateOf(0)
        val fired = mutableListOf<String>()
        val upConsumed = mutableListOf<Boolean>()
        val c = Offset(640f, 640f); val gap = Offset(30f, 0f)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            val items = remember(ver) { (0..2).map { i -> RadialMenuItem("v$ver-$i") { fired += "v$ver-$i" } } }
            RadialMenu(items = items) {
                Box(Modifier.fillMaxSize().pointerInput(Unit) {
                    awaitEachGesture {
                        while (true) {
                            val e = awaitPointerEvent(PointerEventPass.Main)
                            e.changes.filter { !it.pressed }.forEach { upConsumed += it.isConsumed }
                            if (e.changes.all { !it.pressed }) break
                        }
                    }
                })
            }
        }
        rule.onRoot().performTouchInput { down(0, c - gap); down(1, c + gap) }
        rule.mainClock.advanceTimeBy(getLongPressTimeout() + 200L)
        change { ver = 1 }
        rule.onRoot().performTouchInput { moveTo(0, c - gap + Offset(0f, -100f)); moveTo(1, c + gap + Offset(0f, -100f)); up(0); up(1) }
        rule.mainClock.advanceTimeBy(300)
        assertEquals(listOf("v1-0"), fired)
        assertTrue("upConsumed=$upConsumed", upConsumed.isNotEmpty() && upConsumed.all { it })
    }

    @Test fun radialMenuActionCancelDoesNotCommit() {
        val fired = mutableListOf<Int>()
        lateinit var view: View
        val c = Offset(640f, 640f); val gap = Offset(30f, 0f)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            view = LocalView.current
            RadialMenu(items = (0..2).map { i -> RadialMenuItem("$i") { fired += i } }) { Box(Modifier.fillMaxSize()) }
        }
        rule.onRoot().performTouchInput { down(0, c - gap); down(1, c + gap) }
        rule.mainClock.advanceTimeBy(getLongPressTimeout() + 200L)
        rule.runOnUiThread {
            val t = SystemClock.uptimeMillis()
            val ev = MotionEvent.obtain(t, t, MotionEvent.ACTION_CANCEL, 640f, 640f, 0)
            view.dispatchTouchEvent(ev)
            ev.recycle()
        }
        rule.mainClock.advanceTimeBy(300)
        assertTrue(fired.isEmpty())
    }

    @Test fun clampRespectsImageAspectBounds() {
        val portBox = IntSize(540, 1200)
        assertEquals(Offset.Zero, Offset(100f, 100f).clamp(1f, portBox, port))
        val at11 = Offset(500f, 500f).clamp(1.1f, portBox, port)
        assertEquals(27f, at11.x, 0.01f)
        assertEquals(0f, at11.y, 0.01f)
        val at3 = Offset(5000f, -5000f).clamp(3f, portBox, port)
        assertEquals(540f, at3.x, 0.01f)
        assertEquals(-840f, at3.y, 0.01f)

        assertEquals(Offset(540f, 0f), Offset(5000f, 5000f).clamp(3f, portBox, land))
        val landAt5 = Offset(-5000f, 5000f).clamp(5f, portBox, land)
        assertEquals(-1080f, landAt5.x, 0.01f)
        assertEquals(159.375f, landAt5.y, 0.01f)

        val landBox = IntSize(1200, 540)
        val rotAt3 = Offset(5000f, 5000f).clamp(3f, landBox, land)
        assertEquals(840f, rotAt3.x, 0.01f)
        assertEquals(540f, rotAt3.y, 0.01f)

        assertEquals(Offset(540f, 1200f), Offset(5000f, 5000f).clamp(3f, portBox, null))
    }

    @Test fun loadErrorDisplaysMessageAndHandlesClick() {
        var clicked = 0
        var errored = 0
        rule.setContent {
            ZoomableAsyncImage(
                uri = Uri.parse("file:///nonexistent/missing.png"),
                onImageSizeDetermined = { _, _ -> },
                modifier = Modifier.fillMaxSize(),
                onLoadError = { errored++ },
                onErrorClick = { clicked++ },
            )
        }
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithText("Unable to load image", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(errored >= 1)
        rule.onNodeWithText("Unable to load image", substring = true).assertIsDisplayed().performClick()
        assertEquals(1, clicked)
    }

    @Test fun doubleTapZoomClampsAfterMidAnimationResize() {
        img = null
        showViewer()
        taps(listOf(Offset(100f, 400f), Offset(100f, 400f)))
        rule.mainClock.advanceTimeBy(80)
        change { w = 800; h = 1280 }
        settle()
        val b = bounds()
        assertTrue("left=${b.left}", b.left <= 1f)
        assertTrue("right=${b.right}", b.right >= 799f)
        assertTrue("top=${b.top}", b.top <= 1f)
        assertTrue("bottom=${b.bottom}", b.bottom >= 1279f)
    }

    @Test fun loadErrorCancelsZoomAnimation() {
        var errored = false
        var curUri by mutableStateOf(Uri.EMPTY)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            ZoomableAsyncImage(
                uri = curUri,
                onImageSizeDetermined = { _, _ -> },
                modifier = Modifier.fillMaxSize(),
                onLoadError = { errored = true },
            )
        }
        val base = bounds().width
        taps(listOf(Offset(640f, 640f), Offset(640f, 640f)))
        rule.mainClock.advanceTimeBy(80)
        assertTrue(bounds().width > base * 1.1f)
        errored = false
        change { curUri = Uri.parse("file:///nonexistent/missing-zoom.png") }
        rule.mainClock.autoAdvance = true
        rule.waitUntil(timeoutMillis = 5_000) { errored }
        rule.waitForIdle()
        assertEquals(base, bounds().width, 1f)
    }
}
