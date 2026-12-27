package dev.deedles.simpleimageviewer.jxl

import android.graphics.Bitmap
import android.graphics.ColorSpace
import java.lang.ref.Cleaner
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicLong

internal object JxlNative {
    init {
        System.loadLibrary("siv_jxl")
    }

    @JvmStatic external fun nativeOpen(data: ByteArray, outMeta: IntArray): Long
    @JvmStatic external fun nativeNextFrame(handle: Long, outPixels: ByteBuffer, outFrameMeta: IntArray)
    @JvmStatic external fun nativeClose(handle: Long)
}

internal enum class JxlColorSpace(val id: Int, val named: ColorSpace.Named) {
    SRGB(0, ColorSpace.Named.SRGB),
    DISPLAY_P3(1, ColorSpace.Named.DISPLAY_P3),
    DCI_P3(2, ColorSpace.Named.DCI_P3),
    BT709(3, ColorSpace.Named.BT709),
    BT2020(4, ColorSpace.Named.BT2020),
    LINEAR_SRGB(5, ColorSpace.Named.LINEAR_EXTENDED_SRGB),
    BT2020_PQ(6, ColorSpace.Named.BT2020_PQ),
    BT2020_HLG(7, ColorSpace.Named.BT2020_HLG);

    fun toColorSpace(): ColorSpace = ColorSpace.get(named)

    companion object {
        fun fromId(id: Int): JxlColorSpace = entries.firstOrNull { it.id == id } ?: SRGB
    }
}

internal data class JxlImageMeta(
    val width: Int,
    val height: Int,
    val colorSpace: ColorSpace,
    val isF16: Boolean,
    val isAnimated: Boolean,
    val numLoops: Int,
    val hasAlpha: Boolean,
) {
    val bitmapConfig: Bitmap.Config
        get() = if (isF16) Bitmap.Config.RGBA_F16 else Bitmap.Config.ARGB_8888

    val frameByteCount: Int
        get() = width * height * if (isF16) 8 else 4
}

internal data class JxlFrame(
    val bitmap: Bitmap,
    val durationMs: Int,
    val hasMoreFrames: Boolean,
)

/**
 * Owns a native streaming jxl-rs decoder session. All native access is synchronized on [state.lock]
 * and backed by a [Cleaner] so native memory is released even if [close] is not called explicitly.
 */
internal class JxlSession private constructor(
    val meta: JxlImageMeta,
    private val state: HandleState,
) : AutoCloseable {
    private val cleanable: Cleaner.Cleanable = cleaner.register(this, state)
    private val pixelBuffer: ByteBuffer = ByteBuffer.allocateDirect(meta.frameByteCount)
    private val frameMeta = IntArray(2)

    fun decodeNextFrame(): JxlFrame = synchronized(state.lock) {
        val h = state.handle.get()
        check(h != 0L) { "JxlSession is closed" }
        JxlNative.nativeNextFrame(h, pixelBuffer, frameMeta)
        pixelBuffer.rewind()
        val bitmap = Bitmap.createBitmap(
            meta.width,
            meta.height,
            meta.bitmapConfig,
            meta.hasAlpha,
            meta.colorSpace,
        )
        bitmap.copyPixelsFromBuffer(pixelBuffer)
        JxlFrame(
            bitmap = bitmap,
            durationMs = frameMeta[0],
            hasMoreFrames = frameMeta[1] != 0,
        )
    }

    override fun close() {
        cleanable.clean()
    }

    private class HandleState(handle: Long) : Runnable {
        val lock = Any()
        val handle = AtomicLong(handle)

        override fun run() {
            synchronized(lock) {
                val h = handle.getAndSet(0L)
                if (h != 0L) {
                    JxlNative.nativeClose(h)
                }
            }
        }
    }

    companion object {
        private val cleaner: Cleaner = Cleaner.create()

        fun open(data: ByteArray): JxlSession {
            val rawMeta = IntArray(7)
            val handle = JxlNative.nativeOpen(data, rawMeta)
            check(handle != 0L) { "Failed to open JXL decoder" }
            val state = HandleState(handle)
            return try {
                val meta = JxlImageMeta(
                    width = rawMeta[0],
                    height = rawMeta[1],
                    colorSpace = JxlColorSpace.fromId(rawMeta[2]).toColorSpace(),
                    isF16 = rawMeta[3] != 0,
                    isAnimated = rawMeta[4] != 0,
                    numLoops = rawMeta[5],
                    hasAlpha = rawMeta[6] != 0,
                )
                JxlSession(meta, state)
            } catch (t: Throwable) {
                state.run()
                throw t
            }
        }
    }
}
