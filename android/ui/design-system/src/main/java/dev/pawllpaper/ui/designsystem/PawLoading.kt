package dev.pawllpaper.ui.designsystem

import android.animation.ValueAnimator
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.widget.ImageView
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.*

@Composable
fun MotionMark(modifier: Modifier, repeat: Boolean = false) {
    if (Build.VERSION.SDK_INT < 28 || !ValueAnimator.areAnimatorsEnabled()) {
        BrandMark(modifier)
        return
    }
    val resources = LocalContext.current.resources
    val drawable by produceState<Drawable?>(null, resources) {
        value = withContext(Dispatchers.IO) {
            try { ImageDecoder.decodeDrawable(ImageDecoder.createSource(resources, R.raw.paw_motion)) }
            catch (_: java.io.IOException) { null }
        }
    }
    val animation = drawable as? AnimatedImageDrawable
    if (animation == null) BrandMark(modifier)
    else {
        AndroidView(factory = { ImageView(it) }, modifier = modifier, update = { it.setImageDrawable(animation) })
        LifecycleResumeEffect(animation) {
            animation.repeatCount = if (repeat) AnimatedImageDrawable.REPEAT_INFINITE else 0
            animation.start()
            onPauseOrDispose { animation.stop() }
        }
    }
}

@Composable
fun PawLoading(modifier: Modifier = Modifier, compact: Boolean = false) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(300); visible = true }
    if (!visible) return
    Box(modifier.semantics { progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate }, contentAlignment = Alignment.Center) {
        MotionMark(Modifier.size(if (compact) 56.dp else 104.dp), repeat = true)
        if (Build.VERSION.SDK_INT < 28) CircularProgressIndicator(Modifier.size(64.dp))
    }
}
