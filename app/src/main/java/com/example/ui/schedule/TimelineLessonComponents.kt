package com.example.ui.schedule

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.AccessTime
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Notes
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.LessonType
import com.example.data.model.ScheduleLesson
import com.example.data.model.StudentDeadline
import com.example.util.DateTimeUtils
import com.example.widget.WidgetNextLessonState
import com.example.widget.WidgetScheduleStore

/**
 * Dynamic Material You accent for lesson types — strictly harmonized with the system primary
 * palette instead of static hardcoded blues/greens.
 */
@Composable
fun lessonAccentColor(type: LessonType): Color = when (type) {
    LessonType.LECTURE -> MaterialTheme.colorScheme.primary
    LessonType.PRACTICE -> MaterialTheme.colorScheme.primary
    LessonType.LAB -> MaterialTheme.colorScheme.tertiary
    LessonType.SEMINAR -> MaterialTheme.colorScheme.secondary
    LessonType.EXAM -> MaterialTheme.colorScheme.error
    LessonType.OTHER -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
private fun lessonTypePillColors(
    type: LessonType,
    isOtherSubgroup: Boolean
): Pair<Color, Color> {
    if (isOtherSubgroup) {
        return MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
    }
    return when (type) {
        LessonType.LECTURE -> MaterialTheme.colorScheme.primary to MaterialTheme.colorScheme.onPrimary
        LessonType.PRACTICE -> MaterialTheme.colorScheme.secondary to MaterialTheme.colorScheme.onSecondary
        LessonType.LAB -> MaterialTheme.colorScheme.tertiary to MaterialTheme.colorScheme.onTertiary
        LessonType.SEMINAR -> MaterialTheme.colorScheme.secondary to MaterialTheme.colorScheme.onSecondary
        LessonType.EXAM -> MaterialTheme.colorScheme.error to MaterialTheme.colorScheme.onError
        LessonType.OTHER -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
    }
}

@Composable
internal fun WebViewSyncProgressBanner(
    statusText: String?
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag("webview_sync_progress_banner")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CircularProgressIndicator(
                    modifier = Modifier
                        .size(16.dp)
                        .testTag("webview_sync_progress_spinner"),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = statusText?.takeIf { it.isNotBlank() } ?: "Обновление расписания из MAX…",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .testTag("webview_sync_progress_bar"),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
            )
        }
    }
}

/**
 * Hero Status Card (Block 1):
 * Bold countdown headline («ДО КОНЦА: HH:MM» / «ДО НАЧАЛА: HH:MM» / «ЗАНЯТИЙ НЕТ»)
 * followed by a 2-line preview: continuous-marquee discipline title + room & full lesson type badge.
 */
@Composable
internal fun HeroScheduleStatusCard(
    isViewingToday: Boolean,
    isPastDay: Boolean,
    dayLessons: List<ScheduleLesson>,
    nextState: WidgetNextLessonState?,
    nowMinutes: Int,
    hasAnyLessonsOverall: Boolean,
    selectedSubgroup: String,
    onLessonClick: (ScheduleLesson) -> Unit,
    modifier: Modifier = Modifier
) {
    val activeDayLessons = remember(dayLessons, selectedSubgroup) {
        dayLessons.filterNot { it.isOtherSubgroupFor(selectedSubgroup) }.ifEmpty { dayLessons }
    }

    val heroLesson: ScheduleLesson?
    val headlineText: String
    val roomPrefix: String
    val isOngoing: Boolean

    when {
        isViewingToday && nextState != null && nextState.daysUntil == 0 -> {
            heroLesson = nextState.lesson
            headlineText = nextState.countdownText.uppercase()
            roomPrefix = ""
            isOngoing = nextState.isOngoing
        }
        isViewingToday && nextState != null -> {
            heroLesson = nextState.lesson
            headlineText = nextState.countdownText.uppercase()
            val dayCue = if (nextState.isTomorrow) {
                "Завтра"
            } else {
                DateTimeUtils.shortDayName(heroLesson.dayOfWeek.toInt())
            }
            roomPrefix = "$dayCue • ${heroLesson.startTime} • "
            isOngoing = false
        }
        !isViewingToday && activeDayLessons.isNotEmpty() -> {
            heroLesson = if (nextState != null && activeDayLessons.any { it.id.isNotBlank() && it.id == nextState.lesson.id }) {
                nextState.lesson
            } else {
                activeDayLessons.first()
            }
            headlineText = when {
                isPastDay -> "ЗАНЯТИЯ ЗАВЕРШЕНЫ"
                nextState != null && nextState.lesson.id == heroLesson.id -> nextState.countdownText.uppercase()
                else -> "ПЕРВАЯ ПАРА В ${heroLesson.startTime}"
            }
            roomPrefix = ""
            isOngoing = false
        }
        else -> {
            heroLesson = null
            headlineText = if (hasAnyLessonsOverall) "ЗАНЯТИЙ НЕТ" else "НЕТ ДАННЫХ"
            roomPrefix = ""
            isOngoing = false
        }
    }

    val ongoingProgress = if (isOngoing && heroLesson != null) {
        val s = DateTimeUtils.parseMinutesOfDay(heroLesson.startTime)
        val e = DateTimeUtils.parseMinutesOfDay(heroLesson.endTime)
        val total = (e - s).coerceAtLeast(1)
        ((nowMinutes - s).toFloat() / total.toFloat()).coerceIn(0f, 1f)
    } else {
        null
    }

    val cardBg by animateColorAsState(
        targetValue = if (isOngoing) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        animationSpec = tween(220),
        label = "hero_card_bg"
    )
    val cardBorder by animateColorAsState(
        targetValue = if (isOngoing) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.50f)
        } else {
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
        },
        animationSpec = tween(220),
        label = "hero_card_border"
    )
    val headlineColor = if (isOngoing) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val subTextColor = if (isOngoing) {
        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.88f)
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    val shape = RoundedCornerShape(18.dp)
    Surface(
        shape = shape,
        color = cardBg,
        border = BorderStroke(1.dp, cardBorder),
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .then(
                if (heroLesson != null) {
                    Modifier.clickable { onLessonClick(heroLesson) }
                } else {
                    Modifier
                }
            )
            .testTag("hero_status_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(
                text = headlineText,
                style = MaterialTheme.typography.headlineSmall.copy(
                    fontSize = 21.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-0.3).sp,
                    fontFeatureSettings = "tnum"
                ),
                color = headlineColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            if (heroLesson != null) {
                // Line 1: Duplicated discipline title with continuous horizontal marquee when overflowing
                Text(
                    text = heroLesson.title,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    color = headlineColor,
                    maxLines = 1,
                    modifier = Modifier
                        .fillMaxWidth()
                        .basicMarquee(iterations = Int.MAX_VALUE)
                )

                // Line 2: Pin + Auditorium + Full Lesson Type Pill
                val type = heroLesson.resolvedType()
                val (typePillBg, typePillFg) = lessonTypePillColors(type, isOtherSubgroup = false)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.LocationOn,
                            contentDescription = null,
                            tint = subTextColor,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "$roomPrefix${WidgetScheduleStore.formatLocationForWidget(heroLesson)}",
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontSize = 12.5.sp,
                                fontFeatureSettings = "tnum"
                            ),
                            color = subTextColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = typePillBg
                    ) {
                        Text(
                            text = heroLesson.resolvedTypeLabel(),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            color = typePillFg,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }

                if (ongoingProgress != null) {
                    val animatedProgress by animateFloatAsState(
                        targetValue = ongoingProgress,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessLow
                        ),
                        label = "hero_live_progress"
                    )
                    Spacer(Modifier.height(2.dp))
                    LinearProgressIndicator(
                        progress = { animatedProgress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.5.dp)
                            .clip(RoundedCornerShape(999.dp)),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                        strokeCap = StrokeCap.Round
                    )
                }
            } else {
                Text(
                    text = if (hasAnyLessonsOverall) {
                        "На этот день пары не запланированы"
                    } else {
                        "Загрузите расписание из MAX или добавьте пару вручную"
                    },
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
                    color = subTextColor,
                    maxLines = 2
                )
            }
        }
    }
}

/**
 * Minimal current-time hairline indicator between lessons (no "перерыв" label).
 */
@Composable
internal fun NowDividerLine(clockLabel: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary)
        )
        Text(
            text = clockLabel,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.Bold,
                fontFeatureSettings = "tnum"
            ),
            color = MaterialTheme.colorScheme.primary
        )
        HorizontalDivider(
            modifier = Modifier.weight(1f),
            thickness = 1.dp,
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.32f)
        )
    }
}

/**
 * Clean numbered lesson row inside subtle Material You frame (matching widget & screenshot):
 * - Left: Bold lesson index (1, 2, 3...)
 * - Center: Continuous-marquee discipline title + room / subgroup / deadline / full type pill (+ teacher/notes)
 * - Right: Compact time range («13:50–15:20») + optional inline countdown pill
 * - Muted framing for past lessons, highlighted primaryContainer frame for active lesson
 */
@Composable
internal fun TimelineLessonRow(
    lesson: ScheduleLesson,
    lessonNumber: Int,
    isCurrent: Boolean,
    isPast: Boolean,
    isOtherSubgroup: Boolean,
    pendingDeadlinesCount: Int,
    inlineCountdownText: String? = null,
    isCountdownOngoing: Boolean = false,
    ongoingProgress: Float? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val type = lesson.resolvedType()
    val (typePillBg, typePillFg) = lessonTypePillColors(type, isOtherSubgroup)

    val targetAlpha = when {
        isOtherSubgroup -> 0.42f
        isPast -> 0.50f
        else -> 1f
    }
    val rowAlpha by animateFloatAsState(
        targetValue = targetAlpha,
        animationSpec = tween(durationMillis = 220),
        label = "lesson_row_alpha"
    )

    val rowContainerColor by animateColorAsState(
        targetValue = when {
            isCurrent && !isOtherSubgroup -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
            isOtherSubgroup -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.30f)
            else -> MaterialTheme.colorScheme.surfaceContainerLowest
        },
        animationSpec = tween(durationMillis = 220),
        label = "lesson_row_bg"
    )
    val rowBorderColor by animateColorAsState(
        targetValue = when {
            isCurrent && !isOtherSubgroup -> MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
            isOtherSubgroup -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            isPast -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.72f)
        },
        animationSpec = tween(durationMillis = 220),
        label = "lesson_row_border"
    )
    val rowBorderWidth = if (isCurrent && !isOtherSubgroup) 1.2.dp else 1.dp

    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (isPressed) 0.984f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "lesson_card_press_scale"
    )

    val lessonSubgroup = lesson.extractSubgroupNumber()
    val displayLocation = remember(lesson.room) {
        WidgetScheduleStore.formatLocationForWidget(lesson)
    }

    val rowShape = RoundedCornerShape(14.dp)
    Surface(
        shape = rowShape,
        color = rowContainerColor,
        border = BorderStroke(rowBorderWidth, rowBorderColor),
        modifier = modifier
            .fillMaxWidth()
            .alpha(rowAlpha)
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            }
            .clip(rowShape)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(),
                onClick = onClick
            )
            .testTag(
                if (isOtherSubgroup) "lesson_card_dimmed_${lesson.id.ifBlank { lessonNumber }}"
                else "lesson_card_${lesson.id.ifBlank { lessonNumber }}"
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 11.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Left: Lesson index number (1, 2, 3...)
                Text(
                    text = lessonNumber.toString(),
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        fontFeatureSettings = "tnum"
                    ),
                    color = when {
                        isCurrent && !isOtherSubgroup -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    textAlign = TextAlign.Center,
                    modifier = Modifier.width(20.dp)
                )

                Spacer(Modifier.width(8.dp))

                // Center: Discipline (with true horizontal continuous marquee!) + Room & Type badges
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = lesson.title,
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        color = if (isCurrent && !isOtherSubgroup) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        maxLines = 1,
                        modifier = Modifier
                            .fillMaxWidth()
                            .basicMarquee(iterations = Int.MAX_VALUE)
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.LocationOn,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = displayLocation,
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        if (lessonSubgroup != null) {
                            Surface(
                                shape = RoundedCornerShape(7.dp),
                                color = if (isOtherSubgroup) {
                                    MaterialTheme.colorScheme.surfaceVariant
                                } else {
                                    MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.78f)
                                }
                            ) {
                                Text(
                                    text = if (isOtherSubgroup) "Др. п/г $lessonSubgroup" else "п/г $lessonSubgroup",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = if (isOtherSubgroup) {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    } else {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    },
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }

                        if (pendingDeadlinesCount > 0) {
                            Surface(
                                shape = RoundedCornerShape(7.dp),
                                color = MaterialTheme.colorScheme.errorContainer
                            ) {
                                Text(
                                    text = "Дедлайн: $pendingDeadlinesCount",
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(7.dp),
                            color = typePillBg
                        ) {
                            Text(
                                text = lesson.resolvedTypeLabel(),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = typePillFg,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }

                    val secondaryText = lesson.teacher.ifBlank { lesson.notes }
                    if (secondaryText.isNotBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = if (lesson.teacher.isNotBlank()) {
                                    Icons.Outlined.PersonOutline
                                } else {
                                    Icons.Outlined.Notes
                                },
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = secondaryText,
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.88f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Spacer(Modifier.width(8.dp))

                // Right: Compact time range («13:50–15:20») + optional inline countdown pill
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "${lesson.startTime}–${lesson.endTime}",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                            fontFeatureSettings = "tnum"
                        ),
                        color = when {
                            isCurrent && !isOtherSubgroup -> MaterialTheme.colorScheme.primary
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1
                    )

                    if (!inlineCountdownText.isNullOrBlank() && !isOtherSubgroup) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.testTag("inline_countdown_pill")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                if (isCountdownOngoing) {
                                    Box(
                                        modifier = Modifier
                                            .size(4.5.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.onPrimary)
                                    )
                                }
                                Text(
                                    text = inlineCountdownText,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFeatureSettings = "tnum"
                                    ),
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }

            if (isCurrent && !isOtherSubgroup && ongoingProgress != null) {
                val animatedProgress by animateFloatAsState(
                    targetValue = ongoingProgress.coerceIn(0f, 1f),
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessLow
                    ),
                    label = "lesson_inline_live_progress"
                )
                LinearProgressIndicator(
                    progress = { animatedProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 28.dp)
                        .height(3.dp)
                        .clip(RoundedCornerShape(999.dp)),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                    strokeCap = StrokeCap.Round
                )
            }
        }
    }
}

@Composable
internal fun EmptyDayView(
    hasAnyLessonsOverall: Boolean,
    dayTitle: String,
    isSharedReadOnly: Boolean = false,
    onAddLesson: () -> Unit,
    onOpenMaxBot: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 20.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp, vertical = 28.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.CalendarToday,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(26.dp)
                    )
                }
                Text(
                    text = if (hasAnyLessonsOverall) "Свободный день" else "Расписание ещё не загружено",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = when {
                        isSharedReadOnly && hasAnyLessonsOverall ->
                            "$dayTitle — в этот день занятий нет."
                        isSharedReadOnly ->
                            "Вы подключены к серверному расписанию. Пары появятся автоматически, как только владелец их обновит."
                        hasAnyLessonsOverall ->
                            "$dayTitle — занятий нет. Можно отдохнуть или добавить пару вручную."
                        else ->
                            "Подключите MAX (@vuz_schedule_bot), чтобы загрузить расписание автоматически, или добавьте пары вручную."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )

                if (!isSharedReadOnly) {
                    Spacer(Modifier.height(4.dp))

                    Button(
                        onClick = onOpenMaxBot,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("empty_open_max_bot_button")
                    ) {
                        Icon(Icons.Outlined.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Загрузить из MAX")
                    }

                    OutlinedButton(
                        onClick = onAddLesson,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("empty_add_lesson_button")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Добавить пару вручную")
                    }
                }
            }
        }
    }
}

@Composable
internal fun LessonDetailSheetContent(
    lesson: ScheduleLesson,
    isOtherSubgroup: Boolean,
    isSharedReadOnly: Boolean = false,
    relatedDeadlines: List<StudentDeadline>,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val type = lesson.resolvedType()
    val (typePillBg, typePillFg) = lessonTypePillColors(type, isOtherSubgroup)
    val subgroupNum = lesson.extractSubgroupNumber()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = typePillBg
            ) {
                Text(
                    text = lesson.resolvedTypeLabel(),
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    color = typePillFg,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
            if (subgroupNum != null) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (isOtherSubgroup) {
                        MaterialTheme.colorScheme.surfaceVariant
                    } else {
                        MaterialTheme.colorScheme.secondaryContainer
                    }
                ) {
                    Text(
                        text = if (isOtherSubgroup) "Другая подгруппа (п/г $subgroupNum)" else "Подгруппа $subgroupNum",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isOtherSubgroup) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        },
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
        }

        Text(
            text = lesson.title,
            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onSurface
        )

        DetailMetaRow(
            icon = Icons.Outlined.AccessTime,
            text = "${DateTimeUtils.fullDayName(lesson.dayOfWeek.toInt())}, ${lesson.startTime} — ${lesson.endTime}" +
                if (lesson.specificDate.isNotBlank()) " (${lesson.specificDate})" else ""
        )
        val displayLocation = lesson.formattedLocation()
        if (displayLocation.isNotBlank()) {
            DetailMetaRow(icon = Icons.Outlined.LocationOn, text = displayLocation)
        }
        if (lesson.teacher.isNotBlank()) {
            DetailMetaRow(icon = Icons.Outlined.PersonOutline, text = "Преподаватель: ${lesson.teacher}")
        }
        if (subgroupNum != null && isOtherSubgroup) {
            DetailMetaRow(
                icon = Icons.Outlined.Groups,
                text = "Скрыто в минималистичном виджете (выбрана другая п/г)"
            )
        }
        if (lesson.notes.isNotBlank()) {
            DetailMetaRow(icon = Icons.Outlined.Notes, text = lesson.notes)
        }

        if (relatedDeadlines.isNotEmpty()) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Text(
                text = "Связанные дедлайны (${relatedDeadlines.size})",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            relatedDeadlines.take(3).forEach { dl ->
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = dl.title,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = DateTimeUtils.formatShortDateRu(dl.dueDateMillis),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(4.dp))

        if (isSharedReadOnly) {
            Text(
                text = "Получено с сервера по ключу доступа (только просмотр)",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onDelete,
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("delete_lesson_button")
                ) {
                    Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Удалить")
                }
                Button(
                    onClick = onEdit,
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("edit_lesson_button")
                ) {
                    Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Изменить")
                }
            }
        }
    }
}

@Composable
private fun DetailMetaRow(
    icon: ImageVector,
    text: String
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}
