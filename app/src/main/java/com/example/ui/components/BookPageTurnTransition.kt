package com.example.ui.components

import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import androidx.navigation.NavBackStackEntry
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

const val BOOK_TURN_FORWARD_MS = 560
const val BOOK_TURN_BACK_MS = 520

// Smooth, natural book page-curl curve with fluid acceleration & landing
private val BookPageForwardEasing = CubicBezierEasing(0.28f, 0.04f, 0.18f, 1.0f)
private val BookPageBackEasing = CubicBezierEasing(0.26f, 0.04f, 0.20f, 1.0f)

enum class BookTurnRole {
  SETTLED,
  TURNING_IN,
  UNDERNEATH_EXIT,
  TURNING_OUT,
  UNDERNEATH_RETURN,
}

/**
 * Tracks per-destination book page-turn roles reactively so forward navigation curls the page
 * right-to-left to reveal the new page, and back navigation curls the page left-to-right to return
 * to the previous page.
 */
@Stable
class BookPageTurnCoordinator {
  private val roles = mutableStateMapOf<String, BookTurnRole>()

  fun onForwardTurn(enteringId: String, exitingId: String?) {
    if (roles[enteringId] != BookTurnRole.TURNING_IN) {
      roles[enteringId] = BookTurnRole.TURNING_IN
    }
    if (exitingId != null && exitingId != enteringId && roles[exitingId] != BookTurnRole.UNDERNEATH_EXIT) {
      roles[exitingId] = BookTurnRole.UNDERNEATH_EXIT
    }
  }

  fun onBackTurn(poppingId: String, returningId: String?) {
    if (roles[poppingId] != BookTurnRole.TURNING_OUT) {
      roles[poppingId] = BookTurnRole.TURNING_OUT
    }
    if (returningId != null && returningId != poppingId && roles[returningId] != BookTurnRole.UNDERNEATH_RETURN) {
      roles[returningId] = BookTurnRole.UNDERNEATH_RETURN
    }
  }

  fun roleFor(entryId: String): BookTurnRole = roles[entryId] ?: BookTurnRole.SETTLED

  fun clearEntry(entryId: String) {
    roles.remove(entryId)
  }
}

/**
 * Wraps a NavHost destination in a true GPU-accelerated book page-curl transition:
 * - Forward navigation sweeps a cylindrical curled paper fold right-to-left, smoothly revealing
 *   the new page cleanly underneath the moving fold.
 * - Back navigation rolls the cylindrical curled paper fold left-to-right, uncovering the previous
 *   page seamlessly.
 * - Screen content stays cached inside an isolated graphicsLayer (zero recompositions & zero
 *   DisplayList re-recording per frame) with pre-allocated Brushes.
 */
@Composable
fun AnimatedContentScope.BookPageTurnDestination(
  entry: NavBackStackEntry,
  coordinator: BookPageTurnCoordinator,
  content: @Composable () -> Unit,
) {
  val entryId = entry.id
  @Suppress("UNUSED_VARIABLE")
  val transitionCurrentState = transition.currentState
  @Suppress("UNUSED_VARIABLE")
  val transitionTargetState = transition.targetState
  val activeRole = coordinator.roleFor(entryId)

  DisposableEffect(entryId) {
    onDispose {
      coordinator.clearEntry(entryId)
    }
  }

  // 0f = fully settled page (fold at left edge x=0), 1f = fully turned off (fold at right edge x=W)
  val foldPositionState =
    transition.animateFloat(
      transitionSpec = {
        when {
          targetState == EnterExitState.Visible ->
            tween(durationMillis = BOOK_TURN_FORWARD_MS, easing = BookPageForwardEasing)
          else ->
            tween(durationMillis = BOOK_TURN_BACK_MS, easing = BookPageBackEasing)
        }
      },
      label = "book_page_fold",
    ) { state ->
      when (state) {
        EnterExitState.PreEnter ->
          if (activeRole == BookTurnRole.TURNING_IN) 1f else 0f
        EnterExitState.Visible -> 0f
        EnterExitState.PostExit ->
          if (activeRole == BookTurnRole.TURNING_OUT) 1f else 0f
      }
    }

  // 0f = fully uncovered flat page, 1f = covered underneath the turning page
  val underneathProgressState =
    transition.animateFloat(
      transitionSpec = {
        when {
          targetState == EnterExitState.Visible ->
            tween(durationMillis = BOOK_TURN_BACK_MS, easing = BookPageBackEasing)
          else ->
            tween(durationMillis = BOOK_TURN_FORWARD_MS, easing = BookPageForwardEasing)
        }
      },
      label = "book_page_underneath",
    ) { state ->
      when (state) {
        EnterExitState.PreEnter ->
          if (activeRole == BookTurnRole.UNDERNEATH_RETURN) 1f else 0f
        EnterExitState.Visible -> 0f
        EnterExitState.PostExit ->
          if (activeRole == BookTurnRole.UNDERNEATH_EXIT) 1f else 0f
      }
    }

  val surfaceBg = MaterialTheme.colorScheme.background
  val surfaceColor = MaterialTheme.colorScheme.surface
  val surfaceVariantColor = MaterialTheme.colorScheme.surfaceVariant
  val curlRimColor = MaterialTheme.colorScheme.outline

  // Pre-allocated Brushes adapted to current Light / Dark / Eye-Comfort Paper theme
  val paperCurlBrush =
    remember(surfaceColor, surfaceVariantColor) {
      val paperHighlight = lerp(surfaceColor, Color.White, 0.55f)
      val paperMid = lerp(surfaceColor, surfaceVariantColor, 0.55f)
      val paperShade = lerp(surfaceVariantColor, Color.Black, 0.16f)
      Brush.horizontalGradient(
        0.00f to paperShade,
        0.16f to paperMid,
        0.46f to paperHighlight,
        0.78f to paperMid,
        1.00f to paperShade,
      )
    }
  val leftCastShadowBrush =
    remember {
      Brush.horizontalGradient(
        0.00f to Color.Transparent,
        0.55f to Color.Black.copy(alpha = 0.14f),
        1.00f to Color.Black.copy(alpha = 0.34f),
      )
    }
  val rightCreaseShadowBrush =
    remember {
      Brush.horizontalGradient(
        0.00f to Color.Black.copy(alpha = 0.28f),
        0.35f to Color.Black.copy(alpha = 0.11f),
        1.00f to Color.Transparent,
      )
    }

  Box(modifier = Modifier.fillMaxSize()) {
    // 1. Page content: cached in its own GPU RenderNode, cleanly scissor-clipped to [foldX .. W]
    Box(
      modifier =
        Modifier.fillMaxSize().drawWithContent {
          val t = foldPositionState.value.coerceIn(0f, 1f)
          if (t > 0.0005f) {
            val foldX = size.width * t
            if (foldX < size.width - 0.5f) {
              clipRect(left = foldX, top = 0f, right = size.width, bottom = size.height) {
                this@drawWithContent.drawContent()
              }
            }
          } else {
            drawContent()
          }
        },
    ) {
      Box(modifier = Modifier.fillMaxSize().background(surfaceBg).graphicsLayer {}) {
        content()
      }
    }

    // 2. Unclipped 3D cylindrical paper curl strip & cast shadows sweeping smoothly across [0 .. W]
    Spacer(
      modifier =
        Modifier.fillMaxSize().drawBehind {
          val t = foldPositionState.value.coerceIn(0f, 1f)
          val u = underneathProgressState.value.coerceIn(0f, 1f)

          if (t > 0.0005f && t < 0.9995f && size.width > 1f) {
            val arch = sin(t * PI).toFloat().coerceIn(0f, 1f)
            // Swells smoothly from 0 at both edges to a wide curved sheet in the middle of the turn
            val curlFactor = arch.pow(0.62f)
            val foldX = size.width * t
            val curlW = (size.width * 0.23f * curlFactor).coerceAtLeast(0f)
            val leftShadowW = (size.width * 0.16f * arch).coerceAtLeast(0f)
            val rightShadowW = (size.width * 0.14f * curlFactor).coerceAtLeast(0f)

            // Soft drop shadow cast to the LEFT onto the page underneath
            if (leftShadowW > 0.5f) {
              translate(left = foldX - curlW - leftShadowW) {
                drawRect(
                  brush = leftCastShadowBrush,
                  size = Size(leftShadowW, size.height),
                  alpha = arch,
                )
              }
            }

            // Soft crease shadow cast to the RIGHT onto the newly revealed page
            if (rightShadowW > 0.5f) {
              translate(left = foldX) {
                drawRect(
                  brush = rightCreaseShadowBrush,
                  size = Size(rightShadowW, size.height),
                  alpha = curlFactor,
                )
              }
            }

            // Cylindrical back-of-page curl strip rolling smoothly with the fold
            if (curlW > 0.5f) {
              val rimW = 1.5.dp.toPx()
              translate(left = foldX - curlW) {
                drawRect(
                  brush = paperCurlBrush,
                  size = Size(curlW, size.height),
                )
                // Crisp outer paper edge rim
                drawRect(
                  color = curlRimColor,
                  topLeft = Offset.Zero,
                  size = Size(rimW, size.height),
                  alpha = 0.72f * curlFactor,
                )
                // Subtle dark crease line along the inner fold
                drawRect(
                  color = Color.Black,
                  topLeft = Offset((curlW - rimW).coerceAtLeast(0f), 0f),
                  size = Size(rimW, size.height),
                  alpha = 0.20f * arch,
                )
              }
            }
          } else if (u > 0.0005f && size.width > 1f) {
            // Subtle shadow darkening on the page resting underneath
            drawRect(color = Color.Black, alpha = 0.12f * u)
          }
        },
    )
  }
}
