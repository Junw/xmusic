package com.startips.xmusic.ui.splash

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ComposeShader
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import com.startips.xmusic.R
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal object SplashTimingPolicy {
  const val MIN_DISPLAY_MS = CloudTimeline.RELEASE_MS
  const val REDUCED_MOTION_MIN_DISPLAY_MS = 280L
  const val TAP_SKIP_GUARD_MS = 220L
  const val MAX_TIMEOUT_MS = 3800L

  private val OVERSHOOT_END_RAW = (1.0 - exp(-6.2) * cos(1.65 * PI)).toFloat()

  fun computeRemainingHoldMs(
    elapsedMs: Long,
    reducedMotion: Boolean,
    userSkipped: Boolean,
  ): Long {
    if (userSkipped && elapsedMs >= TAP_SKIP_GUARD_MS) return 0L
    val target = if (reducedMotion) REDUCED_MOTION_MIN_DISPLAY_MS else MIN_DISPLAY_MS
    return max(0L, target - elapsedMs)
  }

  /**
   * Smooth S-start + long silky deceleration curve (0 -> 1).
   */
  fun emergenceEase(t: Float): Float {
    val u = t.coerceIn(0f, 1f)
    val smooth = u * u * (3f - 2f * u)
    val decel = 1f - (1f - u).pow(3.4f)
    val blend = (u * 2.2f).coerceIn(0f, 1f)
    return smooth * (1f - blend) + decel * blend
  }

  /**
   * Material 3 Expressive underdamped spring curve (0 -> ~1.055 -> 1.0).
   */
  fun springOvershoot(t: Float): Float {
    val u = t.coerceIn(0f, 1f)
    if (u <= 0f) return 0f
    if (u >= 1f) return 1f
    val raw = (1.0 - exp(-6.2 * u) * cos(1.65 * PI * u)).toFloat()
    return raw / OVERSHOOT_END_RAW
  }

  /**
   * Polar radius for an N-lobe Material 3 Expressive scallop ("cookie") shape.
   */
  fun morphScallopRadius(
    baseRadius: Float,
    angleRad: Float,
    lobeDepth: Float,
    lobes: Int = 8,
  ): Float = baseRadius * (1f + lobeDepth * cos(lobes * angleRad))

  /**
   * Physics-inspired damped standing-wave displacement for a plucked acoustic string.
   */
  fun pluckedStringDisplacement(
    u: Float,
    phaseT: Float,
    harmonicShift: Float = 0f,
  ): Float {
    val x = u.coerceIn(0f, 1f)
    if (x <= 0f || x >= 1f) return 0f
    val t = phaseT.coerceIn(0f, 1f)
    val envelope = sin(PI * x).toFloat()
    val decay = exp(-4.1 * t).toFloat()
    val fundamental = sin(PI * x).toFloat() * sin((5.5 * PI * t + harmonicShift)).toFloat()
    val thirdHarmonic = 0.34f * sin(3.0 * PI * x).toFloat() * sin((11.0 * PI * t + harmonicShift * 1.4f)).toFloat()
    val fifthHarmonic = 0.14f * sin(5.0 * PI * x).toFloat() * sin((16.5 * PI * t + harmonicShift * 1.8f)).toFloat()
    return (envelope * decay * (fundamental + thirdHarmonic + fifthHarmonic)).coerceIn(-1f, 1f)
  }

  /**
   * Smoothly converges wide starting letter-spacing to final tight tracking (0 -> 1).
   */
  fun wordmarkTrackingFactor(t: Float): Float {
    val u = t.coerceIn(0f, 1f)
    return (1f - emergenceEase(u)).coerceIn(0f, 1f)
  }

  /**
   * Damped celebratory nod angle (in degrees).
   */
  fun festiveHatNodDegrees(t: Float): Float {
    val u = t.coerceIn(0f, 1f)
    if (u <= 0f || u >= 1f) return 0f
    return (exp(-5.0 * u) * sin(2.5 * PI * u) * 7.5).toFloat()
  }

  /**
   * Gentle horizontal winter wind sway for falling snowflakes and stardust.
   */
  fun snowWindSway(tSec: Float, phase: Float, amplitude: Float): Float {
    if (amplitude <= 0f) return 0f
    return (sin(tSec * 2.1 + phase) * amplitude).toFloat()
  }
}

// One controller per activity. Recreating or returning to an existing task never replays the launch.
internal class XmusicSplashController {
  private companion object {
    val shown = AtomicBoolean(false)
  }

  private var overlay: XmusicSplashView? = null
  private var contentReady = false
  val visible: Boolean get() = overlay != null

  fun attachIfColdStart(activity: Activity, savedInstanceState: Bundle?, onDismiss: () -> Unit) {
    if (savedInstanceState != null || !shown.compareAndSet(false, true)) return
    val host = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
    val view = XmusicSplashView(activity, !ValueAnimator.areAnimatorsEnabled()) {
      detach()
      onDismiss()
    }
    overlay = view
    view.ready = contentReady
    host.addView(view, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
  }

  fun onContentReady() {
    contentReady = true
    overlay?.ready = true
  }

  fun detach() {
    val view = overlay ?: return
    overlay = null
    (view.parent as? ViewGroup)?.removeView(view)
  }
}

// Wall-clock pauses caused by first composition must not skip the cloud sequence.
internal class CloudPlaybackClock {
  private var previous = -1L
  private var elapsed = 0L

  fun tick(now: Long, ready: Boolean): Long {
    val delta = if (previous < 0) 0L else (now - previous).coerceIn(0L, 80L)
    previous = now
    elapsed = min(elapsed + delta, if (ready) CloudTimeline.END_MS else CloudTimeline.RELEASE_MS)
    return elapsed
  }
}

internal object CloudTimeline {
  const val RELEASE_MS = 1065L
  const val FRAME_COUNT = 65
  const val FPS = 60
  const val END_MS = RELEASE_MS + (FRAME_COUNT * 1000L + FPS - 1) / FPS
  const val FRAME_HEIGHT = 540f

  fun frameAt(ms: Long): Int =
    (((ms - RELEASE_MS).coerceIn(0L, END_MS) * FPS) / 1000L).toInt().coerceAtMost(FRAME_COUNT - 1)

  fun smooth(t: Float): Float {
    val u = t.coerceIn(0f, 1f)
    return u * u * (3f - 2f * u)
  }

  fun expansion(ms: Long): Float {
    val t = smooth((ms - 360f) / 655f)
    return smooth(t * .76f + .24f * sqrt(t))
  }

  fun reveal(ms: Long): Float = ((ms - 1300f) / 775f).coerceIn(0f, 1f)
}

/**
 * Center-cropped transparent frames from the seamless V2 volume render. Decode
 * a bounded window off the UI thread. Late frames never hold up the app.
 */
private class CloudFrames(private val assets: AssetManager) {
  data class Frame(val index: Int, val bitmap: Bitmap)
  private val pending = Channel<Frame>(capacity = 4)
  @Volatile private var requested = 0
  private var current: Frame? = null
  private val decoder = CoroutineScope(Dispatchers.IO).launch {
    try {
      var index = 0
      while (index < CloudTimeline.FRAME_COUNT && isActive) {
        index = max(index, requested)
        val bitmap = assets.open("cloud_launch/$index.webp", AssetManager.ACCESS_STREAMING).use {
          BitmapFactory.decodeStream(it)
        } ?: break
        bitmap.prepareToDraw()
        pending.send(Frame(index, bitmap))
        index++
      }
    } catch (_: IOException) {
      // A missing frame falls back to the static note and a short fade.
    } finally {
      pending.close()
    }
  }

  fun at(index: Int): Frame? {
    requested = index
    while ((current?.index ?: -1) < index) {
      current = pending.tryReceive().getOrNull() ?: break
    }
    return current
  }

  fun close() {
    decoder.cancel()
    pending.cancel()
    current = null
  }
}

private class XmusicSplashView(
  context: Context,
  private val reducedMotion: Boolean,
  private val dismiss: () -> Unit,
) : View(context) {
  var ready = false
  private val note = BitmapFactory.decodeResource(resources, R.drawable.cloud_note)
  private val sky = BitmapFactory.decodeResource(resources, R.drawable.cloud_sky)
  private val skyShader = BitmapShader(sky, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
  private val skyMatrix = Matrix()
  private val rect = RectF()
  private val skyPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
  private val cloudPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
  private val halo = Paint(Paint.ANTI_ALIAS_FLAG)
  private var frames: CloudFrames? = null
  private var start = -1L
  private val clock = CloudPlaybackClock()
  private var playbackStarted = false
  private var finishing = false
  private val timeout = Runnable { finish() }

  init {
    importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    setOnClickListener {
      if (ready && start >= 0 && SystemClock.uptimeMillis() - start >= SplashTimingPolicy.TAP_SKIP_GUARD_MS) {
        finish()
      }
    }
  }

  override fun onAttachedToWindow() {
    super.onAttachedToWindow()
    if (!reducedMotion) frames = CloudFrames(resources.assets)
  }

  override fun onDetachedFromWindow() {
    removeCallbacks(timeout)
    frames?.close()
    frames = null
    super.onDetachedFromWindow()
  }

  private fun finish() {
    if (finishing) return
    finishing = true
    // Remove outside the current draw traversal.
    post { if (isAttachedToWindow) dismiss() }
  }

  override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
    super.onSizeChanged(w, h, oldw, oldh)
    if (w <= 0 || h <= 0) return
    halo.shader = RadialGradient(w * .5f, h * .5f, min(w, h) * .38f,
      0xff3c237a.toInt(), 0x00201450, Shader.TileMode.CLAMP)
  }

  override fun onDraw(canvas: Canvas) {
    val now = SystemClock.uptimeMillis()
    if (start < 0L) {
      start = now
      // Attaching the view can precede its first visible frame by several seconds.
      postDelayed(timeout, SplashTimingPolicy.MAX_TIMEOUT_MS)
    }
    if (reducedMotion) {
      drawIntro(canvas, 0L)
      if (ready && now - start >= SplashTimingPolicy.REDUCED_MOTION_MIN_DISPLAY_MS) finish()
      else postInvalidateOnAnimation()
      return
    }
    val time = clock.tick(now, ready)
    if (!playbackStarted && ready && time > 0L) {
      // Allow a full reveal after slow first composition, without extending the guard on every frame.
      playbackStarted = true
      removeCallbacks(timeout)
      postDelayed(timeout, SplashTimingPolicy.MAX_TIMEOUT_MS)
    }
    if (time >= CloudTimeline.END_MS) {
      finish()
      return
    }
    drawIntro(canvas, time)
    postInvalidateOnAnimation()
  }

  private fun drawIntro(canvas: Canvas, ms: Long) {
    val unit = min(width, height).toFloat()
    val cx = width * .5f
    val cy = height * .5f
    val open = CloudTimeline.expansion(ms)
    val a = (ms / 365f).coerceIn(0f, 1f)
    // Match the 144dp icon centered in the system's 288dp starting drawable.
    val initial = min(144f * resources.displayMetrics.density, .304f * unit)
    val side = initial + (.304f * unit - initial) * CloudTimeline.smooth(a)
    val alpha = 255
    if (open < 1f) {
      canvas.drawColor(0xff09091a.toInt())
      halo.alpha = (alpha * a * (1f - open)).roundToInt()
      canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), halo)
    }

    val w = side + (width + unit * .035f - side) * open
    val h = side + (height + unit * .035f - side) * open
    val corner = side * .235f * (1f - open) + .021f * unit * open
    rect.set(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f)
    skyMatrix.setScale(w / sky.width, h / sky.height)
    skyMatrix.postTranslate(rect.left, rect.top)
    skyShader.setLocalMatrix(skyMatrix)
    val reveal = CloudTimeline.reveal(ms)
    if (reveal < 1f) {
      // Cut a soft opening in the sky itself, keeping the live Compose UI underneath.
      skyPaint.shader = if (reveal == 0f) skyShader else {
        val distance = hypot(cx, cy)
        val radius = (distance + unit * .60f) * reveal
        val feather = min(1f, unit * .60f / radius)
        val mask = RadialGradient(cx, cy, radius,
          intArrayOf(Color.TRANSPARENT, Color.BLACK),
          floatArrayOf(1f - feather, 1f), Shader.TileMode.CLAMP)
        ComposeShader(skyShader, mask, PorterDuff.Mode.DST_IN)
      }
      skyPaint.alpha = alpha
      canvas.drawRoundRect(rect, corner, corner, skyPaint)
    }

    val index = CloudTimeline.frameAt(ms)
    val frame = if (ms >= CloudTimeline.RELEASE_MS) frames?.at(index) else null
    val image = frame?.bitmap ?: note
    val scale = if (frame == null) {
      val size = side + (.545f * unit - side) * CloudTimeline.smooth((ms - 320f) / 810f) +
        .024f * unit * CloudTimeline.smooth((ms - 970f) / 410f)
      size / note.width
    } else {
      unit / CloudTimeline.FRAME_HEIGHT
    }
    val halfWidth = image.width * scale * .5f
    val halfHeight = image.height * scale * .5f
    rect.set(cx - halfWidth, cy - halfHeight, cx + halfWidth, cy + halfHeight)
    val lag = index - (frame?.index ?: 0)
    cloudPaint.alpha = (alpha * (1f - CloudTimeline.smooth((lag - 3f) / 12f))).roundToInt()
    canvas.drawBitmap(image, null, rect, cloudPaint)
  }
}
