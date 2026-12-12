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
import androidx.compose.runtime.mutableStateMapOf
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
import kotlin.math.PI
import kotlin.math.sin

const val BOOK_TURN_FORWARD_MS = 620
const val BOOK_TURN_BACK_MS = 580

// Balanced ease-in-out so the mid-arc of the 3D page flip is unmistakably visible
private val BookPageForwardEasing = CubicBezierEasing(0.32f, 0.0f, 0.20f, 1.0f)
private val BookPageBackEasing = CubicBezierEasing(0.30f, 0.0f, 0.22f, 1.0f)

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
 * Wraps a NavHost destination in a GPU-accelerated 3D book page-turn surface with real
 * perspective depth, curved paper sheen, spine fold shading, and moving cast shadows on the page
 * underneath. Reads animated floats only in the graphicsLayer/draw phases to avoid recomposition.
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

  Box(
    modifier =
      Modifier.fillMaxSize()
        .graphicsLayer {
          val t = pageTurnAmountState.value.coerceIn(0f, 1f)
          val u = underneathProgressState.value.coerceIn(0f, 1f)
          val isTurning = t > 0.0005f
          val isUnderneath = !isTurning && u > 0.0005f

          // Tactile 3D book perspective so the turning edge clearly arcs out toward the reader
          cameraDistance = 12f * density
          if (isTurning) {
            transformOrigin = TransformOrigin(1f, 0.5f)
            rotationY = 88f * t
            translationX = size.width * 0.06f * t
            val sheetScale = lerp(1f, 0.94f, t)
            scaleX = sheetScale
            scaleY = sheetScale
            // Keep page crisp and solid through 88% of the turn; fade softly only at the razor edge
            alpha =
              if (t <= 0.88f) 1f
              else (1f - ((t - 0.88f) / 0.12f)).coerceIn(0f, 1f)
          } else if (isUnderneath) {
            transformOrigin = TransformOrigin(0f, 0.5f)
            rotationY = -10f * u
            translationX = -size.width * 0.06f * u
            val baseScale = lerp(1f, 0.945f, u)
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
        .background(surfaceBg)
        .drawWithContent {
          drawContent()
          val t = pageTurnAmountState.value.coerceIn(0f, 1f)
          val u = underneathProgressState.value.coerceIn(0f, 1f)
          val isTurning = t > 0.0005f
          val isUnderneath = !isTurning && u > 0.0005f

          if (isTurning && size.width > 1f) {
            val arch = sin(t * PI).toFloat().coerceIn(0f, 1f)

            // Vivid curved-paper sheen and fold crease shading across the turning page
            drawRect(
              brush =
                Brush.horizontalGradient(
                  0.00f to Color.Black.copy(alpha = 0.18f * arch),
                  0.08f to Color.White.copy(alpha = 0.26f * arch),
                  0.24f to Color.White.copy(alpha = 0.08f * arch),
                  0.68f to Color.Transparent,
                  1.00f to Color.Black.copy(alpha = 0.34f * t),
                ),
            )

            // Deep moving crease shadow along the lifted leading edge
            val leftShadowW = 24.dp.toPx().coerceAtMost(size.width)
            drawRect(
              brush =
                Brush.horizontalGradient(
                  colors =
                    listOf(
                      Color.Black.copy(alpha = 0.28f * arch),
                      Color.Transparent,
                    ),
                  startX = 0f,
                  endX = leftShadowW,
                ),
              topLeft = Offset.Zero,
              size = Size(leftShadowW, size.height),
            )

            // Crisp paper edge rim along the turning left edge
            drawRect(
              color = pageEdgeColor.copy(alpha = 0.90f * arch),
              topLeft = Offset.Zero,
              size = Size(3.dp.toPx(), size.height),
            )
          } else if (isUnderneath && size.width > 1f) {
            val arch = sin(u * PI).toFloat().coerceIn(0f, 1f)
            val shadowEdgeX = (1f - u) * size.width
            val shadowBandWidth = size.width * 0.42f
            val startX = (shadowEdgeX - shadowBandWidth * 0.5f).coerceIn(0f, size.width - 1f)
            val endX = (shadowEdgeX + shadowBandWidth * 0.5f).coerceIn(startX + 1f, size.width)

            // Soft page darkening underneath + sweeping cast shadow from the turning sheet above
            drawRect(color = Color.Black.copy(alpha = 0.26f * u))
            drawRect(
              brush =
                Brush.horizontalGradient(
                  colors =
                    listOf(
                      Color.Transparent,
                      Color.Black.copy(alpha = 0.32f * arch),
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
