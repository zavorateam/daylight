package com.example.feature.worldclock

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.example.R
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * High-performance equirectangular Earth renderer (NASA Blue Marble daylight relief,
 * NASA Black Marble night city lights, NOAA ETOPO 2022 v1 60s Ice Surface heightmap
 * and derived below-sea-level mask).
 *
 * Optimization techniques:
 * - Half-res 512×256 L2-cache-friendly mipmap for silky-smooth interactive dragging
 * - Full 1024×512 bilinear + bump-mapped normals + ocean sunglint when idle
 * - Pre-baked warm night city lights (zero per-frame ocean-floor filtering)
 * - Fast rational/polynomial trig & bell-curve approximations (zero libm pow/exp/asin/atan2)
 * - Cached per-resolution edge/rim geometry LUT
 */
class GlobeTextureData(
    val width: Int,
    val height: Int,
    private val dayPixels: IntArray,
    private val nightLightPixels: IntArray,
    private val waterMask: FloatArray,
    private val bumpGradU: FloatArray,
    private val bumpGradV: FloatArray,
    private val elevation: FloatArray = FloatArray(width * height)
) {
    /** Raw ARGB day texture pixels (equirectangular, width × height). */
    fun getDayPixels(): IntArray = dayPixels

    /** Raw ARGB pre-baked warm golden night city-light pixels (equirectangular, width × height). */
    fun getNightLightPixels(): IntArray = nightLightPixels

    /**
     * Bilinearly samples the relief-enhanced topographic height [0..1] at equirectangular UV.
     * Oceans return 0.0 so the horizon silhouette curves cleanly around continents & mountain ranges.
     */
    fun sampleElevationUv(u: Float, v: Float): Float {
        val wu = ((u % 1f) + 1f) % 1f
        val x = wu * width
        val y = v.coerceIn(0f, 1f) * (height - 1)
        val x0 = x.toInt().coerceIn(0, width - 1)
        val x1 = (x0 + 1) % width
        val y0 = y.toInt().coerceIn(0, height - 1)
        val y1 = (y0 + 1).coerceAtMost(height - 1)
        val fx = x - x0
        val fy = y - y0

        val i00 = y0 * width + x0
        val i10 = y0 * width + x1
        val i01 = y1 * width + x0
        val i11 = y1 * width + x1

        val eTop = elevation[i00] * (1f - fx) + elevation[i10] * fx
        val eBot = elevation[i01] * (1f - fx) + elevation[i11] * fx
        val e = eTop * (1f - fy) + eBot * fy

        val wTop = waterMask[i00] * (1f - fx) + waterMask[i10] * fx
        val wBot = waterMask[i01] * (1f - fx) + waterMask[i11] * fx
        val w = wTop * (1f - fy) + wBot * fy

        // Keep oceans flat at base radius; let land & mountains sculpt the silhouette
        return (e * (1f - w * 0.96f)).coerceIn(0f, 1f)
    }

    /** Samples displaced elevation from geographic coordinates (degrees). */
    fun sampleElevationLatLon(latDeg: Double, lonDeg: Double): Float {
        val u = ((lonDeg / 360.0) + 0.5).toFloat()
        val v = (0.5 - latDeg / 180.0).toFloat()
        return sampleElevationUv(u, v)
    }

    /** Samples displaced elevation from a unit sphere vector (x=cos*sin, y=sin, z=cos*cos). */
    fun sampleElevationVec(vx: Float, vy: Float, vz: Float): Float {
        val lat = kotlin.math.asin(vy.coerceIn(-1f, 1f).toDouble())
        val lon = kotlin.math.atan2(vx.toDouble(), vz.toDouble())
        val u = (lon / (2.0 * PI) + 0.5).toFloat()
        val v = (0.5 - lat / PI).toFloat()
        return sampleElevationUv(u, v)
    }

    /**
     * Builds an RGBA byte buffer packing:
     * - R: 3×3 Sobel East terrain slope gradient (0.5 = flat, generously scaled)
     * - G: 3×3 Sobel South terrain slope gradient (0.5 = flat)
     * - B: Normalized ETOPO topographic height [0..1] for PBR cavity AO & micro self-shadowing
     * - A: Ocean water mask (0 = land, 1 = water)
     */
    fun buildNormalWaterBytes(): ByteArray {
        val total = width * height
        val out = ByteArray(total * 4)
        for (i in 0 until total) {
            val base = i * 4
            val gu = (bumpGradU[i] * 14.0f).coerceIn(-1f, 1f)
            val gv = (bumpGradV[i] * 14.0f).coerceIn(-1f, 1f)
            val el = elevation[i].coerceIn(0f, 1f)
            val w = waterMask[i].coerceIn(0f, 1f)
            out[base] = ((gu * 0.5f + 0.5f) * 255f).toInt().coerceIn(0, 255).toByte()
            out[base + 1] = ((gv * 0.5f + 0.5f) * 255f).toInt().coerceIn(0, 255).toByte()
            out[base + 2] = (el * 255f).toInt().coerceIn(0, 255).toByte()
            out[base + 3] = (w * 255f).toInt().coerceIn(0, 255).toByte()
        }
        return out
    }

    /** Packs ARGB IntArray into tightly packed RGB bytes (GL_RGB, 3 bytes/pixel) for fast upload. */
    fun packRgbBytes(argb: IntArray): ByteArray {
        val out = ByteArray(argb.size * 3)
        for (i in argb.indices) {
            val c = argb[i]
            val b = i * 3
            out[b] = ((c ushr 16) and 0xFF).toByte()
            out[b + 1] = ((c ushr 8) and 0xFF).toByte()
            out[b + 2] = (c and 0xFF).toByte()
        }
        return out
    }

    // Half-resolution mipmap (512×256) for fast fallback rendering
    private val mipW: Int = (width / 2).coerceAtLeast(1)
    private val mipH: Int = (height / 2).coerceAtLeast(1)
    private val dayMip: IntArray
    private val nightMip: IntArray
    private val waterMip: ByteArray // 0..255

    init {
        val mipTotal = mipW * mipH
        dayMip = IntArray(mipTotal)
        nightMip = IntArray(mipTotal)
        waterMip = ByteArray(mipTotal)
        for (my in 0 until mipH) {
            val sy = (my * 2).coerceAtMost(height - 1)
            val sRow = sy * width
            val dRow = my * mipW
            for (mx in 0 until mipW) {
                val sx = (mx * 2).coerceAtMost(width - 1)
                val idx = sRow + sx
                dayMip[dRow + mx] = dayPixels[idx]
                nightMip[dRow + mx] = nightLightPixels[idx]
                waterMip[dRow + mx] = (waterMask[idx] * 255f).toInt().coerceIn(0, 255).toByte()
            }
        }
    }

    fun renderGlobePixels(
        outPixels: IntArray,
        renderSize: Int,
        rotX: Float,
        rotY: Float,
        zoom: Float,
        sunX: Double,
        sunY: Double,
        sunZ: Double,
        isDarkTheme: Boolean,
        fastMode: Boolean = false
    ) {
        if (fastMode) {
            renderFast(outPixels, renderSize, rotX, rotY, zoom, sunX, sunY, sunZ, isDarkTheme)
        } else {
            renderHighQuality(outPixels, renderSize, rotX, rotY, zoom, sunX, sunY, sunZ, isDarkTheme)
        }
    }

    /** Ultra-fast drag/pinch/scrub pass: L2-hot 512×256 nearest-neighbor + zero pow/exp/libm trig. */
    private fun renderFast(
        outPixels: IntArray,
        renderSize: Int,
        rotX: Float,
        rotY: Float,
        zoom: Float,
        sunX: Double,
        sunY: Double,
        sunZ: Double,
        isDarkTheme: Boolean
    ) {
        val w = mipW
        val hMax = mipH - 1
        val wF = w.toFloat()
        val hMaxF = hMax.toFloat()
        val invTwoPi = (1.0 / (2.0 * PI)).toFloat()
        val invPi = (1.0 / PI).toFloat()

        val half = renderSize * 0.5f
        val viewportR = renderSize * 0.488f
        val sphereR = renderSize * 0.46f * zoom
        val invSphereR = 1f / sphereR
        val viewportR2 = viewportR * viewportR
        val clipBySphere = zoom <= 1.06f

        val cy = cos(rotY.toDouble()).toFloat()
        val sy = sin(rotY.toDouble()).toFloat()
        val cx = cos(rotX.toDouble()).toFloat()
        val sx = sin(rotX.toDouble()).toFloat()

        val sxSun = sunX.toFloat()
        val sySun = sunY.toFloat()
        val szSun = sunZ.toFloat()

        for (pyIdx in 0 until renderSize) {
            val dyScreen = (pyIdx + 0.5f) - half
            val pySphere = -dyScreen * invSphereR
            val dy2 = dyScreen * dyScreen
            val py2 = pySphere * pySphere
            val rowOffset = pyIdx * renderSize
            val pyCx = pySphere * cx
            val pySx = -pySphere * sx

            for (pxIdx in 0 until renderSize) {
                val dxScreen = (pxIdx + 0.5f) - half
                val distVp2 = dxScreen * dxScreen + dy2
                if (distVp2 > viewportR2) {
                    outPixels[rowOffset + pxIdx] = 0
                    continue
                }
                val pxSphere = dxScreen * invSphereR
                val d2 = pxSphere * pxSphere + py2
                if (d2 > 1.0f) {
                    outPixels[rowOffset + pxIdx] = 0
                    continue
                }

                val nz = sqrt(max(0f, 1f - d2))
                val ey = pyCx + nz * sx
                val z1 = pySx + nz * cx
                val ex = pxSphere * cy - z1 * sy
                val ez = pxSphere * sy + z1 * cy

                val lat = fastAsin(ey.coerceIn(-1f, 1f))
                val lon = fastAtan2(ex, ez)
                var u = (lon * invTwoPi + 0.5f) * wF
                if (u < 0f) u += wF
                else if (u >= wF) u -= wF
                val v = ((0.5f - lat * invPi) * hMaxF).coerceIn(0f, hMaxF)
                val texIdx = v.toInt() * w + u.toInt()

                val dayC = dayMip[texIdx]
                val dr = ((dayC ushr 16) and 0xFF) * (1.12f / 255f)
                val dg = ((dayC ushr 8) and 0xFF) * (1.10f / 255f)
                val db = (dayC and 0xFF) * (1.16f / 255f) + (waterMip[texIdx].toInt() and 0xFF) * (0.06f / 255f)

                val ndotl = ex * sxSun + ey * sySun + ez * szSun
                val dayMask = smoothstep(-0.14f, 0.22f, ndotl)
                val sunDiff = max(0f, ndotl)

                val tDist = (ndotl + 0.015f) * 12.2f
                val t2 = tDist * tDist
                val twilight = if (t2 < 6.5f) 1f / (1f + t2 + 0.48f * t2 * t2) else 0f

                var nr = 0f
                var ng = 0f
                var nb = 0f
                if (dayMask < 0.90f) {
                    val nc = nightMip[texIdx]
                    if (nc != 0) {
                        nr = ((nc ushr 16) and 0xFF) * (1f / 255f)
                        ng = ((nc ushr 8) and 0xFF) * (1f / 255f)
                        nb = (nc and 0xFF) * (1f / 255f)
                    }
                }

                val om = 1f - nz
                val rimBase = om * om * om
                val rim = rimBase * (0.24f + 0.76f * smoothstep(-0.30f, 0.35f, ndotl))

                val outR: Float
                val outG: Float
                val outB: Float
                if (!isDarkTheme) {
                    val dayLit = 0.58f + 0.58f * sunDiff
                    val shadowR = dr * 0.21f + 0.03f + nr * 0.42f
                    val shadowG = dg * 0.24f + 0.05f + ng * 0.36f
                    val shadowB = db * 0.37f + 0.10f + nb * 0.20f
                    val invD = 1f - dayMask
                    outR = shadowR * invD + (dr * dayLit) * dayMask + twilight * 0.13f + rim * 0.22f
                    outG = shadowG * invD + (dg * dayLit) * dayMask + twilight * 0.06f + rim * 0.42f
                    outB = shadowB * invD + (db * dayLit) * dayMask + twilight * 0.04f + rim * 0.72f
                } else {
                    val nightR = dr * 0.16f + 0.02f + nr * 0.95f
                    val nightG = dg * 0.19f + 0.035f + ng * 0.78f
                    val nightB = db * 0.30f + 0.085f + nb * 0.35f
                    val lm = 0.42f + 0.82f * sunDiff
                    val invD = 1f - dayMask
                    outR = nightR * invD + (dr * lm * 1.06f) * dayMask + twilight * 0.22f + rim * 0.28f
                    outG = nightG * invD + (dg * lm * 1.02f) * dayMask + twilight * 0.10f + rim * 0.56f
                    outB = nightB * invD + (db * lm * 0.98f) * dayMask + twilight * 0.05f + rim * 0.92f
                }

                val edgeAlpha = if (clipBySphere) {
                    ((1.0f - sqrt(d2)) * sphereR * 0.85f).coerceIn(0f, 1f)
                } else {
                    ((viewportR - sqrt(distVp2)) * 0.85f).coerceIn(0f, 1f)
                }

                val ri = (outR * 255f).toInt().coerceIn(0, 255)
                val gi = (outG * 255f).toInt().coerceIn(0, 255)
                val bi = (outB * 255f).toInt().coerceIn(0, 255)
                val ai = (edgeAlpha * 255f).toInt().coerceIn(0, 255)
                outPixels[rowOffset + pxIdx] = (ai shl 24) or (ri shl 16) or (gi shl 8) or bi
            }
        }
    }

    /** Crisp high-quality settled pass: full 1024×512 bilinear + bump-mapped mountain relief + ocean sunglint. */
    private fun renderHighQuality(
        outPixels: IntArray,
        renderSize: Int,
        rotX: Float,
        rotY: Float,
        zoom: Float,
        sunX: Double,
        sunY: Double,
        sunZ: Double,
        isDarkTheme: Boolean
    ) {
        val w = width
        val hMax = height - 1
        val wMax = w - 1
        val wF = w.toFloat()
        val hMaxF = hMax.toFloat()
        val invTwoPi = (1.0 / (2.0 * PI)).toFloat()
        val invPi = (1.0 / PI).toFloat()

        val half = renderSize * 0.5f
        val viewportR = renderSize * 0.488f
        val sphereR = renderSize * 0.46f * zoom
        val invSphereR = 1f / sphereR
        val viewportR2 = viewportR * viewportR
        val clipBySphere = zoom <= 1.06f

        val cy = cos(rotY.toDouble()).toFloat()
        val sy = sin(rotY.toDouble()).toFloat()
        val cx = cos(rotX.toDouble()).toFloat()
        val sx = sin(rotX.toDouble()).toFloat()

        val sxSun = sunX.toFloat()
        val sySun = sunY.toFloat()
        val szSun = sunZ.toFloat()

        val viewEx = -cx * sy
        val viewEy = sx
        val viewEz = cx * cy
        var hx = sxSun + viewEx
        var hy = sySun + viewEy
        var hz = szSun + viewEz
        val hLen = sqrt(hx * hx + hy * hy + hz * hz)
        if (hLen > 1e-5f) {
            hx /= hLen; hy /= hLen; hz /= hLen
        }

        val bumpScale = (4.8f / zoom.coerceAtLeast(1f)).coerceIn(2.2f, 4.8f)

        for (pyIdx in 0 until renderSize) {
            val dyScreen = (pyIdx + 0.5f) - half
            val pySphere = -dyScreen * invSphereR
            val dy2 = dyScreen * dyScreen
            val py2 = pySphere * pySphere
            val rowOffset = pyIdx * renderSize
            val pyCx = pySphere * cx
            val pySx = -pySphere * sx

            for (pxIdx in 0 until renderSize) {
                val dxScreen = (pxIdx + 0.5f) - half
                val distViewport2 = dxScreen * dxScreen + dy2
                if (distViewport2 > viewportR2) {
                    outPixels[rowOffset + pxIdx] = 0
                    continue
                }

                val pxSphere = dxScreen * invSphereR
                val d2 = pxSphere * pxSphere + py2
                if (d2 > 1.0f) {
                    outPixels[rowOffset + pxIdx] = 0
                    continue
                }

                val edgeAlpha = if (clipBySphere) {
                    ((1.0f - sqrt(d2)) * sphereR * 0.85f).coerceIn(0f, 1f)
                } else {
                    ((viewportR - sqrt(distViewport2)) * 0.85f).coerceIn(0f, 1f)
                }

                val nz = sqrt(max(0f, 1f - d2))
                val ey = pyCx + nz * sx
                val z1 = pySx + nz * cx
                val ex = pxSphere * cy - z1 * sy
                val ez = pxSphere * sy + z1 * cy

                val lat = fastAsin(ey.coerceIn(-1f, 1f))
                val lon = fastAtan2(ex, ez)
                var u = (lon * invTwoPi + 0.5f) * wF
                if (u < 0f) u += wF
                else if (u >= wF) u -= wF
                val v = ((0.5f - lat * invPi) * hMaxF).coerceIn(0f, hMaxF)

                val u0 = u.toInt().coerceIn(0, wMax)
                val u1 = if (u0 == wMax) 0 else u0 + 1
                val v0 = v.toInt().coerceIn(0, hMax)
                val v1 = (v0 + 1).coerceAtMost(hMax)
                val fu = u - u0
                val fv = v - v0

                val idx00 = v0 * w + u0
                val idx10 = v0 * w + u1
                val idx01 = v1 * w + u0
                val idx11 = v1 * w + u1

                val dayC = sampleBilinearRgb(dayPixels, idx00, idx10, idx01, idx11, fu, fv)
                val dr = ((dayC ushr 16) and 0xFF) / 255f
                val dg = ((dayC ushr 8) and 0xFF) / 255f
                val db = (dayC and 0xFF) / 255f

                val waterVal = bilinearFloat(waterMask, idx00, idx10, idx01, idx11, fu, fv)
                val landVal = 1f - waterVal

                val gu = bilinearFloat(bumpGradU, idx00, idx10, idx01, idx11, fu, fv)
                val gv = bilinearFloat(bumpGradV, idx00, idx10, idx01, idx11, fu, fv)

                var nbx = ex
                var nby = ey
                var nbz = ez
                val tLen = sqrt(ex * ex + ez * ez)
                if (tLen > 0.04f && landVal > 0.1f && (gu != 0f || gv != 0f)) {
                    val tx = ez / tLen
                    val tz = -ex / tLen
                    val bx = ey * tz
                    val by = ez * tx - ex * tz
                    val bz = -ey * tx
                    val landBump = bumpScale * landVal
                    nbx = ex - landBump * (gu * tx - gv * bx)
                    nby = ey - landBump * (-gv * by)
                    nbz = ez - landBump * (gu * tz - gv * bz)
                    val nbLen = sqrt(nbx * nbx + nby * nby + nbz * nbz)
                    if (nbLen > 1e-5f) {
                        nbx /= nbLen; nby /= nbLen; nbz /= nbLen
                    }
                }

                val ndotl = ex * sxSun + ey * sySun + ez * szSun
                val bumpDot = nbx * sxSun + nby * sySun + nbz * szSun
                val dayMask = smoothstep(-0.14f, 0.22f, ndotl)
                val sunDiffuse = max(0f, bumpDot) * 0.82f + max(0f, ndotl) * 0.18f

                val baseR = (dr * 1.12f).coerceAtMost(1f)
                val baseG = (dg * 1.10f).coerceAtMost(1f)
                val baseB = (db * 1.16f + waterVal * 0.06f).coerceAtMost(1f)

                val nDotH = max(0f, nbx * hx + nby * hy + nbz * hz)
                val spec = if (waterVal > 0.2f && ndotl > -0.02f) {
                    val s2 = nDotH * nDotH
                    val s4 = s2 * s2
                    val s8 = s4 * s4
                    s8 * s8 * s8 * waterVal * smoothstep(-0.02f, 0.22f, ndotl) * 0.55f
                } else 0f

                val tDist = (ndotl + 0.015f) * 12.2f
                val t2 = tDist * tDist
                val twilight = if (t2 < 6.5f) 1f / (1f + t2 + 0.48f * t2 * t2) else 0f

                var nr = 0f
                var ng = 0f
                var nb = 0f
                if (dayMask < 0.92f) {
                    val nightC = sampleBilinearRgb(nightLightPixels, idx00, idx10, idx01, idx11, fu, fv)
                    if (nightC != 0) {
                        nr = ((nightC ushr 16) and 0xFF) / 255f
                        ng = ((nightC ushr 8) and 0xFF) / 255f
                        nb = (nightC and 0xFF) / 255f
                    }
                }

                val om = 1f - nz
                val rimBase = om * om * om
                val rim = rimBase * (0.24f + 0.76f * smoothstep(-0.30f, 0.35f, ndotl))
                val reliefFactor = 0.78f + 0.45f * bumpDot.coerceIn(-0.4f, 1.0f)

                val outR: Float
                val outG: Float
                val outB: Float
                val invD = 1f - dayMask
                if (!isDarkTheme) {
                    val dayLit = (0.58f + 0.58f * sunDiffuse) * (0.90f + 0.10f * reliefFactor)
                    val sunlitR = baseR * dayLit + spec
                    val sunlitG = baseG * dayLit + spec * 0.96f
                    val sunlitB = baseB * dayLit + spec * 0.88f
                    val shadowR = baseR * 0.20f + 0.03f * reliefFactor + nr * 0.42f
                    val shadowG = baseG * 0.23f + 0.05f * reliefFactor + ng * 0.36f
                    val shadowB = baseB * 0.36f + 0.10f * reliefFactor + nb * 0.20f
                    outR = shadowR * invD + sunlitR * dayMask + twilight * 0.13f + rim * 0.22f
                    outG = shadowG * invD + sunlitG * dayMask + twilight * 0.06f + rim * 0.42f
                    outB = shadowB * invD + sunlitB * dayMask + twilight * 0.04f + rim * 0.72f
                } else {
                    val nightR = baseR * 0.16f + 0.02f * reliefFactor + nr * 0.95f
                    val nightG = baseG * 0.19f + 0.035f * reliefFactor + ng * 0.78f
                    val nightB = baseB * 0.30f + 0.085f * reliefFactor + nb * 0.35f
                    val lm = 0.42f + 0.82f * sunDiffuse
                    val sunlitR = baseR * lm * 1.06f + spec * 1.05f
                    val sunlitG = baseG * lm * 1.02f + spec * 0.97f
                    val sunlitB = baseB * lm * 0.98f + spec * 0.86f
                    outR = nightR * invD + sunlitR * dayMask + twilight * 0.22f + rim * 0.28f
                    outG = nightG * invD + sunlitG * dayMask + twilight * 0.10f + rim * 0.56f
                    outB = nightB * invD + sunlitB * dayMask + twilight * 0.05f + rim * 0.92f
                }

                val ri = (outR * 255f).toInt().coerceIn(0, 255)
                val gi = (outG * 255f).toInt().coerceIn(0, 255)
                val bi = (outB * 255f).toInt().coerceIn(0, 255)
                val ai = (edgeAlpha * 255f).toInt().coerceIn(0, 255)
                outPixels[rowOffset + pxIdx] = (ai shl 24) or (ri shl 16) or (gi shl 8) or bi
            }
        }
    }

    /** Fast Abramowitz & Stegun asin approximation (<0.00015 rad error, zero libm). */
    private fun fastAsin(x: Float): Float {
        val ax = abs(x)
        val p = (-0.0187293f * ax + 0.0742610f) * ax - 0.2121144f
        val r = (p * ax + 1.5707288f) * sqrt(max(0f, 1f - ax))
        val res = 1.5707963f - r
        return if (x < 0f) -res else res
    }

    /** Fast rational atan2 approximation (~0.001 rad error, zero libm). */
    private fun fastAtan2(y: Float, x: Float): Float {
        if (x == 0f) {
            return if (y > 0f) 1.5707963f else if (y < 0f) -1.5707963f else 0f
        }
        val ax = abs(x)
        val ay = abs(y)
        val mn = if (ax < ay) ax else ay
        val mx = if (ax < ay) ay else ax
        val z = mn / mx
        val z2 = z * z
        var r = ((-0.0464964749f * z2 + 0.15931422f) * z2 - 0.327622764f) * z2 * z + z
        if (ay > ax) r = 1.5707963f - r
        if (x < 0f) r = 3.1415927f - r
        return if (y < 0f) -r else r
    }

    private fun sampleBilinearRgb(
        pixels: IntArray,
        idx00: Int,
        idx10: Int,
        idx01: Int,
        idx11: Int,
        fu: Float,
        fv: Float
    ): Int {
        val c00 = pixels[idx00]
        val c10 = pixels[idx10]
        val c01 = pixels[idx01]
        val c11 = pixels[idx11]
        val ifu = 1f - fu
        val ifv = 1f - fv
        val w00 = ifu * ifv
        val w10 = fu * ifv
        val w01 = ifu * fv
        val w11 = fu * fv
        val r = (
            ((c00 ushr 16) and 0xFF) * w00 +
                ((c10 ushr 16) and 0xFF) * w10 +
                ((c01 ushr 16) and 0xFF) * w01 +
                ((c11 ushr 16) and 0xFF) * w11
            ).toInt()
        val g = (
            ((c00 ushr 8) and 0xFF) * w00 +
                ((c10 ushr 8) and 0xFF) * w10 +
                ((c01 ushr 8) and 0xFF) * w01 +
                ((c11 ushr 8) and 0xFF) * w11
            ).toInt()
        val b = (
            (c00 and 0xFF) * w00 +
                (c10 and 0xFF) * w10 +
                (c01 and 0xFF) * w01 +
                (c11 and 0xFF) * w11
            ).toInt()
        return (r shl 16) or (g shl 8) or b
    }

    private fun bilinearFloat(
        arr: FloatArray,
        idx00: Int,
        idx10: Int,
        idx01: Int,
        idx11: Int,
        fu: Float,
        fv: Float
    ): Float {
        val top = arr[idx00] * (1f - fu) + arr[idx10] * fu
        val bot = arr[idx01] * (1f - fu) + arr[idx11] * fu
        return top * (1f - fv) + bot * fv
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    companion object {
        @Volatile
        private var cached: GlobeTextureData? = null

        fun load(context: Context): GlobeTextureData? {
            cached?.let { return it }
            synchronized(this) {
                cached?.let { return it }
                val loaded = runCatching {
                    val opts = BitmapFactory.Options().apply {
                        inScaled = false
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                    val dayBmp = decodeRaw(context, R.raw.earth_day, opts) ?: return null
                    val nightBmp = decodeRaw(context, R.raw.earth_night, opts) ?: return null
                    val bumpBmp = decodeRaw(context, R.raw.earth_bump, opts) ?: return null
                    val waterBmp = decodeRaw(context, R.raw.earth_water, opts) ?: return null

                    val w = dayBmp.width
                    val h = dayBmp.height
                    val total = w * h

                    val dayPixels = IntArray(total)
                    val nightRaw = IntArray(total)
                    val bumpRaw = IntArray(total)
                    val waterRaw = IntArray(total)

                    dayBmp.getPixels(dayPixels, 0, w, 0, 0, w, h)
                    nightBmp.getPixels(nightRaw, 0, w, 0, 0, w, h)
                    bumpBmp.getPixels(bumpRaw, 0, w, 0, 0, w, h)
                    waterBmp.getPixels(waterRaw, 0, w, 0, 0, w, h)

                    dayBmp.recycle()
                    nightBmp.recycle()
                    bumpBmp.recycle()
                    waterBmp.recycle()

                    // Pre-bake warm golden city lights once at load time (zero per-frame filtering!)
                    // Reject bluish desert/ice glow while keeping crisp metropolitan light clusters.
                    val nightLightPixels = IntArray(total) { i ->
                        val c = nightRaw[i]
                        val rr = ((c ushr 16) and 0xFF) / 255f
                        val rg = ((c ushr 8) and 0xFF) / 255f
                        val rb = (c and 0xFF) / 255f
                        val warmth = (rr - rb * 0.62f).coerceAtLeast(0f)
                        val intensity = (rr * 0.65f + rg * 0.35f)
                        val signal = warmth * 0.72f + (intensity - rb * 0.70f).coerceAtLeast(0f) * 0.28f
                        if (signal <= 0.045f) 0 else {
                            val t = ((signal - 0.045f) / 0.42f).coerceIn(0f, 1f)
                            val boost = t * t * (3f - 2f * t)
                            val nr = (((rr * 1.25f + 0.22f) * boost) * 255f).toInt().coerceIn(0, 255)
                            val ng = (((rg * 0.94f + 0.12f) * boost) * 255f).toInt().coerceIn(0, 255)
                            val nb = (((rb * 0.32f + 0.03f) * boost) * 255f).toInt().coerceIn(0, 255)
                            (nr shl 16) or (ng shl 8) or nb
                        }
                    }

                    val waterMask = FloatArray(total) { i -> (waterRaw[i] and 0xFF) / 255f }
                    // Mild sqrt curve lifts mid-altitude ridges (Alps, Urals, Rockies, Caucasus) while keeping Himalayas detailed
                    val elev = FloatArray(total) { i ->
                        val raw = ((bumpRaw[i] and 0xFF) / 255f).coerceIn(0f, 1f)
                        sqrt(raw) * 0.65f + raw * 0.35f
                    }

                    // 3x3 Sobel operator produces smooth, crisp, artifact-free topographic slopes
                    val gradU = FloatArray(total)
                    val gradV = FloatArray(total)
                    for (y in 0 until h) {
                        val yPrev = (y - 1).coerceAtLeast(0)
                        val yNext = (y + 1).coerceAtMost(h - 1)
                        val row = y * w
                        val rowPrev = yPrev * w
                        val rowNext = yNext * w
                        for (x in 0 until w) {
                            val xPrev = if (x == 0) w - 1 else x - 1
                            val xNext = if (x == w - 1) 0 else x + 1
                            val tl = elev[rowPrev + xPrev]
                            val tc = elev[rowPrev + x]
                            val tr = elev[rowPrev + xNext]
                            val ml = elev[row + xPrev]
                            val mr = elev[row + xNext]
                            val bl = elev[rowNext + xPrev]
                            val bc = elev[rowNext + x]
                            val br = elev[rowNext + xNext]
                            gradU[row + x] = ((tr + 2f * mr + br) - (tl + 2f * ml + bl)) * 0.125f
                            gradV[row + x] = ((bl + 2f * bc + br) - (tl + 2f * tc + tr)) * 0.125f
                        }
                    }

                    GlobeTextureData(
                        width = w,
                        height = h,
                        dayPixels = dayPixels,
                        nightLightPixels = nightLightPixels,
                        waterMask = waterMask,
                        bumpGradU = gradU,
                        bumpGradV = gradV,
                        elevation = elev
                    )
                }.getOrNull()
                if (loaded != null) cached = loaded
                return loaded
            }
        }

        private fun decodeRaw(context: Context, resId: Int, opts: BitmapFactory.Options): Bitmap? {
            return context.resources.openRawResource(resId).use { stream ->
                BitmapFactory.decodeStream(stream, null, opts)
            }
        }
    }
}
