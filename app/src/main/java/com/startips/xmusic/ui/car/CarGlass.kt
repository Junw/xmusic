package com.startips.xmusic.ui.car

import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RadialGradient
import android.graphics.RenderEffect as AndroidRenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb

// Smooth ambient fields shared by the full-screen canvas and the glass rail
// shaders so the rail blends seamlessly without allocating screen bitmaps.
internal class CarBackdrop(private val width: Int, private val height: Int, val dark: Boolean, accent: Color) {
  private val base = if (dark) Color(0xFF090D14) else Color(0xFFE7EFF8)
  private fun glow(color: Color, x: Float, y: Float, radius: Float) = RadialGradient(
    width * x, height * y, (width * radius).coerceAtLeast(1f),
    color.toArgb(), color.copy(alpha = 0f).toArgb(), Shader.TileMode.CLAMP,
  )
  private val fields = listOf(
    glow(accent.copy(if (dark) .46f else .24f), .29f, .25f, .30f),
    glow(Color(0xFF367BC6).copy(if (dark) .36f else .20f), .48f, .78f, .45f),
    glow(Color(0xFF218E9B).copy(if (dark) .42f else .19f), .04f, .68f, .32f),
  )
  private val brushes = fields.map { ShaderBrush(it) }

  fun paint(scope: DrawScope) = with(scope) {
    drawRect(base)
    brushes.forEach { drawRect(it) }
  }

  fun sampler(): Shader {
    var result: Shader = LinearGradient(0f, 0f, 0f, 1f, base.toArgb(), base.toArgb(), Shader.TileMode.CLAMP)
    for (field in fields) result = ComposeShader(result, field, PorterDuff.Mode.SRC_OVER)
    return result
  }
}

internal interface RailTrayGlass {
  fun drawCapsule(
    scope: DrawScope,
    origin: Offset,
    bleedPx: Float,
    pillCenterY: Float,
    pillHeight: Float,
    frame: RailFrame,
  )

  fun drawOrb(
    scope: DrawScope,
    origin: Offset,
    bleedPx: Float,
    pressLift: Float,
  )
}

internal interface RailLensEffect {
  fun create(
    layerSize: Size,
    density: Float,
    centerX: Float,
    centerY: Float,
    baseWidth: Float,
    baseHeight: Float,
    frame: RailFrame,
  ): RenderEffect?
}

internal fun createRailTrayGlass(backdrop: CarBackdrop): RailTrayGlass? {
  if (Build.VERSION.SDK_INT < 33) return null
  return try {
    RefractiveTrayGlass(backdrop)
  } catch (e: RuntimeException) {
    Log.w("CarGlass", "Cannot initialize tray shader, using canvas", e)
    null
  }
}

internal fun createRailLensEffect(dark: Boolean): RailLensEffect? {
  if (Build.VERSION.SDK_INT < 33) return null
  return try {
    RefractiveLensEffect(dark)
  } catch (e: RuntimeException) {
    Log.w("CarGlass", "Cannot initialize lens RenderEffect, using canvas", e)
    null
  }
}

@RequiresApi(33)
private class RefractiveTrayGlass(backdrop: CarBackdrop) : RailTrayGlass {
  private val capsuleShader = RuntimeShader(TRAY_CAPSULE_SHADER).apply {
    setInputShader("wallpaper", backdrop.sampler())
    setFloatUniform("dark", if (backdrop.dark) 1f else 0f)
  }
  private val capsulePaint = Paint(Paint.ANTI_ALIAS_FLAG).also { it.shader = capsuleShader }

  private val orbShader = RuntimeShader(DETACHED_ORB_SHADER).apply {
    setInputShader("wallpaper", backdrop.sampler())
    setFloatUniform("dark", if (backdrop.dark) 1f else 0f)
  }
  private val orbPaint = Paint(Paint.ANTI_ALIAS_FLAG).also { it.shader = orbShader }

  override fun drawCapsule(
    scope: DrawScope,
    origin: Offset,
    bleedPx: Float,
    pillCenterY: Float,
    pillHeight: Float,
    frame: RailFrame,
  ) = with(scope) {
    capsuleShader.setFloatUniform("origin", origin.x, origin.y)
    capsuleShader.setFloatUniform("bounds", size.width, size.height, density, bleedPx)
    capsuleShader.setFloatUniform("pill", pillCenterY, pillHeight, frame.lift, frame.light)
    drawIntoCanvas {
      it.nativeCanvas.drawRect(0f, 0f, size.width, size.height, capsulePaint)
    }
  }

  override fun drawOrb(
    scope: DrawScope,
    origin: Offset,
    bleedPx: Float,
    pressLift: Float,
  ) = with(scope) {
    orbShader.setFloatUniform("origin", origin.x, origin.y)
    orbShader.setFloatUniform("bounds", size.width, size.height, density, bleedPx)
    orbShader.setFloatUniform("pressLift", pressLift)
    drawIntoCanvas {
      it.nativeCanvas.drawRect(0f, 0f, size.width, size.height, orbPaint)
    }
  }
}

@RequiresApi(33)
private class RefractiveLensEffect(dark: Boolean) : RailLensEffect {
  private val shader = RuntimeShader(LENS_OVER_CONTENT_SHADER).apply {
    setFloatUniform("dark", if (dark) 1f else 0f)
  }

  override fun create(
    layerSize: Size,
    density: Float,
    centerX: Float,
    centerY: Float,
    baseWidth: Float,
    baseHeight: Float,
    frame: RailFrame,
  ): RenderEffect? {
    if (frame.lift <= 0.001f || layerSize.width <= 1f || layerSize.height <= 1f) return null
    shader.setFloatUniform("layer", layerSize.width, layerSize.height, density)
    shader.setFloatUniform("lensGeom", centerX, centerY, baseWidth, baseHeight)
    shader.setFloatUniform("motion", frame.lift, frame.stretch, frame.light)
    return AndroidRenderEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect()
  }
}

// Pass 1: Renders the seamless backdrop slice, the frosted Liquid Glass outer
// capsule with meniscus rim refraction, dual-opposing Fresnel specular arcs,
// and the calm resting selection pill (which fades away smoothly as the
// refractive lens lifts above the icons in Pass 2).
private const val TRAY_CAPSULE_SHADER = """
uniform shader wallpaper;
uniform float2 origin;
uniform float4 bounds; // (layerW, layerH, density, bleedPx)
uniform float4 pill;   // (centerY_px, height_px, lift, tilt)
uniform float dark;

float2 normalAt(float2 p, float2 halfSize, float radius) {
    float2 d = abs(p) - halfSize + radius;
    float2 corner = max(d, float2(0.0));
    if (dot(corner, corner) > 0.0001) return normalize(corner) * sign(p);
    return d.x > d.y ? float2(sign(p.x), 0.0) : float2(0.0, sign(p.y));
}

float sdRoundBox(float2 p, float2 halfSize, float radius) {
    float2 d = abs(p) - halfSize + radius;
    return length(max(d, float2(0.0))) + min(max(d.x, d.y), 0.0) - radius;
}

float3 bg(float2 pDp) {
    return float3(wallpaper.eval(origin + pDp * bounds.z).rgb);
}

// 9-tap soft optical diffusion + Apple vibrancy boost.
float3 frostedBg(float2 pDp, float blurDp) {
    float3 c = bg(pDp) * 0.28;
    float r1 = blurDp;
    float r2 = blurDp * 0.707;
    c += (bg(pDp + float2(r1, 0.0)) + bg(pDp - float2(r1, 0.0)) +
          bg(pDp + float2(0.0, r1)) + bg(pDp - float2(0.0, r1))) * 0.11;
    c += (bg(pDp + float2(r2, r2)) + bg(pDp + float2(-r2, r2)) +
          bg(pDp + float2(r2, -r2)) + bg(pDp + float2(-r2, -r2))) * 0.07;
    float luma = dot(c, float3(0.299, 0.587, 0.114));
    return clamp(mix(float3(luma), c, mix(1.24, 1.32, dark)), 0.0, 1.0);
}

half4 main(float2 xy) {
    float dens = bounds.z;
    float bleed = bounds.w / dens;
    float2 layerDp = bounds.xy / dens;
    float2 p = xy / dens;

    float2 traySize = layerDp - float2(bleed * 2.0);
    float2 trayHalf = traySize * 0.5;
    float2 trayCenter = layerDp * 0.5;
    float2 q = p - trayCenter;
    float trayR = trayHalf.x;
    float d = sdRoundBox(q, trayHalf, trayR);

    float3 backdrop = bg(p);

    // Wide, soft floating ambient shadow outside the glass capsule.
    float shadowD = sdRoundBox(q - float2(0.0, 3.5), trayHalf, trayR);
    float dropShadow = (1.0 - smoothstep(-1.0, 16.0, shadowD)) * mix(0.11, 0.34, dark);
    float3 outside = backdrop * (1.0 - dropShadow);
    if (d > 1.2) return half4(outside, 1.0);

    float2 n = normalAt(q, trayHalf, trayR);
    float depth = max(-d, 0.0);

    // Spherical meniscus bevel refraction around the perimeter of the outer glass dock.
    float rimW = 13.0;
    float u = 1.0 - clamp(depth / rimW, 0.0, 1.0);
    float slope = u * u * (1.0 + 0.45 * u);
    float2 refractedP = p - n * (15.0 * slope);
    float3 glass = frostedBg(refractedP, 10.0);

    // Clean material body: airy crystal in Light mode, smoky sapphire-crystal in Dark mode.
    float topGrad = clamp(1.0 - (p.y - bleed) / max(traySize.y, 1.0), 0.0, 1.0);
    if (dark > 0.5) {
        glass = mix(glass, float3(0.88, 0.94, 1.0), 0.085 + 0.045 * topGrad);
        glass += float3(0.025, 0.032, 0.042);
    } else {
        glass = mix(glass, float3(1.0), 0.36 + 0.08 * topGrad);
    }

    // Subtle glass thickness shading right behind the outer specular bevel.
    float innerRimShadow = 1.0 - smoothstep(0.0, 3.2, abs(depth - 2.6));
    glass *= 1.0 - innerRimShadow * mix(0.035, 0.11, dark);

    // Dual-opposing diagonal Fresnel specular rim (signature iOS 26/27 bevel light).
    float2 lightDir = normalize(float2(-0.56, -0.83));
    float primaryArc = pow(max(dot(n, lightDir), 0.0), 2.4);
    float secondaryArc = pow(max(dot(n, -lightDir), 0.0), 3.4);
    float rimLine = 1.0 - smoothstep(0.0, 1.35, abs(depth - 0.85));
    float rimStrength = mix(0.18, 0.14, dark) + primaryArc * mix(0.76, 0.52, dark) + secondaryArc * mix(0.46, 0.32, dark);
    glass = mix(glass, float3(1.0), clamp(rimLine * rimStrength + slope * mix(0.06, 0.045, dark), 0.0, 0.95));

    // Calm resting selection pill (clean & translucent; smoothly hands off to Pass 2 lens on touch).
    float restAlpha = 1.0 - smoothstep(0.05, 0.45, pill.z);
    if (restAlpha > 0.001) {
        float2 pillHalf = float2(trayHalf.x - 6.5, pill.y / (2.0 * dens));
        float2 pq = p - float2(trayCenter.x, pill.x / dens);
        float pillR = min(pillHalf.x, pillHalf.y);
        float pd = sdRoundBox(pq, pillHalf, pillR);
        float pMask = (1.0 - smoothstep(-0.5, 0.5, pd)) * restAlpha;
        if (pMask > 0.001) {
            float2 pn = normalAt(pq, pillHalf, pillR);
            float pDepth = max(-pd, 0.0);
            float pTop = pow(max(dot(pn, lightDir), 0.0), 2.2);
            float pBot = pow(max(dot(pn, -lightDir), 0.0), 3.2);
            float pRim = 1.0 - smoothstep(0.0, 1.25, abs(pDepth - 0.75));
            float3 restMat;
            if (dark > 0.5) {
                restMat = mix(glass, float3(0.92, 0.96, 1.0), 0.14);
                restMat = mix(restMat, float3(1.0), pRim * (0.10 + 0.34 * pTop + 0.16 * pBot));
            } else {
                // Clean luminous mist-white capsule (no muddy dark gray tint).
                restMat = mix(glass, float3(0.96, 0.98, 1.0), 0.58);
                restMat *= 1.0 - 0.025 * smoothstep(0.0, 6.0, pDepth);
                restMat = mix(restMat, float3(1.0), pRim * (0.42 + 0.50 * pTop + 0.24 * pBot));
            }
            glass = mix(glass, restMat, pMask);
        } else if (pd > 0.0 && pd < 7.0) {
            float pShade = (1.0 - smoothstep(0.0, 7.0, pd)) * restAlpha * mix(0.055, 0.12, dark);
            glass *= 1.0 - pShade;
        }
    }

    float mask = 1.0 - smoothstep(-0.5, 0.5, d);
    return half4(clamp(mix(outside, glass, mask), 0.0, 1.0), 1.0);
}
"""

// Pass 1b: Matching detached circular Liquid Glass orb for Settings (iOS 26/27 split-orb grammar).
private const val DETACHED_ORB_SHADER = """
uniform shader wallpaper;
uniform float2 origin;
uniform float4 bounds; // (layerW, layerH, density, bleedPx)
uniform float pressLift;
uniform float dark;

float3 bg(float2 pDp) {
    return float3(wallpaper.eval(origin + pDp * bounds.z).rgb);
}

float3 frostedBg(float2 pDp, float blurDp) {
    float3 c = bg(pDp) * 0.28;
    float r1 = blurDp;
    float r2 = blurDp * 0.707;
    c += (bg(pDp + float2(r1, 0.0)) + bg(pDp - float2(r1, 0.0)) +
          bg(pDp + float2(0.0, r1)) + bg(pDp - float2(0.0, r1))) * 0.11;
    c += (bg(pDp + float2(r2, r2)) + bg(pDp + float2(-r2, r2)) +
          bg(pDp + float2(r2, -r2)) + bg(pDp + float2(-r2, -r2))) * 0.07;
    float luma = dot(c, float3(0.299, 0.587, 0.114));
    return clamp(mix(float3(luma), c, mix(1.24, 1.32, dark)), 0.0, 1.0);
}

half4 main(float2 xy) {
    float dens = bounds.z;
    float bleed = bounds.w / dens;
    float2 layerDp = bounds.xy / dens;
    float2 p = xy / dens;
    float2 center = layerDp * 0.5;
    float baseR = (min(layerDp.x, layerDp.y) - bleed * 2.0) * 0.5;
    float r = baseR + pressLift * 4.0;
    float2 q = p - center;
    float dist = length(q);
    float d = dist - r;

    float3 backdrop = bg(p);
    float shadowD = length(q - float2(0.0, 3.0 + pressLift * 2.0)) - r;
    float dropShadow = (1.0 - smoothstep(-1.0, 14.0 + pressLift * 4.0, shadowD)) * mix(0.11 + pressLift * 0.07, 0.34 + pressLift * 0.12, dark);
    float3 outside = backdrop * (1.0 - dropShadow);
    if (d > 1.2) return half4(outside, 1.0);

    float2 n = dist > 0.001 ? q / dist : float2(0.0, -1.0);
    float depth = max(-d, 0.0);
    float u = 1.0 - clamp(depth / 12.0, 0.0, 1.0);
    float slope = u * u * (1.0 + 0.45 * u);
    float3 glass = frostedBg(p - n * ((14.0 + pressLift * 8.0) * slope), 9.0 - pressLift * 3.0);

    if (dark > 0.5) {
        glass = mix(glass, float3(0.88, 0.94, 1.0), 0.095 + pressLift * 0.05);
        glass += float3(0.025, 0.032, 0.042);
    } else {
        glass = mix(glass, float3(1.0), 0.38 + pressLift * 0.06);
    }

    float2 lightDir = normalize(float2(-0.56, -0.83));
    float primaryArc = pow(max(dot(n, lightDir), 0.0), 2.4);
    float secondaryArc = pow(max(dot(n, -lightDir), 0.0), 3.4);
    float rimLine = 1.0 - smoothstep(0.0, 1.35, abs(depth - 0.85));
    float rimStrength = mix(0.20, 0.16, dark) + primaryArc * mix(0.80, 0.56, dark) + secondaryArc * mix(0.48, 0.34, dark);
    glass = mix(glass, float3(1.0), clamp(rimLine * rimStrength + pressLift * 0.08, 0.0, 0.96));

    float mask = 1.0 - smoothstep(-0.5, 0.5, d);
    return half4(clamp(mix(outside, glass, mask), 0.0, 1.0), 1.0);
}
"""

// Pass 2 (API 33+ RenderEffect): Composite refractive Liquid Glass droplet lens
// floating OVER the real rendered tray, icons, and Chinese labels.
// Center stays crystal-clear with gentle convex magnification; curved meniscus rim
// bends the real icons/text/edges via Snell SDF refraction with delicate RGB dispersion.
private const val LENS_OVER_CONTENT_SHADER = """
uniform shader content;
uniform float3 layer;    // (layerW, layerH, density)
uniform float4 lensGeom; // (centerX_px, centerY_px, baseW_px, baseH_px)
uniform float3 motion;   // (lift, stretch, tilt)
uniform float dark;

float2 normalAt(float2 p, float2 halfSize, float radius) {
    float2 d = abs(p) - halfSize + radius;
    float2 corner = max(d, float2(0.0));
    if (dot(corner, corner) > 0.0001) return normalize(corner) * sign(p);
    return d.x > d.y ? float2(sign(p.x), 0.0) : float2(0.0, sign(p.y));
}

float sdRoundBox(float2 p, float2 halfSize, float radius) {
    float2 d = abs(p) - halfSize + radius;
    return length(max(d, float2(0.0))) + min(max(d.x, d.y), 0.0) - radius;
}

float3 sampleContent(float2 pDp) {
    float2 px = clamp(pDp * layer.z, float2(0.5), layer.xy - float2(0.5));
    return float3(content.eval(px).rgb);
}

half4 main(float2 xy) {
    float dens = layer.z;
    float2 p = xy / dens;
    float lift = motion.x;
    float flow = motion.y;
    float tilt = motion.z;
    float speed = abs(flow);

    float2 center = float2(lensGeom.x / dens + tilt * lift * 3.0, lensGeom.y / dens);
    float2 halfSize = float2(
        lensGeom.z / (2.0 * dens) + lift * 9.5 - speed * 3.5,
        lensGeom.w / (2.0 * dens) + lift * 8.5 + speed * 14.0
    );

    float2 q = p - center;
    // Hydrodynamic droplet morph: leading edge swells while trailing wall narrows.
    float along = clamp(q.y / max(halfSize.y, 1.0), -1.0, 1.0);
    float2 qw = float2(
        q.x * (1.0 - 0.105 * flow * along + 0.095 * speed * (1.0 - along * along)),
        q.y
    );
    float radius = min(halfSize.x, halfSize.y);
    float d = sdRoundBox(qw, halfSize, radius);

    float3 base = sampleContent(p);
    if (d > 18.0) return half4(base, 1.0);

    // Elevated droplet drop shadow cast smoothly onto the tray and icons underneath.
    float shadowD = sdRoundBox(qw - float2(tilt * lift * 1.5, 4.0 * lift), halfSize, radius);
    float drop = (1.0 - smoothstep(-1.5, 16.0, shadowD)) * lift * mix(0.18, 0.38, dark);
    float3 shadowedBase = base * (1.0 - drop);

    float mask = 1.0 - smoothstep(-0.55, 0.55, d);
    if (mask <= 0.001) return half4(shadowedBase, 1.0);

    float2 n = normalAt(qw, halfSize, radius);
    float depth = max(-d, 0.0);

    // Physical curved meniscus rim (0..15dp) + crystal-clear convex center.
    float rimWidth = 15.0;
    float u = 1.0 - clamp(depth / rimWidth, 0.0, 1.0);
    // Steep dome derivative near outer lip, zero distortion in the center.
    float rimBend = (17.5 * u * u * u + 3.2 * u) * lift;
    float2 convexMag = q * (0.072 * lift);
    float2 refracted = p - convexMag - n * rimBend;

    float3 glass = sampleContent(refracted);
    // Authentic chromatic dispersion along the thick glass lip over real icons & tray edges.
    if (u > 0.03) {
        float2 disp = n * (1.65 * u * u * lift);
        glass.r = sampleContent(refracted - disp).r;
        glass.b = sampleContent(refracted + disp).b;
    }

    // Optical vibrancy boost inside the liquid crystal bubble.
    float luma = dot(glass, float3(0.299, 0.587, 0.114));
    glass = clamp(mix(float3(luma), glass, 1.0 + 0.18 * lift), 0.0, 1.0);

    // Dynamic lighting angle following finger X tilt and swipe velocity.
    float2 lightDir = normalize(float2(-0.56 + tilt * 0.85, -0.83 + flow * 0.42));
    float frontArc = pow(max(dot(n, lightDir), 0.0), 2.8);
    float backArc = pow(max(dot(n, -lightDir), 0.0), 3.6);
    float glint = pow(abs(dot(n, lightDir)), 5.0);

    // Delicate inner glass wall thickness band (subtle in Light mode so it stays clean).
    float wallSeam = 1.0 - smoothstep(0.0, 2.2, abs(depth - 2.4));
    glass *= 1.0 - wallSeam * lift * mix(0.08, 0.18, dark);

    // Focused internal caustic ring + crystal cool sheen along curved bezel.
    float caustic = (1.0 - smoothstep(0.0, 5.2, abs(depth - 5.0))) * (0.35 * backArc + 0.65 * glint);
    glass = mix(glass, float3(0.86, 0.96, 1.0), lift * (u * u * mix(0.08, 0.14, dark) + caustic * mix(0.26, 0.42, dark)));

    // Crisp dual-opposing Fresnel specular highlight on the glass rim.
    float rim = 1.0 - smoothstep(0.10, 1.45, abs(depth - 0.95));
    float rimAlpha = lift * rim * (mix(0.32, 0.24, dark) + frontArc * 0.68 + backArc * 0.42);
    glass = mix(glass, float3(1.0), clamp(rimAlpha, 0.0, 0.98));

    // Gentle crystal illumination lift inside the droplet.
    glass += mix(float3(0.025, 0.030, 0.036), float3(0.045, 0.052, 0.065), dark) * lift;

    // Seamless blend into the lifted droplet as lift rises from 0 to 1.
    float3 material = mix(base, glass, smoothstep(0.0, 0.45, lift));
    return half4(clamp(mix(shadowedBase, material, mask), 0.0, 1.0), 1.0);
}
"""
