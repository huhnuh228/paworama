package dev.pawllpaper.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import dev.pawllpaper.ui.designsystem.BrandMark

@Composable
internal fun FirstSetup(onImport: () -> Unit, onDevices: () -> Unit, onSkip: () -> Unit) {
    val pager = rememberPagerState { 3 }
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    fun move(delta: Int) {
        scope.launch { pager.animateScrollToPage((pager.currentPage + delta).coerceIn(0, 2)) }
    }
    BackHandler { if (pager.currentPage > 0) move(-1) else onSkip() }
    Surface(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.Center) {
            Column(Modifier.widthIn(max = 560.dp).fillMaxHeight().padding(horizontal = 22.dp, vertical = 12.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        BrandMark(Modifier.size(32.dp))
                        Spacer(Modifier.width(6.dp))
                        repeat(3) { index ->
                            val active = index == pager.currentPage
                            Box(Modifier.size(if (active) 28.dp else 9.dp, 9.dp)
                                .background(if (active) colors.primary else colors.outlineVariant, CircleShape))
                        }
                    }
                    TextButton(onClick = onSkip) { Text(stringResource(R.string.setup_skip)) }
                }
                HorizontalPager(pager, Modifier.weight(1f), pageSpacing = 18.dp) { index ->
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp)) {
                        GuideArtwork(index)
                        Text(stringResource(when (index) {
                            0 -> R.string.setup_title
                            1 -> R.string.guide_adjust
                            else -> R.string.guide_rotate
                        }), style = MaterialTheme.typography.headlineLarge, modifier = Modifier.semantics { heading() })
                        Text(stringResource(when (index) {
                            0 -> R.string.setup_intro
                            1 -> R.string.guide_adjust_body
                            else -> R.string.guide_rotate_body
                        }), style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant)
                        if (index == 0) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            GuideAction(Modifier.weight(1f), R.drawable.ic_library, R.string.setup_import, onImport)
                            GuideAction(Modifier.weight(1f), R.drawable.ic_devices, R.string.setup_devices, onDevices)
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (pager.currentPage > 0) OutlinedButton(onClick = { move(-1) }, modifier = Modifier.heightIn(min = 54.dp)) {
                        Text(stringResource(R.string.guide_back))
                    }
                    Button(onClick = { if (pager.currentPage == 2) onSkip() else move(1) },
                        modifier = Modifier.weight(1f).heightIn(min = 54.dp)) {
                        Text(stringResource(if (pager.currentPage == 2) R.string.guide_done else R.string.guide_next))
                    }
                }
            }
        }
    }
}

@Composable
private fun GuideAction(modifier: Modifier, icon: Int, title: Int, click: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick = click, modifier = modifier, shape = MaterialTheme.shapes.large,
        color = if (icon == R.drawable.ic_library) colors.primaryContainer else colors.secondaryContainer) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(painterResource(icon), null)
            Text(stringResource(title), style = MaterialTheme.typography.titleSmall)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GuideArtwork(index: Int) {
    val shape = MaterialTheme.shapes.extraLarge
    Box(Modifier.fillMaxWidth().heightIn(max = 300.dp).aspectRatio(1.44f), contentAlignment = Alignment.Center) {
        when (index) {
            0 -> Landscape(Modifier.fillMaxSize().clip(shape), 0)
            1 -> {
                val slider = remember { SliderState(1f, trackRange = 1f..2f) }
                Box(Modifier.fillMaxSize().clip(shape)) {
                    Landscape(Modifier.fillMaxSize().graphicsLayer {
                        scaleX = slider.value
                        scaleY = slider.value
                    }, 0)
                    val label = stringResource(R.string.guide_zoom)
                    Surface(Modifier.align(Alignment.BottomCenter).padding(12.dp), shape = CircleShape) {
                        Slider(slider, onValueChange = { slider.value = it }, onValueChangeFinished = {},
                            modifier = Modifier.fillMaxWidth(.7f).padding(horizontal = 16.dp)
                                .semantics { contentDescription = label })
                    }
                }
            }
            else -> listOf(-1, 1, 0).forEach { position ->
                Landscape(Modifier.offset(x = (position * 76).dp, y = (position * position * 8).dp)
                    .rotate(position * 12f).fillMaxHeight(.88f).aspectRatio(.64f)
                    .background(MaterialTheme.colorScheme.surface, shape).padding(4.dp).clip(shape), position + 1)
            }
        }
    }
}

@Composable
private fun Landscape(modifier: Modifier, scene: Int) {
    val sky = when (scene) {
        0 -> listOf(Color(0xFF724678), Color(0xFFF99095), Color(0xFFFFDB99))
        1 -> listOf(Color(0xFF27244E), Color(0xFF6866A3), Color(0xFFFFADBB))
        else -> listOf(Color(0xFF49858F), Color(0xFF9ED0BF), Color(0xFFFFE6A7))
    }
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        drawRect(Brush.verticalGradient(sky, endY = h * .78f))
        val sun = Offset(w * .59f, h * .44f)
        drawCircle(Color.White.copy(alpha = .09f), size.minDimension * .24f, sun)
        drawCircle(Color(0xFFFFE4AE), size.minDimension * .15f, sun)
        repeat(15) {
            drawCircle(Color.White.copy(alpha = .65f), (if (it % 3 == 0) 1.4f else .8f).dp.toPx(),
                Offset(w * ((it * 47 + 6) % 98) / 100f, h * ((it * 31 + 7) % 38) / 100f))
        }
        fun ridge(color: Color, vararg points: Float) {
            val path = Path().apply {
                moveTo(0f, h)
                for (i in points.indices step 2) lineTo(w * points[i], h * points[i + 1])
                lineTo(w, h)
                close()
            }
            drawPath(path, color)
        }
        ridge(sky[0].copy(alpha = .55f), 0f,.55f, .22f,.33f, .44f,.56f, .5f,.52f, .7f,.63f, 1f,.32f)
        ridge(sky[0], 0f,.44f, .19f,.6f, .27f,.56f, .48f,.72f, .83f,.47f, 1f,.6f)
        ridge(Color(0xFF412842), 0f,.84f, .25f,.76f, .43f,.8f, .78f,.63f, .87f,.65f, 1f,.54f)
        ridge(Color(0xFF241D32), 0f,.63f, .26f,.77f, .72f,.91f, 1f,.82f)
    }
}
