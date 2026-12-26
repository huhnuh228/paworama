package dev.pawllpaper.ui.designsystem

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

private val EnterEasing = CubicBezierEasing(.2f, 0f, 0f, 1f)

@Composable
fun Modifier.destinationEnter(destination: Any): Modifier {
    val progress = remember(destination) { Animatable(0f) }
    val distance = with(LocalDensity.current) { 8.dp.toPx() }
    LaunchedEffect(progress) { progress.animateTo(1f, tween(220, easing = EnterEasing)) }
    return graphicsLayer {
        alpha = .86f + .14f * progress.value
        translationY = distance * (1f - progress.value)
    }
}
