package com.example.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.EarthOchre
import com.example.ui.theme.MountainBlue
import com.example.ui.theme.TempCold
import com.example.ui.theme.TempVeryCold
import com.example.ui.theme.ValleyGreen
import com.example.ui.theme.WariCyanEye
import com.example.ui.theme.WariCyanEyeDark
import com.example.ui.theme.WariHaloSky
import com.example.ui.theme.WariNavy
import com.example.ui.theme.WariScarfOchre
import com.example.ui.theme.WariTeal

enum class WariMood {
    IDLE,
    WAVING,
    SEARCHING,
    MAP_PIN,
    SHIVERING,
    OFFLINE,
    ONLINE
}

@Composable
fun WariMascot(
    mood: WariMood,
    modifier: Modifier = Modifier,
    size: Dp = 64.dp,
    reduceAnimations: Boolean = false,
    contentDesc: String = "Mascota Wari"
) {
    val infinite = rememberInfiniteTransition(label = "wari_anim")

    val blinkScaleY by infinite.animateFloat(
        initialValue = 1f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = keyframes {
                durationMillis = 4000
                1f at 0
                1f at 3650
                0.15f at 3820
                1f at 4000
            }
        ),
        label = "blink"
    )

    val waveAngle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = -14f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "wave"
    )

    val eyeLookX by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = keyframes {
                durationMillis = 2800
                0f at 0
                -3f at 980
                3f at 1960
                0f at 2800
            }
        ),
        label = "eye_look"
    )

    val shiverX by infinite.animateFloat(
        initialValue = -2f,
        targetValue = 2f,
        animationSpec = infiniteRepeatable(
            animation = tween(175, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "shiver"
    )

    val effectiveBlink = if (reduceAnimations) 1f else blinkScaleY
    val effectiveWave = if (reduceAnimations) 0f else waveAngle
    val effectiveLookX = if (reduceAnimations) 0f else eyeLookX
    val effectiveShiver = if (reduceAnimations || mood != WariMood.SHIVERING) 0f else shiverX

    Canvas(
        modifier = modifier
            .size(size)
            .semantics { contentDescription = contentDesc }
    ) {
        val s = this.size.minDimension / 64f
        val strokeW = 2.5f * s

        translate(left = effectiveShiver * s, top = 0f) {
            if (mood == WariMood.IDLE) {
                drawCircle(
                    color = WariHaloSky.copy(alpha = 0.55f),
                    radius = 26f * s,
                    center = Offset(32f * s, 34f * s)
                )
            }

            // Antenna
            val antennaX = if (mood == WariMood.WAVING) 30f else 32f
            val antennaStemColor = when (mood) {
                WariMood.SHIVERING -> TempVeryCold
                WariMood.SEARCHING, WariMood.MAP_PIN -> Color(0xFF1B7A7E)
                else -> WariTeal
            }
            val antennaDotColor = when (mood) {
                WariMood.SHIVERING -> TempCold
                WariMood.OFFLINE -> WariScarfOchre
                WariMood.ONLINE -> ValleyGreen
                WariMood.SEARCHING, WariMood.MAP_PIN -> Color(0xFF1B7A7E)
                else -> WariTeal
            }
            drawLine(
                color = antennaStemColor,
                start = Offset(antennaX * s, 7.5f * s),
                end = Offset(antennaX * s, 15f * s),
                strokeWidth = 3f * s,
                cap = StrokeCap.Round
            )
            drawCircle(
                color = antennaDotColor,
                radius = 3f * s,
                center = Offset(antennaX * s, 6.5f * s)
            )

            val outlineColor = if (mood == WariMood.SEARCHING || mood == WariMood.MAP_PIN) {
                MountainBlue
            } else {
                WariNavy
            }
            val headLeft = if (mood == WariMood.WAVING) 14f else 16f
            val bodyLeft = if (mood == WariMood.WAVING) 18f else 20f

            // Head
            drawRoundRect(
                color = Color(0xFFFAF9F5),
                topLeft = Offset(headLeft * s, 15f * s),
                size = Size(32f * s, 22f * s),
                cornerRadius = CornerRadius(9f * s, 9f * s)
            )
            drawRoundRect(
                color = outlineColor,
                topLeft = Offset(headLeft * s, 15f * s),
                size = Size(32f * s, 22f * s),
                cornerRadius = CornerRadius(9f * s, 9f * s),
                style = Stroke(width = strokeW)
            )

            // Visor
            drawRoundRect(
                color = outlineColor,
                topLeft = Offset((headLeft + 5f) * s, 20f * s),
                size = Size(22f * s, 11f * s),
                cornerRadius = CornerRadius(5f * s, 5f * s)
            )

            // Eyes
            val eyeColor = if (mood == WariMood.SEARCHING || mood == WariMood.MAP_PIN) WariCyanEyeDark else WariCyanEye
            when (mood) {
                WariMood.WAVING -> {
                    val leftEye = Path().apply {
                        moveTo(23f * s, 26f * s)
                        quadraticTo(25.5f * s, 22.5f * s, 28f * s, 26f * s)
                    }
                    val rightEye = Path().apply {
                        moveTo(32f * s, 26f * s)
                        quadraticTo(34.5f * s, 22.5f * s, 37f * s, 26f * s)
                    }
                    drawPath(leftEye, color = eyeColor, style = Stroke(width = 2.4f * s, cap = StrokeCap.Round))
                    drawPath(rightEye, color = eyeColor, style = Stroke(width = 2.4f * s, cap = StrokeCap.Round))
                }
                WariMood.SEARCHING -> {
                    translate(left = effectiveLookX * s, top = 0f) {
                        drawCircle(color = eyeColor, radius = 2.3f * s, center = Offset(27f * s, 25.5f * s))
                        drawCircle(color = eyeColor, radius = 2.3f * s, center = Offset(37f * s, 25.5f * s))
                    }
                }
                else -> {
                    val eyeCenterY = 25.5f * s
                    scale(scaleX = 1f, scaleY = effectiveBlink, pivot = Offset(32f * s, eyeCenterY)) {
                        drawCircle(color = eyeColor, radius = 2.3f * s, center = Offset(27.5f * s, eyeCenterY))
                        drawCircle(color = eyeColor, radius = 2.3f * s, center = Offset(36.5f * s, eyeCenterY))
                    }
                }
            }

            // Body
            val bodyTop = if (mood == WariMood.SHIVERING) 41f else 39f
            val bodyH = if (mood == WariMood.SHIVERING) 13f else 14.5f
            drawRoundRect(
                color = Color(0xFFFAF9F5),
                topLeft = Offset(bodyLeft * s, bodyTop * s),
                size = Size(24f * s, bodyH * s),
                cornerRadius = CornerRadius(6f * s, 6f * s)
            )
            drawRoundRect(
                color = outlineColor,
                topLeft = Offset(bodyLeft * s, bodyTop * s),
                size = Size(24f * s, bodyH * s),
                cornerRadius = CornerRadius(6f * s, 6f * s),
                style = Stroke(width = strokeW)
            )

            // Chest detail or Scarf
            when (mood) {
                WariMood.SHIVERING -> {
                    drawRoundRect(
                        color = WariScarfOchre,
                        topLeft = Offset(18f * s, 35f * s),
                        size = Size(28f * s, 6f * s),
                        cornerRadius = CornerRadius(3f * s, 3f * s)
                    )
                    drawRoundRect(
                        color = WariScarfOchre,
                        topLeft = Offset(36f * s, 38f * s),
                        size = Size(6f * s, 10f * s),
                        cornerRadius = CornerRadius(2f * s, 2f * s)
                    )
                }
                WariMood.OFFLINE, WariMood.ONLINE -> {
                    val wavePath = Path().apply {
                        moveTo(27f * s, 46f * s)
                        lineTo(32f * s, 41f * s)
                        lineTo(37f * s, 46f * s)
                    }
                    drawPath(
                        path = wavePath,
                        color = WariTeal,
                        style = Stroke(width = 2.2f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                }
                WariMood.WAVING -> {
                    drawCircle(color = ValleyGreen, radius = 2.8f * s, center = Offset(30f * s, 46.5f * s))
                    rotate(degrees = effectiveWave, pivot = Offset(44f * s, 41f * s)) {
                        val armPath = Path().apply {
                            moveTo(44f * s, 41f * s)
                            cubicTo(51f * s, 35f * s, 53f * s, 26f * s, 50f * s, 20f * s)
                        }
                        drawPath(armPath, color = outlineColor, style = Stroke(width = 3f * s, cap = StrokeCap.Round))
                    }
                }
                else -> {
                    drawCircle(
                        color = if (mood == WariMood.SEARCHING || mood == WariMood.MAP_PIN) Color(0xFF1B7A7E) else WariTeal,
                        radius = 3f * s,
                        center = Offset(32f * s, 46.5f * s)
                    )
                }
            }

            // Side arms for idle
            if (mood == WariMood.IDLE) {
                val leftArm = Path().apply {
                    moveTo(16f * s, 43f * s)
                    cubicTo(12f * s, 43f * s, 11f * s, 47f * s, 13f * s, 50f * s)
                }
                val rightArm = Path().apply {
                    moveTo(48f * s, 43f * s)
                    cubicTo(52f * s, 43f * s, 53f * s, 47f * s, 51f * s, 50f * s)
                }
                drawPath(leftArm, color = WariNavy, style = Stroke(width = strokeW, cap = StrokeCap.Round))
                drawPath(rightArm, color = WariNavy, style = Stroke(width = strokeW, cap = StrokeCap.Round))
            }
        }
    }
}
