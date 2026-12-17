package ru.sodovaya.volty.presentation.picker

import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import ru.sodovaya.volty.presentation.common.LocalVoltyDarkTheme
import volty.composeapp.generated.resources.*

private data class Landscape(
    val foreground: DrawableResource,
    val sky: Color,
    val glow: Color,
    val horizon: Color,
)

private fun landscape(scene: GarageScene) = when (scene) {
    GarageScene.SUNSET -> Landscape(Res.drawable.garage_sunset, Color(0xFF442B25), Color(0xFFEE9354), Color(0xFFFFE7CA))
    GarageScene.SKYLINE -> Landscape(Res.drawable.garage_skyline, Color(0xFF302448), Color(0xFFF58887), Color(0xFFEEE5FF))
    GarageScene.MEADOW -> Landscape(Res.drawable.garage_meadow, Color(0xFF224241), Color(0xFFF5D984), Color(0xFFDCF4DE))
    GarageScene.AURORA -> Landscape(Res.drawable.garage_aurora, Color(0xFF151B3F), Color(0xFF357A92), Color(0xFFE2F2FF))
    GarageScene.CANYON -> Landscape(Res.drawable.garage_canyon, Color(0xFF5B2733), Color(0xFFFF9B4A), Color(0xFFFFE3C9))
    GarageScene.VIADUCT -> Landscape(Res.drawable.garage_viaduct, Color(0xFF51323C), Color(0xFFF5B574), Color(0xFFFDE9D8))
    GarageScene.LAKE -> Landscape(Res.drawable.garage_lake, Color(0xFF44273A), Color(0xFFF79562), Color(0xFFFFE2CF))
    GarageScene.LIGHTHOUSE -> Landscape(Res.drawable.garage_lighthouse, Color(0xFF142841), Color(0xFF748BA6), Color(0xFFDFEFF9))
    GarageScene.FJORD -> Landscape(Res.drawable.garage_fjord, Color(0xFF10243A), Color(0xFF408F99), Color(0xFFD8F7F1))
}

/** Keep the illustration anchored to the lower right, even with a tall heading or on a tablet. */
@Composable
internal fun GarageLandscape(scene: GarageScene, modifier: Modifier) {
    val art = landscape(scene)
    val painter = painterResource(art.foreground)
    val dark = LocalVoltyDarkTheme.current
    val backdrop = lerp(MaterialTheme.colorScheme.surfaceContainer, if (dark) art.sky else art.horizon, .58f)
    val sky = if (dark) art.sky else lerp(art.sky, art.horizon, .58f)
    val glow = if (dark) art.glow else lerp(art.glow, art.horizon, .26f)

    Canvas(modifier) {
        val scale = minOf(size.width / 340f, size.height / 144f)
        if (scale <= 0f) return@Canvas
        val width = 340f * scale
        val height = 144f * scale
        val left = size.width - width
        val top = size.height - height
        drawRect(Brush.radialGradient(listOf(glow, sky),
            center = Offset(left + 260f * scale, top + 55f * scale), radius = 145f * scale))
        translate(left, top) { with(painter) { draw(Size(width, height)) } }
        // Keep the tint under the text, then let the sky and foreground show through.
        // Start at the canvas edge: a fractional start inside the card can leave a hairline.
        fun stop(fraction: Float) = (left + width * fraction) / size.width
        drawRect(Brush.horizontalGradient(
            0f to backdrop,
            stop(.23f) to backdrop,
            stop(.45f) to backdrop.copy(alpha = .86f),
            stop(.57f) to backdrop.copy(alpha = .70f),
            stop(.72f) to backdrop.copy(alpha = .12f),
            stop(.82f) to backdrop.copy(alpha = 0f),
        ))
    }
}
