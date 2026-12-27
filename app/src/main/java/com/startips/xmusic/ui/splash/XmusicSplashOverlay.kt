package com.startips.xmusic.ui.splash

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.TypedValue
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.core.view.WindowCompat
import com.startips.xmusic.ui.view.DitherNoiseShader
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

internal object SplashTimingPolicy {
  // ~1.72s hold + ~0.32s frosted-veil exit ≈ 2.04s total cold-start choreography.
  const val MIN_DISPLAY_MS = 1720L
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

/**
 * Coordinates the cold-start-only native splash overlay cleanly across MainActivity and Compose readiness.
 */
object XmusicSplashController {
  private val mainHandler = Handler(Looper.getMainLooper())
  private val hasShownInProcess = AtomicBoolean(false)

  private var splashViewRef: WeakReference<XmusicSplashView>? = null
  private var activityRef: WeakReference<Activity>? = null
  private var shownAtUptimeMs: Long = 0L
  private var firstFrameDrawn = false
  private var jsReady = false
  private var userSkipRequested = false
  private var exitStarted = false

  private val pendingDismissRunnable = Runnable { performFadeOut(fast = false) }
  private val safetyTimeoutRunnable = Runnable { requestHide(immediate = false) }
  private var exitFallbackRunnable: Runnable? = null

  fun attachIfColdStart(activity: Activity, savedInstanceState: Bundle?) {
    if (savedInstanceState != null) return
    if (!hasShownInProcess.compareAndSet(false, true)) return

    val decor = activity.window?.decorView as? ViewGroup ?: return
    val host: ViewGroup = activity.findViewById<ViewGroup>(android.R.id.content) ?: decor

    activity.window?.let { win ->
      WindowCompat.getInsetsController(win, decor).apply {
        isAppearanceLightStatusBars = true
        isAppearanceLightNavigationBars = true
      }
    }

    val view = XmusicSplashView(
      context = activity,
      reducedMotion = isReducedMotion(activity),
      onFirstDraw = { drawUptimeMs -> onFirstFrameDrawn(drawUptimeMs) },
      onTapSkip = { requestUserSkip() },
    )
    host.addView(
      view,
      ViewGroup.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT,
      ),
    )
    view.bringToFront()

    splashViewRef = WeakReference(view)
    activityRef = WeakReference(activity)
    shownAtUptimeMs = SystemClock.uptimeMillis()
    firstFrameDrawn = false
    jsReady = false
    userSkipRequested = false
    exitStarted = false

    mainHandler.removeCallbacks(safetyTimeoutRunnable)
    mainHandler.postDelayed(safetyTimeoutRunnable, SplashTimingPolicy.MAX_TIMEOUT_MS)
  }

  private fun onFirstFrameDrawn(drawUptimeMs: Long) {
    if (exitStarted) return
    firstFrameDrawn = true
    shownAtUptimeMs = drawUptimeMs
    if (jsReady) {
      scheduleHideIfReady()
    }
  }

  private fun scheduleHideIfReady() {
    val view = splashViewRef?.get() ?: return
    if (exitStarted) return
    val elapsed = (SystemClock.uptimeMillis() - shownAtUptimeMs).coerceAtLeast(0L)
    val remaining = SplashTimingPolicy.computeRemainingHoldMs(
      elapsedMs = elapsed,
      reducedMotion = isReducedMotion(view.context),
      userSkipped = userSkipRequested,
    )
    mainHandler.removeCallbacks(pendingDismissRunnable)
    if (remaining == 0L) {
      performFadeOut(fast = userSkipRequested)
    } else {
      mainHandler.postDelayed(pendingDismissRunnable, remaining)
    }
  }

  fun requestHide(immediate: Boolean = false) {
    mainHandler.post {
      val view = splashViewRef?.get()
      if (view == null) {
        clearCallbacks()
        return@post
      }
      if (immediate) {
        clearCallbacks()
        detachNow(view)
        return@post
      }
      if (exitStarted) return@post
      jsReady = true
      mainHandler.removeCallbacks(safetyTimeoutRunnable)
      scheduleHideIfReady()
    }
  }

  fun requestUserSkip() {
    mainHandler.post {
      if (splashViewRef?.get() == null) return@post
      if (exitStarted) return@post
      val elapsed = SystemClock.uptimeMillis() - shownAtUptimeMs
      if (elapsed < SplashTimingPolicy.TAP_SKIP_GUARD_MS) return@post

      userSkipRequested = true
      if (jsReady) {
        mainHandler.removeCallbacks(pendingDismissRunnable)
        performFadeOut(fast = true)
      }
    }
  }

  fun onActivityDestroyed(activity: Activity) {
    if (activityRef?.get() === activity) {
      clearCallbacks()
      splashViewRef?.get()?.let { detachNow(it) }
      activityRef = null
    }
  }

  private fun performFadeOut(fast: Boolean) {
    if (exitStarted) return
    val view = splashViewRef?.get() ?: return
    exitStarted = true
    clearCallbacks()
    val reduced = isReducedMotion(view.context)
    val fallbackDelayMs = when {
      reduced -> 260L
      fast -> 340L
      else -> 500L
    }
    val fallback = Runnable { detachNow(view) }
    exitFallbackRunnable = fallback
    mainHandler.postDelayed(fallback, fallbackDelayMs)
    view.startExitTransition(reduced = reduced, fast = fast) {
      detachNow(view)
    }
  }

  private fun detachNow(view: View) {
    clearCallbacks()
    (view.parent as? ViewGroup)?.removeView(view)
    if (splashViewRef?.get() === view) {
      splashViewRef = null
    }
  }

  private fun clearCallbacks() {
    mainHandler.removeCallbacks(pendingDismissRunnable)
    mainHandler.removeCallbacks(safetyTimeoutRunnable)
    exitFallbackRunnable?.let { mainHandler.removeCallbacks(it) }
    exitFallbackRunnable = null
  }

  private fun isReducedMotion(context: Context): Boolean {
    return try {
      Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    } catch (_: Exception) {
      false
    }
  }
}

/**
 * Hardware-accelerated Concept C ("晴雪冰蓝浅青") cold-start splash view:
 * crisp Ice Cyan winter gradient (#D2F2FF -> #95D6F8 -> #68B4E8), gentle drifting
 * snowflakes, spring-emerging snow-capped pure-white single eighth musical note,
 * and refined white "Xmusic" wordmark.
 */
private class XmusicSplashView(
  context: Context,
  private val reducedMotion: Boolean,
  private val onFirstDraw: (Long) -> Unit,
  private val onTapSkip: () -> Unit,
) : View(context) {

  private class SnowFlake(
    val xFrac: Float,
    val yFrac: Float,
    val fallSpeedDp: Float,
    val radiusDp: Float,
    val phase: Float,
    val swayDp: Float,
    val rotSpeedDeg: Float,
    val isCrystal: Boolean,
    val baseAlpha: Float,
  )

  companion object {
    private const val EXIT_DURATION_MS = 320f
    private const val FAST_EXIT_DURATION_MS = 190f
    private const val REDUCED_EXIT_DURATION_MS = 120f
    private const val WORDMARK_TEXT = "Xmusic"
    private const val TWO_PI = (PI * 2.0).toFloat()

    // Concept C · 晴雪冰蓝浅青 exact palette
    private val COLOR_ICE_TOP = Color.parseColor("#D2F2FF")
    private val COLOR_ICE_MID = Color.parseColor("#95D6F8")
    private val COLOR_ICE_BOT = Color.parseColor("#68B4E8")
    private val COLOR_SNOW_CAP = Color.parseColor("#F4FBFF")
    private val COLOR_SHADOW = Color.parseColor("#3B226094")
    private val COLOR_SNOW_CREASE = Color.parseColor("#4D68B4E8")
    private val COLOR_NOTE_DEPTH = Color.parseColor("#2B68B4E8")

    private fun buildSnowFlakes(): Array<SnowFlake> = Array(20) { idx ->
      val f1 = ((idx * 0.6180339f) % 1f)
      val f2 = (((idx * 7 + 3) * 0.381966f) % 1f)
      val isCrystal = idx % 4 == 0
      SnowFlake(
        xFrac = ((idx + 0.5f) / 20f + (f1 - 0.5f) * 0.04f).coerceIn(0.04f, 0.96f),
        yFrac = 0.06f + f2 * 0.84f,
        fallSpeedDp = 14f + f1 * 22f,
        radiusDp = if (isCrystal) (4.2f + f2 * 2.6f) else (1.8f + f2 * 2.2f),
        phase = f1 * TWO_PI,
        swayDp = 7f + f2 * 11f,
        rotSpeedDeg = (if (idx % 2 == 0) 1f else -1f) * (14f + f1 * 26f),
        isCrystal = isCrystal,
        baseAlpha = if (isCrystal) (0.52f + f2 * 0.26f) else (0.36f + f2 * 0.34f),
      )
    }

    private fun withAlpha(color: Int, alphaFraction: Float): Int {
      val a = (255f * alphaFraction.coerceIn(0f, 1f)).roundToInt()
      return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
    }

    private fun easeOutCubic(t: Float): Float {
      val inv = 1f - t.coerceIn(0f, 1f)
      return 1f - inv * inv * inv
    }

    // Builds the exact Concept C pure-white single eighth musical note (in 180x180 coordinate space).
    private fun buildNoteBodyPath(): Path = Path().apply {
      moveTo(97f, 34f)
      cubicTo(97f, 31f, 101f, 29f, 105f, 31f)
      cubicTo(118f, 39f, 134f, 50f, 136f, 72f)
      cubicTo(138f, 89f, 129f, 101f, 123f, 105f)
      cubicTo(120f, 107f, 118f, 104f, 120f, 100f)
      cubicTo(124f, 91f, 125f, 81f, 120f, 71f)
      cubicTo(115f, 62f, 108f, 58f, 102f, 56f)
      lineTo(102f, 117f)
      cubicTo(102f, 135f, 86f, 149f, 67f, 149f)
      cubicTo(50f, 149f, 39f, 138f, 39f, 125f)
      cubicTo(39f, 110f, 54f, 98f, 73f, 98f)
      cubicTo(80f, 98f, 86f, 100f, 91f, 103f)
      lineTo(91f, 38f)
      cubicTo(91f, 35f, 93f, 34f, 97f, 34f)
      close()
    }

    private fun buildNoteDepthPath(): Path = Path().apply {
      moveTo(91f, 103f)
      cubicTo(86f, 100f, 80f, 98f, 73f, 98f)
      cubicTo(54f, 98f, 39f, 110f, 39f, 125f)
      cubicTo(39f, 131f, 42f, 137f, 47f, 141f)
      cubicTo(53f, 145f, 62f, 146f, 71f, 144f)
      cubicTo(85f, 141f, 95f, 130f, 95f, 117f)
      lineTo(95f, 54f)
    }

    private fun buildFlagSnowCapPath(): Path = Path().apply {
      moveTo(91f, 40f)
      cubicTo(91f, 31f, 100f, 26f, 109f, 31f)
      cubicTo(121f, 37f, 134f, 48f, 137f, 64f)
      cubicTo(138f, 69f, 134f, 73f, 130f, 70f)
      cubicTo(126f, 67f, 124f, 61f, 119f, 62f)
      cubicTo(114f, 63f, 112f, 56f, 106f, 54f)
      cubicTo(100f, 52f, 95f, 53f, 92f, 49f)
      cubicTo(90f, 46f, 91f, 43f, 91f, 40f)
      close()
    }

    private fun buildFlagSnowCreasePath(): Path = Path().apply {
      moveTo(92f, 48f)
      cubicTo(96f, 52f, 102f, 51f, 107f, 54f)
      cubicTo(113f, 56f, 115f, 62f, 120f, 62f)
      cubicTo(125f, 61f, 127f, 67f, 131f, 70f)
    }

    private fun buildHeadSnowCapPath(): Path = Path().apply {
      moveTo(41f, 121f)
      cubicTo(42f, 108f, 56f, 97f, 73f, 97f)
      cubicTo(81f, 97f, 88f, 99f, 92f, 103f)
      cubicTo(94f, 106f, 90f, 112f, 84f, 111f)
      cubicTo(78f, 110f, 74f, 114f, 67f, 113f)
      cubicTo(60f, 112f, 56f, 118f, 49f, 121f)
      cubicTo(45f, 123f, 41f, 124f, 41f, 121f)
      close()
    }

    private fun buildHeadSnowCreasePath(): Path = Path().apply {
      moveTo(43f, 122f)
      cubicTo(49f, 122f, 55f, 117f, 61f, 114f)
      cubicTo(68f, 111f, 74f, 115f, 81f, 111f)
      cubicTo(85f, 110f, 89f, 111f, 91f, 107f)
    }
  }

  private val density = resources.displayMetrics.density
  private val flakes = buildSnowFlakes()
  private val noteBodyPath = buildNoteBodyPath()
  private val noteDepthPath = buildNoteDepthPath()
  private val flagSnowPath = buildFlagSnowCapPath()
  private val flagCreasePath = buildFlagSnowCreasePath()
  private val headSnowPath = buildHeadSnowCapPath()
  private val headCreasePath = buildHeadSnowCreasePath()
  private val drawMatrix = Matrix()

  private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
  private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
  private val ditherPaint = Paint().apply {
    shader = DitherNoiseShader.obtain()
    alpha = 7
  }
  private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.FILL
    color = COLOR_SHADOW
  }
  private val notePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.FILL
    color = Color.WHITE
  }
  private val snowCapPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.FILL
    color = COLOR_SNOW_CAP
  }
  private val depthStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.STROKE
    strokeCap = Paint.Cap.ROUND
    color = COLOR_NOTE_DEPTH
    strokeWidth = 2.6f
  }
  private val creaseStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.STROKE
    strokeCap = Paint.Cap.ROUND
    color = COLOR_SNOW_CREASE
    strokeWidth = 2.4f
  }
  private val snowDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.FILL
    color = Color.WHITE
  }
  private val snowCrystalPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.STROKE
    strokeCap = Paint.Cap.ROUND
    color = Color.WHITE
  }
  private val wordmarkPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
    color = Color.WHITE
    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    textAlign = Paint.Align.LEFT
    setShadowLayer(10f, 0f, 3f, COLOR_SHADOW)
  }

  private var startUptimeMs = 0L
  private var hasReportedFirstDraw = false
  private var isExiting = false
  private var exitStartUptimeMs = 0L
  private var exitDurationMs = EXIT_DURATION_MS
  private var exitCompleteCallback: (() -> Unit)? = null
  private var frameScheduled = false
  private var cachedW = 0
  private var cachedH = 0

  private val choreographer = Choreographer.getInstance()
  private val frameCallback = Choreographer.FrameCallback {
    frameScheduled = false
    if (isAttachedToWindow) {
      invalidate()
    }
  }

  init {
    isClickable = true
    isFocusable = true
  }

  override fun onTouchEvent(event: MotionEvent?): Boolean {
    if (event?.actionMasked == MotionEvent.ACTION_UP) {
      onTapSkip()
    }
    return true
  }

  override fun onAttachedToWindow() {
    super.onAttachedToWindow()
    if (startUptimeMs == 0L) {
      startUptimeMs = SystemClock.uptimeMillis()
    }
    scheduleFrameTick()
  }

  override fun onDetachedFromWindow() {
    super.onDetachedFromWindow()
    if (frameScheduled) {
      choreographer.removeFrameCallback(frameCallback)
      frameScheduled = false
    }
    exitCompleteCallback = null
  }

  fun startExitTransition(reduced: Boolean, fast: Boolean, onComplete: () -> Unit) {
    if (isExiting) return
    isExiting = true
    exitStartUptimeMs = SystemClock.uptimeMillis()
    exitDurationMs = when {
      reduced -> REDUCED_EXIT_DURATION_MS
      fast -> FAST_EXIT_DURATION_MS
      else -> EXIT_DURATION_MS
    }
    exitCompleteCallback = onComplete
    scheduleFrameTick()
  }

  private fun scheduleFrameTick() {
    if (!frameScheduled && isAttachedToWindow) {
      frameScheduled = true
      choreographer.postFrameCallback(frameCallback)
    }
  }

  private fun ensureBackgroundShaders(w: Int, h: Int) {
    if (w == cachedW && h == cachedH) return
    cachedW = w
    cachedH = h
    bgPaint.shader = LinearGradient(
      0f, 0f, w.toFloat(), h.toFloat(),
      intArrayOf(COLOR_ICE_TOP, COLOR_ICE_MID, COLOR_ICE_BOT),
      floatArrayOf(0f, 0.52f, 1f),
      Shader.TileMode.CLAMP,
    )
    glowPaint.shader = RadialGradient(
      w * 0.28f, h * 0.22f, max(w, h) * 0.62f,
      Color.argb(108, 255, 255, 255),
      Color.TRANSPARENT,
      Shader.TileMode.CLAMP,
    )
  }

  private fun drawSnowCrystal(canvas: Canvas, cx: Float, cy: Float, radius: Float, rotDeg: Float, alpha: Float, strokePx: Float) {
    snowCrystalPaint.color = withAlpha(Color.WHITE, alpha)
    snowCrystalPaint.strokeWidth = strokePx
    canvas.save()
    canvas.translate(cx, cy)
    canvas.rotate(rotDeg)
    val dx = radius * 0.8660254f
    val dy = radius * 0.5f
    canvas.drawLine(0f, -radius, 0f, radius, snowCrystalPaint)
    canvas.drawLine(-dx, -dy, dx, dy, snowCrystalPaint)
    canvas.drawLine(-dx, dy, dx, -dy, snowCrystalPaint)
    canvas.restore()
  }

  private fun drawTrackedWordmark(canvas: Canvas, cx: Float, baselineY: Float, extraTrackingPx: Float, alphaFraction: Float) {
    if (alphaFraction <= 0.005f) return
    wordmarkPaint.color = withAlpha(Color.WHITE, alphaFraction)
    var totalW = 0f
    val count = WORDMARK_TEXT.length
    for (i in 0 until count) {
      totalW += wordmarkPaint.measureText(WORDMARK_TEXT, i, i + 1)
      if (i < count - 1) totalW += extraTrackingPx
    }
    var x = cx - totalW * 0.5f
    for (i in 0 until count) {
      canvas.drawText(WORDMARK_TEXT, i, i + 1, x, baselineY, wordmarkPaint)
      x += wordmarkPaint.measureText(WORDMARK_TEXT, i, i + 1) + extraTrackingPx
    }
  }

  override fun onDraw(canvas: Canvas) {
    val w = width
    val h = height
    if (w <= 0 || h <= 0) return

    val now = SystemClock.uptimeMillis()
    if (!hasReportedFirstDraw) {
      hasReportedFirstDraw = true
      startUptimeMs = now
      onFirstDraw(now)
    }

    val elapsedMs = (now - startUptimeMs).coerceAtLeast(0L).toFloat()
    val tSec = elapsedMs / 1000f

    var globalAlpha = 1f
    var exitLiftPx = 0f
    if (isExiting) {
      val exitT = ((now - exitStartUptimeMs).coerceAtLeast(0L) / exitDurationMs).coerceIn(0f, 1f)
      val eased = easeOutCubic(exitT)
      globalAlpha = (1f - eased).coerceIn(0f, 1f)
      exitLiftPx = -eased * 18f * density
      if (exitT >= 1f) {
        val cb = exitCompleteCallback
        exitCompleteCallback = null
        cb?.invoke()
        return
      }
    }

    ensureBackgroundShaders(w, h)
    val saveCount = if (globalAlpha < 0.999f) {
      canvas.saveLayerAlpha(0f, 0f, w.toFloat(), h.toFloat(), (globalAlpha * 255f).roundToInt())
    } else {
      -1
    }

    // 1. Concept C Ice Cyan sky gradient + sunlit frost glow + anti-banding dither
    canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bgPaint)
    canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), glowPaint)
    canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), ditherPaint)

    // 2. Gentle drifting winter snowflakes across the viewport
    val snowFadeIn = if (reducedMotion) 1f else easeOutCubic((elapsedMs / 420f).coerceIn(0f, 1f))
    for (f in flakes) {
      val driftY = if (reducedMotion) 0f else f.fallSpeedDp * density * tSec
      val y = ((f.yFrac * h + driftY) % (h + 24f * density)) - 12f * density
      val sway = if (reducedMotion) 0f else SplashTimingPolicy.snowWindSway(tSec, f.phase, f.swayDp * density)
      val x = f.xFrac * w + sway
      val a = f.baseAlpha * snowFadeIn
      if (f.isCrystal) {
        drawSnowCrystal(
          canvas = canvas,
          cx = x,
          cy = y,
          radius = f.radiusDp * density,
          rotDeg = if (reducedMotion) 0f else tSec * f.rotSpeedDeg,
          alpha = a,
          strokePx = 1.4f * density,
        )
      } else {
        snowDotPaint.color = withAlpha(Color.WHITE, a)
        canvas.drawCircle(x, y, f.radiusDp * density, snowDotPaint)
      }
    }

    // 3. Large pure-white snow-capped single eighth musical note + flanking snowflakes
    val minDim = min(w, h).toFloat()
    val isLandscape = w > h
    val iconSize = (minDim * if (isLandscape) 0.36f else 0.34f).coerceIn(132f * density, 248f * density)
    val cx = w * 0.5f
    val cy = h * (if (isLandscape) 0.44f else 0.45f) + exitLiftPx

    val noteT = if (reducedMotion) 1f else (elapsedMs / 560f).coerceIn(0f, 1f)
    val noteScale = if (reducedMotion) 1f else (0.76f + 0.24f * SplashTimingPolicy.springOvershoot(noteT))
    val noteAlpha = if (reducedMotion) 1f else easeOutCubic((elapsedMs / 340f).coerceIn(0f, 1f))
    val unitScale = (iconSize / 180f) * noteScale

    canvas.save()
    canvas.translate(cx - 90f * unitScale, cy - 90f * unitScale)
    canvas.scale(unitScale, unitScale)

    // Flanking crystal snowflakes right next to the note (matching Concept C composition)
    drawSnowCrystal(canvas, 50f, 74f, 9.35f, if (reducedMotion) 0f else tSec * 12f, 0.82f * noteAlpha, 2.2f)
    drawSnowCrystal(canvas, 132f, 42f, 6.8f, if (reducedMotion) 0f else -tSec * 15f, 0.82f * noteAlpha, 2.0f)
    snowDotPaint.color = withAlpha(Color.WHITE, 0.65f * noteAlpha)
    canvas.drawCircle(136f, 116f, 2.6f, snowDotPaint)
    snowDotPaint.color = withAlpha(Color.WHITE, 0.55f * noteAlpha)
    canvas.drawCircle(44f, 126f, 2.0f, snowDotPaint)

    // Soft sky-blue drop shadow beneath the white note
    canvas.save()
    canvas.translate(2.0f, 5.0f)
    shadowPaint.color = withAlpha(COLOR_SHADOW, 0.24f * noteAlpha)
    canvas.drawPath(noteBodyPath, shadowPaint)
    canvas.restore()

    // Pure-white note body + subtle depth shading
    notePaint.color = withAlpha(Color.WHITE, noteAlpha)
    canvas.drawPath(noteBodyPath, notePaint)
    depthStrokePaint.color = withAlpha(COLOR_NOTE_DEPTH, 0.18f * noteAlpha)
    canvas.drawPath(noteDepthPath, depthStrokePaint)

    // Winter snow caps draped on the note flag and head
    snowCapPaint.color = withAlpha(COLOR_SNOW_CAP, noteAlpha)
    canvas.drawPath(flagSnowPath, snowCapPaint)
    canvas.drawPath(headSnowPath, snowCapPaint)
    creaseStrokePaint.color = withAlpha(COLOR_SNOW_CREASE, 0.30f * noteAlpha)
    canvas.drawPath(flagCreasePath, creaseStrokePaint)
    canvas.drawPath(headCreasePath, creaseStrokePaint)
    canvas.restore()

    // 4. Crisp white "Xmusic" wordmark below the note
    val wmT = if (reducedMotion) 1f else ((elapsedMs - 240f) / 460f).coerceIn(0f, 1f)
    if (wmT > 0f) {
      val wmEased = easeOutCubic(wmT)
      val wordmarkSp = if (isLandscape) 30f else 28f
      wordmarkPaint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, wordmarkSp, resources.displayMetrics)
      val baselineY = cy + iconSize * 0.52f + 22f * density + (1f - wmEased) * 10f * density + exitLiftPx * 0.5f
      val extraTrack = if (reducedMotion) 1.4f * density else (1.4f + SplashTimingPolicy.wordmarkTrackingFactor(wmT) * 4.5f) * density
      drawTrackedWordmark(canvas, cx, baselineY, extraTrack, wmEased)
    }

    if (saveCount >= 0) {
      canvas.restoreToCount(saveCount)
    }

    if (!reducedMotion || isExiting) {
      scheduleFrameTick()
    }
  }
}
