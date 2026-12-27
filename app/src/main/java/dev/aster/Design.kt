@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package dev.aster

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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.*
import coil.compose.AsyncImage

val palette
    @Composable get() = MaterialTheme.colorScheme
val round = RoundedCornerShape(20.dp)
private val display =
    FontFamily(
        Font(
            R.font.wixmadefordisplay,
            FontWeight.SemiBold,
            variationSettings = FontVariation.Settings(FontVariation.weight(600)),
        )
    )
private val body =
    FontFamily(
        Font(R.font.instrumentsans),
        Font(
            R.font.instrumentsans,
            FontWeight.SemiBold,
            variationSettings = FontVariation.Settings(FontVariation.weight(600)),
        ),
    )
val mono = FontFamily(Font(R.font.sourcecodepro))

private fun style(size: Int, height: Int, family: FontFamily = body, bold: Boolean = false) =
    TextStyle(
        fontFamily = family,
        fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
        fontSize = size.sp,
        lineHeight = height.sp,
    )

val asterType =
    Typography(
        headlineMedium = style(24, 32, display, true),
        titleLarge = style(19, 25, display, true),
        titleMedium = style(16, 22, body, true),
        titleSmall = style(14, 20, body, true),
        bodyLarge = style(16, 22),
        bodyMedium = style(14, 20),
        bodySmall = style(12, 17),
        labelLarge = style(14, 20, body, true),
        labelMedium = style(12, 17, body, true),
        labelSmall = style(11, 16, mono),
    )

fun lavender(dark: Boolean) =
    if (dark)
        darkColorScheme(
            primary = Color(0xFFCEBDFF),
            onPrimary = Color(0xFF372070),
            secondary = Color(0xFFCCC1E7),
            secondaryContainer = Color(0xFF4A4262),
            onSecondaryContainer = Color(0xFFDED2FA),
            background = Color(0xFF141318),
            surface = Color(0xFF141318),
            surfaceContainerLow = Color(0xFF1C1B20),
            surfaceContainer = Color(0xFF211F24),
            surfaceContainerHigh = Color(0xFF2B292F),
            surfaceContainerHighest = Color(0xFF36343A),
            onSurface = Color(0xFFE6E1E8),
            onSurfaceVariant = Color(0xFFCAC4D2),
            outlineVariant = Color(0xFF494550),
        )
    else
        lightColorScheme(
            primary = Color(0xFF624D9D),
            onPrimary = Color.White,
            secondary = Color(0xFF62597B),
            secondaryContainer = Color(0xFFE3D7FF),
            onSecondaryContainer = Color(0xFF51446D),
            background = Color(0xFFFDF7FF),
            surface = Color(0xFFFDF7FF),
            surfaceContainerLow = Color(0xFFF8F2F9),
            surfaceContainer = Color(0xFFF2ECF4),
            surfaceContainerHigh = Color(0xFFECE6EE),
            surfaceContainerHighest = Color(0xFFE6E1E8),
            onSurface = Color(0xFF1C1B20),
            onSurfaceVariant = Color(0xFF494550),
            outlineVariant = Color(0xFFCAC4D2),
        )

@Composable
fun Header(title: String, brand: Boolean = false, actions: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 68.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (brand) {
            Surface(shape = RoundedCornerShape(16.dp), color = palette.secondaryContainer) {
                Icon(
                    androidx.compose.ui.res.painterResource(R.drawable.aster_mark),
                    null,
                    Modifier.padding(7.dp).size(28.dp),
                    tint = palette.primary,
                )
            }
            Spacer(Modifier.width(12.dp))
        }
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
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
        if (url != null)
            AsyncImage(url, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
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
fun Pill(label: String, active: Boolean = false, click: () -> Unit) {
    Surface(
        onClick = click,
        shape = CircleShape,
        color = if (active) palette.secondaryContainer else palette.surfaceContainerLow,
        border = if (active) null else BorderStroke(1.dp, palette.outlineVariant),
    ) {
        Text(
            label,
            Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            style = MaterialTheme.typography.labelMedium,
        )
    }
}
