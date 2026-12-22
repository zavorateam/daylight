package com.example.feature.worldclock

import android.content.Context
import com.example.R
import java.io.BufferedInputStream
import java.io.DataInputStream
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Compact precomputed unit-sphere coordinates generated from Natural Earth 5.1.2 110m (public domain):
 * - 127 land exterior rings (including continents, UK, Ireland, Iceland, Japan, Indonesia,
 *   Philippines, Madagascar, New Zealand, Cuba, Sri Lanka, Taiwan, Arctic Canada, Greenland, Antarctica)
 * - 24 major lakes (including Caspian Sea, Great Lakes, Lake Victoria, Lake Baikal)
 * - 333 land country boundary polylines
 *
 * Each FloatArray stores interleaved unit 3D sphere vectors: [x0, y0, z0, x1, y1, z1, ...].
 * Precomputing unit vectors removes all trig calls during interactive drag/zoom rendering.
 */
class WorldGeoData(
    val landRings: List<FloatArray>,
    val lakeRings: List<FloatArray>,
    val borderLines: List<FloatArray>
) {
    companion object {
        @Volatile
        private var cached: WorldGeoData? = null

        fun load(context: Context): WorldGeoData {
            cached?.let { return it }
            synchronized(this) {
                cached?.let { return it }
                val loaded = runCatching {
                    context.resources.openRawResource(R.raw.world_geo_v1).use { raw ->
                        DataInputStream(BufferedInputStream(raw, 16 * 1024)).use { dis ->
                            val magic = ByteArray(4)
                            dis.readFully(magic)
                            check(String(magic, Charsets.US_ASCII) == "DGW1") {
                                "Unexpected geo header"
                            }
                            val landCount = dis.readUnsignedShort()
                            val lakeCount = dis.readUnsignedShort()
                            val borderCount = dis.readUnsignedShort()

                            val lands = readGroup(dis, landCount)
                            val lakes = readGroup(dis, lakeCount)
                            val borders = readGroup(dis, borderCount)
                            check(dis.read() == -1) { "Unexpected trailing bytes in geo asset" }
                            WorldGeoData(lands, lakes, borders)
                        }
                    }
                }.getOrElse {
                    WorldGeoData(emptyList(), emptyList(), emptyList())
                }
                cached = loaded
                return loaded
            }
        }

        private fun readGroup(dis: DataInputStream, count: Int): List<FloatArray> {
            val list = ArrayList<FloatArray>(count)
            for (i in 0 until count) {
                val ptCount = dis.readUnsignedShort()
                val vecs = FloatArray(ptCount * 3)
                for (j in 0 until ptCount) {
                    val lonDeg = dis.readShort() / 100.0
                    val latDeg = dis.readShort() / 100.0
                    val lonRad = lonDeg * PI / 180.0
                    val latRad = latDeg * PI / 180.0
                    val cl = cos(latRad)
                    val base = j * 3
                    vecs[base] = (cl * sin(lonRad)).toFloat()
                    vecs[base + 1] = sin(latRad).toFloat()
                    vecs[base + 2] = (cl * cos(lonRad)).toFloat()
                }
                list.add(vecs)
            }
            return list
        }
    }
}
