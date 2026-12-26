package dev.pawllpaper.core.engine

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import dev.pawllpaper.core.model.WallpaperPlacement

fun WallpaperPlacement.colorFilter(amount: Float = 1f): ColorMatrixColorFilter? {
    if (saturation == 1f && contrast == 1f && warmth == 0f && amount == 1f) return null
    val shift = (1f - contrast) * 127.5f
    val tint = warmth * 30.6f * amount
    val matrix = ColorMatrix().apply { setSaturation(saturation * amount) }
    matrix.postConcat(ColorMatrix(floatArrayOf(
        contrast,0f,0f,0f,shift+tint,
        0f,contrast,0f,0f,shift,
        0f,0f,contrast,0f,shift-tint,
        0f,0f,0f,1f,0f
    )))
    return ColorMatrixColorFilter(matrix)
}
