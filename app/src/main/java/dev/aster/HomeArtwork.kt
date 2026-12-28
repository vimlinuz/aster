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
