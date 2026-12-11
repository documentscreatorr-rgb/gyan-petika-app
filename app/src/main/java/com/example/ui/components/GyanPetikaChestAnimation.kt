package com.example.ui.components

import androidx.compose.animation.core.Animatable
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
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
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
 * Full-screen animated Gyan Petika ("Box of Knowledge") chest + Golden Key sequence:
 * - OPENING: On app launch, the golden key slides into the keyhole, turns clockwise to release the
 *   brass clasp, and the Petika lid swings open with golden radiance & knowledge sparkles before
 *   revealing the Home screen.
 * - LOCKING: When closing the app, the open Petika smoothly shuts, the clasp drops, and the golden
 *   key turns counter-clockwise to lock the chest before exiting.
 */
@Composable
fun GyanPetikaChestOverlay(
  mode: PetikaAnimationMode,
  onFinished: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val progress = remember(mode) { Animatable(0f) }

  LaunchedEffect(mode) {
    val totalDurationMs = if (mode == PetikaAnimationMode.OPENING) 1450 else 1250
    progress.animateTo(
      targetValue = 1f,
      animationSpec = tween(durationMillis = totalDurationMs, easing = LinearEasing),
    )
    onFinished()
  }

  val p = progress.value

  val overlayAlpha: Float
  val chestScale: Float
  val lidOpen: Float
  val latchReleased: Float
  val keyAlpha: Float
  val keySlideIn: Float
  val keyTurnDeg: Float
  val lockRingPulse: Float
  val isUnlockedState: Boolean

  if (mode == PetikaAnimationMode.OPENING) {
    val fadeOutFrac = phaseFraction(p, 0.83f, 1.00f)
    val smoothFadeOut = FastOutSlowInEasing.transform(fadeOutFrac)
    overlayAlpha = 1f - smoothFadeOut
    chestScale =
      lerp(0.94f, 1.0f, easeInOutSmooth(phaseFraction(p, 0f, 0.25f))) + 0.08f * smoothFadeOut

    val insert = easeInOutSmooth(phaseFraction(p, 0.02f, 0.26f))
    val turn = easeInOutSmooth(phaseFraction(p, 0.26f, 0.48f))
    val retract = easeInOutSmooth(phaseFraction(p, 0.50f, 0.68f))
    val openArc = FastOutSlowInEasing.transform(phaseFraction(p, 0.50f, 0.86f))

    keyAlpha =
      when {
        p < 0.10f -> phaseFraction(p, 0f, 0.10f)
        p > 0.54f -> 1f - phaseFraction(p, 0.54f, 0.70f)
        else -> 1f
      }
    keySlideIn = insert - retract * 0.65f
    keyTurnDeg = 90f * turn
    latchReleased = easeOutBackSubtle(phaseFraction(p, 0.42f, 0.60f))
    lidOpen = openArc
    lockRingPulse = sin(phaseFraction(p, 0.42f, 0.66f) * PI).toFloat().coerceIn(0f, 1f)
    isUnlockedState = p >= 0.46f
  } else {
    val fadeInFrac = easeInOutSmooth(phaseFraction(p, 0.00f, 0.18f))
    val fadeOutFrac = easeInOutSmooth(phaseFraction(p, 0.86f, 1.00f))
    overlayAlpha = fadeInFrac * (1f - fadeOutFrac)
    chestScale = lerp(0.93f, 1.0f, fadeInFrac) - 0.04f * fadeOutFrac

    val lidShutFrac = easeInOutSmooth(phaseFraction(p, 0.14f, 0.44f))
    val insert = easeInOutSmooth(phaseFraction(p, 0.38f, 0.58f))
    val lockTurn = easeInOutSmooth(phaseFraction(p, 0.58f, 0.80f))
    val retract = easeInOutSmooth(phaseFraction(p, 0.80f, 0.94f))

    lidOpen = 1f - lidShutFrac
    latchReleased = 1f - easeInOutSmooth(phaseFraction(p, 0.36f, 0.48f))
    keyAlpha =
      when {
        p < 0.36f -> 0f
        p < 0.46f -> phaseFraction(p, 0.36f, 0.46f)
        p > 0.84f -> 1f - phaseFraction(p, 0.84f, 0.96f)
        else -> 1f
      }
    keySlideIn = insert - retract * 0.55f
    keyTurnDeg = -90f * lockTurn
    lockRingPulse = sin(phaseFraction(p, 0.72f, 0.92f) * PI).toFloat().coerceIn(0f, 1f)
    isUnlockedState = p < 0.72f
  }

  val statusText =
    when (mode) {
      PetikaAnimationMode.OPENING ->
        if (isUnlockedState) "Knowledge Box Unlocked" else "Unlocking with the Key…"
      PetikaAnimationMode.LOCKING ->
        if (isUnlockedState) "Locking Gyan Petika…" else "Locked with the Key"
    }

  val blockerInteraction = remember { MutableInteractionSource() }

  Box(
    modifier =
      modifier
        .fillMaxSize()
        .graphicsLayer { alpha = overlayAlpha.coerceIn(0f, 1f) }
        .background(
          Brush.radialGradient(
            colors =
              listOf(
                Color(0xFF173D6C),
                PrimaryNavyDark,
                Color(0xFF050F1D),
              ),
          )
        )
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
    Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.Center,
      modifier =
        Modifier.padding(horizontal = 24.dp).graphicsLayer {
          scaleX = chestScale
          scaleY = chestScale
        },
    ) {
      Canvas(
        modifier = Modifier.size(260.dp),
      ) {
        drawGyanPetikaAndKey(
          lidOpen = lidOpen.coerceIn(0f, 1f),
          latchReleased = latchReleased.coerceIn(0f, 1.06f),
          keyAlpha = keyAlpha.coerceIn(0f, 1f),
          keySlideIn = keySlideIn,
          keyTurnDeg = keyTurnDeg,
          lockRingPulse = lockRingPulse,
          isUnlocked = isUnlockedState,
        )
      }

      Spacer(modifier = Modifier.height(10.dp))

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

      Spacer(modifier = Modifier.height(16.dp))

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
            imageVector =
              if (isUnlockedState && mode == PetikaAnimationMode.OPENING) Icons.Rounded.LockOpen
              else if (!isUnlockedState && mode == PetikaAnimationMode.LOCKING) Icons.Rounded.Lock
              else Icons.Rounded.Key,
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

private fun DrawScope.drawGyanPetikaAndKey(
  lidOpen: Float,
  latchReleased: Float,
  keyAlpha: Float,
  keySlideIn: Float,
  keyTurnDeg: Float,
  lockRingPulse: Float,
  isUnlocked: Boolean,
) {
  val cx = size.width * 0.5f
  val cy = size.height * 0.56f
  val chestW = size.width * 0.64f
  val baseH = size.height * 0.25f
  val lidH = size.height * 0.16f

  val baseLeft = cx - chestW * 0.5f
  val baseRight = cx + chestW * 0.5f
  val seamY = cy
  val baseBottom = seamY + baseH

  val goldLight = Color(0xFFFDE68A)
  val goldMid = Color(0xFFF59E0B)
  val goldDeep = Color(0xFFB45309)

  // 1. Ambient aura & ground shadow
  drawCircle(
    brush =
      Brush.radialGradient(
        colors =
          listOf(
            goldMid.copy(alpha = 0.20f + 0.28f * lidOpen),
            Color.Transparent,
          ),
        center = Offset(cx, seamY - lidH * 0.2f),
        radius = (chestW * (0.72f + 0.28f * lidOpen)).coerceAtLeast(1f),
      ),
    radius = (chestW * (0.72f + 0.28f * lidOpen)).coerceAtLeast(1f),
    center = Offset(cx, seamY - lidH * 0.2f),
  )

  drawOval(
    color = Color.Black.copy(alpha = 0.36f),
    topLeft = Offset(cx - chestW * 0.52f, baseBottom - 6.dp.toPx()),
    size = Size(chestW * 1.04f, 18.dp.toPx()),
  )

  // 2. Inner golden radiance & rising knowledge particles when lid opens
  if (lidOpen > 0.02f) {
    val beamSpread = chestW * (0.58f + 0.35f * lidOpen)
    val beamTop = seamY - size.height * (0.38f * lidOpen)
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
              goldLight.copy(alpha = 0.34f * lidOpen),
              goldMid.copy(alpha = 0.52f * lidOpen),
            ),
          startY = beamTop,
          endY = seamY,
        ),
    )

    val sparkleOffsets =
      listOf(
        Triple(-0.18f, 0.28f, 4.2f),
        Triple(0.16f, 0.34f, 3.6f),
        Triple(0.00f, 0.42f, 5.0f),
        Triple(-0.08f, 0.22f, 3.0f),
        Triple(0.24f, 0.24f, 3.2f),
      )
    sparkleOffsets.forEach { (xFrac, riseFrac, radiusDp) ->
      val sx = cx + chestW * xFrac
      val sy = seamY - size.height * riseFrac * lidOpen
      val r = radiusDp.dp.toPx() * lidOpen
      drawCircle(
        color = goldLight.copy(alpha = 0.85f * lidOpen),
        radius = r,
        center = Offset(sx, sy),
      )
      drawCircle(
        color = Color.White.copy(alpha = 0.9f * lidOpen),
        radius = r * 0.45f,
        center = Offset(sx, sy),
      )
    }

    drawRoundRect(
      color = Color(0xFF1F1206),
      topLeft = Offset(baseLeft + 5.dp.toPx(), seamY - 12.dp.toPx() * lidOpen),
      size = Size((chestW - 10.dp.toPx()).coerceAtLeast(1f), (18.dp.toPx() * lidOpen).coerceAtLeast(1f)),
      cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
    )
    drawRoundRect(
      brush = Brush.horizontalGradient(listOf(goldDeep, goldLight, goldDeep)),
      topLeft = Offset(baseLeft + 2.dp.toPx(), seamY - 5.dp.toPx()),
      size = Size((chestW - 4.dp.toPx()).coerceAtLeast(1f), 7.dp.toPx()),
      cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
    )
  }

  // 3. Petika Lid (hinged backward when lidOpen increases)
  val lidOffsetY = -lidH * 0.78f * lidOpen
  val lidScaleY = lerp(1f, 0.62f, lidOpen)
  val lidBottomY = seamY + lidOffsetY
  val lidTopY = lidBottomY - lidH * lidScaleY
  val domeTopRect =
    Rect(
      left = baseLeft + 2.dp.toPx(),
      top = lidTopY,
      right = baseRight - 2.dp.toPx(),
      bottom = lidBottomY,
    )

  drawRoundRect(
    brush =
      Brush.verticalGradient(
        colors = listOf(Color(0xFF214D82), PrimaryNavy, PrimaryNavyDark),
        startY = domeTopRect.top,
        endY = domeTopRect.bottom,
      ),
    topLeft = Offset(domeTopRect.left, domeTopRect.top),
    size = Size(domeTopRect.width.coerceAtLeast(1f), domeTopRect.height.coerceAtLeast(1f)),
    cornerRadius = CornerRadius(24.dp.toPx(), 24.dp.toPx()),
  )
  drawRoundRect(
    brush = Brush.horizontalGradient(listOf(goldDeep, goldLight, goldMid, goldDeep)),
    topLeft = Offset(domeTopRect.left, domeTopRect.top),
    size = Size(domeTopRect.width.coerceAtLeast(1f), domeTopRect.height.coerceAtLeast(1f)),
    cornerRadius = CornerRadius(24.dp.toPx(), 24.dp.toPx()),
    style = Stroke(width = 2.6.dp.toPx()),
  )

  val strapW = 10.dp.toPx()
  listOf(baseLeft + chestW * 0.20f, baseRight - chestW * 0.20f - strapW).forEach { sx ->
    drawRoundRect(
      brush = Brush.horizontalGradient(listOf(goldDeep, goldLight, goldMid)),
      topLeft = Offset(sx, domeTopRect.top + 2.dp.toPx()),
      size = Size(strapW, (domeTopRect.height - 2.dp.toPx()).coerceAtLeast(1f)),
      cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
    )
  }

  // 4. Petika Lower Chest Body
  drawRoundRect(
    brush =
      Brush.verticalGradient(
        colors = listOf(Color(0xFF163861), PrimaryNavy, PrimaryNavyDark),
        startY = seamY,
        endY = baseBottom,
      ),
    topLeft = Offset(baseLeft, seamY),
    size = Size(chestW, baseH),
    cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx()),
  )
  drawRoundRect(
    brush = Brush.horizontalGradient(listOf(goldDeep, goldLight, goldMid, goldDeep)),
    topLeft = Offset(baseLeft, seamY),
    size = Size(chestW, baseH),
    cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx()),
    style = Stroke(width = 2.8.dp.toPx()),
  )

  listOf(baseLeft + chestW * 0.20f, baseRight - chestW * 0.20f - strapW).forEach { sx ->
    drawRoundRect(
      brush = Brush.horizontalGradient(listOf(goldDeep, goldLight, goldMid)),
      topLeft = Offset(sx, seamY + 1.dp.toPx()),
      size = Size(strapW, (baseH - 2.dp.toPx()).coerceAtLeast(1f)),
      cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
    )
    drawCircle(color = goldLight, radius = 2.dp.toPx(), center = Offset(sx + strapW * 0.5f, seamY + baseH * 0.28f))
    drawCircle(color = goldLight, radius = 2.dp.toPx(), center = Offset(sx + strapW * 0.5f, seamY + baseH * 0.72f))
  }

  drawRoundRect(
    brush = Brush.horizontalGradient(listOf(goldDeep, goldLight, goldMid, goldDeep)),
    topLeft = Offset(baseLeft - 2.dp.toPx(), seamY - 3.dp.toPx()),
    size = Size(chestW + 4.dp.toPx(), 7.dp.toPx()),
    cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
  )

  // 5. Center Brass Lock Plate, Clasp & Keyhole
  val lockCenter = Offset(cx, seamY + 12.dp.toPx())
  val plateW = 34.dp.toPx()
  val plateH = 40.dp.toPx()

  // Upper brass clasp/hasp attached to the lid
  val haspY = lockCenter.y - plateH * 0.52f - 7.dp.toPx() * latchReleased + lidOffsetY * 0.85f
  drawRoundRect(
    brush = Brush.verticalGradient(listOf(goldLight, goldMid, goldDeep)),
    topLeft = Offset(cx - 11.dp.toPx(), haspY),
    size = Size(22.dp.toPx(), 16.dp.toPx()),
    cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
  )

  // Lock plate
  drawRoundRect(
    brush = Brush.verticalGradient(listOf(goldLight, goldMid, goldDeep)),
    topLeft = Offset(lockCenter.x - plateW * 0.5f, lockCenter.y - plateH * 0.35f),
    size = Size(plateW, plateH * 0.85f),
    cornerRadius = CornerRadius(10.dp.toPx(), 10.dp.toPx()),
  )
  drawRoundRect(
    color = Color(0xFF78350F),
    topLeft = Offset(lockCenter.x - plateW * 0.5f, lockCenter.y - plateH * 0.35f),
    size = Size(plateW, plateH * 0.85f),
    cornerRadius = CornerRadius(10.dp.toPx(), 10.dp.toPx()),
    style = Stroke(width = 1.6.dp.toPx()),
  )

  val keyholeCenter = Offset(lockCenter.x, lockCenter.y + 3.dp.toPx())
  drawCircle(
    color = Color(0xFF14100C),
    radius = 4.6.dp.toPx(),
    center = keyholeCenter,
  )
  drawRoundRect(
    color = Color(0xFF14100C),
    topLeft = Offset(keyholeCenter.x - 2.4.dp.toPx(), keyholeCenter.y),
    size = Size(4.8.dp.toPx(), 10.dp.toPx()),
    cornerRadius = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx()),
  )

  if (isUnlocked || lockRingPulse > 0.02f) {
    drawCircle(
      color = goldLight.copy(
        alpha = (0.45f * (if (isUnlocked) 1f else 0f) + 0.65f * lockRingPulse).coerceIn(0f, 1f),
      ),
      radius = 4.dp.toPx(),
      center = keyholeCenter,
    )
  }

  // Unlock/Lock circular burst ring around the keyhole
  if (lockRingPulse > 0.01f) {
    val pulseR = lerp(10.dp.toPx(), 38.dp.toPx(), lockRingPulse)
    drawCircle(
      color = goldLight.copy(alpha = (1f - lockRingPulse) * 0.85f),
      radius = pulseR,
      center = keyholeCenter,
      style = Stroke(width = 2.6.dp.toPx()),
    )
  }

  // 6. Ornate Golden Key inserting & turning at the keyhole
  if (keyAlpha > 0.01f) {
    val keyTipX = keyholeCenter.x + lerp(52.dp.toPx(), 2.dp.toPx(), keySlideIn)
    val keyTipY = keyholeCenter.y + 1.dp.toPx()

    translate(left = keyTipX, top = keyTipY) {
      rotate(degrees = keyTurnDeg, pivot = Offset.Zero) {
        val shaftLen = 40.dp.toPx()
        val bowRadius = 13.dp.toPx()
        val bowCenter = Offset(shaftLen + bowRadius - 2.dp.toPx(), 0f)

        // Key shadow
        drawLine(
          color = Color.Black.copy(alpha = 0.35f * keyAlpha),
          start = Offset(0f, 3.dp.toPx()),
          end = Offset(shaftLen, 3.dp.toPx()),
          strokeWidth = 6.dp.toPx(),
          cap = StrokeCap.Round,
        )

        // Key teeth (entering keyhole)
        val teethPath =
          Path().apply {
            moveTo(2.dp.toPx(), 2.dp.toPx())
            lineTo(2.dp.toPx(), 10.dp.toPx())
            lineTo(7.dp.toPx(), 10.dp.toPx())
            lineTo(7.dp.toPx(), 6.dp.toPx())
            lineTo(12.dp.toPx(), 6.dp.toPx())
            lineTo(12.dp.toPx(), 9.dp.toPx())
            lineTo(16.dp.toPx(), 9.dp.toPx())
            lineTo(16.dp.toPx(), 2.dp.toPx())
            close()
          }
        drawPath(path = teethPath, color = goldMid.copy(alpha = keyAlpha))
        drawPath(
          path = teethPath,
          color = goldLight.copy(alpha = 0.8f * keyAlpha),
          style = Stroke(width = 1.dp.toPx(), join = StrokeJoin.Round),
        )

        // Golden shaft
        drawLine(
          brush =
            Brush.verticalGradient(
              colors =
                listOf(
                  goldLight.copy(alpha = keyAlpha),
                  goldMid.copy(alpha = keyAlpha),
                  goldDeep.copy(alpha = keyAlpha),
                ),
            ),
          start = Offset(0f, 0f),
          end = Offset(shaftLen, 0f),
          strokeWidth = 6.dp.toPx(),
          cap = StrokeCap.Round,
        )

        // Collar ring
        drawRoundRect(
          color = goldLight.copy(alpha = keyAlpha),
          topLeft = Offset(shaftLen - 4.dp.toPx(), -6.dp.toPx()),
          size = Size(5.dp.toPx(), 12.dp.toPx()),
          cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
        )

        // Ornate circular key bow (handle)
        drawCircle(
          color = PrimaryNavyDark.copy(alpha = 0.35f * keyAlpha),
          radius = bowRadius,
          center = bowCenter,
        )
        drawCircle(
          color = goldMid.copy(alpha = keyAlpha),
          radius = bowRadius,
          center = bowCenter,
          style = Stroke(width = 5.dp.toPx()),
        )
        drawCircle(
          color = goldLight.copy(alpha = 0.9f * keyAlpha),
          radius = bowRadius + 1.5.dp.toPx(),
          center = bowCenter,
          style = Stroke(width = 1.4.dp.toPx()),
        )
      }
    }
  }
}
