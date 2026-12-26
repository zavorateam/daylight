package com.example.feature.worldclock

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.design.DaylightTheme
import com.example.domain.WorldMode
import kotlin.math.abs

internal val worldModes = listOf(WorldMode.GLOBE, WorldMode.COMBINED, WorldMode.LIST)

@Composable
fun WorldClockTabs(
    selectedMode: WorldMode,
    onSelectMode: (WorldMode) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = DaylightTheme.colors
    val reduceMotion = DaylightTheme.scale.reduceMotion
    val selectedIndex = worldModes.indexOf(selectedMode).coerceAtLeast(0)
    var isPressed by remember { mutableStateOf(false) }
    var isDragging by remember { mutableStateOf(false) }
    var dragPosition by remember { mutableStateOf<Float?>(null) }
    var hoveredIndex by remember { mutableStateOf<Int?>(null) }
    val indicatorTarget = dragPosition ?: selectedIndex.toFloat()
    val indicatorPosition by animateFloatAsState(
        targetValue = indicatorTarget,
        animationSpec = if (reduceMotion || isDragging) snap() else spring(dampingRatio = 0.82f, stiffness = 520f),
        label = "world_tabs_indicator_position"
    )
    val labels = listOf(
        stringResource(R.string.world_mode_globe),
        stringResource(R.string.world_mode_combined),
        stringResource(R.string.world_mode_list)
    )
    val icons = listOf(Icons.Rounded.Public, Icons.Rounded.ViewAgenda, Icons.AutoMirrored.Rounded.FormatListBulleted)

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("world_tabs_surface"),
        shape = RoundedCornerShape(22.dp),
        color = colors.surface.copy(alpha = 0.95f),
        border = BorderStroke(1.dp, colors.border),
        shadowElevation = 6.dp
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(5.dp)
                .pointerInput(reduceMotion, selectedMode, onSelectMode) {
                    if (reduceMotion) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        val widthPx = size.width.toFloat()
                        fun indexAt(x: Float): Int? {
                            if (x < 0f || x > widthPx || widthPx <= 0f) return null
                            return (x / (widthPx / worldModes.size)).toInt().coerceIn(worldModes.indices)
                        }
                        var finalIndex = indexAt(down.position.x)
                        if (finalIndex == null) return@awaitEachGesture
                        isPressed = true
                        try {
                            var accumulatedX = 0f
                            var accumulatedY = 0f
                            var dragStarted = false
                            var completed = false
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (event.changes.any { it.id != down.id && it.pressed }) {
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
                                dragPosition = finalIndex?.let {
                                    (change.position.x / (widthPx / worldModes.size))
                                        .coerceIn(0f, worldModes.lastIndex.toFloat())
                                } ?: selectedIndex.toFloat()
                                hoveredIndex = finalIndex
                            }
                            if (dragStarted && completed) finalIndex?.let { onSelectMode(worldModes[it]) }
                        } finally {
                            isPressed = false
                            isDragging = false
                            dragPosition = null
                            hoveredIndex = null
                        }
                    }
                }
                .testTag("world_tabs_drag_surface")
        ) {
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val slotWidth = maxWidth / worldModes.size
                Box(
                    modifier = Modifier
                        .offset(x = slotWidth * indicatorPosition)
                        .width(slotWidth)
                        .height(54.dp)
                        .graphicsLayer {
                            translationY = if (isPressed) -5.dp.toPx() else 0f
                            scaleX = if (isPressed) 1.04f else 1f
                            scaleY = if (isPressed) 1.06f else 1f
                        }
                        .shadow(if (isPressed) 12.dp else 0.dp, RoundedCornerShape(17.dp))
                        .clip(RoundedCornerShape(17.dp))
                        .background(colors.accent.copy(alpha = 0.16f))
                        .testTag("world_tabs_floating_indicator")
                )
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    worldModes.forEachIndexed { index, mode ->
                        val isSelected = selectedMode == mode
                        val isHighlighted = if (isDragging) hoveredIndex == index else isSelected
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(54.dp)
                                .clip(RoundedCornerShape(17.dp))
                                .clickable(role = Role.Tab) { onSelectMode(mode) }
                                .semantics {
                                    selected = isSelected
                                    role = Role.Tab
                                    contentDescription = labels[index]
                                }
                                .testTag("world_tab_${mode.name.lowercase()}"),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Icon(
                                    imageVector = icons[index],
                                    contentDescription = null,
                                    tint = if (isHighlighted) colors.accent else colors.muted
                                )
                                Text(
                                    text = labels[index],
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isHighlighted) colors.accent else colors.muted,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
