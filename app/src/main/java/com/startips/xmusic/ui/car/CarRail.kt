package com.startips.xmusic.ui.car

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.startips.xmusic.R
import kotlin.math.abs
import kotlin.math.roundToInt

internal enum class CarTab(val label: Int) {
  Now(R.string.car_shell_now), Discover(R.string.car_shell_discover), Library(R.string.car_shell_library)
}

@Composable
internal fun CarRail(tab: CarTab, reduced: Boolean, onTab: (CarTab) -> Unit, onSettings: () -> Unit) {
  val ink = carInk()
  val rail = RoundedCornerShape(44.dp)
  val tint = if (ink == Color.White) Color.White else Color(0xFFEDFAFF)
  BoxWithConstraints(
    Modifier.fillMaxHeight().width(110.dp).clip(rail)
      .background(Brush.linearGradient(listOf(tint.copy(.19f), tint.copy(.05f), tint.copy(.13f))))
      .border(1.dp, Brush.linearGradient(listOf(Color.White.copy(.64f), ink.copy(.09f), tint.copy(.38f))), rail)
      .padding(9.dp),
  ) {
    val height = ((maxHeight - 76.dp) / 3.4f).coerceIn(66.dp, 98.dp)
    val gap = ((maxHeight - height * 3 - 72.dp) / 3).coerceIn(0.dp, 24.dp)
    val pitch = height + gap
    var drag by remember(reduced) { mutableStateOf<Float?>(null) }
    val currentSelect by rememberUpdatedState(onTab)
    val target = drag ?: tab.ordinal.toFloat()
    val front = animateFloatAsState(
      target, if (reduced || drag != null) snap() else spring(.8f, 610f), label = "car glass front",
    )
    val tail = animateFloatAsState(
      target, if (reduced) snap() else spring(.86f, 154f), label = "car glass tail",
    )
    val gesture = if (reduced) Modifier else Modifier.pointerInput(pitch, height) {
      fun position(y: Float) = ((y - height.toPx() / 2) / pitch.toPx()).coerceIn(0f, 2f)
      detectVerticalDragGestures(
        onDragStart = { drag = position(it.y) },
        onVerticalDrag = { change, _ -> change.consume(); drag = position(change.position.y) },
        onDragEnd = {
          drag?.let { currentSelect(CarTab.entries[it.roundToInt()]) }
          drag = null
        },
        onDragCancel = { drag = null },
      )
    }
    Box(Modifier.fillMaxWidth().then(gesture)) {
      Canvas(Modifier.matchParentSize()) {
        // Only the small selection layer observes frame-by-frame animation values.
        drawSelection(front.value * pitch.toPx(), tail.value * pitch.toPx(), height.toPx(), ink, drag != null)
      }
      Column(verticalArrangement = Arrangement.spacedBy(gap)) {
        CarTab.entries.forEach { item ->
          val selected = item == tab
          val color = if (selected) ink else ink.copy(.73f)
          Column(
            Modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(34.dp))
              .selectable(selected, role = Role.Tab) { onTab(item) },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
          ) {
            val icon = when (item) {
              CarTab.Now -> Icons.Rounded.GraphicEq
              CarTab.Discover -> Icons.Rounded.Explore
              CarTab.Library -> Icons.Rounded.Person
            }
            Icon(icon, null, Modifier.size(31.dp), tint = color)
            Text(stringResource(item.label), color = color, fontSize = 15.sp, maxLines = 1)
          }
        }
      }
    }
    Column(
      Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(70.dp)
        .clip(RoundedCornerShape(32.dp)).clickable(onClick = onSettings),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
      Icon(Icons.Rounded.Settings, null, Modifier.size(29.dp), tint = ink.copy(.8f))
      Text(stringResource(R.string.car_shell_settings), color = ink.copy(.8f), fontSize = 15.sp)
    }
  }
}

// Two independently damped edges form a single liquid surface. The static state
// has no specular highlights, shaders, timers or continuous frame callbacks.
private fun DrawScope.drawSelection(head: Float, tail: Float, height: Float, ink: Color, held: Boolean) {
  val span = abs(head - tail)
  val energy = (span / (.42f * height)).coerceIn(if (held) .42f else 0f, 1f)
  val matte = if (ink == Color.White) Color(0xFFCDDFEF) else Color(0xFF546F90)
  val mix = (energy * 3).coerceAtMost(1f)
  if (mix < 1f) {
    drawRoundRect(matte.copy((1f - mix) * .25f), Offset(0f, head), Size(size.width, height), CornerRadius(34.dp.toPx()))
  }
  if (mix == 0f) return

  val cx = size.width / 2
  val cy = (head + tail + height) / 2
  val direction = if (head >= tail) 1f else -1f
  val radius = cx + 2.dp.toPx() * energy
  val waist = radius * (1f - .46f * energy)
  val half = (height + span) / 2
  val shoulder = half * .49f
  val back = radius * (1 - .15f * energy)
  val path = Path().apply {
    fun curve(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) {
      cubicTo(cx+x1, cy+direction*y1, cx+x2, cy+direction*y2, cx+x3, cy+direction*y3)
    }
    moveTo(cx, cy - direction * half)
    curve(back*.78f, -half, back, -half*.95f, back, -shoulder)
    curve(back, -shoulder*.5f, waist, -shoulder*.45f, waist, 0f)
    curve(waist, shoulder*.45f, radius, shoulder*.5f, radius, shoulder)
    curve(radius, half*.95f, radius*.78f, half, 0f, half)
    curve(-radius*.78f, half, -radius, half*.95f, -radius, shoulder)
    curve(-radius, shoulder*.5f, -waist, shoulder*.45f, -waist, 0f)
    curve(-waist, -shoulder*.45f, -back, -shoulder*.5f, -back, -shoulder)
    curve(-back, -half*.95f, -back*.78f, -half, 0f, -half)
    close()
  }
  val lead = Offset(cx - radius * .32f, cy + direction * half)
  val end = Offset(cx + radius * .45f, cy - direction * half)
  val white = Color.White
  drawPath(path, Brush.linearGradient(listOf(white.copy(.62f), Color(0x3657CFEB), white.copy(.07f), white.copy(.48f)), lead, end), alpha = mix)
  drawPath(path, Brush.radialGradient(listOf(white.copy(.68f), Color.Transparent), lead, radius), alpha = mix)
  drawPath(path, Brush.linearGradient(listOf(white, white.copy(.18f), white, white.copy(.28f), white), lead, end),
    alpha = mix, style = Stroke(1.7.dp.toPx()))
}
