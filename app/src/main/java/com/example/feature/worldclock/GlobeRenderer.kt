package com.example.feature.worldclock

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.example.design.DaylightTheme
import com.example.domain.CityItem
import com.example.domain.TimeFormatting
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.sqrt

@Composable
fun GlobeTimeScrubber(
    offsetMinutes: Int,
    onOffsetChange: (Int) -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = DaylightTheme.colors
    val nowLabel = stringResource(R.string.world_now)
    val hoursFormat = stringResource(R.string.globe_offset_hours_fmt)
    val label = remember(offsetMinutes, nowLabel, hoursFormat) {
        TimeFormatting.formatGlobeOffsetLabel(offsetMinutes, nowLabel, hoursFormat)
    }
    val scrubCd = stringResource(R.string.world_scrub_utc_cd)
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Slider(
            value = offsetMinutes.toFloat(),
            onValueChange = { raw ->
                val snapped = (raw / 15f).roundToIntSafe() * 15
                onOffsetChange(snapped)
            },
            valueRange = -720f..720f,
            colors = SliderDefaults.colors(
                thumbColor = c.accent,
                activeTrackColor = c.accent,
                inactiveTrackColor = c.surface3
            ),
            modifier = Modifier
                .weight(1f)
                .semantics { contentDescription = scrubCd }
                .testTag("globe_time_scrubber")
        )
        Text(
            text = label,
            fontSize = 11.sp,
            color = c.muted,
            maxLines = 1
        )
        IconButton(
            onClick = onReset,
            modifier = Modifier.testTag("globe_reset_button")
        ) {
            Icon(
                imageVector = Icons.Rounded.Refresh,
                contentDescription = stringResource(R.string.world_reset_globe_cd),
                tint = c.text,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

private fun Float.roundToIntSafe(): Int = kotlin.math.round(this).toInt()

@Composable
fun GlobeViewport(
    cities: List<CityItem>,
    homeCityId: String,
    selectedCityId: String,
    rotX: Float,
    rotY: Float,
    zoom: Float,
    simInstantMillis: Long,
    offsetMinutes: Int,
    maxSphereSize: Dp,
    onTransform: (rotX: Float, rotY: Float, zoom: Float) -> Unit,
    onCityClick: (String) -> Unit,
    onOffsetChange: (Int) -> Unit,
    onResetGlobe: () -> Unit,
    onAddCity: () -> Unit,
    showAddCityControl: Boolean = false,
    modifier: Modifier = Modifier
) {
    val c = DaylightTheme.colors
    val cardRadius = DaylightTheme.shapes.cardRadius

    Surface(
        shape = RoundedCornerShape(cardRadius),
        color = c.surface,
        border = BorderStroke(1.dp, c.border),
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(cardRadius))
    ) {
        Box(
            modifier = Modifier
                .background(
                    Brush.radialGradient(
                        colors = listOf(c.secondary.copy(alpha = 0.08f), c.surface),
                        radius = 700f
                    )
                )
                .padding(12.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (showAddCityControl) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = onAddCity,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("globe_add_city_button")
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .background(c.surface3, CircleShape)
                                    .border(1.dp, c.border, CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Add,
                                    contentDescription = stringResource(R.string.world_add_city),
                                    tint = c.text,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }

                BoxWithConstraints(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    val diameter = min(maxSphereSize, maxWidth).coerceAtLeast(160.dp)
                    GlobeRenderer(
                        cities = cities,
                        homeCityId = homeCityId,
                        selectedCityId = selectedCityId,
                        rotX = rotX,
                        rotY = rotY,
                        zoom = zoom,
                        simInstantMillis = simInstantMillis,
                        diameter = diameter,
                        onTransform = onTransform,
                        onCityClick = onCityClick
                    )
                }

                GlobeTimeScrubber(
                    offsetMinutes = offsetMinutes,
                    onOffsetChange = onOffsetChange,
                    onReset = onResetGlobe
                )
            }
        }
    }
}

/**
 * Full-resolution hardware-accelerated Earth globe powered by OpenGL ES 2.0 [GlobeGlTextureView]:
 * - Crisp native display pixels (no low-res bitmap stretching or pixelation)
 * - Zero-lag atomic rendering: sphere, lighting, graticule, country borders, and city pins/labels
 *   all render together inside the exact same GL frame
 * - Direct gesture-to-GL wake-up (no Compose recompositions during drag or pinch)
 * - Debounced ViewModel transform commit after interaction settles
 */
@Composable
fun GlobeRenderer(
    cities: List<CityItem>,
    homeCityId: String,
    selectedCityId: String,
    rotX: Float,
    rotY: Float,
    zoom: Float,
    simInstantMillis: Long,
    diameter: Dp,
    onTransform: (rotX: Float, rotY: Float, zoom: Float) -> Unit,
    onCityClick: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = DaylightTheme.colors
    val isDark = c.isDark
    val context = LocalContext.current
    val density = LocalDensity.current
    val densityF = density.density
    val diameterPx = with(density) { diameter.toPx() }
    val hitRadiusPx = with(density) { 28.dp.toPx() }
    val globeCities = remember(cities) { cities.filter { it.hasVerifiedCoordinates } }

    val geoData = remember(context) { WorldGeoData.load(context) }
    var textureData by remember { mutableStateOf<GlobeTextureData?>(null) }
    var glUnavailable by remember { mutableStateOf(false) }

    LaunchedEffect(context) {
        textureData = withContext(Dispatchers.Default) { GlobeTextureData.load(context) }
    }

    val sunVec = remember(simInstantMillis / 60_000L) {
        TimeFormatting.computeSunDirection(simInstantMillis)
    }

    // Mutable local gesture holder avoids ViewModel/Compose recomposition churn on every touch frame
    val rotXState = remember { mutableFloatStateOf(rotX) }
    val rotYState = remember { mutableFloatStateOf(rotY) }
    val zoomState = remember { mutableFloatStateOf(zoom) }
    val lastInteractionMs = remember { mutableLongStateOf(0L) }
    val pendingCommitSeq = remember { mutableIntStateOf(0) }

    var glViewRef by remember { mutableStateOf<GlobeGlTextureView?>(null) }

    val currentCities by rememberUpdatedState(globeCities)
    val currentOnCityClick by rememberUpdatedState(onCityClick)
    val currentOnTransform by rememberUpdatedState(onTransform)
    val currentDiameterPx by rememberUpdatedState(diameterPx)

    // Sync external resets (e.g., reset button) when user isn't actively dragging
    LaunchedEffect(rotX, rotY, zoom) {
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastInteractionMs.longValue > 260L) {
            if (rotXState.floatValue != rotX || rotYState.floatValue != rotY || zoomState.floatValue != zoom) {
                rotXState.floatValue = rotX
                rotYState.floatValue = rotY
                zoomState.floatValue = zoom
                glViewRef?.setTransform(rotX, rotY, zoom)
            }
        }
    }

    // Debounced commit of gesture transforms back to ViewModel (prevents recomposing cards mid-drag)
    LaunchedEffect(pendingCommitSeq.intValue) {
        if (pendingCommitSeq.intValue == 0) return@LaunchedEffect
        delay(180L)
        currentOnTransform(rotXState.floatValue, rotYState.floatValue, zoomState.floatValue)
    }

    val accentArgb = c.accent.toArgb()
    val selectedArgb = c.teal.toArgb()

    // Push latest lighting/assets/cities immediately whenever they change
    LaunchedEffect(glViewRef, textureData, geoData) {
        glViewRef?.setStaticAssets(textureData, geoData.borderLines)
    }
    LaunchedEffect(glViewRef, sunVec, isDark, accentArgb, selectedArgb) {
        glViewRef?.setLighting(sunVec, isDark, accentArgb, selectedArgb)
    }
    LaunchedEffect(glViewRef, globeCities, homeCityId, selectedCityId, densityF) {
        glViewRef?.setCities(globeCities, homeCityId, selectedCityId, densityF)
    }

    val globeCd = stringResource(R.string.world_globe_cd)

    Box(
        modifier = modifier
            .size(diameter)
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, gestureZoom, _ ->
                    val z = zoomState.floatValue.coerceAtLeast(1f)
                    val dragScale = 0.0068f / z
                    val nextY = rotYState.floatValue + pan.x * dragScale
                    val nextX = (rotXState.floatValue + pan.y * dragScale).coerceIn(-1.45f, 1.45f)
                    val nextZ = (zoomState.floatValue * gestureZoom).coerceIn(0.85f, 2.5f)
                    rotXState.floatValue = nextX
                    rotYState.floatValue = nextY
                    zoomState.floatValue = nextZ
                    lastInteractionMs.longValue = android.os.SystemClock.uptimeMillis()
                    glViewRef?.setTransform(nextX, nextY, nextZ, fromGesture = true)
                    pendingCommitSeq.intValue++
                }
            }
            .pointerInput(Unit) {
                detectTapGestures { tapOffset ->
                    val sizePx = currentDiameterPx
                    val z = zoomState.floatValue
                    val rX = rotXState.floatValue
                    val rY = rotYState.floatValue
                    val viewportR = sizePx * GlobeShaders.VIEWPORT_CLIP_RATIO
                    val sphereR = sizePx * GlobeShaders.SPHERE_BASE_RATIO * z
                    val maxDist = if (z <= 1.06f) sphereR * 1.06f else viewportR * 0.95f
                    val half = sizePx * 0.5f
                    val tex = textureData

                    var bestId: String? = null
                    var bestDist = hitRadiusPx
                    for (city in currentCities) {
                        val elev = tex?.sampleElevationLatLon(city.lat, city.lon) ?: 0f
                        val rad = 1f + elev * GlobeShaders.RELIEF_DISP_SCALE + 0.008f
                        val pt = GlobeGeometry.projectLatLon(city.lat, city.lon, rX, rY, rad)
                        if (pt.z <= 0.04f) continue
                        val sx = pt.x * sphereR
                        val sy = pt.y * sphereR
                        if (sqrt(sx * sx + sy * sy) > maxDist) continue
                        val pinScreenX = half + sx
                        val pinScreenY = half - sy
                        val dx = tapOffset.x - pinScreenX
                        val dy = tapOffset.y - pinScreenY
                        val d = sqrt(dx * dx + dy * dy)
                        if (d < bestDist) {
                            bestDist = d
                            bestId = city.id
                        }
                    }
                    bestId?.let { currentOnCityClick(it) }
                }
            }
            .semantics { contentDescription = globeCd }
            .testTag("globe_viewport_sphere")
    ) {
        if (!glUnavailable) {
            AndroidView(
                factory = { ctx ->
                    GlobeGlTextureView(
                        context = ctx,
                        onGlUnavailable = { glUnavailable = true }
                    ).apply {
                        setStaticAssets(textureData, geoData.borderLines)
                        setLighting(sunVec, isDark, accentArgb, selectedArgb)
                        setCities(globeCities, homeCityId, selectedCityId, densityF)
                        setTransform(rotXState.floatValue, rotYState.floatValue, zoomState.floatValue)
                        glViewRef = this
                    }
                },
                update = { view ->
                    if (glViewRef !== view) glViewRef = view
                },
                modifier = Modifier.fillMaxSize()
            )
        } else {
            // Ultra-rare EGL-unavailable fallback
            Canvas(modifier = Modifier.fillMaxSize()) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val r = size.minDimension * 0.448f * zoomState.floatValue
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFF153F67), Color(0xFF0C243E), Color(0xFF061322)),
                        center = center,
                        radius = r
                    ),
                    radius = r,
                    center = center
                )
            }
        }
    }
}
