package com.startips.xmusic.ui.car

import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RadialGradient
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb

// The car background consists exclusively of these smooth fields. Both the
// screen and the rail sample them directly, without a screen-sized bitmap.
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

internal interface RailGlass {
  fun draw(scope: DrawScope, origin: Offset, centerY: Float, height: Float, frame: RailFrame)
}

internal fun createRailGlass(backdrop: CarBackdrop): RailGlass? {
  if (Build.VERSION.SDK_INT < 33) return null
  return try {
    RefractiveRail(backdrop)
  } catch (e: RuntimeException) {
    Log.w("CarGlass", "Cannot initialize rail shader, using canvas", e)
    null
  }
}

@RequiresApi(33)
private class RefractiveRail(backdrop: CarBackdrop) : RailGlass {
  private val shader = RuntimeShader(RAIL_SHADER).apply {
    setInputShader("wallpaper", backdrop.sampler())
    setFloatUniform("dark", if (backdrop.dark) 1f else 0f)
  }
  private val paint = Paint(Paint.ANTI_ALIAS_FLAG).also { it.shader = shader }

  override fun draw(scope: DrawScope, origin: Offset, centerY: Float, height: Float, frame: RailFrame) = with(scope) {
    shader.setFloatUniform("origin", origin.x, origin.y)
    shader.setFloatUniform("bounds", size.width, size.height, density)
    shader.setFloatUniform("lens", centerY, height, frame.lift, frame.stretch)
    shader.setFloatUniform("tilt", frame.light)
    val margin = 10f * density
    drawIntoCanvas {
      it.nativeCanvas.drawRect(-margin, -margin, size.width + margin, size.height + margin, paint)
    }
  }
}

// Coordinates below are in dp. Only the lens rim uses three displaced samples.
// Text and glyphs are composited separately, above the entire optical layer.
private const val RAIL_SHADER = """
uniform shader wallpaper;
uniform float2 origin;
uniform float3 bounds;
uniform float4 lens;
uniform float dark;
uniform float tilt;

float2 normalAt(float2 p, float2 halfSize, float radius) {
    float2 d = abs(p) - halfSize + radius;
    float2 corner = max(d, float2(0.0));
    if (dot(corner, corner) > 0.0001) return normalize(corner) * sign(p);
    return d.x > d.y ? float2(sign(p.x), 0.0) : float2(0.0, sign(p.y));
}
float distanceToEdge(float2 p, float2 halfSize, float radius) {
    float2 d = abs(p) - halfSize + radius;
    return length(max(d, float2(0.0))) + min(max(d.x, d.y), 0.0) - radius;
}
float3 backgroundAt(float2 p) {
    return float3(wallpaper.eval(origin + p * bounds.z).rgb);
}
float3 tray(float2 p) {
    float2 halfSize = bounds.xy / (2.0 * bounds.z);
    float2 q = p - halfSize;
    float d = distanceToEdge(q, halfSize, 52.0);
    float2 n = normalAt(q, halfSize, 52.0);
    float bend = 1.0 - smoothstep(0.0, 9.0, -d);
    float3 base = backgroundAt(p);
    float3 glass = backgroundAt(p - 24.0 * n * bend * bend);
    glass = mix(glass, float3(1.0), mix(0.24, 0.078, dark) + 0.04 * (1.0 - p.y / (2.0 * halfSize.y)));
    float shine = abs(dot(n, float2(-0.52, -0.854)));
    float rim = 1.0 - smoothstep(0.0, 1.2, abs(d + 0.68));
    glass = mix(glass, float3(1.0), rim * (0.09 + 0.60 * shine * shine) + bend * 0.04);
    glass *= 1.0 - 0.095 * smoothstep(0.0, 2.0, -d) * bend;
    float shade = 1.0 - smoothstep(0.0, 9.0, d);
    return mix(base * (1.0 - 0.095 * shade), glass, 1.0 - smoothstep(-0.45, 0.45, d));
}

half4 main(float2 xy) {
    float2 p = xy / bounds.z;
    float3 base = tray(p);
    float lift = lens.z;
    float flow = lens.w;
    float speed = abs(flow);
    float2 q = p - float2(bounds.x / (2.0 * bounds.z) + tilt * lift * 2.7, lens.x / bounds.z);
    float2 halfSize = float2(46.0 + lift * 14.0 - speed * 4.5, lens.y / (2.0 * bounds.z) + lift * 10.0 + speed * 15.0);
    // The leading edge swells. The trailing wall narrows and catches up.
    float along = clamp(q.y / halfSize.y, -1.0, 1.0);
    q.x *= 1.0 - 0.11 * flow * along + 0.11 * speed * (1.0 - along * along);
    float radius = min(halfSize.x, halfSize.y) * 0.96;
    float d = distanceToEdge(q, halfSize, radius);
    if (d > 13.0) return half4(base, 1.0);
    float mask = 1.0 - smoothstep(-0.5, 0.5, d);
    float3 frost = mix(base, mix(float3(0.12,0.21,0.33),float3(0.86,0.91,0.98),dark), mix(0.125,0.204,dark));
    if (lift < 0.001) return half4(mix(base, frost, mask), 1.0);
    float2 n = normalAt(q, halfSize, radius);
    float shadow = 1.0 - smoothstep(-1.0, 12.0, d - 3.0 * n.y);
    base *= 1.0 - lift * shadow * 0.25;
    float depth = max(-d, 0.0);
    float bead = 1.0 - smoothstep(0.0, 14.0, depth);
    float2 refracted = p - 0.085 * q - n * (20.0 * bead * bead + 2.0);
    float3 glass = tray(refracted);
    if (bead > 0.02) {
        float2 fringe = n * 1.15 * bead;
        glass.r = tray(refracted - fringe).r;
        glass.b = tray(refracted + fringe).b;
    }
    float2 lightDir = normalize(float2(-0.62 + tilt * 0.9, -0.86 + flow * 0.45));
    float shine = abs(dot(n, lightDir));
    float glint = pow(shine, 5.0);
    float rim = 1.0 - smoothstep(0.12, 1.48, abs(depth - 1.05));
    float seam = 1.0 - smoothstep(0.0, 2.2, abs(depth - 2.7));
    float caustic = (1.0 - smoothstep(0.0, 5.5, abs(depth - 5.3))) * glint;
    glass *= 1.0 - (0.17 + 0.12 * (1.0 - dark)) * seam;
    glass = mix(glass, float3(0.82,0.95,1.0), bead * 0.14 + caustic * 0.42);
    glass = mix(glass, float3(1.0), rim * (0.38 + 0.61 * glint));
    glass += float3(0.045,0.052,0.065) * dark;
    float3 material = mix(frost, glass, smoothstep(0.0, 0.92, lift));
    return half4(clamp(mix(base, material, mask), 0.0, 1.0), 1.0);
}
"""
