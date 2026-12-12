package dev.pawllpaper.app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import dev.pawllpaper.ui.designsystem.BrandMark

@Composable
internal fun FirstLaunchAnimation(onFinished: () -> Unit) {
    val progress = remember { Animatable(0f) }
    val finish by rememberUpdatedState(onFinished)

    LaunchedEffect(Unit) {
        progress.animateTo(1f, tween(durationMillis = 420, easing = FastOutSlowInEasing))
        progress.animateTo(0f, tween(durationMillis = 140))
        finish()
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            BrandMark(
                Modifier.size(112.dp).graphicsLayer {
                    val reveal = progress.value
                    alpha = reveal
                    scaleX = 0.84f + 0.16f * reveal
                    scaleY = scaleX
                },
            )
        }
    }
}
