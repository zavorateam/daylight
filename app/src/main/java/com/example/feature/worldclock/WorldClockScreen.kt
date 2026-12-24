package com.example.feature.worldclock

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.design.ActionButton
import com.example.design.ActionVariant
import com.example.design.AddActionCard
import com.example.design.DaylightTextField
import com.example.design.DaylightTheme
import com.example.design.HybridClock
import com.example.design.OptionChipGroup
import com.example.design.SheetOptionRow
import com.example.design.UiBodyFontFamily
import com.example.domain.AnalogDial
import com.example.domain.CityItem
import com.example.domain.ClockFormat
import com.example.domain.ClockStyle
import com.example.domain.TimeFormatting
import com.example.domain.WindowWidthClass
import com.example.domain.WorldMode
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import kotlinx.coroutines.flow.collect

@Composable
fun WorldClockScreen(
    windowClass: WindowWidthClass,
    mode: WorldMode,
    cities: List<CityItem>,
    homeCityId: String,
    selectedCityId: String,
    cityClockOverrides: Map<String, ClockStyle>,
    globalClockStyle: ClockStyle,
    clockFormat: ClockFormat,
    showSeconds: Boolean,
    analogDial: AnalogDial,
    rotX: Float,
    rotY: Float,
    zoom: Float,
    globeTimeOffsetMin: Int,
    nowEpochMs: Long,
    onSelectMode: (WorldMode) -> Unit,
    onTransformGlobe: (Float, Float, Float) -> Unit,
    onOffsetChange: (Int) -> Unit,
    onResetGlobe: () -> Unit,
    onSelectCity: (String) -> Unit,
    onAddCity: () -> Unit,
    modifier: Modifier = Modifier
) {
    val simInstantMs = nowEpochMs + globeTimeOffsetMin * 60_000L
    val homeZone = remember(cities, homeCityId) {
        cities.firstOrNull { it.id == homeCityId }?.zoneId ?: java.util.TimeZone.getDefault().id
    }
    // Always place the home city first so the hero card smoothly collapses as the user scrolls past it
    val orderedCities = remember(cities, homeCityId) {
        val home = cities.firstOrNull { it.id == homeCityId }
        if (home == null) cities else listOf(home) + cities.filterNot { it.id == homeCityId }
    }

    val reduceMotion = DaylightTheme.scale.reduceMotion
    val pagerState = rememberPagerState(
        initialPage = worldModes.indexOf(mode).coerceAtLeast(0),
        pageCount = { worldModes.size }
    )
    val currentMode by rememberUpdatedState(mode)
    val selectMode by rememberUpdatedState(onSelectMode)
    var programmaticPage by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(mode, reduceMotion) {
        val targetPage = worldModes.indexOf(mode).coerceAtLeast(0)
        if (pagerState.settledPage != targetPage) {
            programmaticPage = targetPage
            try {
                if (reduceMotion) pagerState.scrollToPage(targetPage) else pagerState.animateScrollToPage(targetPage)
            } finally {
                programmaticPage = null
            }
        }
    }
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.collect { page ->
            val pendingProgrammaticPage = programmaticPage
            if (pendingProgrammaticPage != null) {
                if (page == pendingProgrammaticPage) {
                    programmaticPage = null
                } else if (worldModes[page] != currentMode) {
                    programmaticPage = null
                    selectMode(worldModes[page])
                }
            } else if (worldModes[page] != currentMode) {
                selectMode(worldModes[page])
            }
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val availW = maxWidth
        val availH = maxHeight

        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            WorldClockTabs(
                selectedMode = mode,
                onSelectMode = onSelectMode
            )

            HorizontalPager(
                state = pagerState,
                modifier = Modifier.weight(1f).fillMaxWidth().testTag("world_mode_pager"),
                key = { worldModes[it] }
            ) { page ->
                val pageMode = worldModes[page]
                val useSideBySide = (windowClass >= WindowWidthClass.MEDIUM || availW >= 620.dp) &&
                    pageMode == WorldMode.COMBINED
                Column(modifier = Modifier.fillMaxSize().testTag("world_mode_page_${pageMode.name.lowercase()}")) {
                    when {
                        pageMode == WorldMode.GLOBE -> {
                            val sphereMax = min(availW - 24.dp, availH - 270.dp).coerceAtLeast(200.dp)
                            Column(
                                modifier = Modifier.weight(1f).widthIn(max = 1280.dp).fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier.weight(1f).fillMaxWidth(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    GlobeViewport(
                                        cities = orderedCities,
                                        homeCityId = homeCityId,
                                        selectedCityId = selectedCityId,
                                        rotX = rotX,
                                        rotY = rotY,
                                        zoom = zoom,
                                        simInstantMillis = simInstantMs,
                                        offsetMinutes = globeTimeOffsetMin,
                                        maxSphereSize = sphereMax,
                                        onTransform = onTransformGlobe,
                                        onCityClick = onSelectCity,
                                        onOffsetChange = onOffsetChange,
                                        onResetGlobe = onResetGlobe,
                                        onAddCity = onAddCity,
                                        showAddCityControl = true
                                    )
                                }
                            }
                        }

                        useSideBySide -> {
                            val sphereMax = min((availW * 0.50f) - 36.dp, availH - 196.dp).coerceAtLeast(220.dp)
                            Row(
                                modifier = Modifier.weight(1f).widthIn(max = 1400.dp).fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                GlobeViewport(
                                    cities = orderedCities,
                                    homeCityId = homeCityId,
                                    selectedCityId = selectedCityId,
                                    rotX = rotX,
                                    rotY = rotY,
                                    zoom = zoom,
                                    simInstantMillis = simInstantMs,
                                    offsetMinutes = globeTimeOffsetMin,
                                    maxSphereSize = sphereMax,
                                    onTransform = onTransformGlobe,
                                    onCityClick = onSelectCity,
                                    onOffsetChange = onOffsetChange,
                                    onResetGlobe = onResetGlobe,
                                    onAddCity = onAddCity,
                                    modifier = Modifier.weight(1.1f)
                                )
                                AdaptiveCityList(
                                    cities = orderedCities,
                                    homeCityId = homeCityId,
                                    homeZoneId = homeZone,
                                    selectedCityId = selectedCityId,
                                    simInstantMs = simInstantMs,
                                    cityClockOverrides = cityClockOverrides,
                                    globalClockStyle = globalClockStyle,
                                    clockFormat = clockFormat,
                                    showSeconds = showSeconds,
                                    analogDial = analogDial,
                                    showAddAction = true,
                                    onCityClick = onSelectCity,
                                    onAddCity = onAddCity,
                                    showContainerFrame = true,
                                    modifier = Modifier.weight(0.9f).fillMaxHeight()
                                )
                            }
                        }

                        pageMode == WorldMode.COMBINED -> {
                            val sphereMax = min(availW - 24.dp, (availH * 0.56f).coerceAtLeast(200.dp))
                            Column(
                                modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                GlobeViewport(
                                    cities = orderedCities,
                                    homeCityId = homeCityId,
                                    selectedCityId = selectedCityId,
                                    rotX = rotX,
                                    rotY = rotY,
                                    zoom = zoom,
                                    simInstantMillis = simInstantMs,
                                    offsetMinutes = globeTimeOffsetMin,
                                    maxSphereSize = sphereMax,
                                    onTransform = onTransformGlobe,
                                    onCityClick = onSelectCity,
                                    onOffsetChange = onOffsetChange,
                                    onResetGlobe = onResetGlobe,
                                    onAddCity = onAddCity
                                )
                                CityStrip(
                                    cities = orderedCities,
                                    homeCityId = homeCityId,
                                    homeZoneId = homeZone,
                                    selectedCityId = selectedCityId,
                                    simInstantMs = simInstantMs,
                                    cityClockOverrides = cityClockOverrides,
                                    globalClockStyle = globalClockStyle,
                                    clockFormat = clockFormat,
                                    showSeconds = showSeconds,
                                    analogDial = analogDial,
                                    onCityClick = onSelectCity,
                                    onAddCity = onAddCity
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                            }
                        }

                        else -> {
                            AdaptiveCityList(
                                cities = orderedCities,
                                homeCityId = homeCityId,
                                homeZoneId = homeZone,
                                selectedCityId = selectedCityId,
                                simInstantMs = simInstantMs,
                                cityClockOverrides = cityClockOverrides,
                                globalClockStyle = globalClockStyle,
                                clockFormat = clockFormat,
                                showSeconds = showSeconds,
                                analogDial = analogDial,
                                showAddAction = true,
                                onCityClick = onSelectCity,
                                onAddCity = onAddCity,
                                modifier = Modifier.weight(1f).widthIn(max = 1400.dp).fillMaxWidth()
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Horizontal city strip where the home timezone card starts at 1.5x width and 2x height
 * of a standard card, smoothly animating down to standard size as the user scrolls past it.
 * Once more than half of the home card is scrolled off-screen, it is at normal (1x, 1x) size.
 */
@Composable
fun CityStrip(
    cities: List<CityItem>,
    homeCityId: String,
    homeZoneId: String,
    selectedCityId: String,
    simInstantMs: Long,
    cityClockOverrides: Map<String, ClockStyle>,
    globalClockStyle: ClockStyle,
    clockFormat: ClockFormat,
    showSeconds: Boolean,
    analogDial: AnalogDial,
    onCityClick: (String) -> Unit,
    onAddCity: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val c = DaylightTheme.colors
    val reduceMotion = DaylightTheme.scale.reduceMotion
    val listState = rememberLazyListState()
    val density = LocalDensity.current

    var lastHomeCityId by remember { mutableStateOf(homeCityId) }
    LaunchedEffect(homeCityId) {
        if (lastHomeCityId != homeCityId) {
            lastHomeCityId = homeCityId
            if (reduceMotion) listState.scrollToItem(0) else listState.animateScrollToItem(0)
        }
    }

    val baseWidth = 156.dp
    val baseHeight = 78.dp
    val expandedWidth = baseWidth * 1.5f  // exact 1.5x
    val expandedHeight = baseHeight * 2f  // exact 2.0x
    val halfExpandedWidthPx = with(density) { (expandedWidth * 0.5f).toPx() }.coerceAtLeast(1f)

    val rawCollapse by remember(listState, halfExpandedWidthPx) {
        derivedStateOf {
            if (listState.firstVisibleItemIndex > 0) 1f
            else (listState.firstVisibleItemScrollOffset / halfExpandedWidthPx).coerceIn(0f, 1f)
        }
    }
    val collapse by animateFloatAsState(
        targetValue = rawCollapse,
        animationSpec = tween(durationMillis = if (reduceMotion) 0 else 110),
        label = "home_strip_collapse"
    )

    LazyRow(
        state = listState,
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
        contentPadding = PaddingValues(horizontal = 2.dp)
    ) {
        items(cities, key = { it.id }) { city ->
            val isHome = city.id == homeCityId
            val effectiveStyle = cityClockOverrides[city.id] ?: globalClockStyle
            val locale = androidx.compose.ui.platform.LocalContext.current.resources.configuration.locales[0]
                ?: java.util.Locale.getDefault()
            val timeData = remember(city.zoneId, homeZoneId, simInstantMs / 1000L, clockFormat, showSeconds, locale) {
                TimeFormatting.computeCityTimeData(
                    zoneId = city.zoneId,
                    homeZoneId = homeZoneId,
                    instantMillis = simInstantMs,
                    clockFormat = clockFormat,
                    showSeconds = showSeconds,
                    locale = locale
                )
            }
            val isSelected = city.id == selectedCityId
            val favoriteState = if (city.isFavorite) stringResource(R.string.world_favorite) else null

            val cardWidth = if (isHome) lerp(expandedWidth, baseWidth, collapse) else baseWidth
            val cardHeight = if (isHome) lerp(expandedHeight, baseHeight, collapse) else baseHeight
            val expandFactor = if (isHome) 1f - collapse else 0f
            val timeFontSp = (20f + 18f * expandFactor).sp
            val titleFontSp = if (isHome) (15f + 9f * expandFactor).sp else 13.sp

            val cardRadius = DaylightTheme.shapes.cardRadius
            Surface(
                onClick = { onCityClick(city.id) },
                shape = RoundedCornerShape(cardRadius),
                color = when {
                    isHome -> c.accent.copy(alpha = 0.14f)
                    isSelected -> c.secondary.copy(alpha = 0.16f)
                    else -> c.surface
                },
                border = BorderStroke(
                    width = if (isHome) 1.5.dp else 1.dp,
                    color = when {
                        isHome -> c.accent.copy(alpha = 0.65f)
                        isSelected -> c.secondary.copy(alpha = 0.55f)
                        else -> c.border
                    }
                ),
                modifier = Modifier
                    .width(cardWidth)
                    .height(cardHeight)
                    .semantics { favoriteState?.let { stateDescription = it } }
                    .testTag("city_strip_${city.id}")
            ) {
                if (isHome && expandFactor > 0.35f) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = city.displayName,
                                fontFamily = UiBodyFontFamily,
                                fontSize = titleFontSp,
                                lineHeight = (18f + 10f * expandFactor).sp,
                                letterSpacing = (-0.4).sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = c.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (city.isFavorite) {
                                Icon(
                                    imageVector = Icons.Rounded.Star,
                                    contentDescription = null,
                                    tint = c.warning,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = timeData.dateText,
                                    fontSize = 11.sp,
                                    color = c.muted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = timeData.utcOffsetLabel,
                                    fontSize = 10.sp,
                                    color = c.accent,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            HybridClock(
                                timeText = timeData.timeText,
                                dateText = null,
                                hour = timeData.hour24,
                                minute = timeData.minute,
                                second = timeData.second,
                                style = effectiveStyle,
                                analogSize = if (effectiveStyle == ClockStyle.ANALOG) {
                                    lerp(44.dp, 86.dp, expandFactor)
                                } else {
                                    lerp(30.dp, 46.dp, expandFactor)
                                },
                                digitalFontSize = if (effectiveStyle == ClockStyle.HYBRID) {
                                    (16f + 10f * expandFactor).sp
                                } else {
                                    timeFontSp
                                },
                                dial = analogDial,
                                showSeconds = showSeconds
                            )
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 11.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = city.displayName,
                                    style = MaterialTheme.typography.titleSmall.copy(
                                        fontSize = if (isHome) 15.sp else MaterialTheme.typography.titleSmall.fontSize,
                                        fontWeight = if (isHome) FontWeight.Bold else MaterialTheme.typography.titleSmall.fontWeight
                                    ),
                                    color = c.text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (city.isFavorite) {
                                    Icon(
                                        imageVector = Icons.Rounded.Star,
                                        contentDescription = null,
                                        tint = c.warning,
                                        modifier = Modifier.size(12.dp)
                                    )
                                }
                            }
                            Text(
                                text = timeData.utcOffsetLabel,
                                fontSize = 10.sp,
                                color = c.muted,
                                maxLines = 1
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        HybridClock(
                            timeText = timeData.timeText,
                            dateText = null,
                            hour = timeData.hour24,
                            minute = timeData.minute,
                            second = timeData.second,
                            style = effectiveStyle,
                            analogSize = if (effectiveStyle == ClockStyle.HYBRID) 26.dp else 46.dp,
                            digitalFontSize = if (effectiveStyle == ClockStyle.HYBRID) 15.sp else timeFontSp,
                            dial = analogDial,
                            showSeconds = showSeconds
                        )
                    }
                }
            }
        }
        item(key = "city_strip_add") {
            AddActionCard(
                label = stringResource(R.string.world_add_city),
                onClick = onAddCity,
                compact = true,
                testTag = "city_strip_add_button",
                modifier = if (cities.isEmpty()) {
                    Modifier
                        .fillParentMaxWidth()
                        .height(92.dp)
                } else {
                    Modifier
                        .width(baseWidth)
                        .height(baseHeight)
                }
            )
        }
    }
}

/**
 * Adaptive vertical city list (1, 2, or 3 columns depending on available width).
 * The home city card starts at 2x height and wider hero span, smoothly collapsing to
 * standard card height once more than half of it has scrolled off-screen.
 */
@Composable
fun AdaptiveCityList(
    cities: List<CityItem>,
    homeCityId: String,
    homeZoneId: String,
    selectedCityId: String,
    simInstantMs: Long,
    cityClockOverrides: Map<String, ClockStyle>,
    globalClockStyle: ClockStyle,
    clockFormat: ClockFormat,
    showSeconds: Boolean,
    analogDial: AnalogDial,
    showAddAction: Boolean,
    onCityClick: (String) -> Unit,
    onAddCity: () -> Unit,
    showContainerFrame: Boolean = false,
    modifier: Modifier = Modifier
) {
    val c = DaylightTheme.colors
    val reduceMotion = DaylightTheme.scale.reduceMotion
    val listState = rememberLazyListState()
    val density = LocalDensity.current

    var lastHomeCityId by remember { mutableStateOf(homeCityId) }
    LaunchedEffect(homeCityId) {
        if (lastHomeCityId != homeCityId) {
            lastHomeCityId = homeCityId
            if (reduceMotion) listState.scrollToItem(0) else listState.animateScrollToItem(0)
        }
    }

    val baseHeight = 78.dp
    val expandedHeight = baseHeight * 2f // exact 2x height
    val halfExpandedHeightPx = with(density) { (expandedHeight * 0.5f).toPx() }.coerceAtLeast(1f)

    val homeItemIndex = 0
    val rawCollapse by remember(listState, homeItemIndex, halfExpandedHeightPx) {
        derivedStateOf {
            when {
                listState.firstVisibleItemIndex > homeItemIndex -> 1f
                listState.firstVisibleItemIndex < homeItemIndex -> 0f
                else -> (listState.firstVisibleItemScrollOffset / halfExpandedHeightPx).coerceIn(0f, 1f)
            }
        }
    }
    val collapse by animateFloatAsState(
        targetValue = rawCollapse,
        animationSpec = tween(durationMillis = if (reduceMotion) 0 else 110),
        label = "home_list_collapse"
    )

    val homeCity = cities.firstOrNull { it.id == homeCityId }
    val otherCities = remember(cities, homeCityId) { cities.filterNot { it.id == homeCityId } }

    val listContent: @Composable () -> Unit = {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val cols = when {
                maxWidth >= 900.dp -> 3
                maxWidth >= 500.dp -> 2
                else -> 1
            }
            val gridSlots: List<CityItem?> = remember(otherCities, showAddAction, cities) {
                if (cities.isEmpty()) emptyList()
                else if (showAddAction) otherCities.map<CityItem, CityItem?> { it } + null
                else otherCities
            }
            val rows = remember(gridSlots, cols) { gridSlots.chunked(cols) }

            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = if (showContainerFrame) {
                    PaddingValues(10.dp)
                } else {
                    PaddingValues(vertical = 4.dp)
                },
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (homeCity != null) {
                    item(key = "home_${homeCity.id}") {
                        val expandFactor = 1f - collapse
                        val heroHeight = lerp(expandedHeight, baseHeight, collapse)
                        CityRow(
                            city = homeCity,
                            isHome = true,
                            isSelected = homeCity.id == selectedCityId,
                            homeZoneId = homeZoneId,
                            simInstantMs = simInstantMs,
                            effectiveStyle = cityClockOverrides[homeCity.id] ?: globalClockStyle,
                            clockFormat = clockFormat,
                            showSeconds = showSeconds,
                            analogDial = analogDial,
                            heroExpandFactor = expandFactor,
                            onClick = { onCityClick(homeCity.id) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(heroHeight)
                        )
                    }
                }

                if (cities.isEmpty() && showAddAction) {
                    item(key = "city_list_empty_add") {
                        AddActionCard(
                            label = stringResource(R.string.world_add_city),
                            onClick = onAddCity,
                            testTag = "city_list_add_button",
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(136.dp)
                        )
                    }
                } else {
                    items(
                        rows,
                        key = { row -> row.joinToString("_") { it?.id ?: "add" } }
                    ) { rowSlots ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            rowSlots.forEach { slotCity ->
                                if (slotCity != null) {
                                    CityRow(
                                        city = slotCity,
                                        isHome = false,
                                        isSelected = slotCity.id == selectedCityId,
                                        homeZoneId = homeZoneId,
                                        simInstantMs = simInstantMs,
                                        effectiveStyle = cityClockOverrides[slotCity.id] ?: globalClockStyle,
                                        clockFormat = clockFormat,
                                        showSeconds = showSeconds,
                                        analogDial = analogDial,
                                        heroExpandFactor = 0f,
                                        onClick = { onCityClick(slotCity.id) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(baseHeight)
                                    )
                                } else {
                                    AddActionCard(
                                        label = stringResource(R.string.world_add_city),
                                        onClick = onAddCity,
                                        compact = true,
                                        testTag = "city_list_add_button",
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(baseHeight)
                                    )
                                }
                            }
                            if (rowSlots.size < cols) {
                                repeat(cols - rowSlots.size) { Spacer(modifier = Modifier.weight(1f)) }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showContainerFrame) {
        Surface(
            shape = RoundedCornerShape(DaylightTheme.shapes.cardRadius),
            color = c.surface,
            border = BorderStroke(1.dp, c.border),
            modifier = modifier
        ) {
            listContent()
        }
    } else {
        Box(modifier = modifier) {
            listContent()
        }
    }
}

@Composable
fun CityRow(
    city: CityItem,
    isHome: Boolean,
    isSelected: Boolean,
    homeZoneId: String,
    simInstantMs: Long,
    effectiveStyle: ClockStyle,
    clockFormat: ClockFormat,
    showSeconds: Boolean,
    analogDial: AnalogDial,
    heroExpandFactor: Float = 0f,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = DaylightTheme.colors
    val locale = androidx.compose.ui.platform.LocalContext.current.resources.configuration.locales[0]
        ?: java.util.Locale.getDefault()
    val timeData = remember(city.zoneId, homeZoneId, simInstantMs / 1000L, clockFormat, showSeconds, locale) {
        TimeFormatting.computeCityTimeData(
            zoneId = city.zoneId,
            homeZoneId = homeZoneId,
            instantMillis = simInstantMs,
            clockFormat = clockFormat,
            showSeconds = showSeconds,
            locale = locale
        )
    }
    val clockFontSp = (26f + 22f * heroExpandFactor).sp
    val analogSize = lerp(50.dp, 88.dp, heroExpandFactor)
    val favoriteState = if (city.isFavorite) stringResource(R.string.world_favorite) else null

    val cardShape = RoundedCornerShape(DaylightTheme.shapes.cardRadius)
    Row(
        modifier = modifier
            .clip(cardShape)
            .background(
                when {
                    isHome -> c.accent.copy(alpha = 0.14f)
                    isSelected -> c.secondary.copy(alpha = 0.14f)
                    else -> c.surface
                }
            )
            .border(
                width = if (isHome) 1.5.dp else 1.dp,
                color = when {
                    isHome -> c.accent.copy(alpha = 0.6f)
                    isSelected -> c.secondary.copy(alpha = 0.5f)
                    else -> c.border
                },
                shape = cardShape
            )
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { favoriteState?.let { stateDescription = it } }
            .testTag("city_row_${city.id}")
            .padding(horizontal = lerp(12.dp, 18.dp, heroExpandFactor), vertical = lerp(10.dp, 14.dp, heroExpandFactor)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.Center
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = city.displayName,
                    fontFamily = UiBodyFontFamily,
                    fontSize = if (isHome) (15f + 11f * heroExpandFactor).sp else 14.sp,
                    lineHeight = if (isHome) (18f + 12f * heroExpandFactor).sp else 18.sp,
                    letterSpacing = if (isHome) (-0.4).sp else 0.sp,
                    fontWeight = if (isHome) FontWeight.ExtraBold else FontWeight.SemiBold,
                    color = c.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (city.isFavorite) {
                    Icon(
                        imageVector = Icons.Rounded.Star,
                        contentDescription = null,
                        tint = c.warning,
                        modifier = Modifier.size(if (isHome && heroExpandFactor > 0.35f) 17.dp else 13.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.height(if (heroExpandFactor > 0.3f) 6.dp else 2.dp))
            Text(
                text = "${city.zoneId} · ${timeData.utcOffsetLabel}",
                fontSize = (10f + 2f * heroExpandFactor).sp,
                color = c.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (heroExpandFactor > 0.4f) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = timeData.dateText,
                    fontSize = 12.sp,
                    color = c.accent,
                    maxLines = 1
                )
            }
        }
        HybridClock(
            timeText = timeData.timeText,
            dateText = if (heroExpandFactor > 0.4f) null else timeData.dateText,
            hour = timeData.hour24,
            minute = timeData.minute,
            second = timeData.second,
            style = effectiveStyle,
            analogSize = analogSize,
            digitalFontSize = clockFontSp,
            dial = analogDial,
            showSeconds = showSeconds
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CityDetailSheet(
    city: CityItem,
    isHome: Boolean,
    homeZoneId: String,
    simInstantMs: Long,
    overrideStyle: ClockStyle?,
    globalClockStyle: ClockStyle,
    clockFormat: ClockFormat,
    showSeconds: Boolean,
    analogDial: AnalogDial,
    onSetStyleOverride: (ClockStyle?) -> Unit,
    onSetHome: () -> Unit,
    onToggleFavorite: () -> Unit,
    onRemove: () -> Unit,
    canRemove: Boolean
) {
    val c = DaylightTheme.colors
    val locale = androidx.compose.ui.platform.LocalContext.current.resources.configuration.locales[0]
        ?: java.util.Locale.getDefault()
    val timeData = remember(city.zoneId, homeZoneId, simInstantMs / 1000L, clockFormat, showSeconds, locale) {
        TimeFormatting.computeCityTimeData(
            zoneId = city.zoneId,
            homeZoneId = homeZoneId,
            instantMillis = simInstantMs,
            clockFormat = clockFormat,
            showSeconds = showSeconds,
            locale = locale
        )
    }
    val styleChoice = overrideStyle?.name ?: "GLOBAL"
    val diffText = TimeFormatting.formatOffsetDelta(
        minutesDiff = timeData.offsetFromHomeMinutes,
        sameTimeLabel = stringResource(R.string.world_offset_same),
        hoursOnlyFormat = stringResource(R.string.offset_hours_fmt),
        hoursMinutesFormat = stringResource(R.string.offset_hours_mins_fmt)
    )

    Column(
        modifier = Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            HybridClock(
                timeText = timeData.timeText,
                dateText = null,
                hour = timeData.hour24,
                minute = timeData.minute,
                second = timeData.second,
                style = overrideStyle ?: globalClockStyle,
                analogSize = 96.dp,
                digitalFontSize = 36.sp,
                dial = analogDial,
                showSeconds = showSeconds
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(text = timeData.dateText, style = MaterialTheme.typography.bodyMedium, color = c.text)
                Text(text = "${city.zoneId} · ${timeData.utcOffsetLabel}", style = MaterialTheme.typography.bodySmall, color = c.muted)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = if (isHome) stringResource(R.string.world_home_city)
                    else stringResource(R.string.world_offset_from_home, diffText),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isHome) c.accent else c.secondary
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = stringResource(R.string.world_city_style_label),
                style = MaterialTheme.typography.labelMedium,
                color = c.muted
            )
            OptionChipGroup(
                options = listOf(
                    "GLOBAL" to stringResource(R.string.style_global),
                    ClockStyle.DIGITAL.name to stringResource(R.string.style_digital),
                    ClockStyle.ANALOG.name to stringResource(R.string.style_analog),
                    ClockStyle.HYBRID.name to stringResource(R.string.style_hybrid)
                ),
                selected = styleChoice,
                onSelect = { key ->
                    onSetStyleOverride(if (key == "GLOBAL") null else ClockStyle.valueOf(key))
                },
                testTagPrefix = "city_style"
            )
        }

        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            if (maxWidth < 360.dp && !isHome && canRemove) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    itemVerticalAlignment = Alignment.CenterVertically
                ) {
                    ActionButton(
                        text = stringResource(R.string.world_set_home),
                        variant = ActionVariant.PRIMARY,
                        onClick = onSetHome,
                        testTag = "city_set_home_button"
                    )
                    IconToggleButton(
                        checked = city.isFavorite,
                        onCheckedChange = { onToggleFavorite() },
                        modifier = Modifier.testTag("city_favorite_button")
                    ) {
                        Icon(
                            imageVector = if (city.isFavorite) Icons.Rounded.Star else Icons.Outlined.StarBorder,
                            contentDescription = stringResource(R.string.world_favorite),
                            tint = if (city.isFavorite) c.warning else c.muted,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    ActionButton(
                        text = stringResource(R.string.world_remove_city),
                        variant = ActionVariant.DANGER,
                        onClick = onRemove,
                        testTag = "city_remove_button"
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (!isHome) {
                        ActionButton(
                            text = stringResource(R.string.world_set_home),
                            variant = ActionVariant.PRIMARY,
                            onClick = onSetHome,
                            testTag = "city_set_home_button"
                        )
                    }
                    IconToggleButton(
                        checked = city.isFavorite,
                        onCheckedChange = { onToggleFavorite() },
                        modifier = Modifier.testTag("city_favorite_button")
                    ) {
                        Icon(
                            imageVector = if (city.isFavorite) Icons.Rounded.Star else Icons.Outlined.StarBorder,
                            contentDescription = stringResource(R.string.world_favorite),
                            tint = if (city.isFavorite) c.warning else c.muted,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    if (canRemove) {
                        Spacer(modifier = Modifier.weight(1f))
                        ActionButton(
                            text = stringResource(R.string.world_remove_city),
                            variant = ActionVariant.DANGER,
                            onClick = onRemove,
                            testTag = "city_remove_button"
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun AddCitySheet(
    availableCities: List<CityItem>,
    onAddCity: (String) -> Unit
) {
    val c = DaylightTheme.colors
    var query by remember { mutableStateOf("") }
    val filtered = remember(availableCities, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) availableCities
        else availableCities.filter {
            it.city.lowercase().contains(q) ||
                it.country.lowercase().contains(q) ||
                it.zoneId.lowercase().contains(q)
        }
    }
    val nowMs = remember { System.currentTimeMillis() }

    if (availableCities.isEmpty()) {
        Text(
            text = stringResource(R.string.world_all_cities_added),
            style = MaterialTheme.typography.bodyMedium,
            color = c.muted
        )
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            DaylightTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = stringResource(R.string.world_search_hint),
                modifier = Modifier.testTag("add_city_search_input")
            )
            if (filtered.isEmpty()) {
                Text(
                    text = stringResource(R.string.world_no_search_results),
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.muted
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(filtered, key = { it.id }) { city ->
                        val offsetLabel = remember(city.zoneId, nowMs / 60_000L) {
                            val mins = java.util.TimeZone.getTimeZone(city.zoneId).getOffset(nowMs) / 60_000
                            val sign = if (mins >= 0) "+" else "−"
                            val a = kotlin.math.abs(mins)
                            if (a % 60 == 0) "UTC$sign${a / 60}" else String.format(java.util.Locale.US, "UTC%s%d:%02d", sign, a / 60, a % 60)
                        }
                        SheetOptionRow(
                            title = city.displayName,
                            subtitle = if (city.hasVerifiedCoordinates) {
                                "${city.country} · ${city.zoneId} · $offsetLabel"
                            } else {
                                "${city.zoneId} · $offsetLabel"
                            },
                            onClick = { onAddCity(city.id) },
                            trailing = {
                                Icon(
                                    imageVector = Icons.Rounded.Add,
                                    contentDescription = null,
                                    tint = c.accent,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            testTag = "add_city_option_${city.id}"
                        )
                    }
                }
            }
        }
    }
}
