package com.startips.xmusic.ui.car

import android.animation.ValueAnimator
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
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

// Expands child drawing bounds by `bleed` on all four sides without changing the
// composable's own layout footprint so lifted Liquid Glass lenses and shadows never clip.
private fun Modifier.overflowBleed(bleed: Dp): Modifier = layout { measurable, constraints ->
  val bleedPx = bleed.roundToPx()
  val childConstraints = constraints.copy(
    minWidth = (constraints.minWidth + bleedPx * 2).coerceAtLeast(0),
    maxWidth = if (constraints.hasBoundedWidth) constraints.maxWidth + bleedPx * 2 else constraints.maxWidth,
    minHeight = (constraints.minHeight + bleedPx * 2).coerceAtLeast(0),
    maxHeight = if (constraints.hasBoundedHeight) constraints.maxHeight + bleedPx * 2 else constraints.maxHeight,
  )
  val placeable = measurable.measure(childConstraints)
  val w = (placeable.width - bleedPx * 2).coerceAtLeast(0)
  val h = (placeable.height - bleedPx * 2).coerceAtLeast(0)
  layout(w, h) {
    placeable.place(-bleedPx, -bleedPx)
  }
}

@Composable
internal fun CarRail(
  tab: CarTab, reduced: Boolean, backdrop: CarBackdrop,
  onTab: (CarTab) -> Unit, onSettings: () -> Unit,
  hasUpdate: Boolean = false,
) {
  val ink = if (backdrop.dark) Color.White else Color(0xFF0C1017)
  val accent = if (backdrop.dark) Color(0xFF79CAFF) else Color(0xFF005FCA)
  val scope = rememberCoroutineScope()
  val simple = reduced || !ValueAnimator.areAnimatorsEnabled()
  val controller = remember(scope, simple) { RailController(scope, tab, simple) }
  // The tint travels with the lens. Accessibility follows the committed page.
  val highlighted by remember(controller) {
    derivedStateOf { controller.frame.position.roundToInt().coerceIn(0, CarTab.entries.lastIndex) }
  }
  val currentSelect by rememberUpdatedState(onTab)
  val currentTab by rememberUpdatedState(tab)
  val trayGlass = remember(reduced) { if (reduced) null else createRailTrayGlass() }
  val lensEffect = remember(simple) { if (simple) null else createRailLensEffect() }
  val screenDensity = LocalDensity.current
  val bleed = 22.dp
  val bleedPx = with(screenDensity) { bleed.toPx() }
  DisposableEffect(controller) { onDispose { controller.stop() } }
  LaunchedEffect(tab, controller) { controller.release(tab.ordinal) }

  // Apple iOS 26/27 split glass grammar: a sleek 3-tab Liquid Glass capsule
  // paired with a smaller detached circular Liquid Glass orb for Settings below.
  BoxWithConstraints(Modifier.fillMaxHeight().width(82.dp), contentAlignment = Alignment.Center) {
    val compactRail = maxHeight < 470.dp
    val orbSize = if (compactRail) 58.dp else 68.dp
    val orbGap = if (compactRail) 12.dp else 16.dp
    val inset = 6.dp
    val maxTabsHeight = (maxHeight - orbSize - orbGap - inset * 2).coerceAtLeast(192.dp)
    val pitch = (maxTabsHeight / CarTab.entries.size).coerceIn(64.dp, 92.dp)
    val capsuleHeight = pitch * CarTab.entries.size + inset * 2

    Column(
      modifier = Modifier.fillMaxWidth(),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(orbGap, Alignment.CenterVertically),
    ) {
      // 1. Main 3-tab Liquid Glass capsule
      var capsuleOrigin by remember { mutableStateOf(Offset.Zero) }
      Box(
        modifier = Modifier
          .width(82.dp)
          .height(capsuleHeight)
          .overflowBleed(bleed),
      ) {
        Box(
          modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { capsuleOrigin = it.positionInRoot() }
            .graphicsLayer {
              clip = false
              val frame = controller.frame
              if (lensEffect != null && frame.lift > 0.001f) {
                val insetPx = inset.toPx()
                val pitchPx = pitch.toPx()
                val pillH = (pitchPx - 6.dp.toPx()).coerceAtLeast(56.dp.toPx())
                val pillW = (size.width - bleedPx * 2f) - 12.dp.toPx()
                val centerY = bleedPx + insetPx + (frame.position + .5f) * pitchPx
                renderEffect = lensEffect.create(
                  backdrop = backdrop,
                  layerSize = size,
                  origin = capsuleOrigin,
                  density = screenDensity.density,
                  centerX = size.width * 0.5f,
                  centerY = centerY,
                  baseWidth = pillW,
                  baseHeight = pillH,
                  frame = frame,
                )
              } else {
                renderEffect = null
              }
            },
        ) {
          Canvas(Modifier.matchParentSize()) {
            val frame = controller.frame
            val insetPx = inset.toPx()
            val pitchPx = pitch.toPx()
            val pillH = (pitchPx - 6.dp.toPx()).coerceAtLeast(56.dp.toPx())
            val y = bleedPx + insetPx + (frame.position + .5f) * pitchPx
            if (trayGlass != null) {
              trayGlass.drawCapsule(this, backdrop, capsuleOrigin, bleedPx, y, pillH, frame)
            } else {
              drawCapsuleFallback(bleedPx, y, pillH, ink, backdrop.dark, frame)
            }
          }

          // Parent observes touch before selectable children so drag scrubs seamlessly
          // and taps commit cleanly without a 1-frame snap-back reversal.
          Column(
            Modifier
              .fillMaxSize()
              .padding(bleed)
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
              val tint = if (highlighted == item.ordinal) accent else ink
              val icon = when (item) {
                CarTab.Now -> Icons.Rounded.GraphicEq
                CarTab.Discover -> Icons.Rounded.Explore
                CarTab.Library -> Icons.Rounded.Person
              }
              val useNativeLens = lensEffect != null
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
                    // When native RenderEffect lens is active, optical magnification comes
                    // from the real GPU shader instead of a fake per-item scale.
                    if (!useNativeLens) {
                      val frame = controller.frame
                      val proximity = (1f - abs(frame.position - item.ordinal) * 1.55f).coerceIn(0f, 1f)
                      val mag = frame.lift * proximity
                      scaleX = 1f + .085f * mag
                      scaleY = scaleX
                    }
                  },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
              ) {
                Icon(icon, null, Modifier.size(26.dp), tint = tint)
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

      // 2. Detached circular Liquid Glass Settings orb
      var orbOrigin by remember { mutableStateOf(Offset.Zero) }
      val orbInteraction = remember { MutableInteractionSource() }
      val orbPressed by orbInteraction.collectIsPressedAsState()
      val pressLift by animateFloatAsState(
        targetValue = if (orbPressed && !simple) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.68f, stiffness = 520f),
        label = "settings_orb_lift",
      )
      Box(
        modifier = Modifier
          .size(orbSize)
          .overflowBleed(bleed),
        contentAlignment = Alignment.Center,
      ) {
        Box(
          modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { orbOrigin = it.positionInRoot() },
          contentAlignment = Alignment.Center,
        ) {
          Canvas(Modifier.matchParentSize()) {
            if (trayGlass != null) {
              trayGlass.drawOrb(this, backdrop, orbOrigin, bleedPx, pressLift)
            } else {
              drawOrbFallback(bleedPx, ink, backdrop.dark, pressLift)
            }
          }
          Column(
            modifier = Modifier
              .size(orbSize)
              .clip(CircleShape)
              .clickable(
                interactionSource = orbInteraction,
                indication = null,
                role = Role.Button,
                onClick = onSettings,
              )
              .graphicsLayer {
                val s = 1f + 0.06f * pressLift
                scaleX = s
                scaleY = s
              },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
          ) {
            Box {
              Icon(Icons.Rounded.Settings, null, Modifier.size(if (compactRail) 21.dp else 23.dp), tint = ink)
              if (hasUpdate) {
                Canvas(
                  modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 3.dp, y = (-2).dp)
                    .size(8.dp),
                ) {
                  drawCircle(Color(0xFFFF453A))
                }
              }
            }
            Text(
              stringResource(R.string.car_shell_settings),
              color = ink,
              fontSize = 12.sp,
              fontWeight = FontWeight.Medium,
              maxLines = 1,
            )
          }
        }
      }
    }
  }
}

private fun DrawScope.drawCapsuleFallback(
  bleedPx: Float,
  center: Float,
  pillHeight: Float,
  ink: Color,
  dark: Boolean,
  frame: RailFrame,
) {
  val trayTopLeft = Offset(bleedPx, bleedPx)
  val traySize = Size(size.width - bleedPx * 2f, size.height - bleedPx * 2f)
  val radius = CornerRadius(traySize.width / 2f)
  val white = Color.White
  val baseFill = if (dark) {
    Brush.linearGradient(listOf(white.copy(.15f), white.copy(.06f), white.copy(.11f)))
  } else {
    Brush.linearGradient(listOf(white.copy(.68f), white.copy(.46f), white.copy(.60f)))
  }
  drawRoundRect(baseFill, trayTopLeft, traySize, radius)
  drawRoundRect(white.copy(if (dark) .34f else .85f), trayTopLeft, traySize, radius, style = Stroke(1.2.dp.toPx()))

  val z = frame.lift
  val pillW = (traySize.width - 12.dp.toPx()) + (15f * z).dp.toPx()
  val pillH = pillHeight + (13f * z + 22f * abs(frame.stretch)).dp.toPx()
  val pos = Offset((size.width - pillW) / 2f, center - pillH / 2f)
  val bounds = Size(pillW, pillH)
  val round = CornerRadius(minOf(pillW, pillH) / 2f)
  val restFill = if (dark) white.copy(.14f - .06f * z) else white.copy(.65f - .20f * z)
  drawRoundRect(restFill, pos, bounds, round)
  if (z == 0f) {
    drawRoundRect(white.copy(if (dark) .22f else .85f), pos, bounds, round, style = Stroke(1.dp.toPx()))
    return
  }
  val light = Offset(size.width * (.28f + frame.light * .22f), pos.y)
  drawRoundRect(
    Brush.radialGradient(listOf(white.copy(.50f), Color.Transparent), light, pillW * .75f),
    pos, bounds, round, alpha = z,
  )
  drawRoundRect(white.copy(.88f * z), pos, bounds, round, style = Stroke(1.6.dp.toPx()))
}

private fun DrawScope.drawOrbFallback(bleedPx: Float, ink: Color, dark: Boolean, pressLift: Float) {
  val diameter = minOf(size.width, size.height) - bleedPx * 2f
  val r = diameter * 0.5f + pressLift * 3.dp.toPx()
  val white = Color.White
  val fill = if (dark) white.copy(.13f + .06f * pressLift) else white.copy(.62f + .16f * pressLift)
  drawCircle(fill, r, center)
  drawCircle(white.copy(if (dark) .34f else .88f), r, center, style = Stroke(1.2.dp.toPx()))
  if (pressLift > 0.01f) {
    drawCircle(ink.copy(.04f * pressLift), r, center)
  }
}
