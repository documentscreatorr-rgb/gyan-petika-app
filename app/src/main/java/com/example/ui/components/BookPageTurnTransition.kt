package com.example.ui.components

import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.navigation.NavBackStackEntry

const val BOOK_TURN_FORWARD_MS = 450
const val BOOK_TURN_BACK_MS = 410

private val BookPageForwardEasing = CubicBezierEasing(0.16f, 1.0f, 0.30f, 1.0f)
private val BookPageBackEasing = CubicBezierEasing(0.22f, 0.96f, 0.32f, 1.0f)

enum class BookTurnRole {
  SETTLED,
  TURNING_IN,
  UNDERNEATH_EXIT,
  TURNING_OUT,
  UNDERNEATH_RETURN,
}

/**
 * Tracks per-destination book page-turn roles so forward navigation flips the new page
 * right-to-left over the previous page, and back navigation flips the current page
 * left-to-right back off the previous page.
 */
@Stable
class BookPageTurnCoordinator {
  private val roles = HashMap<String, BookTurnRole>()

  fun onForwardTurn(enteringId: String, exitingId: String?) {
    roles[enteringId] = BookTurnRole.TURNING_IN
    if (exitingId != null && exitingId != enteringId) {
      roles[exitingId] = BookTurnRole.UNDERNEATH_EXIT
    }
  }

  fun onBackTurn(poppingId: String, returningId: String?) {
    roles[poppingId] = BookTurnRole.TURNING_OUT
    if (returningId != null && returningId != poppingId) {
      roles[returningId] = BookTurnRole.UNDERNEATH_RETURN
    }
  }

  fun roleFor(entryId: String): BookTurnRole = roles[entryId] ?: BookTurnRole.SETTLED

  fun clearEntry(entryId: String) {
    roles.remove(entryId)
  }
}

/**
 * Wraps a NavHost destination in a GPU-accelerated 3D book page-turn surface with silky
 * quintic easing, gentle paper curl & sheen, cast spine shadow, and zero outline-shadow
 * recomputation jitter so transitions stay locked at display refresh rate.
 */
@Composable
fun AnimatedContentScope.BookPageTurnDestination(
  entry: NavBackStackEntry,
  coordinator: BookPageTurnCoordinator,
  content: @Composable () -> Unit,
) {
  val entryId = entry.id
  // Subscribe to transition state changes so already-settled screens recompose on exit/pop
  // and pick up the updated BookTurnRole (e.g. TURNING_OUT or UNDERNEATH_EXIT).
  @Suppress("UNUSED_VARIABLE")
  val transitionCurrentState = transition.currentState
  @Suppress("UNUSED_VARIABLE")
  val transitionTargetState = transition.targetState
  val role = coordinator.roleFor(entryId)

  DisposableEffect(entryId) {
    onDispose {
      coordinator.clearEntry(entryId)
    }
  }

  // 0f = flat/settled page, 1f = lifted and turned off to the right edge
  val pageTurnAmount by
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
      val activeRole = coordinator.roleFor(entryId)
      when (state) {
        EnterExitState.PreEnter ->
          if (activeRole == BookTurnRole.TURNING_IN) 1f else 0f
        EnterExitState.Visible -> 0f
        EnterExitState.PostExit ->
          if (activeRole == BookTurnRole.TURNING_OUT) 1f else 0f
      }
    }

  // 0f = fully uncovered flat page, 1f = resting underneath the turning page
  val underneathProgress by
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
      val activeRole = coordinator.roleFor(entryId)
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
  val pageEdgeColor = MaterialTheme.colorScheme.outlineVariant

  val isTurning = pageTurnAmount > 0.0005f
  val isUnderneath = !isTurning && underneathProgress > 0.0005f

  Box(
    modifier =
      Modifier.fillMaxSize()
        .graphicsLayer {
          cameraDistance = 28f * density
          if (isTurning) {
            val t = pageTurnAmount.coerceIn(0f, 1f)
            transformOrigin = TransformOrigin(1f, 0.5f)
            rotationY = 54f * t
            translationX = size.width * 0.34f * t
            val sheetScale = lerp(1f, 0.962f, t)
            scaleX = sheetScale
            scaleY = sheetScale
            // Smooth cubic falloff right near the outer edge so there is zero pop
            alpha = (1f - t * t * t).coerceIn(0f, 1f)
          } else if (isUnderneath) {
            val u = underneathProgress.coerceIn(0f, 1f)
            transformOrigin = TransformOrigin(0f, 0.5f)
            rotationY = -7.5f * u
            translationX = -size.width * 0.045f * u
            val baseScale = lerp(1f, 0.968f, u)
            scaleX = baseScale
            scaleY = baseScale
          }
        }
        .background(surfaceBg)
        .drawWithContent {
          drawContent()
          if (isTurning && size.width > 1f) {
            val t = pageTurnAmount.coerceIn(0f, 1f)
            val arch = kotlin.math.sin(t * Math.PI).toFloat().coerceIn(0f, 1f)

            // Soft curved paper highlight & crease shading across the turning sheet
            drawRect(
              brush =
                Brush.horizontalGradient(
                  0.0f to Color.Black.copy(alpha = 0.07f * arch),
                  0.16f to Color.White.copy(alpha = 0.11f * arch),
                  0.65f to Color.Transparent,
                  1.0f to Color.Black.copy(alpha = 0.18f * t),
                ),
            )

            // Smooth drop shadow cast leftward from the lifted page edge (GPU gradient, zero jank)
            val leftShadowW = 14.dp.toPx()
            drawRect(
              brush =
                Brush.horizontalGradient(
                  colors =
                    listOf(
                      Color.Transparent,
                      Color.Black.copy(alpha = 0.16f * arch),
                    ),
                  startX = 0f,
                  endX = leftShadowW.coerceAtMost(size.width),
                ),
              topLeft = Offset.Zero,
              size = Size(leftShadowW.coerceAtMost(size.width), size.height),
            )

            // Crisp paper edge rim along the leading edge of the turning sheet
            drawRect(
              color = pageEdgeColor.copy(alpha = 0.80f * arch),
              topLeft = Offset.Zero,
              size = Size(2.dp.toPx(), size.height),
            )
          } else if (isUnderneath && size.width > 1f) {
            val u = underneathProgress.coerceIn(0f, 1f)
            val arch = kotlin.math.sin(u * Math.PI).toFloat().coerceIn(0f, 1f)
            val shadowEdgeX = (1f - u) * size.width
            val shadowBandWidth = size.width * 0.34f
            val startX = (shadowEdgeX - shadowBandWidth * 0.5f).coerceIn(0f, size.width - 1f)
            val endX = (shadowEdgeX + shadowBandWidth * 0.5f).coerceIn(startX + 1f, size.width)
            drawRect(color = Color.Black.copy(alpha = 0.16f * u))
            drawRect(
              brush =
                Brush.horizontalGradient(
                  colors =
                    listOf(
                      Color.Transparent,
                      Color.Black.copy(alpha = 0.18f * arch),
                      Color.Transparent,
                    ),
                  startX = startX,
                  endX = endX,
                ),
            )
          }
        },
  ) {
    content()
  }
}
