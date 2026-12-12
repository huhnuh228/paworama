package dev.pawllpaper.feature.preview

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import dev.pawllpaper.core.model.*

@Composable
fun PlacementFrame(sourceAspect: Float, scale: WallpaperScale, placement: WallpaperPlacement,
    onPlacement: ((WallpaperPlacement) -> Unit)?, modifier: Modifier = Modifier, content: @Composable (Modifier) -> Unit) {
    BoxWithConstraints(modifier.clipToBounds().background(Color.Black)) {
        val density = LocalDensity.current
        val width = with(density) { maxWidth.toPx() }; val height = with(density) { maxHeight.toPx() }
        val current by rememberUpdatedState(placement)
        val change by rememberUpdatedState(onPlacement)
        val aspect by rememberUpdatedState(sourceAspect)
        val framing by rememberUpdatedState(scale)
        val frame = placement.frame(sourceAspect,1f,width,height,scale)
        val gestures = if (onPlacement == null) Modifier else Modifier.pointerInput(width,height) {
            detectTransformGestures { center, pan, zoom, _ ->
                change?.invoke(current.transform(aspect,width,height,framing,pan.x,pan.y,zoom,center.x,center.y))
            }
        }
        Box(Modifier.fillMaxSize().then(gestures)) {
            content(Modifier.fillMaxSize().graphicsLayer {
                scaleX = frame.width/width; scaleY = frame.height/height
                translationX = frame.left + (frame.width-width)/2
                translationY = frame.top + (frame.height-height)/2
            })
        }
    }
}
