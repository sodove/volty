package ru.sodovaya.volty.presentation.picker

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Dp
import ru.sodovaya.volty.domain.model.VehicleType

/** Small, filled garage-only vehicle glyph on a softly tinted badge. */
@Composable
internal fun GarageTypeBadge(type: VehicleType, size: Dp) {
    val colors = MaterialTheme.colorScheme
    val ink = colors.primary
    val cutout = ink.copy(alpha = 0.12f).compositeOver(colors.surfaceContainerHigh)
    val shape = RoundedCornerShape(percent = 32)

    Canvas(Modifier.size(size).clip(shape).background(cutout)) {
        // The approved badge leaves a small inset around its glyph and uses a 100 × 80 grid.
        val glyphScale = this.size.minDimension * 0.84f / 100f
        translate(
            left = (this.size.width - 100f * glyphScale) / 2f,
            top = (this.size.height - 80f * glyphScale) / 2f,
        ) {
            scale(glyphScale, pivot = Offset.Zero) {
                drawGarageGlyph(type, ink, cutout)
            }
        }
    }
}

private fun DrawScope.drawGarageGlyph(
    type: VehicleType,
    ink: Color,
    cutout: Color,
) {
    fun shape(color: Color = ink, block: Path.() -> Unit) {
        drawPath(Path().apply(block), color)
    }

    fun line(width: Float, color: Color = ink, block: Path.() -> Unit) {
        drawPath(
            Path().apply(block),
            color,
            style = Stroke(width = width, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }

    fun wheel(x: Float, y: Float, radius: Float, band: Float) {
        val center = Offset(x, y)
        drawCircle(ink, radius, center)
        drawCircle(cutout, (radius - band).coerceAtLeast(0f), center)
        drawCircle(ink, minOf(3f, band / 2f), center)
    }

    when (type) {
        VehicleType.UNICYCLE -> {
            wheel(49f, 44f, 26f, 8f)
            line(6f) {
                moveTo(36f, 17f); lineTo(39f, 8f); lineTo(59f, 8f); lineTo(63f, 17f)
            }
            shape {
                moveTo(18f, 37f); lineTo(23f, 24f); quadraticTo(27f, 16f, 34f, 15f)
                lineTo(62f, 13f); quadraticTo(73f, 13f, 77f, 21f); lineTo(82f, 36f)
                lineTo(74f, 40f); lineTo(68f, 37f); lineTo(62f, 51f); lineTo(36f, 51f)
                lineTo(29f, 36f); lineTo(24f, 40f); close()
            }
            shape(cutout) {
                moveTo(40f, 25f); lineTo(63f, 23f); lineTo(57f, 47f); lineTo(36f, 47f); close()
            }
            shape {
                moveTo(52f, 27f); lineTo(42f, 37f); lineTo(49f, 37f); lineTo(47f, 44f)
                lineTo(57f, 33f); lineTo(51f, 33f); close()
            }
            line(6f) { moveTo(31f, 52f); lineTo(66f, 52f) }
        }

        VehicleType.SCOOTER -> {
            wheel(20f, 59f, 11f, 6f)
            wheel(82f, 59f, 11f, 6f)
            line(7f) {
                moveTo(21f, 57f); lineTo(31f, 60f); lineTo(60f, 60f); lineTo(75f, 43f); lineTo(82f, 58f)
            }
            line(6f) { moveTo(76f, 45f); lineTo(66f, 8f); lineTo(54f, 8f) }
            line(5f) { moveTo(65f, 8f); lineTo(72f, 8f) }
            line(3f) { moveTo(68f, 13f); lineTo(74f, 35f) }
        }

        VehicleType.BICYCLE -> {
            wheel(19f, 52f, 18f, 4f)
            wheel(81f, 52f, 18f, 4f)
            line(5f) {
                moveTo(19f, 52f); lineTo(36f, 27f); lineTo(48f, 52f); lineTo(19f, 52f)
                moveTo(48f, 52f); lineTo(70f, 26f); lineTo(36f, 27f); lineTo(32f, 19f)
                moveTo(26f, 18f); lineTo(39f, 18f)
                moveTo(81f, 52f); lineTo(67f, 13f); lineTo(77f, 11f)
            }
            drawCircle(ink, 5f, Offset(48f, 52f))
            line(4f) { moveTo(51f, 46f); lineTo(67f, 30f) }
        }

        VehicleType.MOTORCYCLE -> {
            wheel(20f, 54f, 16f, 7f)
            wheel(82f, 54f, 16f, 7f)
            line(6f) {
                moveTo(20f, 54f); lineTo(47f, 50f); lineTo(60f, 32f); lineTo(31f, 32f); lineTo(20f, 54f)
                moveTo(82f, 54f); lineTo(65f, 17f); lineTo(57f, 17f)
                moveTo(14f, 42f); lineTo(34f, 54f)
            }
            shape {
                moveTo(5f, 24f); lineTo(20f, 23f); lineTo(32f, 29f); lineTo(44f, 29f)
                quadraticTo(60f, 18f, 67f, 24f); lineTo(71f, 32f); lineTo(61f, 39f)
                lineTo(56f, 55f); lineTo(38f, 55f); lineTo(29f, 40f); lineTo(14f, 32f); close()
            }
            shape {
                moveTo(46f, 29f); quadraticTo(56f, 16f, 65f, 25f); lineTo(68f, 30f)
                lineTo(59f, 34f); close()
            }
            shape(cutout) { addOval(androidx.compose.ui.geometry.Rect(40f, 39f, 52f, 51f)) }
            shape {
                moveTo(68f, 20f); lineTo(78f, 22f); lineTo(80f, 31f); lineTo(70f, 31f); close()
            }
            line(4f) { moveTo(78f, 24f); lineTo(79f, 29f) }
        }

        VehicleType.SKATEBOARD -> {
            wheel(26f, 62f, 8f, 7f)
            wheel(76f, 62f, 8f, 7f)
            line(7f) {
                moveTo(5f, 40f); quadraticTo(9f, 49f, 22f, 49f); lineTo(80f, 49f)
                quadraticTo(90f, 49f, 95f, 40f)
            }
            line(3f) {
                moveTo(6f, 38f); quadraticTo(10f, 46f, 22f, 46f); lineTo(80f, 46f)
                quadraticTo(91f, 46f, 95f, 38f)
            }
        }

        VehicleType.CAR -> {
            wheel(23f, 59f, 11f, 6f)
            wheel(78f, 59f, 11f, 6f)
            shape {
                moveTo(3f, 53f); lineTo(8f, 37f); lineTo(20f, 33f); lineTo(33f, 21f)
                quadraticTo(39f, 18f, 54f, 19f); lineTo(65f, 22f); lineTo(78f, 35f)
                lineTo(91f, 38f); quadraticTo(97f, 40f, 97f, 55f); lineTo(89f, 57f); lineTo(4f, 57f); close()
            }
            shape(cutout) {
                moveTo(25f, 34f); lineTo(38f, 23f); lineTo(47f, 23f); lineTo(47f, 34f); close()
            }
            shape(cutout) {
                moveTo(52f, 23f); lineTo(61f, 25f); lineTo(72f, 35f); lineTo(52f, 35f); close()
            }
            line(3f, cutout) {
                moveTo(28f, 27f); lineTo(37f, 20f); lineTo(55f, 20f); lineTo(65f, 23f); lineTo(75f, 34f)
            }
        }

        VehicleType.BOAT -> {
            shape {
                moveTo(7f, 54f); lineTo(94f, 54f); lineTo(82f, 67f); lineTo(24f, 67f); close()
            }
            line(4f) { moveTo(49f, 8f); lineTo(49f, 57f) }
            shape {
                moveTo(43f, 10f); lineTo(43f, 48f); lineTo(10f, 48f); close()
            }
            shape {
                moveTo(55f, 14f); lineTo(86f, 48f); lineTo(55f, 48f); close()
            }
            line(3f, cutout) { moveTo(58f, 25f); lineTo(75f, 45f) }
        }

        VehicleType.MOTORHOME -> {
            wheel(23f, 60f, 10f, 6f)
            wheel(77f, 60f, 10f, 6f)
            shape {
                moveTo(5f, 57f); lineTo(5f, 18f); quadraticTo(5f, 11f, 13f, 11f)
                lineTo(74f, 11f); quadraticTo(82f, 11f, 82f, 24f); lineTo(71f, 24f)
                lineTo(84f, 29f); lineTo(94f, 45f); lineTo(94f, 57f); close()
            }
            shape(cutout) { moveTo(13f, 21f); lineTo(36f, 21f); lineTo(36f, 36f); lineTo(13f, 36f); close() }
            shape(cutout) { moveTo(45f, 20f); lineTo(60f, 20f); lineTo(60f, 52f); lineTo(45f, 52f); close() }
            shape(cutout) { moveTo(69f, 29f); lineTo(78f, 29f); lineTo(87f, 41f); lineTo(69f, 41f); close() }
            line(3f, cutout) { moveTo(10f, 14f); lineTo(71f, 14f); quadraticTo(78f, 14f, 79f, 21f) }
        }

        VehicleType.SOLAR -> {
            line(5f) {
                moveTo(29f, 49f); lineTo(29f, 68f)
                moveTo(73f, 49f); lineTo(73f, 68f)
                moveTo(30f, 66f); lineTo(70f, 46f)
            }
            shape {
                moveTo(18f, 15f); lineTo(83f, 15f); lineTo(97f, 51f); lineTo(4f, 51f); close()
            }
            line(4f, cutout) { moveTo(15f, 33f); lineTo(88f, 33f) }
            line(4f, cutout) { moveTo(39f, 18f); lineTo(34f, 48f) }
            line(4f, cutout) { moveTo(61f, 18f); lineTo(66f, 48f) }
        }

        VehicleType.OTHER -> shape {
            moveTo(53f, 4f); lineTo(24f, 42f); lineTo(44f, 42f); lineTo(40f, 68f)
            lineTo(76f, 28f); lineTo(55f, 28f); lineTo(61f, 4f); close()
        }
    }
}
