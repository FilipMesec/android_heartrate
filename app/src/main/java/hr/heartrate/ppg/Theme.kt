package hr.heartrate.ppg

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight

/** Boje dizajna "O5 · Breskva na bijelom", s podlogom boje ljuske jajeta. */
object PulsColors {
    val Eggshell = Color(0xFFF0EAD6)
    val Ink = Color(0xFF4A3A34)
    val InkMuted = Color(0xFF75625A)
    val Track = Color(0xFFF3E3DA)
    val Peach = Color(0xFFF2A989)
    val PeachStrong = Color(0xFFE57F55)
    val Error = Color(0xFFB3261E)
}

@OptIn(ExperimentalTextApi::class)
private fun figtree(weight: FontWeight) = Font(
    R.font.figtree,
    weight = weight,
    variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)),
)

val Figtree = FontFamily(
    figtree(FontWeight.Light),
    figtree(FontWeight.Normal),
    figtree(FontWeight.Medium),
)

@Composable
fun PulsTheme(content: @Composable () -> Unit) {
    val base = Typography()
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = PulsColors.Ink,
            onPrimary = Color.White,
            background = PulsColors.Eggshell,
            onBackground = PulsColors.Ink,
            surface = PulsColors.Eggshell,
            onSurface = PulsColors.Ink,
            onSurfaceVariant = PulsColors.InkMuted,
            error = PulsColors.Error,
        ),
        typography = base.copy(
            bodyLarge = base.bodyLarge.copy(fontFamily = Figtree),
            labelLarge = base.labelLarge.copy(fontFamily = Figtree),
        ),
        content = content,
    )
}
