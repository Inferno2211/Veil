package app.secureshare.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp

/**
 * Pinch to zoom, drag to pan when zoomed. An unzoomed one-finger drag is left to the pager and page scroll.
 * With [onTap] a tap calls it; without, a double tap toggles the zoom.
 */
@Composable
fun ZoomableImage(bmp: Bitmap, modifier: Modifier, imageModifier: Modifier = Modifier.fillMaxWidth(), onTap: (() -> Unit)? = null) {
    var scale by remember(bmp) { mutableFloatStateOf(1f) }
    var offset by remember(bmp) { mutableStateOf(Offset.Zero) }
    val image = remember(bmp) { bmp.asImageBitmap() }
    val tap by rememberUpdatedState(onTap)
    Box(
        modifier.clipToBounds()
            .pointerInput(bmp, onTap == null) {
                detectTapGestures(
                    onDoubleTap = if (onTap == null) { _ -> scale = if (scale > 1f) 1f else 2.5f; offset = Offset.Zero } else null,
                    onTap = { tap?.invoke() },
                )
            }
            .pointerInput(bmp) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        if (scale > 1f || event.changes.count { it.pressed } > 1) {
                            scale = (scale * event.calculateZoom()).coerceIn(1f, 8f)
                            // Keep the picture on screen: the pan can never exceed the zoomed overflow.
                            val maxX = size.width * (scale - 1f) / 2f
                            val maxY = size.height * (scale - 1f) / 2f
                            val moved = offset + event.calculatePan()
                            offset = Offset(moved.x.coerceIn(-maxX, maxX), moved.y.coerceIn(-maxY, maxY))
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Image(
            bitmap = image, contentDescription = "Decrypted image", contentScale = ContentScale.Fit,
            modifier = imageModifier.graphicsLayer {
                scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y
            },
        )
    }
}

/** Black, edge-to-edge pager in the same window, so FLAG_SECURE still applies. */
@Composable
fun FullScreenViewer(pager: PagerState, onClose: () -> Unit, page: @Composable (Int) -> Unit) {
    BackHandler(onBack = onClose)
    Box(Modifier.fillMaxSize().background(Color.Black).systemBarsPadding()) {
        HorizontalPager(pager, Modifier.fillMaxSize(), pageSpacing = 16.dp) { page(it) }
        Row(Modifier.fillMaxWidth().align(Alignment.TopCenter).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (pager.pageCount > 1) "${pager.currentPage + 1} of ${pager.pageCount}" else "",
                color = Color.White, modifier = Modifier.weight(1f).padding(start = 8.dp),
            )
            TextButton(onClick = onClose) { Text("Close", color = Color.White) }
        }
    }
}
