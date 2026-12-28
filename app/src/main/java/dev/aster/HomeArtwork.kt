package dev.aster

import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import kotlinx.coroutines.delay

@Composable
internal fun HomeArtwork() {
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val drift = remember { Animatable(0f) }
    val floating = !LocalReducedMotion.current && lifecycle == Lifecycle.State.RESUMED
    LaunchedEffect(floating) {
        drift.snapTo(0f)
        // Rest between cycles so the empty page doesn't request frames continuously.
        if (!floating) return@LaunchedEffect
        while (true) {
            delay(1800)
            drift.animateTo(-3f, tween(2200))
            drift.animateTo(0f, tween(2200))
        }
    }
    GlassLogo(
        contentScale = ContentScale.Fit,
        modifier =
            Modifier.size(220.dp, 180.dp)
                .graphicsLayer {
                    translationY = if (floating) drift.value.dp.toPx() else 0f
                    compositingStrategy = CompositingStrategy.Offscreen
                }
                .drawWithCache {
                    val mask =
                        Brush.radialGradient(
                            0.43f to Color.Black,
                            0.70f to Color.Black.copy(alpha = .65f),
                            1f to Color.Transparent,
                            radius = size.height * .46f,
                        )
                    onDrawWithContent {
                        drawContent()
                        scale(scaleX = size.width / (size.height * .92f), scaleY = 1f) {
                            drawRect(mask, blendMode = BlendMode.DstIn)
                        }
                    }
                },
    )
}

@Composable
internal fun GlassLogo(modifier: Modifier, contentScale: ContentScale = ContentScale.Crop) {
    val dark = darkSurface
    val lighting =
        remember(dark) {
            val matrix = ColorMatrix()
            if (dark) {
                // Fade the pale studio backdrop to transparent while retaining the glass edges.
                for (channel in 0..2) matrix[3, channel] = -1.8f
                matrix[3, 3] = 0f
                matrix[3, 4] = 1296f
            } else {
                for (channel in 0..2) {
                    matrix[channel, channel] = 1.04f * 1.04f
                    matrix[channel, 4] = -5.1f
                }
            }
            ColorFilter.colorMatrix(matrix)
        }
    Image(
        painterResource(R.drawable.home_glass),
        contentDescription = null,
        colorFilter = lighting,
        modifier = modifier,
        contentScale = contentScale,
    )
}
