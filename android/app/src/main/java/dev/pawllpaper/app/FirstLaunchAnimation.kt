package dev.pawllpaper.app

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.pawllpaper.ui.designsystem.PawLoading

@Composable
internal fun FirstLaunchAnimation() {
    Surface(Modifier.fillMaxSize()) { PawLoading(Modifier.fillMaxSize()) }
}
