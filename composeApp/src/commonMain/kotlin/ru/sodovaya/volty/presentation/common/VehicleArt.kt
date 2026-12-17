package ru.sodovaya.volty.presentation.common

import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import org.jetbrains.compose.resources.stringResource
import volty.composeapp.generated.resources.*

@Composable
internal fun VehicleMark(
    key: String?,
    modifier: Modifier,
    ink: Color = MaterialTheme.colorScheme.onSurface,
    accent: Color = MaterialTheme.colorScheme.primary,
    describe: Boolean = false,
) {
    val icon = vehicleIconKey(key)
    val label = if (!describe) null else stringResource(when (icon) {
        "unicycle" -> Res.string.wizard_archetype_wheel
        "ebike" -> Res.string.wizard_archetype_bicycle
        "scooter" -> Res.string.wizard_archetype_scooter
        "skateboard" -> Res.string.mark_skateboard
        "moto" -> Res.string.mark_moto
        "solar" -> Res.string.mark_solar
        "boat" -> Res.string.mark_boat
        "ev" -> Res.string.mark_ev
        "rv" -> Res.string.mark_rv
        else -> Res.string.mark_generic
    })
    Canvas(if (label == null) modifier else modifier.semantics { contentDescription = label }) {
        val scale = size.minDimension / 100f
        translate((size.width - size.minDimension) / 2f, (size.height - size.minDimension) / 2f) {
            scale(scale, pivot = Offset.Zero) { drawVehicle(icon, ink, accent) }
        }
    }
}

// Shared 100-unit drawing grid. Round joins and a single line weight keep badges readable at 24 dp.
private fun DrawScope.drawVehicle(key: String?, ink: Color, accent: Color) {
    val stroke = Stroke(width = 5.6f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    fun line(color: Color, vararg xy: Int) = drawPath(Path().apply {
        moveTo(xy[0].toFloat(), xy[1].toFloat())
        for (i in 2 until xy.size step 2) lineTo(xy[i].toFloat(), xy[i + 1].toFloat())
    }, color, style = stroke)
    fun ring(x: Int, y: Int, radius: Int, color: Color = ink) =
        drawCircle(color, radius.toFloat(), Offset(x.toFloat(), y.toFloat()), style = stroke)
    when (key) {
        "unicycle" -> {
            line(ink, 34, 24, 37, 13, 63, 13, 66, 24)
            drawArc(ink, -12f, 204f, false, Offset(20f, 29f), Size(60f, 60f), style = stroke)
            val shell = Path().apply {
                moveTo(16f, 49f)
                lineTo(16f, 39f)
                lineTo(30f, 24f)
                lineTo(70f, 24f)
                lineTo(84f, 39f)
                lineTo(84f, 49f)
                lineTo(68f, 49f)
                lineTo(62f, 66f)
                lineTo(38f, 66f)
                lineTo(32f, 49f)
                close()
            }
            drawPath(shell, accent.copy(alpha = .18f))
            drawPath(shell, accent, style = stroke)
            line(ink, 30, 66, 70, 66)
            drawCircle(ink, 5f, Offset(50f, 45f))
        }
        "scooter" -> {
            ring(19, 74, 11)
            ring(81, 74, 11)
            line(accent, 19, 74, 58, 74, 74, 54)
            line(ink, 81, 74, 64, 19)
            line(accent, 54, 19, 75, 19)
            drawArc(ink, 209f, 95f, false, Offset(1f, 56f), Size(36f, 36f), style = stroke)
        }
        "ebike" -> {
            ring(21, 67, 16)
            ring(79, 67, 16)
            line(accent, 21, 67, 37, 39, 68, 36, 48, 67, 21, 67)
            line(accent, 48, 67, 32, 27)
            line(ink, 24, 27, 40, 27)
            line(ink, 79, 67, 63, 21, 77, 21)
            drawCircle(ink, 4.5f, Offset(48f, 67f))
        }
        "custom" -> {
            for ((x, y) in listOf(36 to 25, 65 to 50, 43 to 75)) {
                line(ink, 17, y, x - 9, y)
                line(ink, x + 9, y, 83, y)
                ring(x, y, 8, accent)
            }
        }
        "skateboard" -> {
            line(accent, 8, 41, 18, 51, 82, 51, 92, 41)
            ring(29, 65, 6)
            ring(71, 65, 6)
        }
        "moto" -> {
            ring(20, 67, 14)
            ring(80, 67, 14)
            line(ink, 80, 67, 60, 25, 49, 25)
            line(accent, 12, 38, 35, 44, 49, 36, 66, 38, 53, 65, 20, 67, 35, 44)
        }
        "ev", "rv" -> {
            line(ink, 17, 66, 9, 66, 9, 46, 22, 46, 32, 27, 64, 27, 78, 46, 91, 49, 91, 66, 84, 66)
            if (key == "rv") line(ink, 9, 46, 9, 20, 64, 20, 64, 27)
            line(accent, 22, 46, 78, 46)
            line(ink, 37, 66, 63, 66)
            ring(27, 66, 9)
            ring(73, 66, 9)
        }
        "boat" -> {
            line(ink, 10, 64, 90, 64, 77, 80, 24, 80, 10, 64)
            line(accent, 44, 53, 44, 13, 14, 53, 44, 53)
            line(accent, 57, 28, 79, 53, 57, 53)
        }
        "solar" -> {
            ring(50, 50, 20, accent)
            for (i in 0..7) {
                val angle = i * kotlin.math.PI / 4
                val direction = Offset(kotlin.math.cos(angle).toFloat(), kotlin.math.sin(angle).toFloat())
                val center = Offset(50f, 50f)
                drawLine(ink, center + direction * 31f, center + direction * 40f, stroke.width, StrokeCap.Round)
            }
        }
        else -> line(ink, 57, 10, 21, 56, 46, 56, 41, 90, 79, 43, 53, 43, 57, 10)
    }
}

/** The original shared scenery remains on Nearby. Garage covers have their own illustrations. */
@Composable
internal fun RideLandscape(modifier: Modifier, together: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val sunX = if (together) .75f else .69f
        drawRect(colors.primary.copy(alpha = .065f))
        drawCircle(colors.primary.copy(alpha = .43f), h * .19f, Offset(w * sunX, h * .31f))
        fun hill(tone: Color, start: Float, y: Float, top: Float) = drawPath(Path().apply {
            moveTo(w * start, h * y)
            cubicTo(w * .65f, h * (y - .3f), w * .72f, h * (top + .45f), w, h * top)
            lineTo(w, h)
            lineTo(w * start, h)
            close()
        }, tone)
        hill(colors.primary.copy(alpha = .16f), 0f, .8f, .2f)
        hill(colors.secondary.copy(alpha = .2f), 0f, 1f, .47f)
        fun pine(x: Float, base: Float, height: Float) {
            drawPath(Path().apply {
                moveTo(w * x, h * (base - height))
                lineTo(w * x + h * height * .32f, h * base)
                lineTo(w * x - h * height * .32f, h * base)
                close()
            }, colors.onSurface.copy(alpha = .14f))
        }
        pine(.96f, .78f, .42f)
        pine(.9f, .81f, .26f)
        if (together) {
            pine(.06f, .84f, .35f)
            pine(.12f, .87f, .23f)
        }
        hill(colors.surfaceContainerHigh, if (together) 0f else .32f, 1f, .66f)
    }
}
