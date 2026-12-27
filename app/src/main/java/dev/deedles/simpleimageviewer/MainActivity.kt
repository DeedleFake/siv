package dev.deedles.simpleimageviewer

import android.content.Intent
import android.content.pm.ActivityInfo.*
import android.net.Uri
import android.os.Bundle
import android.view.WindowInsets.Type.systemBars
import android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
import androidx.activity.*
import androidx.activity.compose.*
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import dev.deedles.simpleimageviewer.ui.*

class MainActivity : ComponentActivity() {
    private var imageUri by mutableStateOf<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        imageUri = savedInstanceState?.getParcelable("uri", Uri::class.java) ?: intent.imageUri()
        setContent {
            ImageViewerScreen(imageUri, { imageUri = it }, { w, h ->
                val d = optimalOrientationRequest(w, h)
                if (requestedOrientation != d) requestedOrientation = d
            })
        }
        hideSystemBars()
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun hideSystemBars() {
        window.insetsController?.apply {
            hide(systemBars())
            systemBarsBehavior = BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putParcelable("uri", imageUri)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.imageUri()?.let { setIntent(intent); imageUri = it }
    }
}

internal fun Intent.imageUri(): Uri? = when (action) {
    Intent.ACTION_VIEW -> data
    Intent.ACTION_SEND -> getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
    else -> null
}

/** Landscape -> landscape, portrait/square -> portrait, none -> system default. */
internal fun optimalOrientationRequest(w: Int, h: Int) = when {
    w <= 0 || h <= 0 -> SCREEN_ORIENTATION_UNSPECIFIED
    Orientation.of(w, h) == Orientation.Landscape -> SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    else -> SCREEN_ORIENTATION_SENSOR_PORTRAIT
}

@Composable
internal fun ImageViewerScreen(
    uri: Uri?,
    onSelect: (Uri) -> Unit,
    onOrient: (Int, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val window = LocalActivity.current?.window
    var bright by rememberSaveable { mutableStateOf(false) }
    var rotate by rememberSaveable { mutableStateOf(true) }
    var imgSize by remember(uri) { mutableStateOf<Size?>(null) }
    var oriented by remember { mutableStateOf(false) }
    val orient = { w: Int, h: Int ->
        oriented = w > 0 && h > 0
        onOrient(w, h)
    }
    val displayRot = rememberDisplayRotation()
    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { it?.let(onSelect) }
    val open = { picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }

    LaunchedEffect(uri) {
        if (uri == null) {
            orient(0, 0)
            open()
        }
    }
    LaunchedEffect(bright) {
        window?.let { it.attributes = it.attributes.apply { screenBrightness = if (bright) 1f else -1f } }
    }

    val items = remember(bright, rotate, imgSize) {
        listOf(
            RadialMenuItem("Open Image", open),
            RadialMenuItem(if (bright) "Brightness: MAX" else "Brightness: AUTO") { bright = !bright },
            RadialMenuItem(if (rotate) "Auto-Rotate: ON" else "Auto-Rotate: OFF") {
                rotate = !rotate
                if (!rotate) orient(0, 0) else imgSize?.let { orient(it.width.toInt(), it.height.toInt()) }
            },
        )
    }

    RadialMenu(items = items) {
        Box(modifier.fillMaxSize().background(Color.Black)) {
            if (uri != null) {
                ZoomableAsyncImage(
                    uri = uri,
                    onImageSizeDetermined = { w, h ->
                        imgSize = Size(w.toFloat(), h.toFloat())
                        if (rotate) orient(w, h)
                    },
                    modifier = Modifier.rotateToFit(imgSize, rotate, displayRot).fillMaxSize(),
                    onLoadError = {
                        imgSize = null
                        if (oriented) orient(0, 0)
                    },
                    onErrorClick = open,
                )
            } else {
                Box(Modifier.fillMaxSize().clickable(onClick = open), Alignment.Center) {
                    BasicText(
                        "No image selected\n\nTap to choose an image, or open one from your gallery or file manager.",
                        Modifier.padding(horizontal = 40.dp),
                        TextStyle(Color.White.copy(0.65f), 16.sp, textAlign = TextAlign.Center, lineHeight = 24.sp),
                    )
                }
            }
        }
    }
}
