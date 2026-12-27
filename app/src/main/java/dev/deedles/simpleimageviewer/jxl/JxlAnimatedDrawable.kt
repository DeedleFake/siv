package dev.deedles.simpleimageviewer.jxl

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Streaming animated JPEG XL [Drawable] backed by a persistent sequential [JxlSession].
 *
 * A background producer thread decodes frames sequentially in O(N) into a small bounded
 * prefetch queue so playback starts immediately without O(N^2) rewinds or unbounded memory growth.
 */
internal class JxlAnimatedDrawable(
    private val session: JxlSession,
    firstFrame: JxlFrame,
    prefetchCapacity: Int = 3,
) : Drawable(), Animatable, AutoCloseable {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val queue = ArrayBlockingQueue<JxlFrame>(prefetchCapacity.coerceAtLeast(1))
    private val waitingForFrame = AtomicBoolean(false)
    private val generation = AtomicLong(0L)

    @Volatile private var currentBitmap: Bitmap = firstFrame.bitmap
    private var currentDurationMs: Int = normalizeDuration(firstFrame.durationMs)
    private var nextFrameDeadlineMs: Long = 0L
    private var running = false
    private var shouldRunWhenVisible = false
    private var displayedLoops = 0

    private val producerLock = ReentrantLock()
    private val producerIdle = producerLock.newCondition()
    private var activeProducer = false
    private var pendingFrame: JxlFrame? = null
    private var producedLoops = 0

    @Volatile private var closed = false
    @Volatile private var producerFinished = false
    @Volatile private var producerThread: Thread? = null
    @Volatile private var activeProducerThread: Thread? = null

    private val frameTicker = Runnable { onTick() }

    override fun draw(canvas: Canvas) {
        canvas.drawBitmap(currentBitmap, null, bounds, paint)
    }

    override fun getIntrinsicWidth(): Int = session.meta.width
    override fun getIntrinsicHeight(): Int = session.meta.height

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int =
        if (session.meta.hasAlpha || paint.alpha < 255) PixelFormat.TRANSLUCENT else PixelFormat.OPAQUE

    override fun start() {
        if (running || closed || (producerFinished && queue.isEmpty())) return
        running = true
        shouldRunWhenVisible = true
        val gen = generation.incrementAndGet()
        startProducer(gen)
        val now = SystemClock.uptimeMillis()
        nextFrameDeadlineMs = now + currentDurationMs
        scheduleSelf(frameTicker, nextFrameDeadlineMs)
    }

    override fun stop() {
        shouldRunWhenVisible = false
        stopInternal()
    }

    override fun isRunning(): Boolean = running

    override fun setVisible(visible: Boolean, restart: Boolean): Boolean {
        val changed = super.setVisible(visible, restart)
        if (!visible) {
            stopInternal()
        } else if (shouldRunWhenVisible || restart) {
            start()
        }
        return changed
    }

    override fun close() {
        closed = true
        stop()
        queue.clear()
        producerLock.withLock {
            pendingFrame = null
            producerFinished = true
            producerIdle.signalAll()
        }
        activeProducerThread?.interrupt()
        session.close()
    }

    private fun stopInternal() {
        if (!running && producerThread == null && activeProducerThread == null) return
        running = false
        waitingForFrame.set(false)
        generation.incrementAndGet()
        unscheduleSelf(frameTicker)
        mainHandler.removeCallbacks(frameTicker)
        producerThread?.interrupt()
        producerThread = null
        activeProducerThread?.interrupt()
    }

    private fun startProducer(gen: Long) {
        if (producerFinished) return
        val thread = Thread({
            val self = Thread.currentThread()
            val numLoops = session.meta.numLoops
            producerLock.withLock {
                while (activeProducer && !producerFinished && generation.get() == gen && !self.isInterrupted) {
                    try {
                        producerIdle.await()
                    } catch (_: InterruptedException) {
                        return@Thread
                    }
                }
                if (producerFinished || generation.get() != gen || self.isInterrupted) {
                    return@Thread
                }
                activeProducer = true
                activeProducerThread = self
            }
            try {
                while (generation.get() == gen && !self.isInterrupted) {
                    val frame = producerLock.withLock {
                        if (producerFinished || generation.get() != gen) return@Thread
                        val carry = pendingFrame
                        if (carry != null) {
                            pendingFrame = null
                            carry
                        } else {
                            try {
                                session.decodeNextFrame()
                            } catch (_: Throwable) {
                                producerFinished = true
                                wakeTickerIfWaiting()
                                return@Thread
                            }
                        }
                    }
                    if (generation.get() != gen) {
                        producerLock.withLock {
                            if (!producerFinished && pendingFrame == null) pendingFrame = frame
                        }
                        return@Thread
                    }
                    try {
                        queue.put(frame)
                    } catch (_: InterruptedException) {
                        producerLock.withLock {
                            if (!producerFinished && pendingFrame == null) pendingFrame = frame
                        }
                        return@Thread
                    }
                    wakeTickerIfWaiting()
                    if (!frame.hasMoreFrames) {
                        producerLock.withLock {
                            producedLoops++
                            if (numLoops > 0 && producedLoops >= numLoops) {
                                producerFinished = true
                                wakeTickerIfWaiting()
                                return@Thread
                            }
                        }
                    }
                }
            } finally {
                producerLock.withLock {
                    activeProducer = false
                    if (activeProducerThread === self) {
                        activeProducerThread = null
                    }
                    producerIdle.signalAll()
                }
            }
        }, "JxlFrameDecoder-$gen").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY
        }
        producerThread = thread
        thread.start()
    }

    private fun wakeTickerIfWaiting() {
        if (waitingForFrame.compareAndSet(true, false)) {
            mainHandler.post(frameTicker)
        }
    }

    private fun onTick() {
        if (!running) return
        val next = queue.poll()
        if (next == null) {
            if (producerFinished) {
                stop()
            } else {
                waitingForFrame.set(true)
                // Re-check queue and producerFinished after arming the wake flag to avoid missing a concurrent update.
                if ((queue.isNotEmpty() || producerFinished) && waitingForFrame.compareAndSet(true, false)) {
                    mainHandler.post(frameTicker)
                }
            }
            return
        }

        currentBitmap = next.bitmap
        currentDurationMs = normalizeDuration(next.durationMs)
        invalidateSelf()

        if (!next.hasMoreFrames) {
            displayedLoops++
            val numLoops = session.meta.numLoops
            if (numLoops > 0 && displayedLoops >= numLoops) {
                stop()
                return
            }
        }

        val now = SystemClock.uptimeMillis()
        val target = nextFrameDeadlineMs + currentDurationMs
        nextFrameDeadlineMs = if (target < now + MIN_SCHEDULE_GAP_MS) {
            now + currentDurationMs
        } else {
            target
        }
        scheduleSelf(frameTicker, nextFrameDeadlineMs)
    }

    companion object {
        private const val MIN_FRAME_DURATION_MS = 8
        private const val MIN_SCHEDULE_GAP_MS = 4L

        internal fun normalizeDuration(durationMs: Int): Int =
            durationMs.coerceAtLeast(MIN_FRAME_DURATION_MS)
    }
}
