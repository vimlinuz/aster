@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package dev.aster

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.*
import coil.compose.AsyncImage
import coil.request.ImageRequest

val palette
    @Composable get() = MaterialTheme.colorScheme
val round = RoundedCornerShape(20.dp)
private val body =
    FontFamily(
        Font(R.font.plusjakartasans),
        Font(
            R.font.plusjakartasans,
            FontWeight.SemiBold,
            variationSettings = FontVariation.Settings(FontVariation.weight(600)),
        ),
    )
val mono = FontFamily(Font(R.font.jetbrainsmono))

private fun style(size: Int, height: Int, family: FontFamily = body, bold: Boolean = false) =
    TextStyle(
        fontFamily = family,
        fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
        fontSize = size.sp,
        lineHeight = height.sp,
    )

val asterType =
    Typography(
        headlineMedium = style(28, 34, body, true),
        titleLarge = style(24, 30, body, true),
        titleMedium = style(16, 22, body, true),
        titleSmall = style(14, 20, body, true),
        bodyLarge = style(16, 22),
        bodyMedium = style(14, 20),
        bodySmall = style(12, 17),
        labelLarge = style(14, 20, body, true),
        labelMedium = style(12, 17, body, true),
        labelSmall = style(11, 16, mono),
    )

fun asterColors(dark: Boolean) =
    if (dark)
        darkColorScheme(
            primary = Color(0xFFF5F5F5),
            onPrimary = Color(0xFF111111),
            primaryContainer = Color(0xFF262626),
            onPrimaryContainer = Color(0xFFF5F5F5),
            secondary = Color(0xFFD4D4D8),
            onSecondary = Color(0xFF111111),
            secondaryContainer = Color(0xFF1F1F23),
            onSecondaryContainer = Color(0xFFE4E4E7),
            error = Color(0xFFFFB4AB),
            onError = Color(0xFF690005),
            errorContainer = Color(0xFF5C1B1B),
            onErrorContainer = Color(0xFFFFDAD6),
            background = Color(0xFF0A0A0A),
            onBackground = Color(0xFFF5F5F5),
            surface = Color(0xFF0A0A0A),
            surfaceContainerLowest = Color(0xFF050505),
            surfaceContainerLow = Color(0xFF101010),
            surfaceContainer = Color(0xFF141414),
            surfaceContainerHigh = Color(0xFF191919),
            surfaceContainerHighest = Color(0xFF222222),
            onSurface = Color(0xFFF5F5F5),
            onSurfaceVariant = Color(0xFFA1A1AA),
            outline = Color(0xFFA1A1AA),
            outlineVariant = Color(0xFF27272A),
            inverseSurface = Color(0xFFF5F5F5),
            inverseOnSurface = Color(0xFF111111),
        )
    else
        lightColorScheme(
            primary = Color(0xFF111111),
            onPrimary = Color(0xFFF5F5F5),
            primaryContainer = Color(0xFFE4E4E7),
            onPrimaryContainer = Color(0xFF111111),
            secondary = Color(0xFF52525B),
            onSecondary = Color(0xFFFFFFFF),
            secondaryContainer = Color(0xFFEAEAEF),
            onSecondaryContainer = Color(0xFF18181B),
            error = Color(0xFFBA1A1A),
            onError = Color(0xFFFFFFFF),
            errorContainer = Color(0xFFFFDAD6),
            onErrorContainer = Color(0xFF410002),
            background = Color(0xFFF8F8FA),
            onBackground = Color(0xFF111111),
            surface = Color(0xFFF8F8FA),
            surfaceContainerLowest = Color(0xFFFFFFFF),
            surfaceContainerLow = Color(0xFFFFFFFF),
            surfaceContainer = Color(0xFFF2F2F5),
            surfaceContainerHigh = Color(0xFFEAEAEF),
            surfaceContainerHighest = Color(0xFFE2E2E8),
            onSurface = Color(0xFF111111),
            onSurfaceVariant = Color(0xFF52525B),
            outline = Color(0xFF52525B),
            outlineVariant = Color(0xFFE4E4E7),
            inverseSurface = Color(0xFF101010),
            inverseOnSurface = Color(0xFFF5F5F5),
        )

val darkSurface
    @Composable get() = palette.background.luminance() < .5f
val glass
    @Composable get() = Color.White.copy(alpha = if (darkSurface) .065f else .72f)
val glassEdge
    @Composable get() = BorderStroke(1.dp, Color.White.copy(alpha = if (darkSurface) .12f else .7f))

fun Modifier.ambient(dark: Boolean, base: Color? = null) = drawWithCache {
    // These soft gradients have no fine detail. Rasterize once per size/theme change.
    val pixels =
        IntSize(
            (size.width / 4).toInt().coerceAtLeast(1),
            (size.height / 4).toInt().coerceAtLeast(1),
        )
    val backdrop = ImageBitmap(pixels.width, pixels.height, hasAlpha = base == null)
    fun pool(x: Float, y: Float, core: Color, edge: Color) =
        Brush.radialGradient(
            0f to core,
            .57f to edge,
            1f to edge.copy(alpha = 0f),
            center = Offset(pixels.width * x, pixels.height * y),
            radius = maxOf(pixels.width, pixels.height) * .69f,
        )
    val blue =
        pool(
            .92f,
            .06f,
            Color(0xff4285f4).copy(alpha = if (dark) .14f else .09f),
            Color(0x0d67e8f9),
        )
    val violet =
        pool(
            .06f,
            .44f,
            Color(0xff8b5cf6).copy(alpha = if (dark) .13f else .07f),
            Color(0xffec4899).copy(alpha = if (dark) .05f else .03f),
        )
    val peach =
        pool(
            .86f,
            .9f,
            Color(0xffffab76).copy(alpha = if (dark) .10f else .08f),
            if (dark) Color(0x0a4285f4) else Color(0x0867e8f9),
        )
    CanvasDrawScope().draw(this, layoutDirection, Canvas(backdrop), pixels.toSize()) {
        if (base != null) drawRect(base)
        drawRect(peach)
        drawRect(violet)
        drawRect(blue)
    }
    onDrawBehind { drawImage(backdrop, dstSize = size.toIntSize()) }
}

@Composable
fun Header(title: String, brand: Boolean = false, actions: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 68.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (brand) {
            val dark = darkSurface
            val contrast =
                remember(dark) {
                    if (dark) null
                    else {
                        val matrix = ColorMatrix()
                        // Keep the porcelain background while giving fine edges more contrast.
                        for (channel in 0..2) {
                            matrix[channel, channel] = 1.7f
                            matrix[channel, 4] = -168f
                        }
                        ColorFilter.colorMatrix(matrix)
                    }
                }
            Surface(shape = CircleShape, color = glass, border = glassEdge) {
                Image(
                    painterResource(
                        if (dark) R.drawable.home_glass_dark else R.drawable.home_glass
                    ),
                    null,
                    Modifier.size(36.dp),
                    colorFilter = contrast,
                    contentScale = ContentScale.Crop,
                )
            }
            Spacer(Modifier.width(12.dp))
        }
        Text(
            title,
            Modifier.weight(1f),
            style =
                if (brand) MaterialTheme.typography.titleMedium.copy(fontSize = 20.sp)
                else MaterialTheme.typography.headlineMedium,
        )
        actions()
    }
}

@Composable
fun ActionLabel(icon: ImageVector, label: String) {
    Icon(icon, null, Modifier.size(18.dp))
    Spacer(Modifier.width(6.dp))
    Text(label)
}

@Composable
fun Artwork(url: String?, modifier: Modifier, radius: Int = 10, mode: Mode = Mode.Video) {
    Box(
        modifier.clip(RoundedCornerShape(radius.dp)).background(palette.secondaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (mode == Mode.Music) Icons.Outlined.MusicNote else Icons.Outlined.Movie,
            null,
            tint = palette.onSecondaryContainer,
        )
        if (url != null) {
            val context = LocalContext.current
            val instant = LocalReducedMotion.current
            val request =
                remember(url, context, instant) {
                    ImageRequest.Builder(context)
                        .data(url)
                        // AsyncImage resolves the actual card bounds. Reuse a larger
                        // cached decode for smaller thumbnails of the same media.
                        .precision(coil.size.Precision.INEXACT)
                        .crossfade(if (instant) 0 else 180)
                        .build()
                }
            AsyncImage(
                request,
                null,
                Modifier.matchParentSize(),
                contentScale = if (isPlaylistCover(url)) ContentScale.Fit else ContentScale.Crop,
            )
        }
    }
}

@Composable
fun fieldColors() =
    TextFieldDefaults.colors(
        focusedContainerColor = palette.surfaceContainer,
        unfocusedContainerColor = palette.surfaceContainer,
        focusedIndicatorColor = Color.Transparent,
        unfocusedIndicatorColor = Color.Transparent,
    )

fun duration(seconds: Long) =
    if (seconds >= 3600) "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
    else "%02d:%02d".format(seconds / 60, seconds % 60)

@Composable
fun Setting(
    icon: ImageVector,
    title: String,
    subtitle: String,
    click: (() -> Unit)? = null,
    trailing: @Composable () -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = 68.dp)
            .then(if (click == null) Modifier else Modifier.clickable(onClick = click))
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(icon, null, tint = LocalContentColor.current)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle.isNotBlank())
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.onSurfaceVariant,
                )
        }
        trailing()
    }
}

@Composable
fun Pill(
    label: String,
    active: Boolean = false,
    strong: Boolean = false,
    expandSelection: Boolean = false,
    click: () -> Unit,
) {
    val instant = LocalReducedMotion.current
    val background by
        animateColorAsState(
            if (active && strong) palette.primary
            else if (active) palette.primaryContainer else glass,
            if (instant) snap() else tween(160),
            label = "Choice background",
        )
    val foreground by
        animateColorAsState(
            if (active && strong) palette.onPrimary else palette.onSurface,
            if (instant) snap() else tween(160),
            label = "Choice label",
        )
    Surface(
        onClick = click,
        modifier =
            if (expandSelection && !instant) Modifier.animateContentSize(tween(190)) else Modifier,
        shape = CircleShape,
        color = background,
        contentColor = foreground,
        border = if (active) null else BorderStroke(1.dp, palette.outlineVariant),
    ) {
        Text(
            label,
            Modifier.padding(
                horizontal = if (active && expandSelection) 17.dp else 14.dp,
                vertical = 10.dp,
            ),
            style = MaterialTheme.typography.labelMedium,
        )
    }
}
