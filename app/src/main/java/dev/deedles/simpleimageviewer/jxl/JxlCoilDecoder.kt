package dev.deedles.simpleimageviewer.jxl

import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DecodeResult
import coil3.decode.Decoder
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import kotlinx.coroutines.runInterruptible
import okio.BufferedSource
import okio.ByteString.Companion.toByteString

/**
 * Coil 3 [Decoder] for still, progressive, and animated JPEG XL images backed by [JxlSession].
 *
 * Still and multi-layer/progressive images decode in a single pass directly to a full-resolution
 * Bitmap (without CPU upscaling). Animated images stream frames sequentially via [JxlAnimatedDrawable].
 */
internal class JxlCoilDecoder(
    private val source: SourceFetchResult,
) : Decoder {
    override suspend fun decode(): DecodeResult = runInterruptible {
        val bytes = source.source.use { it.source().readByteArray() }
        val session = JxlSession.open(bytes)
        try {
            val firstFrame = session.decodeNextFrame()
            if (!firstFrame.hasMoreFrames) {
                session.close()
                DecodeResult(image = firstFrame.bitmap.asImage(), isSampled = false)
            } else {
                val drawable = JxlAnimatedDrawable(session = session, firstFrame = firstFrame)
                DecodeResult(image = drawable.asImage(), isSampled = false)
            }
        } catch (t: Throwable) {
            session.close()
            throw t
        }
    }

    class Factory : Decoder.Factory {
        override fun create(
            result: SourceFetchResult,
            options: Options,
            imageLoader: ImageLoader,
        ): Decoder? = if (isJxl(result.source.source())) JxlCoilDecoder(result) else null

        companion object {
            private val CODESTREAM_SIG = byteArrayOf(0xFF.toByte(), 0x0A).toByteString()
            private val CONTAINER_SIG = byteArrayOf(
                0x00, 0x00, 0x00, 0x0C,
                0x4A, 0x58, 0x4C, 0x20,
                0x0D, 0x0A, 0x87.toByte(), 0x0A,
            ).toByteString()

            internal fun isJxl(source: BufferedSource): Boolean =
                source.rangeEquals(0, CODESTREAM_SIG) || source.rangeEquals(0, CONTAINER_SIG)
        }
    }
}
