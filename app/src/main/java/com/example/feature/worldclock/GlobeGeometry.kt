package com.example.feature.worldclock

import androidx.compose.ui.geometry.Offset
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

data class ProjectedPoint(
    val x: Float,
    val y: Float,
    val z: Float
)

data class Vec2(
    val x: Float,
    val y: Float
)

/**
 * Exact orthographic spherical projection, 1D horizon Weiler-Atherton polygon clipping,
 * polyline clipping, and great-circle astronomical solar terminator math.
 *
 * Coordinate convention:
 * - X = right (East at lon=0..90)
 * - Y = up (North pole = +1)
 * - Z = toward viewer
 * Screen mapping: screenX = cx + x * radius, screenY = cy - y * radius.
 */
object GlobeGeometry {

    private const val TWO_PI = (2.0 * PI).toFloat()
    private const val ARC_STEP_RAD = 0.085f // ~4.9 deg rim smoothness

    fun projectLatLon(
        latDeg: Double,
        lonDeg: Double,
        rotX: Float,
        rotY: Float,
        zoom: Float
    ): ProjectedPoint {
        val lat = latDeg * PI / 180.0
        val lon = lonDeg * PI / 180.0
        val x = cos(lat) * sin(lon)
        val y = sin(lat)
        val z = cos(lat) * cos(lon)

        val (x1, y2, z2) = rotateVector(x, y, z, rotX, rotY)
        return ProjectedPoint(
            x = (x1 * zoom).toFloat(),
            y = (y2 * zoom).toFloat(),
            z = z2.toFloat()
        )
    }

    fun rotateVector(
        x: Double,
        y: Double,
        z: Double,
        rotX: Float,
        rotY: Float
    ): Triple<Double, Double, Double> {
        val cy = cos(rotY.toDouble())
        val sy = sin(rotY.toDouble())
        val x1 = x * cy + z * sy
        val z1 = -x * sy + z * cy
        val cx = cos(rotX.toDouble())
        val sx = sin(rotX.toDouble())
        val y2 = y * cx - z1 * sx
        val z2 = y * sx + z1 * cx
        return Triple(x1, y2, z2)
    }

    /**
     * Clips a CCW closed spherical polygon (interleaved unit 3D vectors [x,y,z,...])
     * against the horizon plane z = 0 using Weiler-Atherton 1D circular rim stitching.
     *
     * Returns zero or more closed normalized 2D loops inside the unit disk (|p| <= 1).
     * Never produces back-hemisphere chord stretching or ocean inversion.
     */
    fun clipPolygonToFrontHemisphere(
        vecs: FloatArray,
        rotX: Float,
        rotY: Float
    ): List<List<Vec2>> {
        val n = vecs.size / 3
        if (n < 3) return emptyList()

        val cy = cos(rotY.toDouble()).toFloat()
        val sy = sin(rotY.toDouble()).toFloat()
        val cx = cos(rotX.toDouble()).toFloat()
        val sx = sin(rotX.toDouble()).toFloat()

        val rx = FloatArray(n)
        val ry = FloatArray(n)
        val rz = FloatArray(n)
        var anyFront = false
        var anyBack = false

        for (i in 0 until n) {
            val base = i * 3
            val vx = vecs[base]
            val vy = vecs[base + 1]
            val vz = vecs[base + 2]
            val x1 = vx * cy + vz * sy
            val z1 = -vx * sy + vz * cy
            val y2 = vy * cx - z1 * sx
            val z2 = vy * sx + z1 * cx
            rx[i] = x1
            ry[i] = y2
            rz[i] = z2
            if (z2 > 0f) anyFront = true else anyBack = true
        }

        // Fast paths
        if (!anyFront) return emptyList()
        if (!anyBack) {
            val loop = ArrayList<Vec2>(n)
            for (i in 0 until n) loop.add(Vec2(rx[i], ry[i]))
            return listOf(loop)
        }

        val segs = ArrayList<FrontSeg>()
        var currentPts: ArrayList<Vec2>? = null
        var currentInAngle = 0f

        // Find a starting index that is strictly on the BACK hemisphere so we never split a segment
        var startIdx = -1
        for (i in 0 until n) {
            if (rz[i] <= 0f) {
                startIdx = i
                break
            }
        }
        if (startIdx == -1) return emptyList()

        for (step in 0 until n) {
            val i = (startIdx + step) % n
            val j = (i + 1) % n
            val zi = rz[i]
            val zj = rz[j]
            val iFront = zi > 0f
            val jFront = zj > 0f

            if (!iFront && jFront) {
                // Entering front hemisphere along i -> j
                val hp = horizonIntersect(rx[i], ry[i], zi, rx[j], ry[j], zj)
                currentInAngle = normalizeAngle(atan2(hp.y, hp.x))
                currentPts = ArrayList<Vec2>().apply {
                    add(hp)
                    add(Vec2(rx[j], ry[j]))
                }
            } else if (iFront && jFront) {
                currentPts?.add(Vec2(rx[j], ry[j]))
            } else if (iFront && !jFront) {
                // Exiting front hemisphere along i -> j
                val hp = horizonIntersect(rx[i], ry[i], zi, rx[j], ry[j], zj)
                val outAngle = normalizeAngle(atan2(hp.y, hp.x))
                val pts = currentPts
                if (pts != null) {
                    pts.add(hp)
                    segs.add(FrontSeg(pts, currentInAngle, outAngle))
                }
                currentPts = null
            }
        }

        if (segs.isEmpty()) return emptyList()

        // Sort entry indices in CCW order around the horizon circle [0, 2π)
        val segCount = segs.size
        val used = BooleanArray(segCount)
        val sortedEntries = (0 until segCount).sortedBy { segs[it].inAngle }
        val result = ArrayList<List<Vec2>>()

        for (startSeg in 0 until segCount) {
            if (used[startSeg]) continue
            val loop = ArrayList<Vec2>()
            var cur = startSeg
            var safety = 0
            while (!used[cur] && safety <= segCount) {
                safety++
                used[cur] = true
                val seg = segs[cur]
                if (loop.isEmpty()) {
                    loop.addAll(seg.pts)
                } else {
                    for (k in 1 until seg.pts.size) loop.add(seg.pts[k])
                }

                // Walk CCW along the horizon circle from seg.outAngle to the next entry angle
                val nextSeg = findNextEntryCcw(seg.outAngle, sortedEntries, segs)
                if (nextSeg == -1) break
                val targetAngle = segs[nextSeg].inAngle
                appendCcwArc(loop, seg.outAngle, targetAngle)
                cur = nextSeg
                if (cur == startSeg) break
            }
            if (loop.size >= 3) {
                result.add(loop)
            }
        }
        return result
    }

    /**
     * Clips an open polyline (such as a country border) against z = 0, returning visible front runs.
     */
    fun clipPolylineToFrontHemisphere(
        vecs: FloatArray,
        rotX: Float,
        rotY: Float
    ): List<List<Vec2>> {
        val n = vecs.size / 3
        if (n < 2) return emptyList()

        val cy = cos(rotY.toDouble()).toFloat()
        val sy = sin(rotY.toDouble()).toFloat()
        val cx = cos(rotX.toDouble()).toFloat()
        val sx = sin(rotX.toDouble()).toFloat()

        val runs = ArrayList<List<Vec2>>()
        var current: ArrayList<Vec2>? = null

        var px = 0f
        var py = 0f
        var pz = 0f

        for (i in 0 until n) {
            val base = i * 3
            val vx = vecs[base]
            val vy = vecs[base + 1]
            val vz = vecs[base + 2]
            val x1 = vx * cy + vz * sy
            val z1 = -vx * sy + vz * cy
            val y2 = vy * cx - z1 * sx
            val z2 = vy * sx + z1 * cx

            if (i == 0) {
                if (z2 > 0f) {
                    current = ArrayList<Vec2>().apply { add(Vec2(x1, y2)) }
                }
            } else {
                val pFront = pz > 0f
                val cFront = z2 > 0f
                when {
                    !pFront && cFront -> {
                        val hp = horizonIntersect(px, py, pz, x1, y2, z2)
                        current = ArrayList<Vec2>().apply {
                            add(hp)
                            add(Vec2(x1, y2))
                        }
                    }
                    pFront && cFront -> current?.add(Vec2(x1, y2))
                    pFront && !cFront -> {
                        val hp = horizonIntersect(px, py, pz, x1, y2, z2)
                        current?.let {
                            it.add(hp)
                            if (it.size >= 2) runs.add(it)
                        }
                        current = null
                    }
                }
            }
            px = x1; py = y2; pz = z2
        }
        current?.let { if (it.size >= 2) runs.add(it) }
        return runs
    }

    /**
     * Builds the exact orthographic projection of the region where dot(point, sun) <= sin(altitudeRad).
     * Pass altitudeRad = 0.0 for the true geometric solar terminator, or e.g. +0.105 (+6°) / -0.175 (-10°)
     * for smooth astronomical twilight layers!
     */
    fun buildShadowCap(
        sunX: Double,
        sunY: Double,
        sunZ: Double,
        rotX: Float,
        rotY: Float,
        altitudeRad: Double = 0.0,
        steps: Int = 96
    ): List<Vec2> {
        val (sx, sy, sz) = rotateVector(sunX, sunY, sunZ, rotX, rotY)
        val sl = sqrt(sx * sx + sy * sy + sz * sz)
        if (sl < 1e-8) return emptyList()
        // Anti-solar unit vector points toward the center of the night hemisphere
        val ax = -sx / sl
        val ay = -sy / sl
        val az = -sz / sl

        // Orthonormal basis (u, v) perpendicular to anti-solar vector a
        val refX = if (kotlin.math.abs(ay) < 0.9) 0.0 else 1.0
        val refY = if (kotlin.math.abs(ay) < 0.9) 1.0 else 0.0
        val refZ = 0.0

        var ux = refY * az - refZ * ay
        var uy = refZ * ax - refX * az
        var uz = refX * ay - refY * ax
        val ul = sqrt(ux * ux + uy * uy + uz * uz)
        ux /= ul; uy /= ul; uz /= ul

        val vx = ay * uz - az * uy
        val vy = az * ux - ax * uz
        val vz = ax * uy - ay * ux

        // Small circle around anti-solar vector at latitude = (90° - capRadius)
        // Region dot(p, sun) <= sin(alt)  <==>  dot(p, -sun) >= -sin(alt)
        val dCenter = -sin(altitudeRad)
        val ringRadius = sqrt(max(0.0, 1.0 - dCenter * dCenter))

        // Check winding: build unit 3D polygon oriented CCW viewed from outside (around +a)
        val vecs = FloatArray(steps * 3)
        for (i in 0 until steps) {
            val theta = 2.0 * PI * i / steps
            val ct = cos(theta)
            val st = sin(theta)
            val px = ax * dCenter + ringRadius * (ux * ct + vx * st)
            val py = ay * dCenter + ringRadius * (uy * ct + vy * st)
            val pz = az * dCenter + ringRadius * (uz * ct + vz * st)
            val base = i * 3
            vecs[base] = px.toFloat()
            vecs[base + 1] = py.toFloat()
            vecs[base + 2] = pz.toFloat()
        }
        // Exact boundary case: when the cap's small-circle boundary lies entirely behind
        // (or right on) the horizon z = 0, decide using the sub-viewer point (0, 0, 1):
        // if dot((0,0,1), antiSolar) = az > dCenter, the entire front hemisphere is in shadow!
        val loops = clipPolygonToFrontHemisphere(vecs, 0f, 0f)
        if (loops.isNotEmpty()) return loops.first()
        return if (az > dCenter) {
            val disk = ArrayList<Vec2>(steps)
            for (i in 0 until steps) {
                val theta = TWO_PI * i / steps
                disk.add(Vec2(cos(theta), sin(theta)))
            }
            disk
        } else {
            emptyList()
        }
    }

    private fun horizonIntersect(
        x1: Float, y1: Float, z1: Float,
        x2: Float, y2: Float, z2: Float
    ): Vec2 {
        val denom = z1 - z2
        val t = if (kotlin.math.abs(denom) < 1e-7f) 0.5f else (z1 / denom).coerceIn(0f, 1f)
        val hx = x1 + (x2 - x1) * t
        val hy = y1 + (y2 - y1) * t
        val len = hypot(hx, hy)
        return if (len > 1e-6f) Vec2(hx / len, hy / len) else Vec2(1f, 0f)
    }

    private fun normalizeAngle(rad: Float): Float {
        var a = rad % TWO_PI
        if (a < 0f) a += TWO_PI
        return a
    }

    private class FrontSeg(
        val pts: ArrayList<Vec2>,
        val inAngle: Float,
        val outAngle: Float
    )

    private fun findNextEntryCcw(
        outAngle: Float,
        sortedEntries: List<Int>,
        segs: List<FrontSeg>
    ): Int {
        if (sortedEntries.isEmpty()) return -1
        for (idx in sortedEntries) {
            if (segs[idx].inAngle >= outAngle - 1e-5f) return idx
        }
        return sortedEntries.first()
    }

    private fun appendCcwArc(out: ArrayList<Vec2>, startAngle: Float, endAngle: Float) {
        var delta = endAngle - startAngle
        while (delta < 0f) delta += TWO_PI
        if (delta < 0.01f) return
        val steps = (delta / ARC_STEP_RAD).toInt().coerceAtLeast(1)
        for (s in 1 until steps) {
            val a = startAngle + delta * s / steps
            out.add(Vec2(cos(a), sin(a)))
        }
        out.add(Vec2(cos(endAngle), sin(endAngle)))
    }

    fun Vec2.toScreen(center: Offset, radius: Float): Offset =
        Offset(center.x + x * radius, center.y - y * radius)
}
