package com.startips.xmusic.ui.car

import android.animation.ValueAnimator
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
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

@Composable
internal fun CarRail(
  tab: CarTab, reduced: Boolean, backdrop: CarBackdrop,
  onTab: (CarTab) -> Unit, onSettings: () -> Unit,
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
  val glass = remember(backdrop, reduced) { if (reduced) null else createRailGlass(backdrop) }
  var origin by remember { mutableStateOf(Offset.Zero) }
  DisposableEffect(controller) { onDispose { controller.stop() } }
  LaunchedEffect(tab, controller) { controller.release(tab.ordinal) }

  BoxWithConstraints(
    Modifier.fillMaxHeight().width(110.dp).onGloballyPositioned { origin = it.positionInRoot() },
  ) {
    // One continuous capsule, with the last cell reserved for settings.
    val inset = 8.dp
    val pitch = (maxHeight - inset * 2) / (CarTab.entries.size + 1)
    Canvas(Modifier.matchParentSize()) {
      val frame = controller.frame
      val y = inset.toPx() + (frame.position + .5f) * pitch.toPx()
      if (glass != null) glass.draw(this, origin, y, pitch.toPx(), frame)
      else drawFallback(y, pitch.toPx(), ink, frame)
    }

    // The parent observes touch before the selectable child. A tap keeps
    // normal TalkBack/keyboard semantics, a scrub owns the gesture after slop.
    Column(
      Modifier.padding(vertical = inset).fillMaxWidth().pointerInput(controller, pitch) {
        val step = pitch.toPx()
        val half = step / 2
        awaitEachGesture {
          val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
          val initial = ((down.position.y - half) / step).roundToInt().coerceIn(0, 2)
          val grab = down.position.y - (initial * step + half)
          if (abs(grab) > half) return@awaitEachGesture
          fun light(x: Float) = 2 * x / size.width - 1f
          var dragging = false
          var destination = currentTab.ordinal
          controller.touch(initial.toFloat(), light(down.position.x), false)
          try {
            while (true) {
              val event = awaitPointerEvent(PointerEventPass.Initial)
              val change = event.changes.firstOrNull { it.id == down.id } ?: break
              if (change.isConsumed) break
              val p = change.position
              if (!dragging && abs(p.y - down.position.y) > viewConfiguration.touchSlop) dragging = true
              val location = ((p.y - half - grab) / step).coerceIn(0f, 2f)
              if (dragging) change.consume()
              if (!change.pressed) {
                if (dragging && p.y <= size.height && p.x in -size.width * .4f..size.width * 1.4f) {
                  destination = location.roundToInt()
                  currentSelect(CarTab.entries[destination])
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
        Column(
          Modifier.fillMaxWidth().height(pitch).selectable(
            selected = selected, role = Role.Tab, indication = null,
            interactionSource = remember { MutableInteractionSource() },
          ) {
            controller.release(item.ordinal)
            onTab(item)
          }.graphicsLayer {
            val frame = controller.frame
            val proximity = (1f - abs(frame.position - item.ordinal) * 1.55f).coerceIn(0f, 1f)
            val magnification = frame.lift * proximity
            scaleX = 1f + .095f * magnification
            scaleY = scaleX
            alpha = .95f + .05f * proximity
          },
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
        ) {
          Icon(icon, null, Modifier.size(34.dp), tint = tint)
          Text(stringResource(item.label), color = tint, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        }
      }
    }
    Column(
      Modifier.align(Alignment.BottomCenter).padding(bottom = inset).fillMaxWidth().height(pitch)
        .clip(CircleShape).clickable(onClick = onSettings),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
      Icon(Icons.Rounded.Settings, null, Modifier.size(32.dp), tint = ink)
      Text(stringResource(R.string.car_shell_settings), color = ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
    }
  }
}

private fun DrawScope.drawFallback(center: Float, height: Float, ink: Color, frame: RailFrame) {
  val radius = CornerRadius(size.width / 2)
  val white = Color.White
  drawRoundRect(Brush.linearGradient(listOf(white.copy(.17f), white.copy(.055f), white.copy(.11f))), cornerRadius = radius)
  drawRoundRect(white.copy(.36f), cornerRadius = radius, style = Stroke(1.dp.toPx()))
  val z = frame.lift
  val width = (94f + 26f * z).dp.toPx()
  val extent = height + (14f * z + 26f * abs(frame.stretch)).dp.toPx()
  val pos = Offset((size.width - width) / 2, center - extent / 2)
  val bounds = Size(width, extent)
  val round = CornerRadius(minOf(width, extent) / 2)
  drawRoundRect(ink.copy(.12f - .07f * z), pos, bounds, round)
  if (z == 0f) return
  val light = Offset(size.width * (.25f + frame.light * .2f), pos.y)
  drawRoundRect(Brush.radialGradient(listOf(white.copy(.46f), Color.Transparent), light, width * .7f),
    pos, bounds, round, alpha = z)
  drawRoundRect(white.copy(.85f * z), pos, bounds, round, style = Stroke(1.6.dp.toPx()))
}
