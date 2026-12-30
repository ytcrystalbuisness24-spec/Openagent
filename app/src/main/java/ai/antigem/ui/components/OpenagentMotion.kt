package ai.antigem.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Continuous 4-side sequential pop-up + stroke-drawing motion graphic around the Openagent logo.
 * Top -> Right -> Bottom -> Left accents pop in sequentially while an orbital cyan/purple/white
 * stroke continuously draws around the emblem. Respects device & app reduce-motion settings.
 */
@Composable
fun OpenagentFourSideMotionBadge(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val reduced = ai.antigem.ui.settings.animationsOff(context)
    val transition = rememberInfiniteTransition(label = "openagent_four_side")
    val phase = if (!reduced) {
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 3600, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "four_side_phase"
        ).value
    } else 0.25f

    val drawProgress = if (!reduced) {
        val cycle = (phase * 2f) % 1f
        sin(cycle * PI).toFloat().coerceIn(0.15f, 1f)
    } else 0.85f

    fun sidePulse(slot: Int): Float {
        if (reduced) return 0.92f
        val d = ((phase * 4f - slot + 4f) % 4f)
        return when {
            d < 0.9f -> 0.55f + 0.45f * sin((d / 0.9f) * PI).toFloat()
            else -> 0.35f
        }
    }

    val topP = sidePulse(0)
    val rightP = sidePulse(1)
    val bottomP = sidePulse(2)
    val leftP = sidePulse(3)

    Box(
        modifier = modifier.size(136.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(104.dp)) {
            val strokeW = 2.6.dp.toPx()
            val inset = strokeW / 2f
            val arcSize = Size(size.width - strokeW, size.height - strokeW)
            drawArc(
                color = Color(0xFF7C3AED).copy(alpha = 0.22f),
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = 1.4.dp.toPx())
            )
            rotate(degrees = phase * 360f) {
                drawArc(
                    brush = Brush.sweepGradient(
                        listOf(
                            Color(0xFF00D4FF),
                            Color(0xFF7C3AED),
                            Color(0xFFFFFFFF),
                            Color(0xFF00D4FF)
                        )
                    ),
                    startAngle = -90f,
                    sweepAngle = 110f + 220f * drawProgress,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = strokeW, cap = StrokeCap.Round)
                )
            }
        }

        Surface(
            shape = CircleShape,
            color = Color.White,
            border = BorderStroke(1.5.dp, Color(0xFF7C3AED).copy(alpha = 0.25f)),
            modifier = Modifier
                .size(66.dp)
                .scale(0.96f + 0.05f * drawProgress)
        ) {
            Image(
                painter = painterResource(id = ai.antigem.R.drawable.openagent_logo),
                contentDescription = "Openagent",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .size(62.dp)
                    .padding(6.dp)
                    .clip(CircleShape)
            )
        }

        FourSideAccentChip("CLIs", topP, Color(0xFF00D4FF), Alignment.TopCenter, 0, (-12 * (1f - topP)).roundToInt())
        FourSideAccentChip("Live", rightP, Color(0xFFA855F7), Alignment.CenterEnd, (12 * (1f - rightP)).roundToInt(), 0)
        FourSideAccentChip("Code", bottomP, Color(0xFF38BDF8), Alignment.BottomCenter, 0, (12 * (1f - bottomP)).roundToInt())
        FourSideAccentChip("Fast", leftP, Color(0xFFFFFFFF), Alignment.CenterStart, (-12 * (1f - leftP)).roundToInt(), 0)
    }
}

@Composable
private fun BoxScope.FourSideAccentChip(
    label: String,
    pulse: Float,
    accent: Color,
    alignment: Alignment,
    offsetX: Int,
    offsetY: Int
) {
    Surface(
        modifier = Modifier
            .align(alignment)
            .offset { IntOffset(offsetX, offsetY) }
            .scale(0.84f + 0.18f * pulse)
            .alpha(0.45f + 0.55f * pulse),
        shape = CircleShape,
        color = Color(0xFF111827).copy(alpha = 0.92f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f + 0.55f * pulse))
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = accent,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
        )
    }
}

/**
 * Purple & White looping working / grinding text indicator for Openagent workspace
 * (respects device & in-app reduce-motion setting).
 */
@Composable
fun OpenagentWorkingLoopIndicator(
    active: Boolean,
    statusText: String = "Openagent Working",
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val reduced = ai.antigem.ui.settings.animationsOff(context)
    val transition = rememberInfiniteTransition(label = "openagent_working_loop")
    val angle = if (active && !reduced) {
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1800, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "gear_spin"
        ).value
    } else 0f

    val pulse = if (active && !reduced) {
        transition.animateFloat(
            initialValue = 0.55f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 900, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "text_pulse"
        ).value
    } else 0.9f

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = Color(0xFF7C3AED).copy(alpha = 0.14f),
        border = BorderStroke(1.dp, Color(0xFFA855F7).copy(alpha = 0.35f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Canvas(modifier = Modifier.size(18.dp)) {
                rotate(degrees = angle) {
                    drawArc(
                        color = Color(0xFFA855F7),
                        startAngle = 0f,
                        sweepAngle = 220f,
                        useCenter = false,
                        style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round)
                    )
                }
                rotate(degrees = -angle * 1.4f) {
                    drawArc(
                        color = Color.White,
                        startAngle = 45f,
                        sweepAngle = 150f,
                        useCenter = false,
                        style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
                    )
                }
            }
            Text(
                text = if (active && !reduced) {
                    val dots = ".".repeat(((angle / 90f).toInt() % 3) + 1)
                    "$statusText$dots"
                } else {
                    statusText
                },
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = Color.White.copy(alpha = pulse),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            val activeStep = ((angle / 90f).toInt() % 4)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (idx in 0 until 4) {
                    val lit = !reduced && idx == activeStep
                    Canvas(modifier = Modifier.size(6.dp)) {
                        drawCircle(
                            color = if (lit) Color(0xFF00D4FF) else Color.White.copy(alpha = 0.3f)
                        )
                    }
                }
            }
        }
    }
}
