package com.example.ui.navigation

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

data class FloatingNavItem(
    val id: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String,
    val badgeCount: Int = 0
)

/**
 * Floating Material You Expressive Navigation Bar with an interactive draggable & elastic
 * pill indicator (reinterpreting the fluid sliding-lens interaction in pure Material You
 * dynamic tonal surfaces, spring physics, and proximity icon/color blending).
 */
@Composable
fun MaterialYouFloatingNavBar(
    items: List<FloatingNavItem>,
    selectedIndex: Int,
    onSelectIndex: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    if (items.isEmpty()) return

    val safeSelectedIndex = selectedIndex.coerceIn(0, items.lastIndex)
    val coroutineScope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current

    val pillPosition = remember { Animatable(safeSelectedIndex.toFloat()) }
    var isDragging by remember { mutableStateOf(false) }
    var dragVelocityStretch by remember { mutableFloatStateOf(0f) }

    val latestItems by rememberUpdatedState(items)
    val latestSelectedIndex by rememberUpdatedState(safeSelectedIndex)
    val latestOnSelectIndex by rememberUpdatedState(onSelectIndex)

    // Smoothly spring-glide to newly selected tab whenever selection changes outside of dragging
    LaunchedEffect(safeSelectedIndex, isDragging) {
        if (!isDragging) {
            val travelDistance = abs(safeSelectedIndex - pillPosition.value)
            if (travelDistance > 0.05f) {
                dragVelocityStretch = (travelDistance * 0.075f).coerceAtMost(0.16f)
            }
            pillPosition.animateTo(
                targetValue = safeSelectedIndex.toFloat(),
                animationSpec = spring(
                    dampingRatio = 0.72f,
                    stiffness = 380f
                )
            )
            dragVelocityStretch = 0f
        }
    }

    val barScale by animateFloatAsState(
        targetValue = if (isDragging) 1.016f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "floating_nav_bar_scale"
    )

    val pillScaleX by animateFloatAsState(
        targetValue = (if (isDragging) 1.11f else 1f) + dragVelocityStretch,
        animationSpec = spring(
            dampingRatio = 0.62f,
            stiffness = 440f
        ),
        label = "floating_nav_pill_scale_x"
    )

    val pillScaleY by animateFloatAsState(
        targetValue = if (isDragging) 1.12f else 1f,
        animationSpec = spring(
            dampingRatio = 0.64f,
            stiffness = 440f
        ),
        label = "floating_nav_pill_scale_y"
    )

    val pillBorderAlpha by animateFloatAsState(
        targetValue = if (isDragging) 0.62f else 0.22f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "floating_nav_pill_border_alpha"
    )

    val colorScheme = MaterialTheme.colorScheme
    val barContainerColor = colorScheme.surfaceColorAtElevation(6.dp)
    val barBorderColor = colorScheme.outlineVariant.copy(alpha = 0.72f)
    val pillStartColor = colorScheme.primaryContainer
    val pillEndColor = lerp(colorScheme.primaryContainer, colorScheme.secondaryContainer, 0.42f)
    val pillBorderColor = colorScheme.primary.copy(alpha = pillBorderAlpha)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(34.dp),
            color = barContainerColor,
            shadowElevation = if (isDragging) 12.dp else 7.dp,
            tonalElevation = 4.dp,
            border = BorderStroke(1.dp, barBorderColor),
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .height(68.dp)
                .graphicsLayer {
                    scaleX = barScale
                    scaleY = barScale
                }
                .testTag("material_you_floating_nav_bar")
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 6.dp, vertical = 6.dp)
            ) {
                val trackWidthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
                val itemCount = items.size
                val slotWidthDp = maxWidth / itemCount
                val slotWidthPx = trackWidthPx / itemCount

                // Elastic Material You pill indicator gliding smoothly across tabs
                val pillOffsetPx = (pillPosition.value * slotWidthPx).roundToInt()

                Box(
                    modifier = Modifier
                        .offset { IntOffset(x = pillOffsetPx, y = 0) }
                        .width(slotWidthDp)
                        .fillMaxHeight()
                        .graphicsLayer {
                            scaleX = pillScaleX
                            scaleY = pillScaleY
                        }
                        .clip(RoundedCornerShape(28.dp))
                        .background(
                            brush = Brush.verticalGradient(
                                colors = listOf(
                                    pillStartColor,
                                    pillEndColor
                                )
                            )
                        )
                        .border(
                            width = if (isDragging) 1.4.dp else 1.dp,
                            color = pillBorderColor,
                            shape = RoundedCornerShape(28.dp)
                        )
                )

                // Interactive layer supporting both crisp taps and continuous slide-across dragging
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(itemCount, trackWidthPx) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val count = latestItems.size
                                if (count <= 0) return@awaitEachGesture

                                val slotW = (size.width.toFloat() / count).coerceAtLeast(1f)
                                val touchSlop = viewConfiguration.touchSlop
                                val holdThresholdMs = 150L

                                fun continuousIndexForX(x: Float): Float {
                                    val raw = (x / slotW) - 0.5f
                                    // Gentle rubber-band damping beyond edges
                                    return when {
                                        raw < 0f -> raw * 0.22f
                                        raw > (count - 1).toFloat() ->
                                            (count - 1).toFloat() + (raw - (count - 1).toFloat()) * 0.22f
                                        else -> raw
                                    }
                                }

                                fun clampedIndexForX(x: Float): Int =
                                    (x / slotW).toInt().coerceIn(0, count - 1)

                                var dragging = false
                                var lastHapticIdx = latestSelectedIndex
                                var lastX = down.position.x
                                var lastUpX = down.position.x
                                var elapsedMs = 0L

                                try {
                                    while (true) {
                                        val event = if (!dragging) {
                                            val remaining = (holdThresholdMs - elapsedMs).coerceAtLeast(1L)
                                            withTimeoutOrNull(remaining) { awaitPointerEvent() }
                                        } else {
                                            awaitPointerEvent()
                                        }

                                        if (event == null) {
                                            // User held finger on bar -> lift pill into interactive lens mode
                                            dragging = true
                                            isDragging = true
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            val heldIdx = clampedIndexForX(lastX)
                                            lastHapticIdx = heldIdx
                                            coroutineScope.launch {
                                                pillPosition.animateTo(
                                                    targetValue = continuousIndexForX(lastX),
                                                    animationSpec = spring(
                                                        dampingRatio = 0.78f,
                                                        stiffness = 620f
                                                    )
                                                )
                                            }
                                            if (heldIdx != latestSelectedIndex) {
                                                latestOnSelectIndex(heldIdx)
                                            }
                                            continue
                                        }

                                        val change = event.changes.firstOrNull { it.id == down.id }
                                            ?: event.changes.firstOrNull()
                                            ?: break

                                        if (!change.pressed) {
                                            lastUpX = change.position.x
                                            if (dragging) change.consume()
                                            break
                                        }

                                        elapsedMs = (change.uptimeMillis - down.uptimeMillis).coerceAtLeast(elapsedMs)
                                        val totalDx = abs(change.position.x - down.position.x)
                                        val stepDx = abs(change.position.x - lastX)
                                        lastX = change.position.x

                                        if (!dragging && totalDx > touchSlop * 0.45f) {
                                            dragging = true
                                            isDragging = true
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        }

                                        if (dragging) {
                                            change.consume()
                                            val targetFloat = continuousIndexForX(change.position.x)
                                            val velocityRatio = (stepDx / (slotW * 0.35f)).coerceIn(0f, 1f)
                                            dragVelocityStretch = velocityRatio * 0.14f

                                            coroutineScope.launch {
                                                pillPosition.snapTo(targetFloat)
                                            }

                                            val nearestIdx = targetFloat.roundToInt().coerceIn(0, count - 1)
                                            if (nearestIdx != lastHapticIdx) {
                                                lastHapticIdx = nearestIdx
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                if (nearestIdx != latestSelectedIndex) {
                                                    latestOnSelectIndex(nearestIdx)
                                                }
                                            }
                                        }
                                    }

                                    if (dragging) {
                                        val finalIdx = pillPosition.value.roundToInt().coerceIn(0, count - 1)
                                        dragVelocityStretch = 0f
                                        isDragging = false
                                        if (finalIdx != latestSelectedIndex) {
                                            latestOnSelectIndex(finalIdx)
                                        }
                                        coroutineScope.launch {
                                            pillPosition.animateTo(
                                                targetValue = finalIdx.toFloat(),
                                                animationSpec = spring(
                                                    dampingRatio = 0.68f,
                                                    stiffness = 380f
                                                )
                                            )
                                        }
                                    } else {
                                        val tappedIdx = clampedIndexForX(lastUpX)
                                        if (tappedIdx != latestSelectedIndex) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            latestOnSelectIndex(tappedIdx)
                                        }
                                    }
                                } finally {
                                    if (isDragging) {
                                        isDragging = false
                                        dragVelocityStretch = 0f
                                    }
                                }
                            }
                        },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    items.forEachIndexed { index, item ->
                        // Continuous proximity 0f..1f to the gliding Material You pill center
                        val proximity = (1f - abs(pillPosition.value - index.toFloat())).coerceIn(0f, 1f)
                        val isCurrentlySelected = index == safeSelectedIndex
                        val contentColor = lerp(
                            start = colorScheme.onSurfaceVariant,
                            stop = colorScheme.onPrimaryContainer,
                            fraction = proximity
                        )
                        val iconTint = lerp(
                            start = colorScheme.onSurfaceVariant,
                            stop = colorScheme.primary,
                            fraction = proximity
                        )
                        val iconScale = lerp(1f, if (isDragging) 1.20f else 1.12f, proximity)
                        val labelScale = lerp(0.96f, 1.03f, proximity)

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .semantics {
                                    contentDescription = item.label
                                    role = Role.Tab
                                    selected = isCurrentlySelected
                                    onClick {
                                        onSelectIndex(index)
                                        true
                                    }
                                }
                                .testTag(item.testTag),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Box(contentAlignment = Alignment.TopEnd) {
                                Icon(
                                    imageVector = if (proximity > 0.45f) item.selectedIcon else item.unselectedIcon,
                                    contentDescription = null,
                                    tint = iconTint,
                                    modifier = Modifier
                                        .size(23.dp)
                                        .graphicsLayer {
                                            scaleX = iconScale
                                            scaleY = iconScale
                                        }
                                )
                                if (item.badgeCount > 0) {
                                    Box(
                                        modifier = Modifier
                                            .offset(x = 7.dp, y = (-4).dp)
                                            .size(16.dp)
                                            .clip(CircleShape)
                                            .background(colorScheme.error),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = if (item.badgeCount > 9) "9+" else item.badgeCount.toString(),
                                            color = colorScheme.onError,
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold,
                                            lineHeight = 9.sp,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = item.label,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = if (proximity > 0.5f) FontWeight.Bold else FontWeight.Medium
                                ),
                                color = contentColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.graphicsLayer {
                                    scaleX = labelScale
                                    scaleY = labelScale
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
