package com.example.feature.worldclock

import android.opengl.GLES20
import android.util.Log
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Hardware-accelerated GLSL ES 2.0 shaders and displaced 3D mesh builders for the
 * relief-sculpted Earth globe in [GlobeGlTextureView].
 *
 * Key upgrades:
 * - True 3D vertex-displaced horizon silhouette driven by ETOPO elevation (mountains protrude
 *   physically beyond the curved ocean limb instead of being clipped by a static circle).
 * - Full 1024×512 Cook-Torrance GGX PBR shading (3×3 Sobel slopes, latitude compensation,
 *   cavity ambient occlusion, and 3-step solar ray-marched mountain self-shadowing).
 * - Adaptive-resolution offscreen FBO blit + 3-tier mesh LOD (relief stays full 1024×512!).
 * - Premultiplied alpha throughout for seamless transparent TextureView compositing.
 */
internal object GlobeShaders {
    private const val TAG = "GlobeShaders"

    /** Radial outward relief displacement as a fraction of base sphere radius (mountains visibly bend the horizon). */
    const val RELIEF_DISP_SCALE = 0.056f

    /** Base sphere radius relative to min(width, height); leaves room for relief peaks & outer Rayleigh halo. */
    const val SPHERE_BASE_RATIO = 0.418f

    /** Outer viewport clip radius used only when zoomed in (> 1.06×). */
    const val VIEWPORT_CLIP_RATIO = 0.482f

    /** Orthographic NDC depth scale (>= max displaced radius 1 + RELIEF_DISP_SCALE + bias). */
    private const val DEPTH_RANGE = 1.25f

    data class SphereMesh(
        val vertices: FloatArray, // interleaved: pos(3), sphereNormal(3), uv(2) => 8 floats/vert
        val indices: ShortArray,
        val indexCount: Int
    )

    // -------------------------------------------------------------------------
    // Pass 0: Sun-directional outer Rayleigh atmospheric halo behind the planet
    // -------------------------------------------------------------------------
    const val HALO_VERT = """
        attribute vec2 aPos;
        varying vec2 vNdc;
        void main() {
            vNdc = aPos;
            gl_Position = vec4(aPos, 0.99, 1.0);
        }
    """

    const val HALO_FRAG = """
        #ifdef GL_FRAGMENT_PRECISION_HIGH
        precision highp float;
        #else
        precision mediump float;
        #endif

        varying vec2 vNdc;
        uniform vec2 uHalfSize;
        uniform float uSphereR;
        uniform float uViewportR;
        uniform float uClipBySphere;
        uniform vec3 uSunScreen;
        uniform float uIsDark;

        void main() {
            vec2 screenPx = vNdc * uHalfSize;
            float distPx = length(screenPx);
            float outerLimit = min(uHalfSize.x, uHalfSize.y);
            if (distPx > outerLimit) discard;

            float activeR = mix(uViewportR, min(uSphereR * 1.012, uViewportR), uClipBySphere);
            if (distPx < activeR * 0.88) discard;

            vec2 dir2 = (distPx > 0.001) ? (screenPx / distPx) : vec2(0.0, 1.0);
            float sunXYLen = length(uSunScreen.xy);
            float sunEdgeAlign = (sunXYLen > 0.001) ? dot(dir2, uSunScreen.xy / sunXYLen) : 0.0;
            float sunFacing = clamp(uSunScreen.z * 0.65 + 0.5, 0.0, 1.0);
            float haloSunWeight = mix(0.14, 1.0, smoothstep(-0.35, 0.65, sunEdgeAlign) * 0.72 + sunFacing * 0.28);

            float innerFade = smoothstep(activeR * 0.88, activeR * 0.985, distPx);
            float haloDist = max(0.0, distPx - activeR * 0.98);
            float haloSpan = max(4.0, outerLimit - activeR * 0.98);
            float haloT = clamp(1.0 - haloDist / haloSpan, 0.0, 1.0);
            float haloPow = haloT * haloT * haloT;

            vec3 haloColor = mix(vec3(0.32, 0.62, 0.96), vec3(0.28, 0.68, 1.0), uIsDark);
            float haloAlpha = haloPow * innerFade * haloSunWeight * mix(0.30, 0.54, uIsDark);
            if (haloAlpha <= 0.002) discard;
            gl_FragColor = vec4(haloColor * haloAlpha, haloAlpha);
        }
    """

    // -------------------------------------------------------------------------
    // Pass 1: Displaced 3D Earth sphere mesh with full PBR relief shading
    // -------------------------------------------------------------------------
    const val SPHERE_MESH_VERT = """
        attribute vec3 aPos;
        attribute vec3 aNormal;
        attribute vec2 aUv;

        uniform vec2 uHalfSize;
        uniform float uSphereR;
        uniform float uCx;
        uniform float uSx;
        uniform float uCy;
        uniform float uSy;

        varying vec3 vSphereN;
        varying vec2 vUv;
        varying float vViewNz;
        varying vec2 vScreenPx;

        void main() {
            // Displaced vertex position in Earth-fixed coords -> viewer space
            float x1 =  aPos.x * uCy + aPos.z * uSy;
            float z1 = -aPos.x * uSy + aPos.z * uCy;
            float y2 =  aPos.y * uCx - z1 * uSx;
            float z2 =  aPos.y * uSx + z1 * uCx;

            // Rotated macro sphere normal z-component for Fresnel rim angle
            float nx1 =  aNormal.x * uCy + aNormal.z * uSy;
            float nz1 = -aNormal.x * uSy + aNormal.z * uCy;
            float nz2 =  aNormal.y * uSx + nz1 * uCx;

            vSphereN = aNormal;
            vUv = aUv;
            vViewNz = max(0.0, nz2);
            vScreenPx = vec2(x1, y2) * uSphereR;

            vec2 ndc = vScreenPx / uHalfSize;
            float depthNdc = clamp(-z2 / $DEPTH_RANGE, -0.98, 0.98);
            gl_Position = vec4(ndc, depthNdc, 1.0);
        }
    """

    const val SPHERE_MESH_FRAG = """
        #ifdef GL_FRAGMENT_PRECISION_HIGH
        precision highp float;
        #else
        precision mediump float;
        #endif

        varying vec3 vSphereN;
        varying vec2 vUv;
        varying float vViewNz;
        varying vec2 vScreenPx;

        uniform sampler2D uDayTex;
        uniform sampler2D uNightTex;
        uniform sampler2D uNormalWaterTex;

        uniform float uViewportR;
        uniform float uClipBySphere; // 1.0 = NO circular crop (let mountains sculpt horizon), 0.0 = clip to viewport
        uniform float uZoom;

        uniform vec3 uSunDir;
        uniform vec3 uViewDir;
        uniform float uIsDark;

        const float PI_VAL = 3.14159265359;
        const float INV_PI = 0.31830988618;

        vec3 toLinear(vec3 srgb) {
            return pow(max(srgb, vec3(0.0001)), vec3(2.2));
        }

        vec3 toSrgb(vec3 lin) {
            vec3 mapped = lin / (lin * 0.45 + vec3(0.84));
            return pow(max(mapped, vec3(0.0)), vec3(1.0 / 2.2));
        }

        float distributionGGX(float NdotH, float roughness) {
            float a = roughness * roughness;
            float a2 = a * a;
            float d = NdotH * NdotH * (a2 - 1.0) + 1.0;
            return a2 / max(PI_VAL * d * d, 0.0001);
        }

        float geometrySmith(float NdotV, float NdotL, float roughness) {
            float r = roughness + 1.0;
            float k = (r * r) * 0.125;
            float gv = NdotV / (NdotV * (1.0 - k) + k);
            float gl = NdotL / (NdotL * (1.0 - k) + k);
            return gv * gl;
        }

        vec3 fresnelSchlick(float cosTheta, vec3 F0) {
            return F0 + (vec3(1.0) - F0) * pow(clamp(1.0 - cosTheta, 0.0, 1.0), 5.0);
        }

        void main() {
            // Only apply circular viewport mask when zoomed in past the horizon
            float alpha = 1.0;
            if (uClipBySphere < 0.5) {
                float distPx = length(vScreenPx);
                alpha = 1.0 - smoothstep(uViewportR - 1.6, uViewportR + 0.2, distPx);
                if (alpha <= 0.002) discard;
            }

            vec3 N = normalize(vSphereN);
            vec2 uv = vUv;

            // Relief textures ALWAYS sampled at full 1024×512 resolution!
            vec3 daySrgb = texture2D(uDayTex, uv).rgb;
            vec3 nightLightsSrgb = texture2D(uNightTex, uv).rgb;
            vec4 nw = texture2D(uNormalWaterTex, uv);

            float gu = nw.r * 2.0 - 1.0;
            float gv = nw.g * 2.0 - 1.0;
            float elev = nw.b;
            float water = nw.a;
            float land = 1.0 - water;

            vec3 dayLin = toLinear(daySrgb);
            vec3 oceanAlbedo = mix(vec3(0.008, 0.042, 0.140), dayLin * 0.85, 0.38);
            dayLin = mix(dayLin, oceanAlbedo, water);
            float lum = dot(dayLin, vec3(0.299, 0.587, 0.114));
            dayLin = max(vec3(0.0), mix(vec3(lum), dayLin, 1.10));

            float snowMask = smoothstep(0.28, 0.58, min(dayLin.r, min(dayLin.g, dayLin.b))) * land;
            vec3 cityLin = toLinear(nightLightsSrgb);

            // Orthonormal Earth tangent basis (T = East, B = North)
            vec3 Nb = N;
            float tLen = length(vec2(N.x, N.z));
            float poleFade = smoothstep(0.03, 0.18, tLen);
            vec3 T = vec3(1.0, 0.0, 0.0);
            vec3 B = vec3(0.0, 1.0, 0.0);
            if (tLen > 0.002) {
                T = vec3(N.z / tLen, 0.0, -N.x / tLen);
                B = vec3(-N.x * N.y / tLen, tLen, -N.z * N.y / tLen);
            }

            float terrainShadow = 1.0;
            float cavityAo = 1.0;
            if (poleFade > 0.0 && land > 0.02) {
                float lonStretch = 1.0 / max(0.32, tLen * 1.45);
                float bumpStrength = clamp(2.05 / pow(max(uZoom, 1.0), 0.30), 1.35, 2.25) * land * poleFade;
                Nb = normalize(N + (-gu * lonStretch * T + gv * B) * bumpStrength);

                // 4-tap valley cavity AO
                float hE = texture2D(uNormalWaterTex, uv + vec2(0.0014, 0.0)).b;
                float hW = texture2D(uNormalWaterTex, uv - vec2(0.0014, 0.0)).b;
                float hS = texture2D(uNormalWaterTex, uv + vec2(0.0, 0.0028)).b;
                float hN = texture2D(uNormalWaterTex, uv - vec2(0.0, 0.0028)).b;
                float avgH = (hE + hW + hS + hN) * 0.25;
                float cavity = clamp((avgH - elev) * 8.5, -0.3, 1.0);
                cavityAo = mix(1.0, clamp(1.0 - cavity * 0.48, 0.54, 1.08), land);

                // 3-step ray-marched mountain self-shadowing along Sun tangent direction
                float sunE = dot(uSunDir, T);
                float sunN = dot(uSunDir, B);
                float ndotlMacro = dot(N, uSunDir);
                if (ndotlMacro > -0.14) {
                    vec2 sunStepUv = vec2(sunE * 0.0019 / max(0.35, tLen), -sunN * 0.0038);
                    float sunSlope = max(0.055, max(0.0, ndotlMacro) * 0.55 + 0.055);
                    float s1 = texture2D(uNormalWaterTex, uv + sunStepUv * 0.9).b - elev - sunSlope * 0.085;
                    float s2 = texture2D(uNormalWaterTex, uv + sunStepUv * 2.0).b - elev - sunSlope * 0.19;
                    float s3 = texture2D(uNormalWaterTex, uv + sunStepUv * 3.4).b - elev - sunSlope * 0.34;
                    float occ = max(max(s1, s2 * 0.85), s3 * 0.70);
                    float rawShadow = 1.0 - smoothstep(0.005, 0.095, occ);
                    terrainShadow = mix(1.0, mix(0.26, 1.0, rawShadow), land * poleFade);
                }
            }

            // PBR material parameters: ocean (glossy dielectric), land, snow/ice
            float landRoughness = mix(0.76, 0.54, snowMask);
            landRoughness = clamp(landRoughness - elev * 0.14, 0.44, 0.82);
            float roughness = mix(landRoughness, 0.15, water);
            vec3 F0 = mix(mix(vec3(0.036), vec3(0.048), snowMask), vec3(0.022), water);

            // Micro-facet Cook-Torrance GGX lighting
            float ndotl = dot(N, uSunDir);
            float bumpDot = dot(Nb, uSunDir);
            float dayMask = smoothstep(-0.175, 0.185, ndotl);
            float NdotL = max(0.0, bumpDot * 0.85 + ndotl * 0.15);
            float NdotV = max(0.001, dot(Nb, uViewDir));
            vec3 H = normalize(uSunDir + uViewDir);
            float NdotH = max(0.0, dot(Nb, H));
            float VdotH = max(0.0, dot(uViewDir, H));

            float D = distributionGGX(NdotH, roughness);
            float G = geometrySmith(NdotV, NdotL, roughness);
            vec3 F = fresnelSchlick(VdotH, F0);
            vec3 specBrdf = (D * G * F) / max(4.0 * NdotV * NdotL, 0.001);
            vec3 kD = vec3(1.0) - F;

            float sunGate = smoothstep(-0.04, 0.18, ndotl);
            float twTerm = (ndotl + 0.015) * 9.8;
            float twilight = exp(-(twTerm * twTerm));
            vec3 sunIrradiance = mix(vec3(1.0, 0.98, 0.95), vec3(1.0, 0.56, 0.30), twilight * 0.65)
                * 2.75 * terrainShadow;

            vec3 directPbr = (kD * dayLin * INV_PI + specBrdf * sunGate) * sunIrradiance * NdotL;
            directPbr += dayLin * max(0.0, bumpDot - max(0.0, ndotl)) * 0.58 * land * terrainShadow;

            // Sun-weighted Fresnel Rayleigh rim (follows actual horizon surface normal)
            float om = max(0.0, 1.0 - vViewNz);
            float fresnel = om * om * om;
            float limbSun = smoothstep(-0.32, 0.42, ndotl);
            float limbTwilight = twilight * (0.45 + 0.55 * fresnel);

            vec3 skyAmbient = mix(vec3(0.028, 0.048, 0.095), vec3(0.08, 0.13, 0.22), clamp(ndotl * 0.5 + 0.5, 0.0, 1.0)) * cavityAo;

            vec3 outLin;
            if (uIsDark < 0.5) {
                vec3 dayColor = directPbr + dayLin * skyAmbient * 1.15;
                vec3 shadowColor = (dayLin * 0.165 + vec3(0.010, 0.025, 0.064)) * cavityAo + cityLin * 0.42;
                vec3 twColor = vec3(0.52, 0.21, 0.07) * twilight * (0.35 + 0.65 * land) * 0.28 * terrainShadow;
                vec3 atmoColor = mix(vec3(0.14, 0.34, 0.72), vec3(0.32, 0.64, 1.0), limbSun)
                    * fresnel * mix(0.08, 0.44, limbSun)
                    + vec3(0.60, 0.24, 0.08) * fresnel * limbTwilight * 0.28;
                outLin = mix(shadowColor, dayColor, dayMask) + twColor + atmoColor;
            } else {
                vec3 nightColor = (dayLin * 0.036 + vec3(0.002, 0.006, 0.022)) * cavityAo + cityLin * 1.95;
                vec3 dayColor = directPbr * 1.08 + dayLin * skyAmbient * 0.92;
                vec3 twColor = vec3(0.72, 0.28, 0.08) * twilight * (0.42 + 0.58 * land) * 0.36 * terrainShadow;
                vec3 atmoColor = mix(vec3(0.08, 0.20, 0.54), vec3(0.26, 0.62, 1.0), limbSun)
                    * fresnel * mix(0.10, 0.68, limbSun)
                    + vec3(0.78, 0.30, 0.09) * fresnel * limbTwilight * 0.40;
                outLin = mix(nightColor, dayColor, dayMask) + twColor + atmoColor;
            }

            vec3 outSrgb = clamp(toSrgb(outLin), 0.0, 1.0);
            gl_FragColor = vec4(outSrgb * alpha, alpha);
        }
    """

    // -------------------------------------------------------------------------
    // Pass 2: Displaced graticule & Natural Earth country borders (depth-tested!)
    // -------------------------------------------------------------------------
    const val LINE_VERT = """
        attribute vec3 aVec;
        uniform vec2 uHalfSize;
        uniform float uSphereR;
        uniform float uCx;
        uniform float uSx;
        uniform float uCy;
        uniform float uSy;
        varying float vZ;
        varying vec2 vScreenPx;

        void main() {
            float x1 =  aVec.x * uCy + aVec.z * uSy;
            float z1 = -aVec.x * uSy + aVec.z * uCy;
            float y2 =  aVec.y * uCx - z1 * uSx;
            float z2 =  aVec.y * uSx + z1 * uCx;
            vZ = z2;
            vScreenPx = vec2(x1, y2) * uSphereR;
            vec2 ndc = vScreenPx / uHalfSize;
            float depthNdc = clamp(-z2 / $DEPTH_RANGE, -0.98, 0.98);
            gl_Position = vec4(ndc, depthNdc, 1.0);
        }
    """

    const val LINE_FRAG = """
        #ifdef GL_FRAGMENT_PRECISION_HIGH
        precision highp float;
        #else
        precision mediump float;
        #endif
        varying float vZ;
        varying vec2 vScreenPx;
        uniform vec4 uColor;
        uniform float uClipR;
        uniform float uClipBySphere;

        void main() {
            if (vZ <= -0.02) discard;
            float clipFade = 1.0;
            if (uClipBySphere < 0.5) {
                float dist = length(vScreenPx);
                if (dist > uClipR) discard;
                clipFade = 1.0 - smoothstep(uClipR - 2.0, uClipR, dist);
            }
            float horizonFade = smoothstep(-0.01, 0.14, vZ);
            float a = uColor.a * horizonFade * clipFade;
            if (a <= 0.002) discard;
            gl_FragColor = vec4(uColor.rgb * a, a);
        }
    """

    // -------------------------------------------------------------------------
    // Pass 3: Adaptive-resolution FBO blit to full native viewport
    // -------------------------------------------------------------------------
    const val BLIT_VERT = """
        attribute vec2 aPos;
        varying vec2 vUv;
        void main() {
            vUv = aPos * 0.5 + 0.5;
            gl_Position = vec4(aPos, 0.0, 1.0);
        }
    """

    const val BLIT_FRAG = """
        #ifdef GL_FRAGMENT_PRECISION_HIGH
        precision highp float;
        #else
        precision mediump float;
        #endif
        varying vec2 vUv;
        uniform sampler2D uTex;
        void main() {
            gl_FragColor = texture2D(uTex, vUv);
        }
    """

    // -------------------------------------------------------------------------
    // Pass 4: Crisp full-native-res city pin dots & pill labels
    // -------------------------------------------------------------------------
    const val SPRITE_VERT = """
        attribute vec2 aPos;
        attribute vec2 aUv;
        uniform vec2 uHalfSize;
        varying vec2 vUv;
        void main() {
            vUv = aUv;
            gl_Position = vec4(aPos / uHalfSize, 0.0, 1.0);
        }
    """

    const val SPRITE_FRAG = """
        #ifdef GL_FRAGMENT_PRECISION_HIGH
        precision highp float;
        #else
        precision mediump float;
        #endif
        varying vec2 vUv;
        uniform sampler2D uTex;
        uniform float uAlpha;
        void main() {
            vec4 c = texture2D(uTex, vUv);
            float a = c.a * uAlpha;
            if (a <= 0.002) discard;
            gl_FragColor = vec4(c.rgb * uAlpha, a);
        }
    """

    fun compileProgram(vertSrc: String, fragSrc: String): Int {
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vertSrc)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragSrc)
        if (vs == 0 || fs == 0) return 0
        val prog = GLES20.glCreateProgram()
        GLES20.glAttachShader(prog, vs)
        GLES20.glAttachShader(prog, fs)
        GLES20.glLinkProgram(prog)
        val linkStatus = IntArray(1)
        GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, linkStatus, 0)
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        if (linkStatus[0] == 0) {
            Log.e(TAG, "Program link failed: ${GLES20.glGetProgramInfoLog(prog)}")
            GLES20.glDeleteProgram(prog)
            return 0
        }
        return prog
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, src)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            Log.e(TAG, "Shader compile failed ($type): ${GLES20.glGetShaderInfoLog(shader)}")
            GLES20.glDeleteShader(shader)
            return 0
        }
        return shader
    }

    /**
     * Generates a watertight, CCW outward-wound UV sphere displaced radially by ETOPO elevation.
     * Seam vertices at lon=-180° and +180° are duplicated with exact matching displacement and
     * smooth UV coordinates in [0, 1] so zero dateline seam artifact occurs.
     */
    fun buildDisplacedSphereMesh(
        tex: GlobeTextureData,
        segsLon: Int,
        segsLat: Int,
        dispScale: Float = RELIEF_DISP_SCALE
    ): SphereMesh {
        val cols = segsLon + 1
        val rows = segsLat + 1
        val vertCount = rows * cols
        require(vertCount <= 65_535) { "Sphere mesh exceeds GL_UNSIGNED_SHORT limit: $vertCount" }

        val verts = FloatArray(vertCount * 8)
        var dst = 0
        for (r in 0 until rows) {
            val v = r.toFloat() / segsLat
            val lat = (0.5 - v) * PI
            val clat = cos(lat)
            val slat = sin(lat).toFloat()

            for (c in 0 until cols) {
                val u = c.toFloat() / segsLon
                val lon = (u - 0.5) * (2.0 * PI)
                val nx = (clat * sin(lon)).toFloat()
                val ny = slat
                val nz = (clat * cos(lon)).toFloat()

                // Watertight seam: wrap u=1.0 identically to u=0.0
                val sampleU = if (c == segsLon) 0f else u
                val elev = tex.sampleElevationUv(sampleU, v)
                val rad = 1f + elev * dispScale

                verts[dst++] = nx * rad
                verts[dst++] = ny * rad
                verts[dst++] = nz * rad
                verts[dst++] = nx
                verts[dst++] = ny
                verts[dst++] = nz
                verts[dst++] = u
                verts[dst++] = v
            }
        }

        val triCount = segsLat * segsLon * 2
        val indices = ShortArray(triCount * 3)
        var idx = 0
        for (r in 0 until segsLat) {
            for (c in 0 until segsLon) {
                val a = (r * cols + c).toShort()
                val b = ((r + 1) * cols + c).toShort()
                val cc = (r * cols + c + 1).toShort()
                val d = ((r + 1) * cols + c + 1).toShort()
                // Outward-facing CCW winding
                indices[idx++] = a
                indices[idx++] = b
                indices[idx++] = cc
                indices[idx++] = cc
                indices[idx++] = b
                indices[idx++] = d
            }
        }
        return SphereMesh(verts, indices, indices.size)
    }

    /** Generates 3D unit-sphere GL_LINES displaced radially to ride cleanly over the relief mesh. */
    fun buildGraticuleVertices(
        tex: GlobeTextureData?,
        dispScale: Float = RELIEF_DISP_SCALE
    ): FloatArray {
        val out = ArrayList<Float>(12000)
        fun push(latDeg: Float, lonDeg: Float) {
            val lat = latDeg * (PI / 180.0)
            val lon = lonDeg * (PI / 180.0)
            val clat = cos(lat).toFloat()
            val nx = (clat * sin(lon)).toFloat()
            val ny = sin(lat).toFloat()
            val nz = (clat * cos(lon)).toFloat()
            val elev = tex?.sampleElevationLatLon(latDeg.toDouble(), lonDeg.toDouble()) ?: 0f
            val r = 1f + elev * dispScale + 0.0042f
            out.add(nx * r)
            out.add(ny * r)
            out.add(nz * r)
        }
        val step = 5
        for (lat in -60..60 step 30) {
            var lon = -180
            while (lon < 180) {
                push(lat.toFloat(), lon.toFloat())
                push(lat.toFloat(), (lon + step).toFloat())
                lon += step
            }
        }
        for (lon in -150..180 step 30) {
            var lat = -85
            while (lat < 85) {
                push(lat.toFloat(), lon.toFloat())
                push((lat + step).toFloat(), lon.toFloat())
                lat += step
            }
        }
        return out.toFloatArray()
    }

    /** Converts Natural Earth border polylines into displaced 3D GL_LINES riding flush on mountain ridges. */
    fun buildBorderVertices(
        lines: List<FloatArray>,
        tex: GlobeTextureData?,
        dispScale: Float = RELIEF_DISP_SCALE
    ): FloatArray {
        var totalFloats = 0
        for (line in lines) {
            val n = line.size / 3
            if (n >= 2) totalFloats += (n - 1) * 6
        }
        val out = FloatArray(totalFloats)
        var dst = 0
        for (line in lines) {
            val n = line.size / 3
            if (n < 2) continue
            for (i in 0 until n - 1) {
                val a = i * 3
                val b = a + 3
                val ax = line[a]; val ay = line[a + 1]; val az = line[a + 2]
                val bx = line[b]; val by = line[b + 1]; val bz = line[b + 2]
                val ra = 1f + (tex?.sampleElevationVec(ax, ay, az) ?: 0f) * dispScale + 0.0050f
                val rb = 1f + (tex?.sampleElevationVec(bx, by, bz) ?: 0f) * dispScale + 0.0050f
                out[dst++] = ax * ra
                out[dst++] = ay * ra
                out[dst++] = az * ra
                out[dst++] = bx * rb
                out[dst++] = by * rb
                out[dst++] = bz * rb
            }
        }
        return out
    }
}
