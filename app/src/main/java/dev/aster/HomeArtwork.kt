package dev.aster

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp

@Composable
internal fun HomeArtwork() {
    val dark = darkSurface
    // Match the brightness and contrast in the Stitch export.
    val lighting =
        remember(dark) {
            val matrix = ColorMatrix()
            for (channel in 0..2) {
                matrix[channel, channel] = if (dark) 0.94f * 1.10f else 1.04f * 1.04f
                matrix[channel, 4] = if (dark) -12.75f else -5.1f
            }
            ColorFilter.colorMatrix(matrix)
        }
    Image(
        painterResource(if (dark) R.drawable.home_glass_dark else R.drawable.home_glass),
        contentDescription = null,
        colorFilter = lighting,
        modifier =
            Modifier.size(220.dp, 180.dp)
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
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
