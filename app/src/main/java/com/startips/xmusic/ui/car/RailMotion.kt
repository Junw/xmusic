package com.startips.xmusic.ui.car

import kotlin.math.abs
import kotlin.math.ceil

// Positions are in tab pitches. A single lens keeps its current velocity on a retarget.
internal data class RailFrame(
  val position: Float,
  val velocity: Float = 0f,
  val lift: Float = 0f,
  val stretch: Float = 0f,
  val light: Float = 0f,
) {
  // Two frame callbacks can share a timestamp. Identical samples do not
  // imply that the lens is at rest. Only step's snapped endpoint is final.
  fun settled(target: Float, held: Boolean, tilt: Float): Boolean =
    position == target && velocity == 0f && stretch == 0f && light == tilt &&
      lift == (if (held) 1f else 0f)

  fun step(target: Float, held: Boolean, dragging: Boolean, tilt: Float, seconds: Float): RailFrame {
    // Tab content may block one frame on first composition. Preserve visible motion
    // through a missed frame instead of teleporting the lens to its destination.
    val elapsed = seconds.coerceIn(0f, .032f)
    val steps = ceil(elapsed * 180f).toInt().coerceAtLeast(1)
    val dt = elapsed / steps
    var x = position
    var v = velocity
    var z = lift
    var flow = stretch
    var lightX = light
    repeat(steps) {
      val freq = if (dragging) 49f else 19f
      val damping = if (dragging) .96f else .79f
      v += ((target - x) * freq * freq - 2 * damping * freq * v) * dt
      x = (x + v * dt).coerceIn(-.06f, 2.06f)
      val raised = held || abs(target - x) > .075f || abs(v) > 1.1f
      z += (if (raised) (1 - z) * 34f else -z * 15f) * dt
      // The trailing edge catches up after the center has already stopped.
      flow += ((v / 7f).coerceIn(-1f, 1f) - flow) * 27f * dt
      lightX += (tilt - lightX) * 24f * dt
    }
    if (abs(x - target) < .001f && abs(v) < .015f && abs(flow) < .005f &&
        abs(lightX - tilt) < .005f && (if (held) 1f - z else z) < .005f) {
      return RailFrame(target, lift = if (held) 1f else 0f, light = tilt)
    }
    return RailFrame(x, v, z, flow, lightX)
  }
}
