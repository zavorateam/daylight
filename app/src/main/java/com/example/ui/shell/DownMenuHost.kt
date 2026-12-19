package com.example.ui.shell

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.design.DaylightTheme
import com.example.domain.DownMenuDetent
import kotlin.math.roundToInt

/**
 * Single reusable bottom-anchored sheet host for all editors, pickers, context menus,
 * city details, and widget configurators.
 *
 * Contract:
 * - Corner radius strictly equals DaylightTheme.shapes.downMenuRadius == screenCornerRadius.
 * - Supports nested stack Back navigation (pops top sheet before dismissing parent).
 * - Supports vertical drag-to-dismiss on handle zone.
 * - Respects IME and navigation bar insets.
 * - Centered with maxWidth = 680.dp on expanded windows.
 */
@Composable
fun DownMenuHost(
    visible: Boolean,
    title: String,
    detent: DownMenuDetent,
    hasParent: Boolean,
    onBack: () -> Unit,
    onDismissAll: () -> Unit,
    footer: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val c = DaylightTheme.colors
    val radius = DaylightTheme.shapes.downMenuRadius
    val reduceMotion = DaylightTheme.scale.reduceMotion
    val density = LocalDensity.current

    BackHandler(enabled = visible) {
        if (hasParent) onBack() else onDismissAll()
    }

    var dragOffsetPx by remember(title, detent, visible) { mutableFloatStateOf(0f) }

    Box(modifier = Modifier.fillMaxSize()) {
        // Backdrop dim
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(if (reduceMotion) tween(0) else tween(220)),
            exit = fadeOut(if (reduceMotion) tween(0) else tween(180))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xA305030A))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismissAll
                    )
                    .testTag("downmenu_backdrop")
            )
        }

        // Bottom-anchored sheet panel
        AnimatedVisibility(
            visible = visible,
            enter = slideInVertically(
                animationSpec = if (reduceMotion) tween(0) else spring(dampingRatio = 0.85f, stiffness = 360f),
                initialOffsetY = { it }
            ),
            exit = slideOutVertically(
                animationSpec = if (reduceMotion) tween(0) else tween(220),
                targetOffsetY = { it }
            ),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding(),
                contentAlignment = Alignment.BottomCenter
            ) {
                val maxAvailableH = maxHeight
                val targetHeightDp = when (detent) {
                    DownMenuDetent.SMALL -> (maxAvailableH * 0.48f).coerceIn(260.dp, 400.dp)
                    DownMenuDetent.MEDIUM -> (maxAvailableH * 0.68f).coerceIn(320.dp, 620.dp)
                    DownMenuDetent.EXPANDED -> (maxAvailableH * 0.90f).coerceIn(360.dp, 860.dp)
                }
                val animatedHeight by animateDpAsState(
                    targetValue = targetHeightDp,
                    animationSpec = if (reduceMotion) tween(0) else tween(220),
                    label = "downmenu_height"
                )
                val dismissThresholdPx = with(density) { 88.dp.toPx() }
                val handleCd = stringResource(R.string.cd_drag_handle)

                Surface(
                    shape = RoundedCornerShape(topStart = radius, topEnd = radius),
                    color = c.surface,
                    border = BorderStroke(1.dp, c.border),
                    shadowElevation = 20.dp,
                    modifier = Modifier
                        .widthIn(max = 680.dp)
                        .fillMaxWidth()
                        .heightIn(max = animatedHeight)
                        .offset { IntOffset(0, dragOffsetPx.roundToInt()) }
                        .testTag("downmenu_panel")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .windowInsetsPadding(WindowInsets.navigationBars)
                            .padding(horizontal = 18.dp, vertical = 8.dp)
                    ) {
                        // Drag handle zone
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(28.dp)
                                .pointerInput(dismissThresholdPx) {
                                    detectVerticalDragGestures(
                                        onDragEnd = {
                                            if (dragOffsetPx > dismissThresholdPx) {
                                                if (hasParent) onBack() else onDismissAll()
                                            }
                                            dragOffsetPx = 0f
                                        },
                                        onDragCancel = { dragOffsetPx = 0f },
                                        onVerticalDrag = { _, dragAmount ->
                                            dragOffsetPx = (dragOffsetPx + dragAmount).coerceAtLeast(0f)
                                        }
                                    )
                                }
                                .semantics { contentDescription = handleCd },
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(40.dp)
                                    .height(4.dp)
                                    .clip(CircleShape)
                                    .background(c.muted.copy(alpha = 0.45f))
                            )
                        }

                        // Heading row
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                if (hasParent) {
                                    IconButton(
                                        onClick = onBack,
                                        modifier = Modifier.testTag("downmenu_back_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                            contentDescription = stringResource(R.string.action_back),
                                            tint = c.text,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(4.dp))
                                }
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = c.text
                                )
                            }
                            IconButton(
                                onClick = onDismissAll,
                                modifier = Modifier.testTag("downmenu_close_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = stringResource(R.string.action_close),
                                    tint = c.text,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        // Give sheet content a finite viewport. Individual sheets own their
                        // scrolling so LazyColumn and verticalScroll children are measured
                        // with bounded height constraints.
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f, fill = false)
                                .padding(bottom = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            content = content
                        )

                        // Optional fixed footer
                        if (footer != null) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(1.dp)
                                    .background(c.border)
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 10.dp, bottom = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                footer()
                            }
                        }
                    }
                }
            }
        }
    }
}
