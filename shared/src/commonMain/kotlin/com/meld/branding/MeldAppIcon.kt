package com.meld.branding

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.meld_app_icon_amber
import com.metrolist.shared.generated.resources.meld_app_icon_crimson
import com.metrolist.shared.generated.resources.meld_app_icon_default
import com.metrolist.shared.generated.resources.meld_app_icon_dynamic
import com.metrolist.shared.generated.resources.meld_app_icon_easter_egg
import com.metrolist.shared.generated.resources.meld_app_icon_legacy
import com.metrolist.shared.generated.resources.meld_app_icon_material_you
import com.metrolist.shared.generated.resources.meld_app_icon_monochrome
import com.metrolist.shared.generated.resources.meld_app_icon_rainbows
import com.metrolist.shared.generated.resources.meld_app_icon_violet
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.settings.SettingsChoice
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.max
import kotlin.math.min

const val CUSTOM_APP_ICON_ID = "CUSTOM"

/** The selectable app icons. The enum name is the value saved in the `appIcon` setting. */
enum class MeldAppIcon(
    val label: StringResource,
    val artwork: DrawableResource,
) {
    DEFAULT(Res.string.meld_app_icon_default, Res.drawable.meld_app_icon_default),
    AMBER(Res.string.meld_app_icon_amber, Res.drawable.meld_app_icon_amber),
    CRIMSON(Res.string.meld_app_icon_crimson, Res.drawable.meld_app_icon_crimson),
    MONOCHROME(Res.string.meld_app_icon_monochrome, Res.drawable.meld_app_icon_monochrome),
    RAINBOWS(Res.string.meld_app_icon_rainbows, Res.drawable.meld_app_icon_rainbows),
    VIOLET(Res.string.meld_app_icon_violet, Res.drawable.meld_app_icon_violet),
    DYNAMIC(Res.string.meld_app_icon_dynamic, Res.drawable.meld_app_icon_material_you),
    LEGACY(Res.string.meld_app_icon_legacy, Res.drawable.meld_app_icon_legacy),
    EASTER_EGG(Res.string.meld_app_icon_easter_egg, Res.drawable.meld_app_icon_easter_egg),
    ;

    companion object {
        fun available(easterEggUnlocked: Boolean): List<MeldAppIcon> = entries.filter { it != EASTER_EGG || easterEggUnlocked }

        /** Any other value, such as an icon that left the set or a locked Easter Egg, is Default. */
        fun fromPreference(
            value: String,
            easterEggUnlocked: Boolean,
        ): MeldAppIcon {
            if (value == "MATERIAL_YOU") return DYNAMIC
            return available(easterEggUnlocked).firstOrNull { it.name == value } ?: DEFAULT
        }
    }
}

val Settings.meldAppIcon: MeldAppIcon
    get() = MeldAppIcon.fromPreference(appIcon, meldEasterEggUnlocked)

@Composable
fun meldAppIconChoices(): List<SettingsChoice> =
    MeldAppIcon.available(Settings.shared.meldEasterEggUnlocked).map { icon ->
        SettingsChoice(icon.name, stringResource(icon.label)) {
            if (icon == MeldAppIcon.DYNAMIC) {
                DynamicMeldIconPreview(modifier = Modifier.size(44.dp))
            } else {
                Image(painterResource(icon.artwork), contentDescription = null, modifier = Modifier.size(44.dp))
            }
        }
    }

private const val VIEWPORT_SIZE = 96f
private const val MID_WAVE_PATH = "M 0,0 L 68,0 C 62,10 54,20 46,28 C 36,44 28,68 22,96 L 0,96 Z"
private const val BOTTOM_OUTER_STRIPE_PATH = "M 96,51.5 C 76,51.5 58,58 46.5,72 C 38.5,81.5 34.5,89 33,96 L 96,96 Z"
private const val TOP_LEFT_STRIPE_PATH = "M 0,0 L 42.8,0 C 43.2,14 39.5,28 29.5,36.8 C 20.5,44.6 9.5,46.8 0,45.6 Z"
private const val TOP_LEFT_HIGHLIGHT_PATH = "M 0,0 L 23.2,0 C 19.5,9.5 10.5,17.5 0,19.8 Z"
private const val BOTTOM_RIGHT_STRIPE_PATH = "M 96,63.5 C 79,63.2 63.5,67.5 55.8,78.5 C 51.5,84.6 50.2,90.5 49.8,96 L 96,96 Z"
private const val M_SILHOUETTE_PATH =
    "M 20.87 51.48 L 34.04 34.69 A 9.6 9.6 0 0 1 48.6 33.9 L 52.3 38.7 L 55.2 34.5 Q 57.1 31.75 60.5 31.22 A 9.5 9.5 0 0 1 70.28 35.95 L 76.4 47.1 C 78.8 51.4 79.2 57 74 60.63 C 70 63.6 64 63.4 60 60.88 L 50.6 53.83 Q 47.85 51.77 45.3 54.16 L 39 60.1 Q 34.5 64.6 28.5 65.65 A 8.8 8.8 0 0 1 20.87 51.48 Z"
private const val M_LEFT_RIBBON_PATH = "M 52.3 38.7 L 34.3 62.3 Q 32.6 64.6 29.5 65.6 L 20 80 L 0 96 L 0 0 L 52.3 0 Z"
private const val M_RIGHT_RIBBON_PATH = "M 52.3 38.7 L 62.6 55.8 Q 66.3 62 70 62.0 L 72 61.9 L 76 66 L 96 96 L 96 0 L 52.3 0 Z"

@Composable
private fun DynamicMeldIconPreview(modifier: Modifier = Modifier) {
    val seed = MaterialTheme.colorScheme.primary
    val (hue, sat) = remember(seed) { seed.toHueAndSaturation() }

    val bgBase = remember(hue, sat) { Color.hsl(hue, (sat * 0.62f).coerceIn(0f, 1f), 0.12f) }
    val bgStripe = remember(hue, sat) { Color.hsl(hue, (sat * 0.64f).coerceIn(0f, 1f), 0.22f) }
    val bgStripeBright = remember(hue, sat) { Color.hsl(hue, (sat * 0.66f).coerceIn(0f, 1f), 0.29f) }
    val mLeftStart = remember(hue, sat) { Color.hsl(hue, (sat * 0.85f).coerceIn(0f, 1f), 0.70f) }
    val mLeftEnd = remember(hue, sat) { Color.hsl(hue, (sat * 0.85f).coerceIn(0f, 1f), 0.50f) }
    val mBridge = remember(hue, sat) { Color.hsl(hue, (sat * 0.65f).coerceIn(0f, 1f), 0.80f) }
    val mRightStart = remember(hue, sat) { Color.hsl(hue, (sat * 0.55f).coerceIn(0f, 1f), 0.88f) }
    val mRightEnd = remember(hue, sat) { Color.hsl(hue, (sat * 0.35f).coerceIn(0f, 1f), 0.97f) }

    val paths =
        remember {
            fun parse(data: String): Path = PathParser().parsePathString(data).toPath()
            DynamicIconPaths(
                midWave = parse(MID_WAVE_PATH),
                bottomOuterStripe = parse(BOTTOM_OUTER_STRIPE_PATH),
                topLeftStripe = parse(TOP_LEFT_STRIPE_PATH),
                topLeftHighlight = parse(TOP_LEFT_HIGHLIGHT_PATH),
                bottomRightStripe = parse(BOTTOM_RIGHT_STRIPE_PATH),
                mSilhouette = parse(M_SILHOUETTE_PATH),
                mLeftRibbon = parse(M_LEFT_RIBBON_PATH),
                mRightRibbon = parse(M_RIGHT_RIBBON_PATH),
            )
        }

    Canvas(modifier = modifier.clip(RoundedCornerShape(10.dp))) {
        val factor = size.minDimension / VIEWPORT_SIZE
        val viewportRectSize = Size(VIEWPORT_SIZE, VIEWPORT_SIZE)
        scale(scaleX = factor, scaleY = factor, pivot = Offset.Zero) {
            drawRect(color = bgBase, size = viewportRectSize)
            drawPath(path = paths.midWave, color = bgStripe, alpha = 0.32f)
            drawPath(path = paths.bottomOuterStripe, color = bgStripe, alpha = 0.52f)
            drawPath(path = paths.topLeftStripe, color = bgStripe, alpha = 0.95f)
            drawPath(path = paths.topLeftHighlight, color = bgStripeBright, alpha = 0.55f)
            drawPath(path = paths.bottomRightStripe, color = bgStripe, alpha = 0.95f)

            clipPath(paths.mSilhouette) {
                drawRect(color = mBridge, size = viewportRectSize)
                drawPath(
                    path = paths.mLeftRibbon,
                    brush =
                        Brush.linearGradient(
                            colors = listOf(mLeftStart, mLeftEnd),
                            start = Offset(48f, 31f),
                            end = Offset(24f, 65f),
                        ),
                )
                drawPath(
                    path = paths.mRightRibbon,
                    brush =
                        Brush.linearGradient(
                            colors = listOf(mRightStart, mRightEnd),
                            start = Offset(53f, 32f),
                            end = Offset(77f, 62f),
                        ),
                )
            }
        }
    }
}

private class DynamicIconPaths(
    val midWave: Path,
    val bottomOuterStripe: Path,
    val topLeftStripe: Path,
    val topLeftHighlight: Path,
    val bottomRightStripe: Path,
    val mSilhouette: Path,
    val mLeftRibbon: Path,
    val mRightRibbon: Path,
)

private fun Color.toHueAndSaturation(): Pair<Float, Float> {
    val r = red.coerceIn(0f, 1f)
    val g = green.coerceIn(0f, 1f)
    val b = blue.coerceIn(0f, 1f)
    val maxC = max(r, max(g, b))
    val minC = min(r, min(g, b))
    val delta = maxC - minC
    if (delta < 1e-4f) return 0f to 0f

    val lightness = (maxC + minC) / 2f
    val saturation =
        if (lightness > 0.5f) {
            delta / (2f - maxC - minC).coerceAtLeast(1e-4f)
        } else {
            delta / (maxC + minC).coerceAtLeast(1e-4f)
        }
    val rawHue =
        when (maxC) {
            r -> ((g - b) / delta) % 6f
            g -> ((b - r) / delta) + 2f
            else -> ((r - g) / delta) + 4f
        } * 60f
    val hue = ((rawHue % 360f) + 360f) % 360f
    return hue to saturation.coerceIn(0f, 1f)
}
