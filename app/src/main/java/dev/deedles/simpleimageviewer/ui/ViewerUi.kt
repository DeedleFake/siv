package dev.deedles.simpleimageviewer.ui

import android.content.Context
import android.graphics.*
import android.graphics.Paint as NPaint
import android.graphics.Path as NPath
import android.hardware.display.DisplayManager
import android.net.Uri
import android.view.Surface
import android.view.View
import android.view.ViewConfiguration
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import androidx.compose.ui.util.lerp
import coil3.ImageLoader
import coil3.compose.*
import coil3.request.crossfade
import dev.deedles.simpleimageviewer.jxl.JxlCoilDecoder
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.*

enum class Orientation {
    Portrait, Landscape, Square;
    val opposite get() = when (this) { Portrait -> Landscape; Landscape -> Portrait; Square -> null }
    companion object {
        private fun cmp(c: Int) = if (c > 0) Landscape else if (c < 0) Portrait else Square
        fun of(w: Int, h: Int) = cmp(w.compareTo(h))
        fun of(s: Size) = cmp(s.width.compareTo(s.height))
    }
}

enum class DisplayRotation(val degrees: Int) {
    Rotation0(0), Rotation90(90), Rotation180(180), Rotation270(270);
    companion object { fun ofSurface(r: Int) = entries.getOrElse(r) { Rotation0 } }
}

enum class Turn(val degrees: Float) { Clockwise(90f), CounterClockwise(-90f) }

fun shouldRotateToFit(image: Orientation?, window: Orientation, enabled: Boolean) =
    enabled && image != null && image.opposite == window

fun naturalOrientation(window: Orientation, displayRotation: DisplayRotation) =
    if (displayRotation.degrees % 180 == 0) window else window.opposite ?: window

/** Turns top toward physical top; on naturally portrait displays (Pixel Tablet) that is the natural left edge. */
fun rotateToFitTurn(image: Orientation?, window: Orientation, enabled: Boolean, displayRotation: DisplayRotation): Turn? {
    if (!shouldRotateToFit(image, window, enabled)) return null
    val ccw = displayRotation == DisplayRotation.Rotation90 ||
        (displayRotation == DisplayRotation.Rotation0 && window == Orientation.Portrait)
    return if (ccw) Turn.CounterClockwise else Turn.Clockwise
}

@Composable
fun rememberDisplayRotation(): DisplayRotation {
    val view = LocalView.current
    val cur = { DisplayRotation.ofSurface(view.display?.rotation ?: Surface.ROTATION_0) }
    var rot by remember { mutableStateOf(cur()) }
    DisposableEffect(view) {
        val mgr = view.context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(id: Int) {}
            override fun onDisplayRemoved(id: Int) {}
            override fun onDisplayChanged(id: Int) { if (view.display?.displayId == id) rot = cur() }
        }
        val attach = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { rot = cur() }
            override fun onViewDetachedFromWindow(v: View) {}
        }
        mgr.registerDisplayListener(listener, null)
        view.addOnAttachStateChangeListener(attach)
        rot = cur()
        onDispose {
            mgr.unregisterDisplayListener(listener)
            view.removeOnAttachStateChangeListener(attach)
        }
    }
    return rot
}

fun Modifier.rotateToFit(imageSize: Size?, enabled: Boolean, displayRotation: DisplayRotation) =
    layout { m, c ->
        val (w, h) = c.maxWidth to c.maxHeight
        val turn = rotateToFitTurn(imageSize?.let(Orientation::of), Orientation.of(w, h), enabled, displayRotation)
        if (turn == null) {
            val p = m.measure(c)
            layout(p.width, p.height) { p.place(0, 0) }
        } else {
            val p = m.measure(Constraints.fixed(h, w))
            layout(w, h) { p.placeWithLayer((w - h) / 2, (h - w) / 2) { rotationZ = turn.degrees } }
        }
    }

@Composable
fun ZoomableAsyncImage(
    uri: Uri,
    onImageSizeDetermined: (Int, Int) -> Unit,
    modifier: Modifier = Modifier,
    onLoadError: (() -> Unit)? = null,
    onErrorClick: (() -> Unit)? = null,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val slop = remember(ctx) { ViewConfiguration.get(ctx).scaledDoubleTapSlop.toFloat() }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    var imageSize by remember(uri) { mutableStateOf<Size?>(null) }
    var loadError by remember(uri) { mutableStateOf(false) }
    var animJob by remember { mutableStateOf<Job?>(null) }
    val loader = remember {
        ImageLoader.Builder(ctx).crossfade(180).components { add(JxlCoilDecoder.Factory()) }.build()
    }
    LaunchedEffect(uri) { animJob?.cancel(); animJob = null; scale = 1f; offset = Offset.Zero }

    Box(modifier) {
        Box(
            Modifier
                .fillMaxSize()
                .onSizeChanged {
                    boxSize = it
                    offset = offset.clamp(scale, it, imageSize)
                }
                .pointerInput(uri) {
                    detectTransformGestures { centroid, pan, zoom, _ ->
                        animJob?.cancel()
                        animJob = null
                        val next = (scale * zoom).coerceIn(1f, 8f)
                        val factor = if (scale == 0f) 1f else next / scale
                        val pivot = Offset(size.width / 2f, size.height / 2f) - centroid
                        offset = ((offset + pivot) * factor - pivot + pan).clamp(next, size, imageSize)
                        scale = next
                    }
                }
                .pointerInput(uri, slop) {
                    detectDoubleTap(slop) { tap ->
                        animJob?.cancel()
                        val target = if (scale > 1.15f) 1f else 3f
                        val center = Offset(size.width / 2f, size.height / 2f)
                        val goal = if (target <= 1f) Offset.Zero else ((center - tap) * (target - 1f)).clamp(target, size, imageSize)
                        val (s0, o0) = scale to offset
                        animJob = scope.launch {
                            Animatable(0f).animateTo(1f, spring(Spring.DampingRatioLowBouncy, Spring.StiffnessLow)) {
                                val nextScale = lerp(s0, target, value)
                                val curSize = if (boxSize.width > 0 && boxSize.height > 0) boxSize else size
                                scale = nextScale
                                offset = lerp(o0, goal, value).clamp(nextScale, curSize, imageSize)
                            }
                        }
                    }
                }
                .graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y },
        ) {
            AsyncImage(
                model = uri, imageLoader = loader, contentDescription = "Image being viewed",
                contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize(),
                onState = { st ->
                    when (st) {
                        is AsyncImagePainter.State.Success -> {
                            loadError = false
                            val s = st.painter.intrinsicSize
                            if (s.width > 0f && s.height > 0f) {
                                imageSize = s
                                offset = offset.clamp(scale, boxSize, s)
                                onImageSizeDetermined(s.width.toInt(), s.height.toInt())
                            }
                        }
                        is AsyncImagePainter.State.Error -> {
                            animJob?.cancel()
                            animJob = null
                            scale = 1f
                            offset = Offset.Zero
                            imageSize = null
                            loadError = true
                            onLoadError?.invoke()
                        }
                        else -> {}
                    }
                },
            )
        }
        if (loadError) {
            val errMod = if (onErrorClick != null) Modifier.fillMaxSize().clickable(onClick = onErrorClick) else Modifier.fillMaxSize()
            Box(errMod, Alignment.Center) {
                BasicText(
                    if (onErrorClick != null) {
                        "Unable to load image\n\nTap to choose another image, or open one from your gallery or file manager."
                    } else {
                        "Unable to load image"
                    },
                    Modifier.padding(horizontal = 40.dp),
                    TextStyle(Color.White.copy(0.65f), 16.sp, textAlign = TextAlign.Center, lineHeight = 24.sp),
                )
            }
        }
    }
}

private suspend fun PointerInputScope.detectDoubleTap(slop: Float, onDoubleTap: (Offset) -> Unit) {
    var prevDown: Offset? = null
    var prevUp = 0L
    val slopSq = slop * slop
    awaitEachGesture {
        val down = awaitFirstDown().also { it.consume() }
        val first = prevDown
        prevDown = null
        val up = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { awaitSinglePointerUp(down) }
            ?: return@awaitEachGesture
        up.consume()
        val dt = down.uptimeMillis - prevUp
        val isDouble = first != null &&
            dt in viewConfiguration.doubleTapMinTimeMillis..viewConfiguration.doubleTapTimeoutMillis &&
            (down.position - first).getDistanceSquared() < slopSq
        if (isDouble) onDoubleTap(up.position) else { prevDown = down.position; prevUp = up.uptimeMillis }
    }
}

private suspend fun AwaitPointerEventScope.awaitSinglePointerUp(down: PointerInputChange): PointerInputChange? {
    val slopSq = viewConfiguration.touchSlop * viewConfiguration.touchSlop
    while (true) {
        val e = awaitPointerEvent(PointerEventPass.Main)
        if (e.changes.size != 1) return null
        val c = e.changes[0]
        if (c.id != down.id || c.isConsumed || c.isOutOfBounds(size, extendedTouchPadding)) return null
        if ((c.position - down.position).getDistanceSquared() > slopSq) return null
        if (!c.pressed) return c
    }
}

internal fun Offset.clamp(scale: Float, size: IntSize, imageSize: Size? = null): Offset {
    if (scale <= 1f || size.width <= 0 || size.height <= 0) return Offset.Zero
    val w = size.width.toFloat()
    val h = size.height.toFloat()
    val (fitW, fitH) = if (imageSize != null && imageSize.width > 0f && imageSize.height > 0f) {
        val s = minOf(w / imageSize.width, h / imageSize.height)
        imageSize.width * s to imageSize.height * s
    } else {
        w to h
    }
    val mx = ((fitW * scale - w) / 2f).coerceAtLeast(0f)
    val my = ((fitH * scale - h) / 2f).coerceAtLeast(0f)
    return Offset(x.coerceIn(-mx, mx), y.coerceIn(-my, my))
}

data class RadialMenuItem(val label: String, val onSelect: () -> Unit)

@Composable
fun RadialMenu(modifier: Modifier = Modifier, items: List<RadialMenuItem>, content: @Composable () -> Unit) {
    var center by remember { mutableStateOf<Offset?>(null) }
    var selected by remember { mutableStateOf<Int?>(null) }
    val currentItems by rememberUpdatedState(items)
    val haptic = LocalHapticFeedback.current
    val alpha by animateFloatAsState(if (center != null) 1f else 0f, label = "Alpha")

    Box(
        modifier.fillMaxSize().pointerInput(Unit) {
            val cancelPx = 30.dp.toPx()
            awaitEachGesture {
                val start = awaitTwoPointerLongPress()
                if (currentItems.isEmpty()) return@awaitEachGesture
                try {
                    center = start.centroid()
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    while (currentEvent.changes.all { it.pressed }) {
                        val e = awaitPointerEvent(PointerEventPass.Initial)
                        e.changes.forEach { it.consume() }
                        if (e.changes.any { !it.pressed }) break
                        val next = sliceAt(e.centroid(), center ?: break, currentItems.size, cancelPx)
                        if (next != selected) {
                            selected = next
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                    }
                    currentItems.getOrNull(selected ?: -1)?.onSelect()
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                } finally {
                    center = null
                    selected = null
                }
                while (currentEvent.changes.any { it.pressed }) {
                    awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                }
            }
        },
    ) {
        content()
        val c = center
        if (alpha > 0f && c != null) Canvas(Modifier.fillMaxSize()) { drawRadialMenu(items, c, selected, alpha) }
    }
}

private fun DrawScope.drawRadialMenu(items: List<RadialMenuItem>, c: Offset, selected: Int?, alpha: Float) {
    if (items.isEmpty()) return
    fun w(a: Float) = Color.White.copy(alpha = a * alpha)
    val outer = 115.dp.toPx()
    val inner = 30.dp.toPx()
    val slice = 360f / items.size
    val labelR = inner + (outer - inner) * 0.55f

    drawCircle(Color.Black.copy(alpha = 0.65f * alpha), outer + 20.dp.toPx(), c)
    items.forEachIndexed { i, item ->
        val mid = i * slice - 90f
        val sel = i == selected
        if (sel) {
            val stroke = outer - inner
            val r = inner + stroke / 2f
            drawArc(w(0.2f), mid - slice / 2f, slice, false, Offset(c.x - r, c.y - r), Size(r * 2, r * 2), style = Stroke(stroke))
        }
        drawIntoCanvas { canvas ->
            val paint = NPaint().apply {
                color = w(if (sel) 1f else 0.6f).toArgb()
                textSize = (if (sel) 16.sp else 14.sp).toPx()
                isAntiAlias = true
                textAlign = NPaint.Align.CENTER
                typeface = Typeface.create(Typeface.DEFAULT, if (sel) Typeface.BOLD else Typeface.NORMAL)
            }
            val bottom = mid > -10f && mid < 190f
            val r = if (bottom) labelR + paint.textSize else labelR
            val sweep = if (bottom) -180f else 180f
            val path = NPath().apply { addArc(RectF(c.x - r, c.y - r, c.x + r, c.y + r), mid - sweep / 2f, sweep) }
            canvas.nativeCanvas.drawTextOnPath(item.label, path, 0f, 0f, paint)
        }
    }

    drawCircle(w(0.3f), outer, c, style = Stroke(2.dp.toPx()))
    if (selected == null) drawCircle(w(0.15f), inner, c)
    drawCircle(w(0.4f), inner, c, style = Stroke(1.dp.toPx()))
    val x = 6.dp.toPx()
    drawLine(w(0.6f), Offset(c.x - x, c.y - x), Offset(c.x + x, c.y + x), 2.dp.toPx())
    drawLine(w(0.6f), Offset(c.x + x, c.y - x), Offset(c.x - x, c.y + x), 2.dp.toPx())
}

private suspend fun AwaitPointerEventScope.awaitTwoPointerLongPress(): PointerEvent {
    val slopSq = viewConfiguration.touchSlop * viewConfiguration.touchSlop
    while (true) {
        val init = awaitPointerEvent(PointerEventPass.Initial)
        if (init.changes.size != 2 || init.changes.any { !it.pressed }) continue
        val bad = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
            var e: PointerEvent
            do { e = awaitPointerEvent(PointerEventPass.Initial) } while (
                e.changes.size == 2 && e.changes.all { c ->
                    c.pressed && init.changes.find { it.id == c.id }
                        ?.let { (it.position - c.position).getDistanceSquared() < slopSq } == true
                }
            )
            e
        } ?: return currentEvent
        var last = bad
        while (last.changes.size == 2 && last.changes.all { it.pressed }) {
            last = awaitPointerEvent(PointerEventPass.Initial)
        }
    }
}

private fun PointerEvent.centroid() =
    changes.fold(Offset.Zero) { acc, c -> acc + c.position } / changes.size.toFloat()

private fun sliceAt(loc: Offset, center: Offset, count: Int, cancelR: Float): Int? {
    if (count == 0) return null
    val d = loc - center
    if (d.getDistance() < cancelR) return null
    val angle = (atan2(d.y, d.x) * 180.0 / PI + 450.0) % 360.0
    val slice = 360f / count
    return (((angle + slice / 2f) % 360.0) / slice).toInt().coerceIn(0, count - 1)
}
