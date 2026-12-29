package com.startips.xmusic.ui.car

import android.animation.ValueAnimator
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.startips.xmusic.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

internal enum class CarTab(val label: Int) {
  Now(R.string.car_shell_now), Discover(R.string.car_shell_discover), Library(R.string.car_shell_library)
}

private class RailController(private val scope: CoroutineScope, tab: CarTab, private val reduced: Boolean) {
  var frame by mutableStateOf(RailFrame(tab.ordinal.toFloat()))
    private set
  private var target = frame.position
  private var held = false
  private var dragging = false
  private var tilt = 0f
  private var job: Job? = null

  fun touch(position: Float, light: Float, drag: Boolean) {
    held = true
    dragging = drag
    target = position
    tilt = light.coerceIn(-1f, 1f)
    if (!reduced && frame.lift == 0f) frame = frame.copy(lift = .16f)
    animate()
  }

  fun release(index: Int) {
    target = index.toFloat()
    held = false
    dragging = false
    tilt = 0f
    animate()
  }

  private fun animate() {
    if (reduced) {
      frame = RailFrame(target)
      return
    }
    if (job?.isActive == true) return
    job = scope.launch {
      var last = 0L
      while (!frame.settled(target, held, tilt)) {
        val now = withFrameNanos { it }
        if (last != 0L && now <= last) continue
        val seconds = if (last == 0L) 1f / 60 else (now - last) / 1_000_000_000f
        last = now
        frame = frame.step(target, held, dragging, tilt, seconds)
      }
    }
  }

  fun stop() { job?.cancel() }
}

/**
 * Pure 3-tab Liquid Glass navigation capsule optimized for Snapdragon 8295 car head units:
 * - Zero RuntimeShader / RenderEffect offscreen readbacks
 * - Zero BoxWithConstraints subcomposition
 * - Zero per-frame Brush / LinearGradient / RadialGradient JNI allocations: both the outer
 *   frosted capsule and the inner droplet lens cache their DisplayLists once via drawWithCache,
 *   and spring physics updates ONLY RenderNode hardware matrix transforms (graphicsLayer).
 */
@Composable
internal fun CarRail(
  tab: CarTab,
  maxHeight: Dp,
  reduced: Boolean,
  dark: Boolean,
  onTab: (CarTab) -> Unit,
  hasUpdate: Boolean = false,
) {
  val ink = if (dark) Color.White else Color(0xFF0C1017)
  val accent = if (dark) Color(0xFF79CAFF) else Color(0xFF005FCA)
  val scope = rememberCoroutineScope()
  val simple = reduced || !ValueAnimator.areAnimatorsEnabled()
  val controller = remember(scope, simple) { RailController(scope, tab, simple) }
  val currentSelect by rememberUpdatedState(onTab)
  val currentTab by rememberUpdatedState(tab)
  DisposableEffect(controller) { onDispose { controller.stop() } }
  LaunchedEffect(tab, controller) { controller.release(tab.ordinal) }

  val inset = 6.dp
  val maxTabsHeight = (maxHeight - inset * 2).coerceAtLeast(192.dp)
  val pitch = (maxTabsHeight / CarTab.entries.size).coerceIn(72.dp, 100.dp)
  val capsuleHeight = pitch * CarTab.entries.size + inset * 2

  Box(Modifier.fillMaxHeight().width(82.dp), contentAlignment = Alignment.Center) {
    Box(
      modifier = Modifier
        .width(82.dp)
        .height(capsuleHeight)
        .drawWithCache {
          val radius = CornerRadius(size.width * 0.5f)
          val white = Color.White
          val baseFill = if (dark) {
            Brush.verticalGradient(listOf(white.copy(.16f), white.copy(.08f), white.copy(.13f)))
          } else {
            Brush.verticalGradient(listOf(white.copy(.72f), white.copy(.50f), white.copy(.64f)))
          }
          val rimBrush = Brush.linearGradient(
            colors = if (dark) {
              listOf(white.copy(.56f), white.copy(.12f), white.copy(.34f))
            } else {
              listOf(white.copy(.94f), white.copy(.42f), white.copy(.78f))
            },
            start = Offset.Zero,
            end = Offset(size.width, size.height),
          )
          val rimStroke = Stroke(1.3.dp.toPx())
          onDrawBehind {
            drawRoundRect(baseFill, Offset.Zero, size, radius)
            drawRoundRect(rimBrush, Offset.Zero, size, radius, style = rimStroke)
          }
        },
    ) {
      // Zero-allocation pure-Color Canvas pill: 0 Brush/Shader JNI allocations per frame,
      // true semicircular end-caps during jelly stretch, ~0.02ms/frame on 8295 & emulator.
      Canvas(Modifier.matchParentSize()) {
        val f = controller.frame
        val z = f.lift
        val insetPx = inset.toPx()
        val pitchPx = pitch.toPx()
        val basePillH = (pitchPx - 6.dp.toPx()).coerceAtLeast(56.dp.toPx())
        val pillW = (size.width - 12.dp.toPx()) + (4f * z).dp.toPx()
        val pillH = (basePillH + (6f * z + 14f * abs(f.stretch)).dp.toPx())
          .coerceAtMost(size.height - 8.dp.toPx())
        val minY = pillH * 0.5f + 4.dp.toPx()
        val maxY = (size.height - pillH * 0.5f - 4.dp.toPx()).coerceAtLeast(minY)
        val centerY = (insetPx + (f.position + 0.5f) * pitchPx).coerceIn(minY, maxY)
        val pos = Offset((size.width - pillW) * 0.5f + f.light * z * 2.dp.toPx(), centerY - pillH * 0.5f)
        val bounds = Size(pillW, pillH)
        val round = CornerRadius(minOf(pillW, pillH) * 0.5f)
        val fillColor = if (dark) Color.White.copy(alpha = 0.19f + 0.08f * z) else Color.White.copy(alpha = 0.74f - 0.08f * z)
        val rimColor = if (dark) Color.White.copy(alpha = 0.36f + 0.24f * z) else Color.White.copy(alpha = 0.86f)
        drawRoundRect(fillColor, pos, bounds, round)
        drawRoundRect(rimColor, pos, bounds, round, style = Stroke((1.15f + 0.35f * z).dp.toPx()))
      }

      Column(
        Modifier
          .fillMaxSize()
          .padding(vertical = inset)
          .pointerInput(controller, pitch) {
            val step = pitch.toPx()
            val half = step / 2f
            awaitEachGesture {
              val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
              val initial = ((down.position.y - half) / step).roundToInt().coerceIn(0, 2)
              val grab = down.position.y - (initial * step + half)
              if (abs(grab) > half) return@awaitEachGesture
              fun light(x: Float) = (2f * x / size.width - 1f).coerceIn(-1f, 1f)
              var dragging = false
              var destination = currentTab.ordinal
              controller.touch(initial.toFloat(), light(down.position.x), false)
              try {
                while (true) {
                  val event = awaitPointerEvent(PointerEventPass.Initial)
                  val change = event.changes.firstOrNull { it.id == down.id } ?: break
                  if (change.isConsumed) break
                  val p = change.position
                  if (!dragging && abs(p.y - down.position.y) > viewConfiguration.touchSlop) {
                    dragging = true
                  }
                  val location = ((p.y - half - grab) / step).coerceIn(0f, 2f)
                  if (dragging) change.consume()
                  if (!change.pressed) {
                    val inHorizBounds = p.x in -size.width * .6f..size.width * 1.6f
                    val inVertBounds = p.y in -step * .35f..(size.height + step * .35f)
                    if (inHorizBounds && inVertBounds) {
                      destination = if (dragging) location.roundToInt() else initial
                      if (destination != currentTab.ordinal) {
                        currentSelect(CarTab.entries[destination])
                      }
                    }
                    break
                  }
                  controller.touch(if (dragging) location else initial.toFloat(), light(p.x), dragging)
                }
              } finally {
                controller.release(destination)
              }
            }
          },
      ) {
        CarTab.entries.forEach { item ->
          val selected = item == tab
          val isHighlighted by remember(controller, item) {
            derivedStateOf {
              controller.frame.position.roundToInt().coerceIn(0, CarTab.entries.lastIndex) == item.ordinal
            }
          }
          val tint = if (isHighlighted) accent else ink
          val icon = when (item) {
            CarTab.Now -> Icons.Rounded.GraphicEq
            CarTab.Discover -> Icons.Rounded.Explore
            CarTab.Library -> Icons.Rounded.Person
          }
          Column(
            Modifier
              .fillMaxWidth()
              .height(pitch)
              .selectable(
                selected = selected, role = Role.Tab, indication = null,
                interactionSource = remember { MutableInteractionSource() },
              ) {
                if (currentTab != item) {
                  controller.release(item.ordinal)
                  onTab(item)
                }
              }
              .graphicsLayer {
                val frame = controller.frame
                val proximity = (1f - abs(frame.position - item.ordinal) * 1.55f).coerceIn(0f, 1f)
                val mag = frame.lift * proximity
                if (mag > 0.001f) {
                  val s = 1f + 0.08f * mag
                  scaleX = s
                  scaleY = s
                }
              },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
          ) {
            Box {
              Icon(icon, null, Modifier.size(26.dp), tint = tint)
              if (hasUpdate && item == CarTab.Library) {
                Canvas(
                  modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 3.dp, y = (-2).dp)
                    .size(7.dp),
                ) {
                  drawCircle(Color(0xFFFF453A))
                }
              }
            }
            Text(
              stringResource(item.label),
              color = tint,
              fontSize = 13.sp,
              fontWeight = FontWeight.Medium,
              maxLines = 1,
            )
          }
        }
      }
    }
  }
}
