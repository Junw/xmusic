package com.startips.xmusic.ui.car

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.IntSize
import kotlin.math.abs
import kotlin.math.roundToInt

// Pure Kotlin RGB <-> HSL utilities (JVM unit-testable, zero Android framework dependency).
internal fun rgbToHsl(color: Color): FloatArray {
  val r = color.red.coerceIn(0f, 1f)
  val g = color.green.coerceIn(0f, 1f)
  val b = color.blue.coerceIn(0f, 1f)
  val max = maxOf(r, g, b)
  val min = minOf(r, g, b)
  val d = max - min
  val l = (max + min) * 0.5f
  if (d < 1e-5f) return floatArrayOf(0f, 0f, l)
  val s = if (l > 0.5f) d / (2f - max - min) else d / (max + min)
  val h = when (max) {
    r -> ((g - b) / d + if (g < b) 6f else 0f) * 60f
    g -> ((b - r) / d + 2f) * 60f
    else -> ((r - g) / d + 4f) * 60f
  }
  return floatArrayOf((h % 360f + 360f) % 360f, s.coerceIn(0f, 1f), l.coerceIn(0f, 1f))
}

internal fun hslToColor(hDeg: Float, s: Float, l: Float, alpha: Float = 1f): Color {
  val h = ((hDeg % 360f) + 360f) % 360f
  val sat = s.coerceIn(0f, 1f)
  val lig = l.coerceIn(0f, 1f)
  val c = (1f - abs(2f * lig - 1f)) * sat
  val x = c * (1f - abs((h / 60f) % 2f - 1f))
  val m = lig - c * 0.5f
  val (r1, g1, b1) = when {
    h < 60f -> Triple(c, x, 0f)
    h < 120f -> Triple(x, c, 0f)
    h < 180f -> Triple(0f, c, x)
    h < 240f -> Triple(0f, x, c)
    h < 300f -> Triple(x, 0f, c)
    else -> Triple(c, 0f, x)
  }
  return Color(
    red = (r1 + m).coerceIn(0f, 1f),
    green = (g1 + m).coerceIn(0f, 1f),
    blue = (b1 + m).coerceIn(0f, 1f),
    alpha = alpha,
  )
}

internal data class CarAmbientPalette(
  val primary: Color,
  val secondary: Color,
  val tertiary: Color,
)

/**
 * Normalizes any album cover seed color into a balanced, glare-free 3-orb cockpit
 * ambient palette so pure-black, pure-white, or neon covers never break legibility.
 */
internal fun harmonizeCarPalette(seed: Color, dark: Boolean): CarAmbientPalette {
  val hsl = rgbToHsl(seed)
  // Neutral / grayscale covers fall back to a refined cockpit sapphire-amber hue.
  val baseHue = if (hsl[1] < 0.08f) 212f else hsl[0]
  val primary = if (dark) {
    hslToColor(baseHue, hsl[1].coerceIn(0.36f, 0.70f), hsl[2].coerceIn(0.42f, 0.58f))
  } else {
    hslToColor(baseHue, hsl[1].coerceIn(0.30f, 0.56f), hsl[2].coerceIn(0.52f, 0.68f))
  }
  val secondary = if (dark) {
    hslToColor(baseHue + 42f, (hsl[1] * 0.85f).coerceIn(0.32f, 0.62f), 0.44f)
  } else {
    hslToColor(baseHue + 42f, (hsl[1] * 0.78f).coerceIn(0.26f, 0.48f), 0.60f)
  }
  val tertiary = if (dark) {
    hslToColor(baseHue - 38f, (hsl[1] * 0.82f).coerceIn(0.30f, 0.60f), 0.40f)
  } else {
    hslToColor(baseHue - 38f, (hsl[1] * 0.75f).coerceIn(0.24f, 0.46f), 0.62f)
  }
  return CarAmbientPalette(primary, secondary, tertiary)
}

/**
 * Ultra-fast 1x-overdraw ambient cockpit backdrop optimized for high-DPI 8295 car displays:
 * Pre-renders the 3 soft radial ambient fields ONCE into a tiny 96x54 offscreen bitmap (~20 KB)
 * whenever the album palette changes, then blits it in a single hardware bilinear texture draw.
 * Eliminates 4x full-screen overdraw and all per-frame RadialGradient / RuntimeShader stalls.
 */
internal class CarBackdrop(
  val dark: Boolean,
  val palette: CarAmbientPalette,
) {
  private val bitmap: ImageBitmap = renderBackdropBitmap(dark, palette)

  fun paint(scope: DrawScope) = with(scope) {
    val dstW = size.width.roundToInt().coerceAtLeast(1)
    val dstH = size.height.roundToInt().coerceAtLeast(1)
    drawImage(
      image = bitmap,
      dstSize = IntSize(dstW, dstH),
      filterQuality = FilterQuality.Medium,
    )
  }

  companion object {
    private const val TEX_W = 96
    private const val TEX_H = 54

    private fun renderBackdropBitmap(dark: Boolean, palette: CarAmbientPalette): ImageBitmap {
      val bmp = Bitmap.createBitmap(TEX_W, TEX_H, Bitmap.Config.ARGB_8888)
      val canvas = AndroidCanvas(bmp)
      val baseArgb = (if (dark) Color(0xFF090D14) else Color(0xFFE9F0F8)).toArgb()
      canvas.drawColor(baseArgb)

      val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
      fun drawOrb(color: Color, alpha: Float, cxFrac: Float, cyFrac: Float, radiusFrac: Float) {
        val cx = TEX_W * cxFrac
        val cy = TEX_H * cyFrac
        val r = (TEX_W * radiusFrac).coerceAtLeast(1f)
        paint.shader = RadialGradient(
          cx, cy, r,
          color.copy(alpha = alpha).toArgb(),
          color.copy(alpha = 0f).toArgb(),
          Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, TEX_W.toFloat(), TEX_H.toFloat(), paint)
      }

      drawOrb(palette.primary, if (dark) 0.44f else 0.22f, 0.28f, 0.24f, 0.36f)
      drawOrb(palette.secondary, if (dark) 0.34f else 0.18f, 0.54f, 0.80f, 0.48f)
      drawOrb(palette.tertiary, if (dark) 0.38f else 0.17f, 0.05f, 0.68f, 0.36f)
      return bmp.asImageBitmap()
    }
  }
}
