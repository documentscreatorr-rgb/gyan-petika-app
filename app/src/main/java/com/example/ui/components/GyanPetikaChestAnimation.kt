package com.example.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import com.example.R
import com.example.ui.theme.AccentGold
import com.example.ui.theme.PrimaryNavy
import com.example.ui.theme.PrimaryNavyDark
import kotlin.math.PI
import kotlin.math.sin

enum class PetikaAnimationMode {
  OPENING,
  LOCKING,
}

// Immediate-start smooth easing so the lid visibly lifts on the very first frames (zero settle wait)
private val LidOpenImmediateEasing = CubicBezierEasing(0.14f, 0.58f, 0.22f, 1.0f)

private fun phaseFraction(progress: Float, start: Float, end: Float): Float {
  if (end <= start) return 1f
  return ((progress - start) / (end - start)).coerceIn(0f, 1f)
}

private fun easeInOutSmooth(t: Float): Float {
  val x = t.coerceIn(0f, 1f)
  return x * x * (3f - 2f * x)
}

private fun easeOutBackSubtle(t: Float): Float {
  val x = t.coerceIn(0f, 1f)
  val c1 = 1.25f
  val c3 = c1 + 1f
  val u = x - 1f
  return (1f + c3 * u * u * u + c1 * u * u).coerceIn(0f, 1.06f)
}

/**
 * Full-screen animated Gyan Petika ("Box of Knowledge") chest sequence:
 * - OPENING: Starts lifting the clasp and lid immediately on Frame 1 with zero initial pause,
 *   signals [onReadyToMountContent] once the lid reaches wide-open so Home mounts behind the
 *   opaque glowing chest without hitching the lid motion, then fades smoothly into Home.
 * - LOCKING: Smoothly shuts the Petika and keeps the dark backdrop 100% opaque until exit.
 */
@Composable
fun GyanPetikaChestOverlay(
  mode: PetikaAnimationMode,
  onFinished: () -> Unit,
  modifier: Modifier = Modifier,
  onReadyToMountContent: () -> Unit = {},
) {
  val progress = remember(mode) { Animatable(0f) }

  LaunchedEffect(mode) {
    if (mode == PetikaAnimationMode.OPENING) {
      // Phase 1: Unobstructed 60/120fps lid opening (0.00 -> 0.70 over 1080ms)
      progress.animateTo(
        targetValue = 0.70f,
        animationSpec = tween(durationMillis = 1080, easing = LinearEasing),
      )
      // Mount HomeScreen behind the 100% opaque open glowing chest while lid rests open
      onReadyToMountContent()
      // Phase 2: Brief golden glow hold + smooth fade-out into ready HomeScreen (470ms)
      progress.animateTo(
        targetValue = 1f,
        animationSpec = tween(durationMillis = 470, easing = LinearEasing),
      )
    } else {
      progress.animateTo(
        targetValue = 1f,
        animationSpec = tween(durationMillis = 1480, easing = LinearEasing),
      )
    }
    onFinished()
  }

  // Only recompose text/icon ONCE when the open/closed status flips (zero per-frame recompositions)
  val isOpenState by
    remember(mode) {
      derivedStateOf {
        val p = progress.value
        if (mode == PetikaAnimationMode.OPENING) p >= 0.16f else p < 0.64f
      }
    }

  val statusText =
    when (mode) {
      PetikaAnimationMode.OPENING ->
        if (isOpenState) "Gyan Petika Opened" else "Opening Gyan Petika…"
      PetikaAnimationMode.LOCKING ->
        if (isOpenState) "Closing Gyan Petika…" else "Gyan Petika Closed"
    }

  val blockerInteraction = remember { MutableInteractionSource() }
  val radialBackdrop =
    remember {
      Brush.radialGradient(
        colors =
          listOf(
            Color(0xFF173D6C),
            PrimaryNavyDark,
            Color(0xFF050F1D),
          ),
      )
    }

  Box(
    modifier =
      modifier
        .fillMaxSize()
        .graphicsLayer {
          val p = progress.value
          alpha =
            if (mode == PetikaAnimationMode.OPENING) {
              val fadeOutFrac = phaseFraction(p, 0.84f, 1.00f)
              (1f - FastOutSlowInEasing.transform(fadeOutFrac)).coerceIn(0f, 1f)
            } else {
              // Stay 100% opaque through exit so the underlying Home screen never flashes back
              easeInOutSmooth(phaseFraction(p, 0.00f, 0.14f)).coerceIn(0f, 1f)
            }
        }
        .background(PrimaryNavyDark)
        .clickable(
          interactionSource = blockerInteraction,
          indication = null,
          onClick = {},
        )
        .testTag(
          if (mode == PetikaAnimationMode.OPENING) "petika_open_overlay"
          else "petika_lock_overlay"
        ),
    contentAlignment = Alignment.Center,
  ) {
    // Radial vignette blooms smoothly from the exact solid #0B2545 launch color
    Box(
      modifier =
        Modifier
          .fillMaxSize()
          .graphicsLayer {
            val p = progress.value
            alpha =
              if (mode == PetikaAnimationMode.OPENING) {
                easeInOutSmooth(phaseFraction(p, 0.00f, 0.34f))
              } else {
                1f - 0.35f * easeInOutSmooth(phaseFraction(p, 0.86f, 1.00f))
              }
          }
          .background(radialBackdrop),
    )

    // Symmetric top/bottom weights pin the 288dp Canvas to exact physical screen center,
    // matching Android 12+ SplashScreenView coordinates pixel-for-pixel.
    Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      modifier =
        Modifier.fillMaxSize().padding(horizontal = 24.dp).graphicsLayer {
          val p = progress.value
          val chestScale =
            if (mode == PetikaAnimationMode.OPENING) {
              val fadeOutFrac = FastOutSlowInEasing.transform(phaseFraction(p, 0.84f, 1.00f))
              1.0f + 0.08f * fadeOutFrac
            } else {
              val fadeInFrac = easeInOutSmooth(phaseFraction(p, 0.00f, 0.14f))
              val settleFrac = easeInOutSmooth(phaseFraction(p, 0.86f, 1.00f))
              lerp(0.95f, 1.0f, fadeInFrac) - 0.03f * settleFrac
            }
          scaleX = chestScale
          scaleY = chestScale
        },
    ) {
      Spacer(modifier = Modifier.weight(1f))

      Canvas(
        modifier = Modifier.size(288.dp),
      ) {
        val p = progress.value
        val lidOpen: Float
        val latchReleased: Float
        val claspPulse: Float
        val openGlow: Boolean

        if (mode == PetikaAnimationMode.OPENING) {
          latchReleased = easeOutBackSubtle(phaseFraction(p, 0.00f, 0.20f))
          lidOpen = LidOpenImmediateEasing.transform(phaseFraction(p, 0.00f, 0.68f))
          claspPulse = sin(phaseFraction(p, 0.00f, 0.32f) * PI).toFloat().coerceIn(0f, 1f)
          openGlow = p >= 0.16f
        } else {
          val lidShutFrac = easeInOutSmooth(phaseFraction(p, 0.14f, 0.68f))
          lidOpen = 1f - lidShutFrac
          latchReleased = 1f - easeInOutSmooth(phaseFraction(p, 0.58f, 0.80f))
          claspPulse = sin(phaseFraction(p, 0.68f, 0.88f) * PI).toFloat().coerceIn(0f, 1f)
          openGlow = p < 0.64f
        }

        drawGyanPetikaChest(
          lidOpen = lidOpen.coerceIn(0f, 1f),
          latchReleased = latchReleased.coerceIn(0f, 1.06f),
          claspPulse = claspPulse,
          isOpen = openGlow,
        )
      }

      Column(
        modifier =
          Modifier
            .weight(1f)
            .graphicsLayer {
              val p = progress.value
              alpha =
                if (mode == PetikaAnimationMode.OPENING) {
                  easeInOutSmooth(phaseFraction(p, 0.02f, 0.20f))
                } else {
                  1f
                }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Top,
      ) {
        Text(
          text = stringResource(R.string.brand_title),
          style =
            MaterialTheme.typography.headlineSmall.copy(
              fontWeight = FontWeight.ExtraBold,
              letterSpacing = 2.sp,
            ),
          color = Color.White,
        )

        Spacer(modifier = Modifier.height(4.dp))

        Text(
          text = stringResource(R.string.brand_tagline),
          style = MaterialTheme.typography.bodySmall,
          color = Color(0xFFBFDBFE).copy(alpha = 0.85f),
        )

        Spacer(modifier = Modifier.height(14.dp))

        Surface(
          shape = RoundedCornerShape(999.dp),
          color = AccentGold.copy(alpha = 0.16f),
          border = BorderStroke(1.dp, AccentGold.copy(alpha = 0.45f)),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Icon(
              imageVector = if (isOpenState) Icons.Rounded.LockOpen else Icons.Rounded.Lock,
              contentDescription = null,
              tint = Color(0xFFFDE68A),
              modifier = Modifier.size(15.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
              text = statusText,
              style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
              color = Color(0xFFFDE68A),
            )
          }
        }
      }
    }
  }
}

private fun DrawScope.drawGyanPetikaChest(
  lidOpen: Float,
  latchReleased: Float,
  claspPulse: Float,
  isOpen: Boolean,
) {
  // Proportions match ic_petika_splash_chest.xml (288x288 viewport) 1:1
  val unit = size.width / 288f
  val cx = size.width * 0.5f
  val seamY = size.height * 0.5f
  val chestW = 132f * unit
  val baseH = 52f * unit
  val lidH = 34f * unit

  val baseLeft = cx - chestW * 0.5f
  val baseRight = cx + chestW * 0.5f
  val baseBottom = seamY + baseH

  val goldLight = Color(0xFFFDE68A)
  val goldMid = Color(0xFFF59E0B)
  val goldDeep = Color(0xFFB45309)

  // 1. Ambient aura (blooms as lid opens) & ground shadow
  if (lidOpen > 0.01f) {
    val auraRadius = (chestW * (0.72f + 0.34f * lidOpen)).coerceAtLeast(1f)
    drawCircle(
      brush =
        Brush.radialGradient(
          colors =
            listOf(
              goldMid.copy(alpha = 0.36f * lidOpen),
              Color.Transparent,
            ),
          center = Offset(cx, seamY - lidH * 0.25f),
          radius = auraRadius,
        ),
      radius = auraRadius,
      center = Offset(cx, seamY - lidH * 0.25f),
    )
  }

  drawOval(
    color = Color.Black.copy(alpha = 0.36f),
    topLeft = Offset(cx - 69f * unit, seamY + 45f * unit),
    size = Size(138f * unit, 16f * unit),
  )

  // 2. Inner golden radiance & rising knowledge particles when lid opens
  if (lidOpen > 0.02f) {
    val beamSpread = chestW * (0.62f + 0.40f * lidOpen)
    val beamTop = seamY - 108f * unit * lidOpen
    val beamPath =
      Path().apply {
        moveTo(baseLeft + chestW * 0.10f, seamY)
        lineTo(cx - beamSpread * 0.55f, beamTop)
        lineTo(cx + beamSpread * 0.55f, beamTop)
        lineTo(baseRight - chestW * 0.10f, seamY)
        close()
      }
    drawPath(
      path = beamPath,
      brush =
        Brush.verticalGradient(
          colors =
            listOf(
              Color.Transparent,
              goldLight.copy(alpha = 0.36f * lidOpen),
              goldMid.copy(alpha = 0.54f * lidOpen),
            ),
          startY = beamTop,
          endY = seamY,
        ),
    )

    val sparkleOffsets =
      listOf(
        Triple(-0.20f, 0.28f, 4.0f),
        Triple(0.18f, 0.34f, 3.4f),
        Triple(0.00f, 0.42f, 4.8f),
        Triple(-0.09f, 0.22f, 2.8f),
        Triple(0.26f, 0.24f, 3.0f),
      )
    sparkleOffsets.forEach { (xFrac, riseFrac, radiusUnits) ->
      val sx = cx + chestW * xFrac
      val sy = seamY - size.height * riseFrac * lidOpen
      val r = radiusUnits * unit * lidOpen
      drawCircle(
        color = goldLight.copy(alpha = 0.88f * lidOpen),
        radius = r,
        center = Offset(sx, sy),
      )
      drawCircle(
        color = Color.White.copy(alpha = 0.92f * lidOpen),
        radius = r * 0.45f,
        center = Offset(sx, sy),
      )
    }

    drawRoundRect(
      color = Color(0xFF1F1206),
      topLeft = Offset(baseLeft + 4f * unit, seamY - 10f * unit * lidOpen),
      size = Size((chestW - 8f * unit).coerceAtLeast(1f), (15f * unit * lidOpen).coerceAtLeast(1f)),
      cornerRadius = CornerRadius(5f * unit, 5f * unit),
    )
    drawRoundRect(
      brush = Brush.horizontalGradient(listOf(goldDeep, goldLight, goldDeep)),
      topLeft = Offset(baseLeft + 2f * unit, seamY - 4f * unit),
      size = Size((chestW - 4f * unit).coerceAtLeast(1f), 6f * unit),
      cornerRadius = CornerRadius(3f * unit, 3f * unit),
    )
  }

  // 3. Petika Lid (hinged backward when lidOpen increases)
  val lidOffsetY = -lidH * 0.86f * lidOpen
  val lidScaleY = lerp(1f, 0.62f, lidOpen)
  val lidBottomY = seamY + lidOffsetY
  val lidTopY = lidBottomY - lidH * lidScaleY
  val domeTopRect =
    Rect(
      left = baseLeft + 2f * unit,
      top = lidTopY,
      right = baseRight - 2f * unit,
      bottom = lidBottomY,
    )

  drawRoundRect(
    brush =
      Brush.verticalGradient(
        colors = listOf(Color(0xFF1E497A), Color(0xFF133D6E), PrimaryNavy),
        startY = domeTopRect.top,
        endY = domeTopRect.bottom,
      ),
    topLeft = Offset(domeTopRect.left, domeTopRect.top),
    size = Size(domeTopRect.width.coerceAtLeast(1f), domeTopRect.height.coerceAtLeast(1f)),
    cornerRadius = CornerRadius(18f * unit, 18f * unit),
  )
  drawRoundRect(
    brush = Brush.horizontalGradient(listOf(goldDeep, goldLight, goldMid, goldDeep)),
    topLeft = Offset(domeTopRect.left, domeTopRect.top),
    size = Size(domeTopRect.width.coerceAtLeast(1f), domeTopRect.height.coerceAtLeast(1f)),
    cornerRadius = CornerRadius(18f * unit, 18f * unit),
    style = Stroke(width = 2.6f * unit),
  )

  val strapW = 9f * unit
  listOf(104f * unit, 175f * unit).forEach { sx ->
    drawRoundRect(
      brush = Brush.horizontalGradient(listOf(goldDeep, goldLight, goldMid)),
      topLeft = Offset(sx, domeTopRect.top + 2f * unit),
      size = Size(strapW, (domeTopRect.height - 2f * unit).coerceAtLeast(1f)),
      cornerRadius = CornerRadius(2.5f * unit, 2.5f * unit),
    )
  }

  // 4. Petika Lower Chest Body
  drawRoundRect(
    brush =
      Brush.verticalGradient(
        colors = listOf(Color(0xFF153860), PrimaryNavy, PrimaryNavyDark),
        startY = seamY,
        endY = baseBottom,
      ),
    topLeft = Offset(baseLeft, seamY),
    size = Size(chestW, baseH),
    cornerRadius = CornerRadius(12f * unit, 12f * unit),
  )
  drawRoundRect(
    brush = Brush.horizontalGradient(listOf(goldDeep, goldLight, goldMid, goldDeep)),
    topLeft = Offset(baseLeft, seamY),
    size = Size(chestW, baseH),
    cornerRadius = CornerRadius(12f * unit, 12f * unit),
    style = Stroke(width = 2.8f * unit),
  )

  listOf(104f * unit, 175f * unit).forEach { sx ->
    drawRoundRect(
      brush = Brush.horizontalGradient(listOf(goldDeep, goldLight, goldMid)),
      topLeft = Offset(sx, seamY + 1f * unit),
      size = Size(strapW, (baseH - 2f * unit).coerceAtLeast(1f)),
      cornerRadius = CornerRadius(2.5f * unit, 2.5f * unit),
    )
    drawCircle(color = goldLight, radius = 1.8f * unit, center = Offset(sx + strapW * 0.5f, seamY + 15f * unit))
    drawCircle(color = goldLight, radius = 1.8f * unit, center = Offset(sx + strapW * 0.5f, seamY + 38f * unit))
  }

  drawRoundRect(
    brush = Brush.horizontalGradient(listOf(goldDeep, goldLight, goldMid, goldDeep)),
    topLeft = Offset(baseLeft - 2f * unit, seamY - 3f * unit),
    size = Size(chestW + 4f * unit, 6f * unit),
    cornerRadius = CornerRadius(3f * unit, 3f * unit),
  )

  // 5. Center Brass Clasp & Emblem Plate
  val plateW = 32f * unit
  val plateH = 32f * unit
  val plateTop = seamY - 3f * unit

  // Upper brass clasp/hasp attached to the lid
  val haspY = seamY - 10f * unit - 6f * unit * latchReleased + lidOffsetY * 0.85f
  drawRoundRect(
    brush = Brush.verticalGradient(listOf(goldLight, goldMid, goldDeep)),
    topLeft = Offset(cx - 10f * unit, haspY),
    size = Size(20f * unit, 14f * unit),
    cornerRadius = CornerRadius(5f * unit, 5f * unit),
  )

  // Center brass plate
  drawRoundRect(
    brush = Brush.verticalGradient(listOf(goldLight, goldMid, goldDeep)),
    topLeft = Offset(cx - plateW * 0.5f, plateTop),
    size = Size(plateW, plateH),
    cornerRadius = CornerRadius(8f * unit, 8f * unit),
  )
  drawRoundRect(
    color = Color(0xFF78350F),
    topLeft = Offset(cx - plateW * 0.5f, plateTop),
    size = Size(plateW, plateH),
    cornerRadius = CornerRadius(8f * unit, 8f * unit),
    style = Stroke(width = 1.5f * unit),
  )

  val claspCenter = Offset(cx, seamY + 12.7f * unit)
  drawCircle(
    color = Color(0xFF14100C),
    radius = 4.2f * unit,
    center = claspCenter,
  )
  drawRoundRect(
    color = Color(0xFF14100C),
    topLeft = Offset(claspCenter.x - 2.2f * unit, claspCenter.y),
    size = Size(4.4f * unit, 10f * unit),
    cornerRadius = CornerRadius(1.2f * unit, 1.2f * unit),
  )

  if (isOpen || claspPulse > 0.02f) {
    drawCircle(
      color = goldLight.copy(
        alpha = (0.45f * (if (isOpen) 1f else 0f) + 0.65f * claspPulse).coerceIn(0f, 1f),
      ),
      radius = 3.6f * unit,
      center = claspCenter,
    )
  }

  // Subtle golden pulse ring when clasp opens or closes
  if (claspPulse > 0.01f) {
    val pulseR = lerp(10f * unit, 38f * unit, claspPulse)
    drawCircle(
      color = goldLight.copy(alpha = (1f - claspPulse) * 0.85f),
      radius = pulseR,
      center = claspCenter,
      style = Stroke(width = 2.6f * unit),
    )
  }
}
