package com.example.feature.worldclock

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLUtils
import android.os.SystemClock
import android.util.Log
import android.view.TextureView
import com.example.domain.CityItem
import com.example.domain.SunDirectionVector
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Hardware-accelerated OpenGL ES 2.0 relief-sculpted Earth globe rendered in a transparent [TextureView].
 *
 * Features:
 * - True 3D vertex-displaced horizon silhouette (mountains & continents physically bend the planet limb).
 * - Adaptive planet resolution (NOT relief!): dynamic offscreen FBO scale (0.62×–1.0×) + 3-tier
 *   mesh LOD driven by interaction state, viewport size, zoom, and smoothed frame time.
 *   Relief/normal/height textures ALWAYS stay crisp 1024×512 inside the Cook-Torrance GGX PBR shader.
 * - Atomic single-frame lockstep for halo, terrain, borders, graticule, and displaced city pins/labels.
 * - Full-native-resolution crisp city pill labels drawn after the FBO blit so text never blurs.
 */
internal class GlobeGlTextureView(
    context: Context,
    private val onGlUnavailable: () -> Unit
) : TextureView(context), TextureView.SurfaceTextureListener {

    private class MeshBuffers(
        val vboId: Int,
        val iboId: Int,
        val indexCount: Int
    )

    private data class CitySprite(
        val id: String,
        val vx: Float, // unit sphere vector
        val vy: Float,
        val vz: Float,
        val baseRadius: Float, // 1.0 + elev * DISP_SCALE + tiny offset
        val selected: Boolean,
        val isHome: Boolean,
        val widthPx: Float,
        val heightPx: Float,
        val anchorXPx: Float,
        val anchorYPx: Float,
        val u0: Float,
        val v0: Float,
        val u1: Float,
        val v1: Float
    )

    private class RenderState(
        @Volatile var rotX: Float = 0.42f,
        @Volatile var rotY: Float = -0.65f,
        @Volatile var zoom: Float = 1.0f,
        @Volatile var sunVec: SunDirectionVector = SunDirectionVector(0.0, 0.0, 1.0),
        @Volatile var isDark: Boolean = true,
        @Volatile var accentColor: Int = Color.parseColor("#FF8A80"),
        @Volatile var selectedColor: Int = Color.parseColor("#4DD0E1"),
        @Volatile var cities: List<CityItem> = emptyList(),
        @Volatile var homeCityId: String = "",
        @Volatile var selectedCityId: String = "",
        @Volatile var density: Float = 2f,
        @Volatile var atlasDirty: Boolean = true,
        @Volatile var textureData: GlobeTextureData? = null,
        @Volatile var borderLines: List<FloatArray> = emptyList(),
        @Volatile var widthPx: Int = 0,
        @Volatile var heightPx: Int = 0,
        @Volatile var lastInteractionMs: Long = 0L,
        @Volatile var dirty: Boolean = true
    )

    private val renderState = RenderState()
    private val renderLock = Object()
    private var glThread: GlRenderThread? = null

    init {
        isOpaque = false
        surfaceTextureListener = this
    }

    fun setStaticAssets(textureData: GlobeTextureData?, borderLines: List<FloatArray>) {
        synchronized(renderLock) {
            val texChanged = renderState.textureData !== textureData
            val borderChanged = renderState.borderLines !== borderLines
            renderState.textureData = textureData
            renderState.borderLines = borderLines
            if (texChanged) renderState.atlasDirty = true
            if (texChanged || borderChanged) {
                renderState.dirty = true
                renderLock.notifyAll()
            }
        }
    }

    fun setTransform(rotX: Float, rotY: Float, zoom: Float, fromGesture: Boolean = false) {
        synchronized(renderLock) {
            if (renderState.rotX != rotX || renderState.rotY != rotY || renderState.zoom != zoom) {
                renderState.rotX = rotX
                renderState.rotY = rotY
                renderState.zoom = zoom
                if (fromGesture) {
                    renderState.lastInteractionMs = SystemClock.uptimeMillis()
                }
                renderState.dirty = true
                renderLock.notifyAll()
            }
        }
    }

    fun setLighting(sunVec: SunDirectionVector, isDark: Boolean, accentColor: Int, selectedColor: Int) {
        synchronized(renderLock) {
            val themeOrColorChanged = renderState.isDark != isDark ||
                renderState.accentColor != accentColor ||
                renderState.selectedColor != selectedColor
            if (renderState.sunVec != sunVec || themeOrColorChanged) {
                renderState.sunVec = sunVec
                renderState.isDark = isDark
                renderState.accentColor = accentColor
                renderState.selectedColor = selectedColor
                if (themeOrColorChanged) renderState.atlasDirty = true
                renderState.dirty = true
                renderLock.notifyAll()
            }
        }
    }

    fun setCities(cities: List<CityItem>, homeCityId: String, selectedCityId: String, density: Float) {
        synchronized(renderLock) {
            val changed = renderState.homeCityId != homeCityId ||
                renderState.selectedCityId != selectedCityId ||
                renderState.density != density ||
                renderState.cities.size != cities.size ||
                renderState.cities.zip(cities).any { (a, b) -> a.id != b.id || a.city != b.city || a.lat != b.lat || a.lon != b.lon }
            if (changed) {
                renderState.cities = cities
                renderState.homeCityId = homeCityId
                renderState.selectedCityId = selectedCityId
                renderState.density = density
                renderState.atlasDirty = true
                renderState.dirty = true
                renderLock.notifyAll()
            }
        }
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        synchronized(renderLock) {
            renderState.widthPx = width
            renderState.heightPx = height
            renderState.dirty = true
        }
        startThread(surface)
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        synchronized(renderLock) {
            renderState.widthPx = width
            renderState.heightPx = height
            renderState.dirty = true
            renderLock.notifyAll()
        }
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        stopThread()
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit

    override fun onDetachedFromWindow() {
        stopThread()
        super.onDetachedFromWindow()
    }

    private fun startThread(surface: SurfaceTexture) {
        stopThread()
        val thread = GlRenderThread(surface)
        glThread = thread
        thread.start()
    }

    private fun stopThread() {
        val thread = glThread ?: return
        glThread = null
        thread.requestExit()
        synchronized(renderLock) { renderLock.notifyAll() }
        runCatching { thread.join(800L) }
    }

    private inner class GlRenderThread(
        private val surfaceTexture: SurfaceTexture
    ) : Thread("DaylightGlobeGL") {

        @Volatile
        private var shouldExit = false

        private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
        private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
        private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE

        // Programs
        private var haloProg = 0
        private var sphereProg = 0
        private var lineProg = 0
        private var blitProg = 0
        private var spriteProg = 0

        // Halo locations
        private var hPosLoc = 0
        private var hHalfSizeLoc = 0
        private var hSphereRLoc = 0
        private var hViewportRLoc = 0
        private var hClipBySphereLoc = 0
        private var hSunScreenLoc = 0
        private var hIsDarkLoc = 0

        // Displaced sphere mesh locations
        private var sPosLoc = 0
        private var sNormLoc = 0
        private var sUvLoc = 0
        private var sDayLoc = 0
        private var sNightLoc = 0
        private var sNormalTexLoc = 0
        private var sHalfSizeLoc = 0
        private var sSphereRLoc = 0
        private var sViewportRLoc = 0
        private var sClipBySphereLoc = 0
        private var sZoomLoc = 0
        private var sCxLoc = 0
        private var sSxLoc = 0
        private var sCyLoc = 0
        private var sSyLoc = 0
        private var sSunDirLoc = 0
        private var sViewDirLoc = 0
        private var sIsDarkLoc = 0

        // Line locations
        private var lVecLoc = 0
        private var lHalfSizeLoc = 0
        private var lSphereRLoc = 0
        private var lCxLoc = 0
        private var lSxLoc = 0
        private var lCyLoc = 0
        private var lSyLoc = 0
        private var lColorLoc = 0
        private var lClipRLoc = 0
        private var lClipBySphereLoc = 0

        // Blit locations
        private var bPosLoc = 0
        private var bTexLoc = 0

        // Sprite locations
        private var spPosLoc = 0
        private var spUvLoc = 0
        private var spHalfSizeLoc = 0
        private var spTexLoc = 0
        private var spAlphaLoc = 0

        // GL Textures
        private var dayTexId = 0
        private var nightTexId = 0
        private var normalTexId = 0
        private var atlasTexId = 0
        private var uploadedTexData: GlobeTextureData? = null
        private var uploadedBorderLines: List<FloatArray>? = null

        // Adaptive offscreen FBO (planet resolution scales cleanly; relief textures stay 1024×512)
        private var fboId = 0
        private var fboColorTexId = 0
        private var fboDepthRbId = 0
        private var fboW = 0
        private var fboH = 0
        private var fboSupported = true
        private var currentResScale = 1.0f
        private var emaFrameMs = 12f
        private var needSettleRefine = false

        // 3-tier displaced planet mesh LODs (LOW 108×54, MED 168×84, HIGH 228×114)
        private var meshLow: MeshBuffers? = null
        private var meshMed: MeshBuffers? = null
        private var meshHigh: MeshBuffers? = null

        // Geometry buffers
        private lateinit var quadBuf: FloatBuffer
        private var graticuleBuf: FloatBuffer? = null
        private var graticuleVertCount = 0
        private var borderBuf: FloatBuffer? = null
        private var borderVertCount = 0
        private val spriteQuadData = FloatArray(16)
        private val spriteQuadBuf: FloatBuffer = ByteBuffer.allocateDirect(16 * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()

        private var citySprites: List<CitySprite> = emptyList()

        fun requestExit() {
            shouldExit = true
        }

        override fun run() {
            if (!initEgl()) {
                post { onGlUnavailable() }
                releaseEgl()
                return
            }
            if (!initGlResources()) {
                post { onGlUnavailable() }
                releaseEgl()
                return
            }

            while (!shouldExit) {
                val tex: GlobeTextureData?
                val borders: List<FloatArray>
                val w: Int
                val h: Int
                val rotX: Float
                val rotY: Float
                val zoom: Float
                val sun: SunDirectionVector
                val isDark: Boolean
                val accent: Int
                val selColor: Int
                val cities: List<CityItem>
                val homeId: String
                val selectedId: String
                val density: Float
                val needAtlas: Boolean
                val lastTouch: Long
                val isRefinePass: Boolean

                synchronized(renderLock) {
                    while (!shouldExit && !renderState.dirty) {
                        if (needSettleRefine) {
                            val elapsed = SystemClock.uptimeMillis() - renderState.lastInteractionMs
                            val waitMs = SETTLE_DELAY_MS - elapsed
                            if (waitMs <= 0L) {
                                // Time to render the crisp settled full-resolution frame
                                break
                            }
                            try {
                                renderLock.wait(waitMs)
                            } catch (_: InterruptedException) {
                                // Continue
                            }
                        } else {
                            try {
                                renderLock.wait()
                            } catch (_: InterruptedException) {
                                // Continue
                            }
                        }
                    }
                    if (shouldExit) break
                    isRefinePass = !renderState.dirty && needSettleRefine
                    renderState.dirty = false
                    tex = renderState.textureData
                    borders = renderState.borderLines
                    w = renderState.widthPx
                    h = renderState.heightPx
                    rotX = renderState.rotX
                    rotY = renderState.rotY
                    zoom = renderState.zoom
                    sun = renderState.sunVec
                    isDark = renderState.isDark
                    accent = renderState.accentColor
                    selColor = renderState.selectedColor
                    cities = renderState.cities
                    homeId = renderState.homeCityId
                    selectedId = renderState.selectedCityId
                    density = renderState.density
                    lastTouch = renderState.lastInteractionMs
                    needAtlas = renderState.atlasDirty
                    if (needAtlas) renderState.atlasDirty = false
                }

                if (w <= 0 || h <= 0) continue

                if (tex != null && tex !== uploadedTexData) {
                    uploadEarthTextures(tex)
                    buildAllMeshLods(tex)
                    uploadedTexData = tex
                    uploadGraticule(tex)
                    uploadBorders(borders, tex)
                    uploadedBorderLines = borders
                } else if (borders !== uploadedBorderLines && tex != null) {
                    uploadBorders(borders, tex)
                    uploadedBorderLines = borders
                }

                if (needAtlas) {
                    rebuildCityAtlas(cities, homeId, selectedId, accent, selColor, density, tex)
                }

                val now = SystemClock.uptimeMillis()
                val interacting = !isRefinePass && lastTouch > 0L && (now - lastTouch) < SETTLE_DELAY_MS

                // Adaptive planet resolution scale (NOT relief!)
                val targetScale = computeAdaptiveResScale(interacting, w, h, zoom)
                currentResScale = if (isRefinePass) {
                    1.0f
                } else if (abs(targetScale - currentResScale) > 0.04f) {
                    targetScale
                } else {
                    currentResScale
                }
                needSettleRefine = interacting && (currentResScale < 0.99f || pickMeshLod(true, w, h, zoom) !== pickMeshLod(false, w, h, zoom))

                val frameStartNs = System.nanoTime()
                drawFrame(w, h, rotX, rotY, zoom, sun, isDark, tex != null, interacting)
                EGL14.eglSwapBuffers(eglDisplay, eglSurface)
                val frameMs = (System.nanoTime() - frameStartNs) / 1_000_000f
                // Smooth EMA frame time for adaptive scaling (ignore huge first-upload spikes)
                if (frameMs < 120f) {
                    emaFrameMs = emaFrameMs * 0.78f + frameMs * 0.22f
                }
            }

            releaseGlResources()
            releaseEgl()
        }

        private fun computeAdaptiveResScale(interacting: Boolean, w: Int, h: Int, zoom: Float): Float {
            if (!interacting) {
                // Settled frame: snap to crisp 1.0x native resolution unless GPU is severely struggling
                return when {
                    emaFrameMs > 42f -> 0.80f
                    emaFrameMs > 30f -> 0.90f
                    else -> 1.0f
                }
            }
            // Active gesture: adapt planet pixel scale to viewport & measured frame budget
            val minDim = minOf(w, h).toFloat()
            val perfScale = when {
                emaFrameMs > 28f -> 0.62f
                emaFrameMs > 20f -> 0.72f
                emaFrameMs > 14f -> 0.80f
                else -> 0.88f
            }
            val sizeAdjust = if (minDim > 1050f && zoom < 1.3f) 0.92f else 1.0f
            return (perfScale * sizeAdjust).coerceIn(0.62f, 0.92f)
        }

        private fun pickMeshLod(interacting: Boolean, w: Int, h: Int, zoom: Float): MeshBuffers? {
            val minDim = minOf(w, h).toFloat()
            val spherePx = minDim * GlobeShaders.SPHERE_BASE_RATIO * 2f * zoom
            return when {
                interacting && emaFrameMs > 18f -> meshLow
                interacting -> if (spherePx > 820f) meshMed else meshLow
                spherePx >= 900f || zoom >= 1.25f -> meshHigh
                spherePx >= 460f -> meshMed
                else -> meshLow
            }
        }

        private fun initEgl(): Boolean {
            eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            if (eglDisplay == EGL14.EGL_NO_DISPLAY) return false
            val version = IntArray(2)
            if (!EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) return false

            val configAttribs = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_DEPTH_SIZE, 16,
                EGL14.EGL_STENCIL_SIZE, 0,
                EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            if (!EGL14.eglChooseConfig(eglDisplay, configAttribs, 0, configs, 0, 1, numConfigs, 0) ||
                numConfigs[0] == 0 || configs[0] == null
            ) {
                Log.e(TAG, "eglChooseConfig failed")
                return false
            }

            val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
            eglContext = EGL14.eglCreateContext(eglDisplay, configs[0], EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
            if (eglContext == EGL14.EGL_NO_CONTEXT) return false

            val surfAttribs = intArrayOf(EGL14.EGL_NONE)
            eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, configs[0], surfaceTexture, surfAttribs, 0)
            if (eglSurface == EGL14.EGL_NO_SURFACE) return false

            return EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)
        }

        private fun initGlResources(): Boolean {
            haloProg = GlobeShaders.compileProgram(GlobeShaders.HALO_VERT, GlobeShaders.HALO_FRAG)
            sphereProg = GlobeShaders.compileProgram(GlobeShaders.SPHERE_MESH_VERT, GlobeShaders.SPHERE_MESH_FRAG)
            lineProg = GlobeShaders.compileProgram(GlobeShaders.LINE_VERT, GlobeShaders.LINE_FRAG)
            blitProg = GlobeShaders.compileProgram(GlobeShaders.BLIT_VERT, GlobeShaders.BLIT_FRAG)
            spriteProg = GlobeShaders.compileProgram(GlobeShaders.SPRITE_VERT, GlobeShaders.SPRITE_FRAG)
            if (haloProg == 0 || sphereProg == 0 || lineProg == 0 || blitProg == 0 || spriteProg == 0) {
                return false
            }

            // Halo locations
            hPosLoc = GLES20.glGetAttribLocation(haloProg, "aPos")
            hHalfSizeLoc = GLES20.glGetUniformLocation(haloProg, "uHalfSize")
            hSphereRLoc = GLES20.glGetUniformLocation(haloProg, "uSphereR")
            hViewportRLoc = GLES20.glGetUniformLocation(haloProg, "uViewportR")
            hClipBySphereLoc = GLES20.glGetUniformLocation(haloProg, "uClipBySphere")
            hSunScreenLoc = GLES20.glGetUniformLocation(haloProg, "uSunScreen")
            hIsDarkLoc = GLES20.glGetUniformLocation(haloProg, "uIsDark")

            // Displaced sphere mesh locations
            sPosLoc = GLES20.glGetAttribLocation(sphereProg, "aPos")
            sNormLoc = GLES20.glGetAttribLocation(sphereProg, "aNormal")
            sUvLoc = GLES20.glGetAttribLocation(sphereProg, "aUv")
            sDayLoc = GLES20.glGetUniformLocation(sphereProg, "uDayTex")
            sNightLoc = GLES20.glGetUniformLocation(sphereProg, "uNightTex")
            sNormalTexLoc = GLES20.glGetUniformLocation(sphereProg, "uNormalWaterTex")
            sHalfSizeLoc = GLES20.glGetUniformLocation(sphereProg, "uHalfSize")
            sSphereRLoc = GLES20.glGetUniformLocation(sphereProg, "uSphereR")
            sViewportRLoc = GLES20.glGetUniformLocation(sphereProg, "uViewportR")
            sClipBySphereLoc = GLES20.glGetUniformLocation(sphereProg, "uClipBySphere")
            sZoomLoc = GLES20.glGetUniformLocation(sphereProg, "uZoom")
            sCxLoc = GLES20.glGetUniformLocation(sphereProg, "uCx")
            sSxLoc = GLES20.glGetUniformLocation(sphereProg, "uSx")
            sCyLoc = GLES20.glGetUniformLocation(sphereProg, "uCy")
            sSyLoc = GLES20.glGetUniformLocation(sphereProg, "uSy")
            sSunDirLoc = GLES20.glGetUniformLocation(sphereProg, "uSunDir")
            sViewDirLoc = GLES20.glGetUniformLocation(sphereProg, "uViewDir")
            sIsDarkLoc = GLES20.glGetUniformLocation(sphereProg, "uIsDark")

            // Line locations
            lVecLoc = GLES20.glGetAttribLocation(lineProg, "aVec")
            lHalfSizeLoc = GLES20.glGetUniformLocation(lineProg, "uHalfSize")
            lSphereRLoc = GLES20.glGetUniformLocation(lineProg, "uSphereR")
            lCxLoc = GLES20.glGetUniformLocation(lineProg, "uCx")
            lSxLoc = GLES20.glGetUniformLocation(lineProg, "uSx")
            lCyLoc = GLES20.glGetUniformLocation(lineProg, "uCy")
            lSyLoc = GLES20.glGetUniformLocation(lineProg, "uSy")
            lColorLoc = GLES20.glGetUniformLocation(lineProg, "uColor")
            lClipRLoc = GLES20.glGetUniformLocation(lineProg, "uClipR")
            lClipBySphereLoc = GLES20.glGetUniformLocation(lineProg, "uClipBySphere")

            // Blit locations
            bPosLoc = GLES20.glGetAttribLocation(blitProg, "aPos")
            bTexLoc = GLES20.glGetUniformLocation(blitProg, "uTex")

            // Sprite locations
            spPosLoc = GLES20.glGetAttribLocation(spriteProg, "aPos")
            spUvLoc = GLES20.glGetAttribLocation(spriteProg, "aUv")
            spHalfSizeLoc = GLES20.glGetUniformLocation(spriteProg, "uHalfSize")
            spTexLoc = GLES20.glGetUniformLocation(spriteProg, "uTex")
            spAlphaLoc = GLES20.glGetUniformLocation(spriteProg, "uAlpha")

            val quad = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
            quadBuf = ByteBuffer.allocateDirect(quad.size * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer()
                .apply { put(quad); position(0) }

            GLES20.glFrontFace(GLES20.GL_CCW)
            GLES20.glCullFace(GLES20.GL_BACK)
            GLES20.glDepthFunc(GLES20.GL_LEQUAL)
            GLES20.glClearColor(0f, 0f, 0f, 0f)
            return true
        }

        private fun ensureFbo(targetW: Int, targetH: Int): Boolean {
            if (!fboSupported) return false
            if (fboId != 0 && abs(targetW - fboW) < 8 && abs(targetH - fboH) < 8) {
                return true
            }
            releaseFbo()
            val fboArr = IntArray(1)
            val texArr = IntArray(1)
            val rbArr = IntArray(1)
            GLES20.glGenFramebuffers(1, fboArr, 0)
            GLES20.glGenTextures(1, texArr, 0)
            GLES20.glGenRenderbuffers(1, rbArr, 0)

            fboId = fboArr[0]
            fboColorTexId = texArr[0]
            fboDepthRbId = rbArr[0]

            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fboColorTexId)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, targetW, targetH, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)

            GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER, fboDepthRbId)
            GLES20.glRenderbufferStorage(GLES20.GL_RENDERBUFFER, GLES20.GL_DEPTH_COMPONENT16, targetW, targetH)

            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboId)
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, fboColorTexId, 0)
            GLES20.glFramebufferRenderbuffer(GLES20.GL_FRAMEBUFFER, GLES20.GL_DEPTH_ATTACHMENT, GLES20.GL_RENDERBUFFER, fboDepthRbId)

            val status = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            if (status != GLES20.GL_FRAMEBUFFER_COMPLETE) {
                Log.w(TAG, "Adaptive FBO incomplete ($status), falling back to direct render")
                releaseFbo()
                fboSupported = false
                return false
            }
            fboW = targetW
            fboH = targetH
            return true
        }

        private fun releaseFbo() {
            if (fboColorTexId != 0) GLES20.glDeleteTextures(1, intArrayOf(fboColorTexId), 0)
            if (fboDepthRbId != 0) GLES20.glDeleteRenderbuffers(1, intArrayOf(fboDepthRbId), 0)
            if (fboId != 0) GLES20.glDeleteFramebuffers(1, intArrayOf(fboId), 0)
            fboId = 0; fboColorTexId = 0; fboDepthRbId = 0; fboW = 0; fboH = 0
        }

        private fun uploadEarthTextures(tex: GlobeTextureData) {
            val w = tex.width
            val h = tex.height
            GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)

            fun createTex(existing: Int): Int {
                val id = if (existing != 0) existing else {
                    val arr = IntArray(1)
                    GLES20.glGenTextures(1, arr, 0)
                    arr[0]
                }
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_REPEAT)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                return id
            }

            // Full 1024×512 textures (relief stays permanently crisp regardless of adaptive planet resolution)
            dayTexId = createTex(dayTexId)
            val dayBytes = tex.packRgbBytes(tex.getDayPixels())
            val dayBuf = ByteBuffer.allocateDirect(dayBytes.size).apply { put(dayBytes); position(0) }
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGB, w, h, 0, GLES20.GL_RGB, GLES20.GL_UNSIGNED_BYTE, dayBuf)

            nightTexId = createTex(nightTexId)
            val nightBytes = tex.packRgbBytes(tex.getNightLightPixels())
            val nightBuf = ByteBuffer.allocateDirect(nightBytes.size).apply { put(nightBytes); position(0) }
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGB, w, h, 0, GLES20.GL_RGB, GLES20.GL_UNSIGNED_BYTE, nightBuf)

            normalTexId = createTex(normalTexId)
            val nwBytes = tex.buildNormalWaterBytes()
            val nwBuf = ByteBuffer.allocateDirect(nwBytes.size).apply { put(nwBytes); position(0) }
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, nwBuf)
        }

        private fun buildAllMeshLods(tex: GlobeTextureData) {
            releaseMeshes()
            meshLow = uploadMesh(GlobeShaders.buildDisplacedSphereMesh(tex, segsLon = 108, segsLat = 54))
            meshMed = uploadMesh(GlobeShaders.buildDisplacedSphereMesh(tex, segsLon = 168, segsLat = 84))
            meshHigh = uploadMesh(GlobeShaders.buildDisplacedSphereMesh(tex, segsLon = 228, segsLat = 114))
        }

        private fun uploadMesh(mesh: GlobeShaders.SphereMesh): MeshBuffers {
            val ids = IntArray(2)
            GLES20.glGenBuffers(2, ids, 0)

            val vBuf: FloatBuffer = ByteBuffer.allocateDirect(mesh.vertices.size * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer()
                .apply { put(mesh.vertices); position(0) }
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, ids[0])
            GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, mesh.vertices.size * 4, vBuf, GLES20.GL_STATIC_DRAW)

            val iBuf: ShortBuffer = ByteBuffer.allocateDirect(mesh.indices.size * 2)
                .order(ByteOrder.nativeOrder())
                .asShortBuffer()
                .apply { put(mesh.indices); position(0) }
            GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, ids[1])
            GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, mesh.indices.size * 2, iBuf, GLES20.GL_STATIC_DRAW)

            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
            GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
            return MeshBuffers(ids[0], ids[1], mesh.indexCount)
        }

        private fun releaseMeshes() {
            listOfNotNull(meshLow, meshMed, meshHigh).forEach { m ->
                GLES20.glDeleteBuffers(2, intArrayOf(m.vboId, m.iboId), 0)
            }
            meshLow = null; meshMed = null; meshHigh = null
        }

        private fun uploadGraticule(tex: GlobeTextureData) {
            val verts = GlobeShaders.buildGraticuleVertices(tex)
            graticuleVertCount = verts.size / 3
            graticuleBuf = ByteBuffer.allocateDirect(verts.size * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer()
                .apply { put(verts); position(0) }
        }

        private fun uploadBorders(lines: List<FloatArray>, tex: GlobeTextureData) {
            val verts = GlobeShaders.buildBorderVertices(lines, tex)
            borderVertCount = verts.size / 3
            borderBuf = if (borderVertCount > 0) {
                ByteBuffer.allocateDirect(verts.size * 4)
                    .order(ByteOrder.nativeOrder())
                    .asFloatBuffer()
                    .apply { put(verts); position(0) }
            } else null
        }

        private fun rebuildCityAtlas(
            cities: List<CityItem>,
            homeId: String,
            selectedId: String,
            accentColor: Int,
            selectedColor: Int,
            density: Float,
            tex: GlobeTextureData?
        ) {
            if (cities.isEmpty()) {
                citySprites = emptyList()
                return
            }

            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 9.5f * density
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xCC091322.toInt()
                style = Paint.Style.FILL
            }
            val pillStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0x33FFFFFF
                style = Paint.Style.STROKE
                strokeWidth = 0.8f * density
            }
            val homePillStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = (selectedColor and 0x00FFFFFF) or 0xCC000000.toInt()
                style = Paint.Style.STROKE
                strokeWidth = 1.25f * density
            }
            val dotFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
            val dotStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.STROKE
                strokeWidth = 1.5f * density
            }
            val homeRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = (selectedColor and 0x00FFFFFF) or 0xE6000000.toInt()
                style = Paint.Style.STROKE
                strokeWidth = 1.4f * density
            }
            val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

            val padH = 5f * density
            val padV = 2f * density
            val gapDotToPill = 2.5f * density
            val pillRadius = 6f * density
            val margin = (4f * density).toInt()
            val fm = textPaint.fontMetrics
            val textH = fm.descent - fm.ascent

            data class LayoutEntry(
                val city: CityItem,
                val selected: Boolean,
                val isHome: Boolean,
                val w: Int,
                val h: Int,
                val dotHaloR: Float,
                val dotR: Float,
                val pillW: Float,
                val pillH: Float,
                val label: String,
                var x: Int = 0,
                var y: Int = 0
            )

            val entries = cities.map { city ->
                val isHome = city.id == homeId
                val isSel = city.id == selectedId
                val dotHaloR = (when {
                    isHome -> 10.5f
                    isSel -> 9.0f
                    else -> 6.5f
                }) * density
                val dotR = (when {
                    isHome -> 5.4f
                    isSel -> 4.8f
                    else -> 3.8f
                }) * density
                val rawName = city.city
                val label = if (rawName.length > 18) rawName.take(17) + "…" else rawName
                val textW = textPaint.measureText(label)
                val pillW = textW + padH * 2f
                val pillH = textH + padV * 2f
                val cellW = (maxOf(dotHaloR * 2f, pillW) + 4f * density).toInt().coerceAtLeast(16)
                val cellH = (dotHaloR * 2f + gapDotToPill + pillH + 3f * density).toInt().coerceAtLeast(16)
                LayoutEntry(city, isSel, isHome, cellW, cellH, dotHaloR, dotR, pillW, pillH, label)
            }

            val atlasW = 1024
            var curX = margin
            var curY = margin
            var shelfH = 0
            for (e in entries) {
                if (curX + e.w + margin > atlasW) {
                    curX = margin
                    curY += shelfH + margin
                    shelfH = 0
                }
                e.x = curX
                e.y = curY
                curX += e.w + margin
                if (e.h > shelfH) shelfH = e.h
            }
            val rawH = curY + shelfH + margin
            val atlasH = nextPow2(rawH).coerceIn(64, 2048)

            val bmp = Bitmap.createBitmap(atlasW, atlasH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val pillRect = RectF()
            val built = ArrayList<CitySprite>(entries.size)

            for (e in entries) {
                val color = if (e.isHome) selectedColor else accentColor
                val centerX = e.x + e.w * 0.5f
                val anchorYLocal = e.dotHaloR + 1.5f * density
                val dotCenterY = e.y + anchorYLocal

                haloPaint.color = (color and 0x00FFFFFF) or 0x52000000
                canvas.drawCircle(centerX, dotCenterY, e.dotHaloR, haloPaint)

                if (e.isHome) {
                    canvas.drawCircle(centerX, dotCenterY, e.dotR + 2.4f * density, homeRingPaint)
                }

                dotFill.color = color
                canvas.drawCircle(centerX, dotCenterY, e.dotR, dotFill)
                canvas.drawCircle(centerX, dotCenterY, e.dotR, dotStroke)

                val pillTop = dotCenterY + e.dotHaloR * 0.72f + gapDotToPill
                pillRect.set(
                    centerX - e.pillW * 0.5f,
                    pillTop,
                    centerX + e.pillW * 0.5f,
                    pillTop + e.pillH
                )
                canvas.drawRoundRect(pillRect, pillRadius, pillRadius, pillPaint)
                canvas.drawRoundRect(
                    pillRect,
                    pillRadius,
                    pillRadius,
                    if (e.isHome) homePillStrokePaint else pillStrokePaint
                )

                val textX = centerX - textPaint.measureText(e.label) * 0.5f
                val baselineY = pillRect.top + padV - fm.ascent
                canvas.drawText(e.label, textX, baselineY, textPaint)

                val latRad = e.city.lat * (PI / 180.0)
                val lonRad = e.city.lon * (PI / 180.0)
                val clat = cos(latRad)
                val elev = tex?.sampleElevationLatLon(e.city.lat, e.city.lon) ?: 0f
                val baseRadius = 1f + elev * GlobeShaders.RELIEF_DISP_SCALE + 0.008f
                built.add(
                    CitySprite(
                        id = e.city.id,
                        vx = (clat * sin(lonRad)).toFloat(),
                        vy = sin(latRad).toFloat(),
                        vz = (clat * cos(lonRad)).toFloat(),
                        baseRadius = baseRadius,
                        selected = e.selected,
                        isHome = e.isHome,
                        widthPx = e.w.toFloat(),
                        heightPx = e.h.toFloat(),
                        anchorXPx = e.w * 0.5f,
                        anchorYPx = anchorYLocal,
                        u0 = e.x.toFloat() / atlasW,
                        v0 = e.y.toFloat() / atlasH,
                        u1 = (e.x + e.w).toFloat() / atlasW,
                        v1 = (e.y + e.h).toFloat() / atlasH
                    )
                )
            }

            if (atlasTexId == 0) {
                val arr = IntArray(1)
                GLES20.glGenTextures(1, arr, 0)
                atlasTexId = arr[0]
            }
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, atlasTexId)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
            bmp.recycle()

            citySprites = built.sortedBy { if (it.isHome) 2 else if (it.selected) 1 else 0 }
        }

        private fun drawFrame(
            screenW: Int,
            screenH: Int,
            rotX: Float,
            rotY: Float,
            zoom: Float,
            sun: SunDirectionVector,
            isDark: Boolean,
            hasTextures: Boolean,
            interacting: Boolean
        ) {
            if (!hasTextures) {
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                GLES20.glViewport(0, 0, screenW, screenH)
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
                return
            }

            val useFbo = currentResScale < 0.99f && ensureFbo(
                (screenW * currentResScale).toInt().coerceAtLeast(160),
                (screenH * currentResScale).toInt().coerceAtLeast(160)
            )
            val rtW = if (useFbo) fboW else screenW
            val rtH = if (useFbo) fboH else screenH

            if (useFbo) {
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboId)
            } else {
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            }

            GLES20.glViewport(0, 0, rtW, rtH)
            GLES20.glDepthMask(true)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)

            val minDim = minOf(rtW, rtH).toFloat()
            val halfW = rtW * 0.5f
            val halfH = rtH * 0.5f
            val viewportR = minDim * GlobeShaders.VIEWPORT_CLIP_RATIO
            val sphereR = minDim * GlobeShaders.SPHERE_BASE_RATIO * zoom
            val clipBySphere = if (zoom <= 1.06f) 1f else 0f

            val cy = cos(rotY.toDouble()).toFloat()
            val sy = sin(rotY.toDouble()).toFloat()
            val cx = cos(rotX.toDouble()).toFloat()
            val sx = sin(rotX.toDouble()).toFloat()

            val viewEx = -cx * sy
            val viewEy = sx
            val viewEz = cx * cy
            val (sunSX, sunSY, sunSZ) = GlobeGeometry.rotateVector(sun.x, sun.y, sun.z, rotX, rotY)

            // Pass 0: Sun-directional outer Rayleigh atmospheric halo behind the displaced planet
            GLES20.glDisable(GLES20.GL_DEPTH_TEST)
            GLES20.glDepthMask(false)
            GLES20.glDisable(GLES20.GL_CULL_FACE)
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)

            GLES20.glUseProgram(haloProg)
            GLES20.glUniform2f(hHalfSizeLoc, halfW, halfH)
            GLES20.glUniform1f(hSphereRLoc, sphereR)
            GLES20.glUniform1f(hViewportRLoc, viewportR)
            GLES20.glUniform1f(hClipBySphereLoc, clipBySphere)
            GLES20.glUniform3f(hSunScreenLoc, sunSX.toFloat(), sunSY.toFloat(), sunSZ.toFloat())
            GLES20.glUniform1f(hIsDarkLoc, if (isDark) 1f else 0f)

            quadBuf.position(0)
            GLES20.glEnableVertexAttribArray(hPosLoc)
            GLES20.glVertexAttribPointer(hPosLoc, 2, GLES20.GL_FLOAT, false, 0, quadBuf)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glDisableVertexAttribArray(hPosLoc)

            // Pass 1: Displaced 3D Earth sphere mesh with full 1024×512 PBR relief
            val mesh = pickMeshLod(interacting, screenW, screenH, zoom)
            if (mesh != null) {
                GLES20.glEnable(GLES20.GL_DEPTH_TEST)
                GLES20.glDepthMask(true)
                GLES20.glEnable(GLES20.GL_CULL_FACE)

                GLES20.glUseProgram(sphereProg)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, dayTexId)
                GLES20.glUniform1i(sDayLoc, 0)

                GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, nightTexId)
                GLES20.glUniform1i(sNightLoc, 1)

                GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, normalTexId)
                GLES20.glUniform1i(sNormalTexLoc, 2)

                GLES20.glUniform2f(sHalfSizeLoc, halfW, halfH)
                GLES20.glUniform1f(sSphereRLoc, sphereR)
                GLES20.glUniform1f(sViewportRLoc, viewportR)
                GLES20.glUniform1f(sClipBySphereLoc, clipBySphere)
                GLES20.glUniform1f(sZoomLoc, zoom)
                GLES20.glUniform1f(sCxLoc, cx)
                GLES20.glUniform1f(sSxLoc, sx)
                GLES20.glUniform1f(sCyLoc, cy)
                GLES20.glUniform1f(sSyLoc, sy)
                GLES20.glUniform3f(sSunDirLoc, sun.x.toFloat(), sun.y.toFloat(), sun.z.toFloat())
                GLES20.glUniform3f(sViewDirLoc, viewEx, viewEy, viewEz)
                GLES20.glUniform1f(sIsDarkLoc, if (isDark) 1f else 0f)

                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, mesh.vboId)
                GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, mesh.iboId)
                val stride = 8 * 4
                GLES20.glEnableVertexAttribArray(sPosLoc)
                GLES20.glEnableVertexAttribArray(sNormLoc)
                GLES20.glEnableVertexAttribArray(sUvLoc)
                GLES20.glVertexAttribPointer(sPosLoc, 3, GLES20.GL_FLOAT, false, stride, 0)
                GLES20.glVertexAttribPointer(sNormLoc, 3, GLES20.GL_FLOAT, false, stride, 12)
                GLES20.glVertexAttribPointer(sUvLoc, 2, GLES20.GL_FLOAT, false, stride, 24)
                GLES20.glDrawElements(GLES20.GL_TRIANGLES, mesh.indexCount, GLES20.GL_UNSIGNED_SHORT, 0)
                GLES20.glDisableVertexAttribArray(sPosLoc)
                GLES20.glDisableVertexAttribArray(sNormLoc)
                GLES20.glDisableVertexAttribArray(sUvLoc)
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
                GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
            }

            // Pass 2: Displaced graticule & Natural Earth borders (depth-tested against 3D mountains!)
            GLES20.glDepthMask(false)
            GLES20.glDisable(GLES20.GL_CULL_FACE)
            GLES20.glUseProgram(lineProg)
            GLES20.glUniform2f(lHalfSizeLoc, halfW, halfH)
            GLES20.glUniform1f(lSphereRLoc, sphereR)
            GLES20.glUniform1f(lCxLoc, cx)
            GLES20.glUniform1f(lSxLoc, sx)
            GLES20.glUniform1f(lCyLoc, cy)
            GLES20.glUniform1f(lSyLoc, sy)
            GLES20.glUniform1f(lClipRLoc, viewportR)
            GLES20.glUniform1f(lClipBySphereLoc, clipBySphere)

            val gBuf = graticuleBuf
            if (gBuf != null && graticuleVertCount > 0) {
                GLES20.glLineWidth(1.0f)
                if (isDark) GLES20.glUniform4f(lColorLoc, 0.62f, 0.82f, 0.98f, 0.14f)
                else GLES20.glUniform4f(lColorLoc, 0.10f, 0.24f, 0.36f, 0.16f)
                gBuf.position(0)
                GLES20.glEnableVertexAttribArray(lVecLoc)
                GLES20.glVertexAttribPointer(lVecLoc, 3, GLES20.GL_FLOAT, false, 0, gBuf)
                GLES20.glDrawArrays(GLES20.GL_LINES, 0, graticuleVertCount)
                GLES20.glDisableVertexAttribArray(lVecLoc)
            }

            val bBuf = borderBuf
            if (bBuf != null && borderVertCount > 0) {
                GLES20.glLineWidth(1.25f)
                if (isDark) GLES20.glUniform4f(lColorLoc, 0.90f, 0.96f, 1.0f, 0.28f)
                else GLES20.glUniform4f(lColorLoc, 1.0f, 1.0f, 1.0f, 0.34f)
                bBuf.position(0)
                GLES20.glEnableVertexAttribArray(lVecLoc)
                GLES20.glVertexAttribPointer(lVecLoc, 3, GLES20.GL_FLOAT, false, 0, bBuf)
                GLES20.glDrawArrays(GLES20.GL_LINES, 0, borderVertCount)
                GLES20.glDisableVertexAttribArray(lVecLoc)
            }

            // Pass 3: If rendered into adaptive FBO, blit smoothly to full native screen
            GLES20.glDisable(GLES20.GL_DEPTH_TEST)
            if (useFbo) {
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                GLES20.glViewport(0, 0, screenW, screenH)
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                GLES20.glDisable(GLES20.GL_BLEND)
                GLES20.glUseProgram(blitProg)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fboColorTexId)
                GLES20.glUniform1i(bTexLoc, 0)
                quadBuf.position(0)
                GLES20.glEnableVertexAttribArray(bPosLoc)
                GLES20.glVertexAttribPointer(bPosLoc, 2, GLES20.GL_FLOAT, false, 0, quadBuf)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                GLES20.glDisableVertexAttribArray(bPosLoc)
                GLES20.glEnable(GLES20.GL_BLEND)
                GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            }

            // Pass 4: Crisp full-native-resolution city pins & pill labels anchored to displaced terrain!
            val sprites = citySprites
            if (sprites.isNotEmpty() && atlasTexId != 0) {
                val scrMinDim = minOf(screenW, screenH).toFloat()
                val scrHalfW = screenW * 0.5f
                val scrHalfH = screenH * 0.5f
                val scrViewportR = scrMinDim * GlobeShaders.VIEWPORT_CLIP_RATIO
                val scrSphereR = scrMinDim * GlobeShaders.SPHERE_BASE_RATIO * zoom
                val maxDist = if (zoom <= 1.06f) scrSphereR * 1.06f else scrViewportR * 0.95f

                GLES20.glUseProgram(spriteProg)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, atlasTexId)
                GLES20.glUniform1i(spTexLoc, 0)
                GLES20.glUniform2f(spHalfSizeLoc, scrHalfW, scrHalfH)
                GLES20.glEnableVertexAttribArray(spPosLoc)
                GLES20.glEnableVertexAttribArray(spUvLoc)

                for (sp in sprites) {
                    val rx = sp.vx * sp.baseRadius
                    val ry = sp.vy * sp.baseRadius
                    val rz = sp.vz * sp.baseRadius
                    val x1 = rx * cy + rz * sy
                    val z1 = -rx * sy + rz * cy
                    val y2 = ry * cx - z1 * sx
                    val z2 = ry * sx + z1 * cx
                    if (z2 <= 0.04f) continue

                    val sxPx = x1 * scrSphereR
                    val syPx = y2 * scrSphereR
                    val dist = sqrt(sxPx * sxPx + syPx * syPx)
                    if (dist > maxDist) continue

                    val horizonAlpha = smoothstep(0.04f, 0.22f, z2 / sp.baseRadius)
                    val edgeAlpha = if (zoom <= 1.06f) 1f else 1f - smoothstep(maxDist - 14f, maxDist, dist)
                    val alpha = (horizonAlpha * edgeAlpha).coerceIn(0f, 1f)
                    if (alpha <= 0.01f) continue

                    val left = sxPx - sp.anchorXPx
                    val right = left + sp.widthPx
                    val top = syPx + sp.anchorYPx
                    val bottom = top - sp.heightPx

                    spriteQuadData[0] = left; spriteQuadData[1] = bottom; spriteQuadData[2] = sp.u0; spriteQuadData[3] = sp.v1
                    spriteQuadData[4] = right; spriteQuadData[5] = bottom; spriteQuadData[6] = sp.u1; spriteQuadData[7] = sp.v1
                    spriteQuadData[8] = left; spriteQuadData[9] = top; spriteQuadData[10] = sp.u0; spriteQuadData[11] = sp.v0
                    spriteQuadData[12] = right; spriteQuadData[13] = top; spriteQuadData[14] = sp.u1; spriteQuadData[15] = sp.v0

                    spriteQuadBuf.position(0)
                    spriteQuadBuf.put(spriteQuadData)
                    spriteQuadBuf.position(0)
                    GLES20.glVertexAttribPointer(spPosLoc, 2, GLES20.GL_FLOAT, false, 16, spriteQuadBuf)
                    spriteQuadBuf.position(2)
                    GLES20.glVertexAttribPointer(spUvLoc, 2, GLES20.GL_FLOAT, false, 16, spriteQuadBuf)
                    GLES20.glUniform1f(spAlphaLoc, alpha)
                    GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                }

                GLES20.glDisableVertexAttribArray(spPosLoc)
                GLES20.glDisableVertexAttribArray(spUvLoc)
            }
        }

        private fun releaseGlResources() {
            if (eglDisplay == EGL14.EGL_NO_DISPLAY) return
            runCatching {
                releaseFbo()
                releaseMeshes()
                val texIds = intArrayOf(dayTexId, nightTexId, normalTexId, atlasTexId).filter { it != 0 }.toIntArray()
                if (texIds.isNotEmpty()) GLES20.glDeleteTextures(texIds.size, texIds, 0)
                if (haloProg != 0) GLES20.glDeleteProgram(haloProg)
                if (sphereProg != 0) GLES20.glDeleteProgram(sphereProg)
                if (lineProg != 0) GLES20.glDeleteProgram(lineProg)
                if (blitProg != 0) GLES20.glDeleteProgram(blitProg)
                if (spriteProg != 0) GLES20.glDeleteProgram(spriteProg)
            }
            dayTexId = 0; nightTexId = 0; normalTexId = 0; atlasTexId = 0
            haloProg = 0; sphereProg = 0; lineProg = 0; blitProg = 0; spriteProg = 0
        }

        private fun releaseEgl() {
            if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, eglSurface)
                if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglDisplay, eglContext)
                EGL14.eglTerminate(eglDisplay)
            }
            eglDisplay = EGL14.EGL_NO_DISPLAY
            eglContext = EGL14.EGL_NO_CONTEXT
            eglSurface = EGL14.EGL_NO_SURFACE
        }
    }

    private companion object {
        const val TAG = "GlobeGlTextureView"
        const val SETTLE_DELAY_MS = 140L

        fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
            val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
            return t * t * (3f - 2f * t)
        }

        fun nextPow2(v: Int): Int {
            var n = 1
            while (n < v) n = n shl 1
            return n
        }
    }
}
