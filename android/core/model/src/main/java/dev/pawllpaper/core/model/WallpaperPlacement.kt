package dev.pawllpaper.core.model

import kotlin.math.abs

data class WallpaperFrame(val left: Float, val top: Float, val width: Float, val height: Float)

data class WallpaperPlacement(val zoom: Float = 1f, val horizontal: Float = 0.5f, val vertical: Float = 0.5f,
    val scroll: Boolean = false, val saturation: Float = 1f, val contrast: Float = 1f,
    val warmth: Float = 0f, val mirror: Boolean = false, val travel: Float = 1f) : java.io.Serializable {
    init { require(travel in .05f..1f && saturation in 0f..2f && contrast in .5f..1.5f && warmth in -1f..1f) }

    val scrollStart: Float get() = (horizontal - travel / 2).coerceIn(0f, 1f - travel)

    fun atPage(offset: Float?, sourceAspect: Float, screenAspect: Float, scale: WallpaperScale): WallpaperPlacement {
        if (!scroll || offset == null || !offset.isFinite() || scale != WallpaperScale.Fill ||
            sourceAspect <= screenAspect * 1.02f) return this
        return copy(horizontal = (scrollStart + travel * offset.coerceIn(0f, 1f)).coerceIn(0f, 1f))
    }

    init { require(zoom.isFinite() && zoom in 1f..4f && horizontal.isFinite() && horizontal in 0f..1f && vertical.isFinite() && vertical in 0f..1f) }
    fun frame(sourceWidth: Float, sourceHeight: Float, width: Float, height: Float, scale: WallpaperScale): WallpaperFrame {
        require(sourceWidth > 0 && sourceHeight > 0 && width > 0 && height > 0)
        val factor = (if (scale == WallpaperScale.Fill) maxOf(width/sourceWidth,height/sourceHeight) else minOf(width/sourceWidth,height/sourceHeight)) * zoom
        val w = sourceWidth * factor; val h = sourceHeight * factor
        return WallpaperFrame((width-w)*horizontal,(height-h)*vertical,w,h)
    }
    fun transform(sourceAspect: Float, width: Float, height: Float, scale: WallpaperScale,
        panX: Float, panY: Float, zoomFactor: Float, centerX: Float, centerY: Float): WallpaperPlacement {
        val old = frame(sourceAspect,1f,width,height,scale)
        val next = copy(zoom = (zoom * zoomFactor).coerceIn(1f,4f))
        val resized = next.frame(sourceAspect,1f,width,height,scale)
        val x = centerX - (centerX-old.left)/old.width * resized.width + panX
        val y = centerY - (centerY-old.top)/old.height * resized.height + panY
        return next.copy(horizontal = if (abs(width-resized.width) > .01f) (x/(width-resized.width)).coerceIn(0f,1f) else horizontal,
            vertical = if (abs(height-resized.height) > .01f) (y/(height-resized.height)).coerceIn(0f,1f) else vertical)
    }
}
