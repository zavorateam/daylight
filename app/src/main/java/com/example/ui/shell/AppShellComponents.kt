package com.example.ui.shell

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.AvTimer
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.design.DaylightColorTokens
import com.example.design.DaylightTheme
import com.example.domain.AppRoute
import com.example.domain.PrimaryTab
import com.example.domain.WindowWidthClass
import kotlinx.coroutines.delay
import kotlin.math.abs

fun classifyWindowWidth(widthDp: Dp): WindowWidthClass = when {
    widthDp < 600.dp -> WindowWidthClass.COMPACT
    widthDp < 840.dp -> WindowWidthClass.MEDIUM
    widthDp < 1200.dp -> WindowWidthClass.EXPANDED
    widthDp < 1600.dp -> WindowWidthClass.LARGE
    else -> WindowWidthClass.EXTRA_LARGE
}

@Composable
fun primaryTabLabel(tab: PrimaryTab, short: Boolean): String = when (tab) {
    PrimaryTab.WORLD -> stringResource(if (short) R.string.nav_world_short else R.string.nav_world)
    PrimaryTab.ALARMS -> stringResource(if (short) R.string.nav_alarms_short else R.string.nav_alarms)
    PrimaryTab.TIMERS -> stringResource(if (short) R.string.nav_timers_short else R.string.nav_timers)
    PrimaryTab.STOPWATCH -> stringResource(if (short) R.string.nav_stopwatch_short else R.string.nav_stopwatch)
}

fun primaryTabIcon(tab: PrimaryTab, active: Boolean): ImageVector = when (tab) {
    PrimaryTab.WORLD -> if (active) Icons.Rounded.Public else Icons.Outlined.Public
    PrimaryTab.ALARMS -> if (active) Icons.Rounded.Alarm else Icons.Outlined.Alarm
    PrimaryTab.TIMERS -> if (active) Icons.Rounded.Timer else Icons.Outlined.Timer
    PrimaryTab.STOPWATCH -> Icons.Rounded.AvTimer
}

@Composable
fun BrandMark(modifier: Modifier = Modifier) {
    val c = DaylightTheme.colors
    Box(
        modifier = modifier
            .size(46.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Brush.linearGradient(listOf(c.surface3, c.surface))),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(32.dp)) {
            val center = Offset(size.width / 2f, size.height / 2f)
            rotate(degrees = -28f, pivot = center) {
                drawOval(
                    color = c.secondary,
                    topLeft = Offset(size.width * 0.19f, size.height * 0.08f),
                    size = Size(size.width * 0.62f, size.height * 0.84f),
                    style = Stroke(width = 1.6.dp.toPx())
                )
            }
            drawCircle(
                color = c.accent.copy(alpha = 0.28f),
                radius = 9.dp.toPx(),
                center = center
            )
            drawCircle(
                color = c.accent,
                radius = 5.5.dp.toPx(),
                center = center
            )
        }
    }
}

/**
 * Exactly two floating circular icon actions:
 * Notifications on the start corner and Settings on the opposite end corner.
 * No global text header, app-name title bar, or screen title.
 */
@Composable
fun FloatingGlobalActions(
    unreadCount: Int,
    onNotificationsClick: () -> Unit,
    onSettingsClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val globalCd = stringResource(R.string.cd_global_actions)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(top = 8.dp, start = 12.dp, end = 12.dp)
            .semantics { contentDescription = globalCd },
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        GlobalActionButton(
            painter = painterResource(R.drawable.ic_bell),
            contentDescription = stringResource(R.string.nav_notifications),
            showBadgeDot = unreadCount > 0,
            onClick = onNotificationsClick,
            testTag = "global_notifications_button"
        )
        GlobalActionButton(
            icon = Icons.Outlined.Settings,
            contentDescription = stringResource(R.string.nav_settings),
            showBadgeDot = false,
            onClick = onSettingsClick,
            testTag = "global_settings_button"
        )
    }
}

@Composable
fun GlobalActionButton(
    painter: Painter? = null,
    icon: ImageVector? = null,
    contentDescription: String,
    showBadgeDot: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    testTag: String? = null
) {
    val c = DaylightTheme.colors
    val tagMod = if (testTag != null) modifier.testTag(testTag) else modifier
    IconButton(
        onClick = onClick,
        modifier = tagMod
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(CircleShape)
                .background(c.surface2.copy(alpha = 0.92f))
                .border(1.dp, c.border.copy(alpha = 0.8f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            if (painter != null) {
                Icon(
                    painter = painter,
                    contentDescription = contentDescription,
                    tint = c.text,
                    modifier = Modifier.size(19.dp)
                )
            } else if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = contentDescription,
                    tint = c.text,
                    modifier = Modifier.size(19.dp)
                )
            }
            if (showBadgeDot) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = (-9).dp, y = 9.dp)
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(c.accent)
                        .border(1.5.dp, c.surface2, CircleShape)
                )
            }
        }
    }
}

@Composable
fun BottomNavigation(
    visibleTabs: List<PrimaryTab>,
    currentRoute: AppRoute,
    showLabels: Boolean,
    reduceMotion: Boolean,
    onSelectRoute: (AppRoute) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = DaylightTheme.colors
    val navCd = stringResource(R.string.cd_main_nav)
    val selectedIndex = visibleTabs.indexOfFirst { it.route == currentRoute }
    var isPressed by remember { mutableStateOf(false) }
    var isDragging by remember { mutableStateOf(false) }
    var dragPosition by remember { mutableStateOf<Float?>(null) }
    var hoveredIndex by remember { mutableStateOf<Int?>(null) }
    val targetPosition = dragPosition ?: selectedIndex.coerceAtLeast(0).toFloat()
    val isFloating = isPressed || isDragging
    val indicatorPosition by animateFloatAsState(
        targetValue = targetPosition,
        animationSpec = if (reduceMotion || isDragging) snap() else spring(dampingRatio = 0.82f, stiffness = 520f),
        label = "bottom_nav_indicator_position"
    )
    val itemHeight = if (showLabels) 56.dp else 50.dp
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .semantics { contentDescription = navCd },
        shape = RoundedCornerShape(24.dp),
        color = c.surface.copy(alpha = 0.95f),
        border = BorderStroke(1.dp, c.border),
        shadowElevation = 10.dp
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(6.dp)
                .pointerInput(visibleTabs, reduceMotion, onSelectRoute) {
                    if (reduceMotion || visibleTabs.isEmpty()) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown(
                            requireUnconsumed = false,
                            pass = PointerEventPass.Initial
                        )
                        val width = size.width.toFloat()
                        fun indexAt(x: Float): Int? {
                            if (x < 0f || x > width || width <= 0f) return null
                            return (x / (width / visibleTabs.size)).toInt()
                                .coerceIn(0, visibleTabs.lastIndex)
                        }
                        var finalIndex = indexAt(down.position.x)
                        if (finalIndex == null) return@awaitEachGesture
                        try {
                            isPressed = true
                            dragPosition = finalIndex.toFloat()
                            hoveredIndex = finalIndex
                            var accumulatedX = 0f
                            var accumulatedY = 0f
                            var dragStarted = false
                            var completed = false
                            while (true) {
                                // Read Initial before child clickables consume in Main.
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (event.changes.any { it.id != down.id && it.pressed }) {
                                    // A multi-touch gesture is not a tab-selection drag.
                                    finalIndex = null
                                    completed = false
                                    event.changes.forEach { it.consume() }
                                    break
                                }
                                val change = event.changes.firstOrNull { it.id == down.id }
                                    ?: break
                                if (change.isConsumed) break
                                if (!change.pressed) {
                                    completed = event.type == PointerEventType.Release
                                    break
                                }

                                accumulatedX += change.position.x - change.previousPosition.x
                                accumulatedY += change.position.y - change.previousPosition.y
                                if (!dragStarted) {
                                    val touchSlop = viewConfiguration.touchSlop
                                    if (abs(accumulatedY) > touchSlop && abs(accumulatedY) > abs(accumulatedX)) {
                                        // A vertical gesture is not a tab tap. Consume it so the
                                        // child clickable cannot select its tab on release.
                                        change.consume()
                                        break
                                    }
                                    if (abs(accumulatedX) <= touchSlop || abs(accumulatedX) <= abs(accumulatedY)) {
                                        continue
                                    }
                                    dragStarted = true
                                    isDragging = true
                                }

                                change.consume()
                                finalIndex = indexAt(change.position.x)
                                dragPosition = (change.position.x / (width / visibleTabs.size))
                                    .coerceIn(0f, visibleTabs.lastIndex.toFloat())
                                hoveredIndex = finalIndex
                            }
                            if (dragStarted && completed) {
                                finalIndex?.let { onSelectRoute(visibleTabs[it].route) }
                            }
                        } finally {
                            isPressed = false
                            isDragging = false
                            dragPosition = null
                            hoveredIndex = null
                        }
                    }
                }
                .testTag("nav_drag_surface")
        ) {
            BoxWithConstraintsForNavigation(
                visibleTabs = visibleTabs,
                itemHeight = itemHeight,
                showLabels = showLabels,
                indicatorPosition = indicatorPosition,
                showIndicator = selectedIndex >= 0 || isFloating,
                isFloating = isFloating,
                hoveredIndex = hoveredIndex,
                currentRoute = currentRoute,
                onSelectRoute = onSelectRoute,
                colors = c
            )
        }
    }
}

@Composable
private fun BoxWithConstraintsForNavigation(
    visibleTabs: List<PrimaryTab>,
    itemHeight: Dp,
    showLabels: Boolean,
    indicatorPosition: Float,
    showIndicator: Boolean,
    isFloating: Boolean,
    hoveredIndex: Int?,
    currentRoute: AppRoute,
    onSelectRoute: (AppRoute) -> Unit,
    colors: DaylightColorTokens
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val slotWidth = if (visibleTabs.isEmpty()) 0.dp else maxWidth / visibleTabs.size
        if (showIndicator && visibleTabs.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .offset(x = slotWidth * indicatorPosition)
                    .width(slotWidth)
                    .height(itemHeight)
                    .graphicsLayer {
                        translationY = if (isFloating) -6.dp.toPx() else 0f
                        scaleX = if (isFloating) 1.04f else 1f
                        scaleY = if (isFloating) 1.06f else 1f
                    }
                    .shadow(if (isFloating) 12.dp else 0.dp, RoundedCornerShape(17.dp))
                    .clip(RoundedCornerShape(17.dp))
                    .background(colors.accent.copy(alpha = 0.16f))
                    .testTag("nav_floating_indicator")
            )
        }
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            visibleTabs.forEachIndexed { index, tab ->
                val isSelected = currentRoute == tab.route
                val isHighlighted = if (isFloating) hoveredIndex == index else isSelected
                val label = primaryTabLabel(tab, short = true)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(itemHeight)
                        .clip(RoundedCornerShape(17.dp))
                        .clickable(role = Role.Tab) { onSelectRoute(tab.route) }
                        .semantics {
                            selected = isSelected
                            contentDescription = label
                            role = Role.Tab
                        }
                        .testTag("nav_tab_${tab.name.lowercase()}"),
                    contentAlignment = Alignment.Center
                ) {
                    if (showLabels) {
                        Column(
                            modifier = Modifier.padding(top = 6.dp, start = 4.dp, end = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Icon(
                                imageVector = primaryTabIcon(tab, active = isHighlighted),
                                contentDescription = null,
                                tint = if (isHighlighted) colors.accent else colors.muted,
                                modifier = Modifier.size(21.dp)
                            )
                            Text(
                                text = label,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isHighlighted) colors.accent else colors.muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    } else {
                        Icon(
                            imageVector = primaryTabIcon(tab, active = isHighlighted),
                            contentDescription = null,
                            tint = if (isHighlighted) colors.accent else colors.muted,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun NavigationRail(
    visibleTabs: List<PrimaryTab>,
    currentRoute: AppRoute,
    extended: Boolean,
    showLabels: Boolean,
    onSelectRoute: (AppRoute) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = DaylightTheme.colors
    val railWidth = if (extended) 216.dp else 78.dp
    val navCd = stringResource(R.string.cd_main_nav)

    Row(
        modifier = modifier
            .fillMaxHeight()
            .width(railWidth)
            .background(c.surface.copy(alpha = 0.96f))
            .windowInsetsPadding(WindowInsets.statusBars)
            .windowInsetsPadding(WindowInsets.navigationBars)
            .semantics { contentDescription = navCd }
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .padding(horizontal = if (extended) 12.dp else 8.dp, vertical = 16.dp),
            horizontalAlignment = if (extended) Alignment.Start else Alignment.CenterHorizontally
        ) {
            BrandMark(
                modifier = Modifier.padding(start = if (extended) 6.dp else 0.dp)
            )
            Spacer(modifier = Modifier.height(20.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                visibleTabs.forEach { tab ->
                    val isSelected = currentRoute == tab.route
                    val label = primaryTabLabel(tab, short = !extended)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 52.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (isSelected) c.accent.copy(alpha = 0.16f) else Color.Transparent)
                            .clickable(role = Role.Tab) { onSelectRoute(tab.route) }
                            .semantics {
                                selected = isSelected
                                contentDescription = label
                            }
                            .testTag("rail_tab_${tab.name.lowercase()}")
                            .padding(horizontal = if (extended && showLabels) 14.dp else 4.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = if (extended && showLabels) Arrangement.Start else Arrangement.Center
                    ) {
                        Icon(
                            imageVector = primaryTabIcon(tab, active = isSelected),
                            contentDescription = null,
                            tint = if (isSelected) c.accent else c.muted,
                            modifier = Modifier.size(21.dp)
                        )
                        if (extended && showLabels) {
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (isSelected) c.accent else c.muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            Column(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                horizontalAlignment = if (extended) Alignment.Start else Alignment.CenterHorizontally
            ) {
                IconButton(
                    onClick = { onSelectRoute(AppRoute.WAKE) },
                    modifier = Modifier.testTag("rail_wake_button")
                ) {
                    Icon(
                        imageVector = if (currentRoute == AppRoute.WAKE) Icons.Rounded.WbSunny else Icons.Outlined.WbSunny,
                        contentDescription = stringResource(R.string.nav_wake),
                        tint = if (currentRoute == AppRoute.WAKE) c.accent else c.text,
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(
                    onClick = { onSelectRoute(AppRoute.WIDGETS) },
                    modifier = Modifier.testTag("rail_widgets_button")
                ) {
                    Icon(
                        imageVector = if (currentRoute == AppRoute.WIDGETS) Icons.Rounded.GridView else Icons.Outlined.GridView,
                        contentDescription = stringResource(R.string.nav_widgets),
                        tint = if (currentRoute == AppRoute.WIDGETS) c.accent else c.text,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .width(1.dp)
                .background(c.border)
        )
    }
}

@Composable
fun ScreenHost(
    isCompact: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val topPad = if (isCompact) 60.dp else 56.dp
    val bottomPad = if (isCompact) 94.dp else 16.dp
    val horizontalPad = if (isCompact) 12.dp else 20.dp
    Box(
        modifier = modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.statusBars)
            .then(if (isCompact) Modifier.windowInsetsPadding(WindowInsets.navigationBars) else Modifier)
            .padding(
                start = horizontalPad,
                end = horizontalPad,
                top = topPad,
                bottom = bottomPad
            ),
        contentAlignment = Alignment.TopCenter
    ) {
        content()
    }
}

@Composable
fun ToastHost(
    message: String?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = DaylightTheme.colors
    LaunchedEffect(message) {
        if (message != null) {
            delay(2400L)
            onDismiss()
        }
    }
    AnimatedVisibility(
        visible = message != null,
        enter = fadeIn() + slideInVertically { it / 2 },
        exit = fadeOut() + slideOutVertically { it / 2 },
        modifier = modifier
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(bottom = 86.dp)
    ) {
        if (message != null) {
            Surface(
                shape = CircleShape,
                color = c.surface3,
                border = BorderStroke(1.dp, c.border),
                shadowElevation = 8.dp
            ) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.labelMedium,
                    color = c.text,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp)
                )
            }
        }
    }
}
