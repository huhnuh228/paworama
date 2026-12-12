package dev.pawllpaper.core.model

data class FramingSubject(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val confidence: Float,
) {
    init {
        require(listOf(left, top, right, bottom, confidence).all { it in 0f..1f })
        require(left < right && top < bottom)
    }
}

data class FramingSuggestion(val scale: WallpaperScale, val placement: WallpaperPlacement)

fun suggestFraming(
    sourceAspect: Float,
    screenAspect: Float,
    samples: List<List<FramingSubject>>,
): FramingSuggestion? {
    require(sourceAspect.isFinite() && sourceAspect > 0f)
    require(screenAspect.isFinite() && screenAspect > 0f)
    val subjects = samples.flatten().filter { it.confidence >= 0.6f }
    if (subjects.isEmpty()) return null

    val center = WallpaperPlacement()
    val base = center.frame(sourceAspect, 1f, screenAspect, 1f, WallpaperScale.Fill)
    val visibleWidth = (screenAspect / base.width).coerceAtMost(1f)
    val visibleHeight = (1f / base.height).coerceAtMost(1f)

    fun coverage(placement: WallpaperPlacement): Float {
        val x = (1f - visibleWidth) * placement.horizontal
        val y = (1f - visibleHeight) * placement.vertical
        return subjects.minOf { box ->
            val w = (minOf(x + visibleWidth, box.right) - maxOf(x, box.left)).coerceAtLeast(0f)
            val h = (minOf(y + visibleHeight, box.bottom) - maxOf(y, box.top)).coerceAtLeast(0f)
            (w / (box.right - box.left)) * (h / (box.bottom - box.top))
        }
    }

    val baseline = coverage(center)
    if (baseline >= 0.98f) return null

    val horizontal = visibleWidth < visibleHeight
    val candidates = (0..100).map { step ->
        val position = step / 100f
        if (horizontal) center.copy(horizontal = position) else center.copy(vertical = position)
    }
    val best = candidates.sortedWith(
        compareByDescending<WallpaperPlacement> { coverage(it) }
            .thenBy { kotlin.math.abs(it.horizontal - .5f) + kotlin.math.abs(it.vertical - .5f) },
    ).first()

    if (coverage(best) < 0.95f) return FramingSuggestion(WallpaperScale.Fit, center)
    if (coverage(best) - baseline < 0.03f) return null
    return FramingSuggestion(WallpaperScale.Fill, best)
}
