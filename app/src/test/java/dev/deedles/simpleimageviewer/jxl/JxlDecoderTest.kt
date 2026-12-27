package dev.deedles.simpleimageviewer.jxl

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorSpace
import android.graphics.drawable.Drawable
import coil3.BitmapImage
import coil3.DrawableImage
import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import kotlinx.coroutines.runBlocking
import okio.Buffer
import okio.FileSystem
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.nio.ByteBuffer
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class JxlDecoderTest {
    private fun loadFixture(name: String): ByteArray =
        requireNotNull(javaClass.classLoader?.getResourceAsStream("jxl/$name")) {
            "Missing fixture jxl/$name"
        }.use { it.readBytes() }

    private fun decodeWithCoil(bytes: ByteArray) = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        val loader = ImageLoader.Builder(ctx).build()
        val buf = Buffer().write(bytes)
        val fetch = SourceFetchResult(
            source = ImageSource(source = buf, fileSystem = FileSystem.SYSTEM),
            mimeType = "image/jxl",
            dataSource = DataSource.DISK,
        )
        val decoder = JxlCoilDecoder.Factory().create(fetch, Options(ctx), loader)
        assertNotNull("Factory should recognize JXL signature", decoder)
        requireNotNull(decoder!!.decode()) { "Decoder returned null DecodeResult" }
    }

    /**
     * Reads raw RGBA8 pixel bytes from [bmp] via [Bitmap.copyPixelsToBuffer].
     *
     * Note: On Android devices Skia's kN32 is RGBA, while Robolectric Native Graphics on Linux
     * compiles Skia with BGRA kN32, which swaps R/B inside getPixel() after copyPixelsFromBuffer().
     * Reading back via copyPixelsToBuffer() verifies the exact Android RGBA byte layout directly.
     */
    private fun rgbaAt(bmp: Bitmap, x: Int, y: Int): List<Int> {
        val buf = ByteBuffer.allocate(bmp.byteCount)
        bmp.copyPixelsToBuffer(buf)
        val off = (y * bmp.width + x) * 4
        return (0..3).map { buf.get(off + it).toInt() and 0xFF }
    }

    @Test fun factoryDetectsCodestreamContainerAndRejectsPng() {
        val ctx = RuntimeEnvironment.getApplication()
        val loader = ImageLoader.Builder(ctx).build()
        val factory = JxlCoilDecoder.Factory()

        fun createFor(bytes: ByteArray) = factory.create(
            SourceFetchResult(
                source = ImageSource(Buffer().write(bytes), FileSystem.SYSTEM),
                mimeType = null,
                dataSource = DataSource.DISK,
            ),
            Options(ctx),
            loader,
        )

        assertNotNull(createFor(byteArrayOf(0xFF.toByte(), 0x0A, 0x00, 0x00)))
        assertNotNull(
            createFor(
                byteArrayOf(
                    0x00, 0x00, 0x00, 0x0C,
                    0x4A, 0x58, 0x4C, 0x20,
                    0x0D, 0x0A, 0x87.toByte(), 0x0A,
                ),
            ),
        )
        assertNull(createFor(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)))
    }

    @Test fun decodesStillSrgbImageToBitmapImage() {
        val result = decodeWithCoil(loadFixture("still_srgb.jxl"))
        assertFalse(result.isSampled)
        val bmp = (result.image as BitmapImage).bitmap
        assertEquals(16, bmp.width)
        assertEquals(16, bmp.height)
        assertEquals(Bitmap.Config.ARGB_8888, bmp.config)
        assertEquals(ColorSpace.get(ColorSpace.Named.SRGB), bmp.colorSpace)
        assertEquals(listOf(255, 0, 0, 255), rgbaAt(bmp, 2, 2))
        assertEquals(listOf(0, 255, 0, 255), rgbaAt(bmp, 12, 2))
        assertEquals(listOf(0, 0, 255, 255), rgbaAt(bmp, 2, 12))
        assertEquals(listOf(255, 255, 0, 255), rgbaAt(bmp, 12, 12))
    }

    @Test fun decodesProgressiveJxlAsSingleBitmap() {
        val result = decodeWithCoil(loadFixture("progressive.jxl"))
        assertFalse(result.isSampled)
        val bmp = (result.image as BitmapImage).bitmap
        assertEquals(64, bmp.width)
        assertEquals(64, bmp.height)

        val tl = rgbaAt(bmp, 8, 8)
        assertTrue("top-left=$tl", tl[0] > 230 && tl[1] < 25 && tl[2] < 25)
        val tr = rgbaAt(bmp, 56, 8)
        assertTrue("top-right=$tr", tr[1] > 230 && tr[0] < 25 && tr[2] < 25)
        val bl = rgbaAt(bmp, 8, 56)
        assertTrue("bottom-left=$bl", bl[2] > 230 && bl[0] < 25 && bl[1] < 25)
    }

    @Test fun decodesColorSpacesAccurately() {
        val bt709 = (decodeWithCoil(loadFixture("bt709.jxl")).image as BitmapImage).bitmap
        assertEquals(ColorSpace.get(ColorSpace.Named.BT709), bt709.colorSpace)
        assertEquals(Bitmap.Config.ARGB_8888, bt709.config)

        val p3 = (decodeWithCoil(loadFixture("display_p3.jxl")).image as BitmapImage).bitmap
        assertEquals(ColorSpace.get(ColorSpace.Named.DISPLAY_P3), p3.colorSpace)
        assertEquals(Bitmap.Config.ARGB_8888, p3.config)

        val linear = (decodeWithCoil(loadFixture("linear_srgb.jxl")).image as BitmapImage).bitmap
        assertEquals(ColorSpace.get(ColorSpace.Named.LINEAR_EXTENDED_SRGB), linear.colorSpace)
        assertEquals(Bitmap.Config.RGBA_F16, linear.config)

        val gamma18 = (decodeWithCoil(loadFixture("gamma18.jxl")).image as BitmapImage).bitmap
        assertEquals(ColorSpace.get(ColorSpace.Named.SRGB), gamma18.colorSpace)
        val px = rgbaAt(gamma18, 4, 4)
        assertTrue("Expected gamma 1.8 -> sRGB ~146, got $px", px[0] in 143..149)
        assertEquals(px[0], px[1])
        assertEquals(px[1], px[2])
    }

    @Test fun animatesSequentiallyAndLoopsCleanly() {
        val result = decodeWithCoil(loadFixture("animated.jxl"))
        assertFalse(result.isSampled)
        val drawable = (result.image as DrawableImage).drawable as JxlAnimatedDrawable
        try {
            assertEquals(16, drawable.intrinsicWidth)
            assertEquals(16, drawable.intrinsicHeight)

            val mainLooper = shadowOf(RuntimeEnvironment.getApplication().mainLooper)
            val handler = android.os.Handler(RuntimeEnvironment.getApplication().mainLooper)
            var invalidations = 0
            drawable.callback = object : Drawable.Callback {
                override fun invalidateDrawable(who: Drawable) {
                    invalidations++
                }

                override fun scheduleDrawable(who: Drawable, what: Runnable, `when`: Long) {
                    handler.postAtTime(what, `when`)
                }

                override fun unscheduleDrawable(who: Drawable, what: Runnable) {
                    handler.removeCallbacks(what)
                }
            }
            drawable.setBounds(0, 0, 16, 16)

            fun sampleRgba(): List<Int> {
                val out = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
                drawable.draw(Canvas(out))
                return rgbaAt(out, 4, 4)
            }

            // Frame 0 (red) is ready immediately before start().
            assertEquals(listOf(255, 0, 0, 255), sampleRgba())

            drawable.start()
            assertTrue(drawable.isRunning)

            // Wait briefly for producer to populate bounded prefetch queue, then advance frames.
            Thread.sleep(100)
            mainLooper.idleFor(Duration.ofMillis(110))
            assertEquals(listOf(0, 255, 0, 255), sampleRgba())

            mainLooper.idleFor(Duration.ofMillis(130))
            assertEquals(listOf(0, 0, 255, 255), sampleRgba())

            // Wraps cleanly back to frame 0 (red).
            mainLooper.idleFor(Duration.ofMillis(160))
            assertEquals(listOf(255, 0, 0, 255), sampleRgba())
            assertTrue(invalidations >= 3)

            // Pause via visibility and resume without losing state.
            drawable.setVisible(false, false)
            assertFalse(drawable.isRunning)
            drawable.setVisible(true, false)
            assertTrue(drawable.isRunning)

            drawable.stop()
            assertFalse(drawable.isRunning)
        } finally {
            drawable.close()
        }
    }

    @Test(expected = RuntimeException::class)
    fun invalidJxlThrowsCleanly() {
        JxlSession.open(byteArrayOf(0xFF.toByte(), 0x0A, 0xDE.toByte(), 0xAD.toByte()))
    }

    @Test fun closedAnimatedDrawableIgnoresStartAndSetVisible() {
        val result = decodeWithCoil(loadFixture("animated.jxl"))
        val drawable = (result.image as DrawableImage).drawable as JxlAnimatedDrawable
        drawable.close()
        assertFalse(drawable.isRunning)
        drawable.start()
        assertFalse(drawable.isRunning)
        drawable.setVisible(true, true)
        assertFalse(drawable.isRunning)
    }

    @Test fun rapidStopStartPreservesAnimatedFrameOrder() {
        val result = decodeWithCoil(loadFixture("animated.jxl"))
        val drawable = (result.image as DrawableImage).drawable as JxlAnimatedDrawable
        try {
            val mainLooper = shadowOf(RuntimeEnvironment.getApplication().mainLooper)
            val handler = android.os.Handler(RuntimeEnvironment.getApplication().mainLooper)
            drawable.callback = object : Drawable.Callback {
                override fun invalidateDrawable(who: Drawable) {}
                override fun scheduleDrawable(who: Drawable, what: Runnable, `when`: Long) {
                    handler.postAtTime(what, `when`)
                }
                override fun unscheduleDrawable(who: Drawable, what: Runnable) {
                    handler.removeCallbacks(what)
                }
            }
            drawable.setBounds(0, 0, 16, 16)

            fun sampleRgba(): List<Int> {
                val out = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
                drawable.draw(Canvas(out))
                return rgbaAt(out, 4, 4)
            }

            val cycle = listOf(
                listOf(255, 0, 0, 255),
                listOf(0, 255, 0, 255),
                listOf(0, 0, 255, 255),
            )
            val durations = listOf(110L, 130L, 160L)
            assertEquals(cycle[0], sampleRgba())

            drawable.start()
            for (step in 1..6) {
                // Rapidly toggle visibility / stop+start between frames.
                drawable.setVisible(false, false)
                drawable.setVisible(true, false)
                drawable.stop()
                drawable.start()
                Thread.sleep(60)
                mainLooper.idleFor(Duration.ofMillis(durations[(step - 1) % 3]))
                assertEquals("step=$step", cycle[step % 3], sampleRgba())
            }
            drawable.stop()
            assertFalse(drawable.isRunning)
        } finally {
            drawable.close()
        }
    }
}
