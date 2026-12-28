package dev.aster

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.IntOffset

internal val LocalReducedMotion = compositionLocalOf { false }

@Composable
internal fun <T> PlaylistNavigation(
    destination: T,
    isDetail: (T) -> Boolean,
    content: @Composable ColumnScope.(T) -> Unit,
) {
    val instant = LocalReducedMotion.current
    AnimatedContent(
        destination,
        modifier = Modifier.fillMaxSize(),
        transitionSpec = {
            val forward = isDetail(targetState)
            val slide = tween<IntOffset>(290, easing = FastOutSlowInEasing)
            val enter =
                slideInHorizontally(slide) { if (forward) it else -it / 4 } + fadeIn(tween(190))
            val exit =
                slideOutHorizontally(slide) { if (forward) -it / 4 else it } + fadeOut(tween(190))
            if (instant) (EnterTransition.None togetherWith ExitTransition.None).using(null)
            else (enter togetherWith exit).apply { targetContentZIndex = if (forward) 1f else 0f }
        },
        label = "Playlist navigation",
    ) { target ->
        Column(Modifier.fillMaxSize()) { content(target) }
    }
}

@Composable
internal fun Reveal(
    visible: Boolean,
    alignment: Alignment.Vertical = Alignment.Bottom,
    content: @Composable ColumnScope.() -> Unit,
) {
    val instant = LocalReducedMotion.current
    AnimatedVisibility(
        visible,
        enter =
            if (instant) EnterTransition.None
            else expandVertically(tween(220), expandFrom = alignment) + fadeIn(tween(160)),
        exit =
            if (instant) ExitTransition.None
            else shrinkVertically(tween(190), shrinkTowards = alignment) + fadeOut(tween(130)),
    ) {
        Column(content = content)
    }
}

@Composable
internal fun ExpandArrow(expanded: Boolean) {
    val angle =
        animateFloatAsState(
            if (expanded) 180f else 0f,
            if (LocalReducedMotion.current) snap() else tween(200),
            label = "Expand",
        )
    Icon(Icons.Outlined.ExpandMore, null, Modifier.graphicsLayer { rotationZ = angle.value })
}

@Composable
internal fun SmoothProgress(progress: Float, modifier: Modifier = Modifier) {
    val value =
        animateFloatAsState(
            progress.coerceIn(0f, 1f),
            if (LocalReducedMotion.current) snap() else tween(200, easing = LinearEasing),
            label = "Progress",
        )
    LinearProgressIndicator({ value.value }, modifier.fillMaxWidth())
}

@Composable
internal fun ActionButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    elevation: ButtonElevation? = ButtonDefaults.buttonElevation(),
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val instant = LocalReducedMotion.current
    val scale =
        animateFloatAsState(
            if (pressed && !instant) .965f else 1f,
            if (instant) snap() else if (pressed) tween(80) else spring(.7f, 650f),
            label = "Action press",
        )
    Button(
        onClick,
        modifier.graphicsLayer {
            scaleX = scale.value
            scaleY = scale.value
        },
        enabled = enabled,
        elevation = elevation,
        contentPadding = contentPadding,
        interactionSource = interactions,
        content = content,
    )
}

// Interpolate only during a theme change. Keep one instance of the screens and their pagers.
@Composable
internal fun animatedScheme(target: ColorScheme): ColorScheme {
    if (LocalReducedMotion.current) return target
    var current by remember { mutableStateOf(target) }
    LaunchedEffect(target) {
        val start = current
        if (start === target) return@LaunchedEffect
        animate(0f, 1f, animationSpec = tween(220)) { fraction, _ ->
            fun mix(channel: ColorScheme.() -> Color) =
                lerp(start.channel(), target.channel(), fraction)
            current =
                target.copy(
                    background = mix { background },
                    onBackground = mix { onBackground },
                    surface = mix { surface },
                    onSurface = mix { onSurface },
                    onSurfaceVariant = mix { onSurfaceVariant },
                    surfaceContainerLowest = mix { surfaceContainerLowest },
                    surfaceContainerLow = mix { surfaceContainerLow },
                    surfaceContainer = mix { surfaceContainer },
                    surfaceContainerHigh = mix { surfaceContainerHigh },
                    surfaceContainerHighest = mix { surfaceContainerHighest },
                    primary = mix { primary },
                    onPrimary = mix { onPrimary },
                    primaryContainer = mix { primaryContainer },
                    onPrimaryContainer = mix { onPrimaryContainer },
                    secondary = mix { secondary },
                    onSecondary = mix { onSecondary },
                    secondaryContainer = mix { secondaryContainer },
                    onSecondaryContainer = mix { onSecondaryContainer },
                    outline = mix { outline },
                    outlineVariant = mix { outlineVariant },
                    error = mix { error },
                )
        }
        current = target
    }
    return current
}
