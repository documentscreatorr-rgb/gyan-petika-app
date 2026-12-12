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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.navigation.NavBackStackEntry
import kotlin.math.PI
import kotlin.math.sin

const val BOOK_TURN_FORWARD_MS = 540
const val BOOK_TURN_BACK_MS = 500

// Silky, natural paper-turn acceleration & deceleration with zero harsh snap
private val BookPageForwardEasing = CubicBezierEasing(0.25f, 0.08f, 0.16f, 1.0f)
private val BookPageBackEasing = CubicBezierEasing(0.26f, 0.06f, 0.18f, 1.0f)

private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
  val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
  return t * t * (3f - 2f * t)
}

enum class BookTurnRole {
  SETTLED,
  TURNING_IN,
  UNDERNEATH_EXIT,
  TURNING_OUT,
  UNDERNEATH_RETURN,
}

/**
 * Tracks per-destination book page-turn roles reactively so forward navigation flips the new page
 * right-to-left over the previous page, and back navigation peels the current page left-to-right
 * off the previous page.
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
 * Wraps a NavHost destination in a GPU-cached 3D book page-turn surface:
 * - Screen content lives in its own isolated graphicsLayer so its DisplayList is NEVER
 *   re-recorded while the page flips.
 * - Curved paper sheen, spine fold shading, and moving cast shadows live in a lightweight sibling
 *   overlay using pre-allocated remembered Brushes (zero allocations / zero Shader rebuilds/frame).
 */
@Composable
fun AnimatedContentScope.BookPageTurnDestination(
  entry: NavBackStackEntry,
  coordinator: BookPageTurnCoordinator,
  content: @Composable () -> Unit,
) {
  val entryId = entry.id
  // Subscribe to transition state and role map so settled screens recompose when popped/covered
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

  // 0f = flat/settled page, 1f = fully turned open along the right edge
  val pageTurnAmountState =
    transition.animateFloat(
      transitionSpec = {
        when {
          targetState == EnterExitState.Visible ->
            tween(durationMillis = BOOK_TURN_FORWARD_MS, easing = BookPageForwardEasing)
          else ->
            tween(durationMillis = BOOK_TURN_BACK_MS, easing = BookPageBackEasing)
        }
      },
      label = "book_page_turn",
    ) { state ->
      when (state) {
        EnterExitState.PreEnter ->
          if (activeRole == BookTurnRole.TURNING_IN) 1f else 0f
        EnterExitState.Visible -> 0f
        EnterExitState.PostExit ->
          if (activeRole == BookTurnRole.TURNING_OUT) 1f else 0f
      }
    }

  // 0f = fully uncovered flat page, 1f = resting underneath the turning page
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

  val density = LocalDensity.current.density
  val surfaceBg = MaterialTheme.colorScheme.background
  val pageEdgeColor = MaterialTheme.colorScheme.outline

  // Pre-allocated Brushes so every animation frame runs with zero heap allocations & zero Shader rebuilds
  val paperArchSheenBrush =
    remember {
      Brush.horizontalGradient(
        0.00f to Color.Black.copy(alpha = 0.22f),
        0.07f to Color.White.copy(alpha = 0.26f),
        0.22f to Color.White.copy(alpha = 0.08f),
        0.70f to Color.Transparent,
        1.00f to Color.Transparent,
      )
    }
  val spineCreaseBrush =
    remember {
      Brush.horizontalGradient(
        0.60f to Color.Transparent,
        1.00f to Color.Black.copy(alpha = 0.30f),
      )
    }
  val underCastBandBrush =
    remember {
      Brush.horizontalGradient(
        0.00f to Color.Transparent,
        0.50f to Color.Black.copy(alpha = 0.30f),
        1.00f to Color.Transparent,
      )
    }

  Box(
    modifier =
      Modifier.fillMaxSize()
        .graphicsLayer {
          val t = pageTurnAmountState.value.coerceIn(0f, 1f)
          val u = underneathProgressState.value.coerceIn(0f, 1f)
          val isTurning = t > 0.0005f
          val isUnderneath = !isTurning && u > 0.0005f

          // Balanced 3D book perspective: clear depth without harsh top/bottom edge distortion
          cameraDistance = 16f * density
          if (isTurning) {
            transformOrigin = TransformOrigin(1f, 0.5f)
            rotationY = 78f * t
            translationX = size.width * 0.05f * t
            val sheetScale = lerp(1f, 0.95f, t)
            scaleX = sheetScale
            scaleY = sheetScale
            // Continuous C1-smooth edge fade right near the outer margin (zero pop)
            alpha = 1f - smoothstep(0.78f, 1.0f, t)
          } else if (isUnderneath) {
            transformOrigin = TransformOrigin(0f, 0.5f)
            rotationY = -8.5f * u
            translationX = -size.width * 0.05f * u
            val baseScale = lerp(1f, 0.952f, u)
            scaleX = baseScale
            scaleY = baseScale
            alpha = 1f
          } else {
            rotationY = 0f
            translationX = 0f
            scaleX = 1f
            scaleY = 1f
            alpha = 1f
          }
        }
        .background(surfaceBg),
  ) {
    // Isolated RenderNode layer for page content — stays cached on GPU across all flip frames
    Box(modifier = Modifier.fillMaxSize().graphicsLayer {}) {
      content()
    }

    // Ultra-lightweight lighting & cast shadow overlay (only this Spacer redraws during the flip)
    Spacer(
      modifier =
        Modifier.fillMaxSize().drawBehind {
          val t = pageTurnAmountState.value.coerceIn(0f, 1f)
          val u = underneathProgressState.value.coerceIn(0f, 1f)
          val isTurning = t > 0.0005f
          val isUnderneath = !isTurning && u > 0.0005f

          if (isTurning && size.width > 1f) {
            val arch = sin(t * PI).toFloat().coerceIn(0f, 1f)

            // Curved paper sheen + leading edge crease (zero allocation: static brush + dynamic alpha)
            drawRect(brush = paperArchSheenBrush, alpha = arch)
            drawRect(brush = spineCreaseBrush, alpha = t)

            // Crisp paper edge rim along the turning left edge
            drawRect(
              color = pageEdgeColor,
              topLeft = Offset.Zero,
              size = Size(2.5.dp.toPx(), size.height),
              alpha = 0.85f * arch,
            )
          } else if (isUnderneath && size.width > 1f) {
            val arch = sin(u * PI).toFloat().coerceIn(0f, 1f)

            // Smooth ambient dimming underneath + sweeping cast shadow band via pure GPU translate
            drawRect(color = Color.Black, alpha = 0.24f * u)
            val bandW = size.width * 0.44f
            val shadowLeft = (1f - u) * size.width - bandW * 0.5f
            translate(left = shadowLeft) {
              drawRect(
                brush = underCastBandBrush,
                size = Size(bandW, size.height),
                alpha = arch,
              )
            }
          }
        },
    )
  }
}
