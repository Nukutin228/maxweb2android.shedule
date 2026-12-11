package com.example.widget

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Generates a pure achromatic (zero blue tint) optical Liquid Glass backdrop bitmap for AppWidgets:
 * - Signed Distance Field (SDF) rounded-rectangle convex lens profile
 * - Translucent neutral smoked crystal body so the real home-screen wallpaper shines directly through
 * - Thick curved glass meniscus bevel with inner optical caustic glow + concave inner depth shadow
 * - Dual-angle Fresnel specular white/silver outer rim strongest on top-left & bottom-right curves
 */
object WidgetGlassRenderer {

    fun createBackdropBitmap(
        widthDp: Int,
        heightDp: Int,
        cornerRadiusDp: Float = 20f
    ): Bitmap {
        val safeW = widthDp.coerceIn(140, 420)
        val safeH = heightDp.coerceIn(72, 420)
        // Balanced virtual resolution: crisp rounded bevel while staying well under RemoteViews Binder cap
        val scale = 1.25f
        val pxW = (safeW * scale).toInt().coerceIn(210, 460)
        val pxH = (safeH * scale).toInt().coerceIn(108, 420)
        val radiusPx = (cornerRadiusDp * scale).coerceAtMost(min(pxW, pxH) * 0.46f)

        val halfW = pxW * 0.5f - 1.5f
        val halfH = pxH * 0.5f - 1.5f
        val innerHalfW = max(1f, halfW - radiusPx)
        val innerHalfH = max(1f, halfH - radiusPx)
        val cx = pxW * 0.5f
        val cy = pxH * 0.5f
        val bevelThickness = (13f * scale).coerceAtMost(min(pxW, pxH) * 0.24f)

        val pixels = IntArray(pxW * pxH)

        // Two diagonal studio specular lights (top-left primary + bottom-right counter reflection)
        val l1x = -0.72f
        val l1y = -0.69f
        val l2x = 0.70f
        val l2y = 0.71f

        for (y in 0 until pxH) {
            val py = y + 0.5f - cy
            val ay = abs(py)
            val qy = ay - innerHalfH
            val rowOffset = y * pxW
            val nyNorm = y.toFloat() / pxH.toFloat()

            for (x in 0 until pxW) {
                val px = x + 0.5f - cx
                val ax = abs(px)
                val qx = ax - innerHalfW

                // Exact rounded-rectangle SDF (negative inside, positive outside)
                val ox = if (qx > 0f) qx else 0f
                val oy = if (qy > 0f) qy else 0f
                val outsideDist = if (ox > 0f || oy > 0f) sqrt(ox * ox + oy * oy) else 0f
                val insideDist = min(max(qx, qy), 0f)
                val sdf = outsideDist + insideDist - radiusPx

                // Anti-aliased outer silhouette mask
                if (sdf > 1.2f) {
                    pixels[rowOffset + x] = Color.TRANSPARENT
                    continue
                }
                val edgeAlphaMask = smoothstep(1.2f, -0.8f, sdf)
                val distFromEdge = max(0f, -sdf)

                // Pure neutral translucent smoked glass core (R == G == B, zero blue tint)
                // Slight vertical studio light falloff so glass reads as 3D even over uniform wallpaper
                val topSheen = (1f - nyNorm).coerceIn(0f, 1f).pow(2.4f) * 0.11f
                var lum = 20f + topSheen * 195f // neutral charcoal-silver
                var alpha = 0.42f + topSheen * 0.14f

                if (distFromEdge < bevelThickness) {
                    // Compute exact outward normal of rounded-rect SDF
                    var nx: Float
                    var ny: Float
                    if (ox > 0f || oy > 0f) {
                        val inv = 1f / max(0.0001f, outsideDist)
                        nx = (if (px >= 0f) ox else -ox) * inv
                        ny = (if (py >= 0f) oy else -oy) * inv
                    } else if (qx > qy) {
                        nx = if (px >= 0f) 1f else -1f
                        ny = 0f
                    } else {
                        nx = 0f
                        ny = if (py >= 0f) 1f else -1f
                    }

                    // Normalized position across curved glass bevel: 0 at outer edge -> 1 at flat interior
                    val t = (distFromEdge / bevelThickness).coerceIn(0f, 1f)
                    // Convex liquid-glass meniscus slope intensity (steep near outer edge)
                    val bevelCurve = (1f - t).pow(1.9f)

                    // Directional Fresnel light catch along rounded corners
                    val spec1 = max(0f, nx * l1x + ny * l1y)
                    val spec2 = max(0f, nx * l2x + ny * l2y)
                    val directionalFresnel = (spec1.pow(1.7f) * 0.92f + spec2.pow(2.1f) * 0.62f + 0.22f)
                        .coerceIn(0f, 1.25f)

                    // 1) Razor-sharp outer specular glass rim (0..2.2px)
                    val outerRim = smoothstep(2.4f, 0f, distFromEdge)
                    // 2) Secondary internal caustic ring bent inside curved glass wall (~3..7px)
                    val causticRing = smoothstep(0.08f, 0.26f, t) * smoothstep(0.62f, 0.28f, t)
                    // 3) Subtle concave optical shadow where bevel meets flat crystal face (~55%..95%)
                    val innerDepthShadow = smoothstep(0.45f, 0.72f, t) * smoothstep(1.0f, 0.74f, t)

                    // Blend pure neutral crystal white highlights & subtle dark meniscus shadow
                    val rimBoost = outerRim * (0.48f + 0.52f * directionalFresnel)
                    val causticBoost = causticRing * (0.14f + 0.22f * directionalFresnel)
                    val bevelGlassBody = bevelCurve * 0.14f

                    val totalHighlight = (rimBoost + causticBoost + bevelGlassBody).coerceIn(0f, 1f)
                    lum = lum * (1f - totalHighlight) + 252f * totalHighlight
                    lum = (lum - innerDepthShadow * 14f).coerceIn(8f, 255f)

                    alpha = (alpha + rimBoost * 0.50f + causticBoost * 0.20f + innerDepthShadow * 0.08f)
                        .coerceIn(0f, 0.94f)
                }

                val finalAlpha = (alpha * edgeAlphaMask * 255f).toInt().coerceIn(0, 255)
                val v = lum.toInt().coerceIn(0, 255)
                pixels[rowOffset + x] = Color.argb(finalAlpha, v, v, v)
            }
        }

        val bitmap = Bitmap.createBitmap(pxW, pxH, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(pixels, 0, pxW, 0, 0, pxW, pxH)
        return bitmap
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}
