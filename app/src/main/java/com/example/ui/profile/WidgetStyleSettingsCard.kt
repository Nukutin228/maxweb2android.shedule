package com.example.ui.profile

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.WidgetScrollMode
import com.example.util.DateTimeUtils
import com.example.widget.WidgetNextLessonState
import com.example.widget.WidgetScheduleStore

@Composable
fun WidgetStyleSettingsCard(
    selectedScrollMode: WidgetScrollMode,
    nextLessonState: WidgetNextLessonState?,
    onSelectScrollMode: (WidgetScrollMode) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Widgets,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = "Настройки виджетов",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Режим пролистывания дней",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = selectedScrollMode.descriptionRu,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            SingleChoiceSegmentedButtonRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("widget_scroll_mode_segmented_row")
            ) {
                WidgetScrollMode.entries.forEachIndexed { idx, mode ->
                    val tag = when (mode) {
                        WidgetScrollMode.FEED -> "widget_mode_feed"
                        WidgetScrollMode.BUTTONS -> "widget_mode_buttons"
                        WidgetScrollMode.STACK -> "widget_mode_stack"
                    }
                    SegmentedButton(
                        selected = selectedScrollMode == mode,
                        onClick = { onSelectScrollMode(mode) },
                        shape = SegmentedButtonDefaults.itemShape(
                            index = idx,
                            count = WidgetScrollMode.entries.size
                        ),
                        modifier = Modifier.testTag(tag)
                    ) {
                        Text(mode.shortLabelRu, maxLines = 1)
                    }
                }
            }

            Text(
                text = "Кнопка дня в шапке показывает «Позавчера / Вчера / Сегодня / Завтра / Послезавтра» и всегда возвращает на «Сегодня».",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            WidgetModePreviewBox(
                scrollMode = selectedScrollMode,
                nextLessonState = nextLessonState
            )
        }
    }
}

@Composable
private fun WidgetModePreviewBox(
    scrollMode: WidgetScrollMode,
    nextLessonState: WidgetNextLessonState?
) {
    var previewDayOffset by remember(scrollMode) { mutableIntStateOf(0) }
    val nowMillis = remember { System.currentTimeMillis() }
    val todayStart = remember(nowMillis) { DateTimeUtils.startOfDayMillis(nowMillis) }
    val previewDateMillis = remember(todayStart, previewDayOffset) {
        DateTimeUtils.shiftDays(todayStart, previewDayOffset)
    }
    val previewDow = remember(previewDateMillis) { DateTimeUtils.isoDayOfWeek(previewDateMillis) }
    val previewDateLabel = remember(previewDateMillis, previewDow) {
        "${DateTimeUtils.fullDayName(previewDow)}\n${DateTimeUtils.formatShortDateRu(previewDateMillis)}"
    }
    val previewClock = remember(nowMillis) { DateTimeUtils.formatCurrentClock(nowMillis) }

    val m3Primary = MaterialTheme.colorScheme.primary
    val m3OnPrimary = MaterialTheme.colorScheme.onPrimary
    val m3PrimaryContainer = MaterialTheme.colorScheme.primaryContainer
    val m3OnPrimaryContainer = MaterialTheme.colorScheme.onPrimaryContainer
    val m3Secondary = MaterialTheme.colorScheme.secondary
    val m3OnSecondary = MaterialTheme.colorScheme.onSecondary
    val m3Surface = MaterialTheme.colorScheme.surfaceContainerLowest
    val m3SurfaceContainerLow = MaterialTheme.colorScheme.surfaceContainerLow
    val m3SurfaceContainerHigh = MaterialTheme.colorScheme.surfaceContainerHigh
    val m3Border = MaterialTheme.colorScheme.outlineVariant
    val m3SecondaryContainer = MaterialTheme.colorScheme.secondaryContainer
    val m3OnSecondaryContainer = MaterialTheme.colorScheme.onSecondaryContainer
    val m3TextPrimary = MaterialTheme.colorScheme.onSurface
    val m3TextSecondary = MaterialTheme.colorScheme.onSurfaceVariant

    val timeLabel = nextLessonState?.let {
        "${it.lesson.startTime}–${it.lesson.endTime}"
    } ?: "13:50–15:20"
    val countdownLabel = (nextLessonState?.countdownText ?: "До начала: 00:20").uppercase()
    val isOngoing = nextLessonState?.isOngoing == true
    val titleLabel = nextLessonState?.lesson?.title ?: "Элективные курсы по физической культуре и спорту"
    val roomLabel = nextLessonState?.let {
        WidgetScheduleStore.formatLocationForWidget(it.lesson)
    } ?: "3 • ауд. 6а (УДЦ)"
    val badgeLabel = nextLessonState?.lesson?.resolvedTypeLabel() ?: "Практика"

    val isToday = previewDayOffset == 0
    val relativeLabel = WidgetScheduleStore.relativeDayButtonLabel(previewDayOffset)
    val feedIdx = WidgetScheduleStore.feedIndexForDayOffset(previewDayOffset)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("widget_mode_preview_card")
    ) {
        if (scrollMode == WidgetScrollMode.STACK) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp)
                    .height(22.dp)
                    .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                    .background(m3SurfaceContainerHigh)
                    .border(1.dp, m3Border, RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = if (scrollMode == WidgetScrollMode.STACK) 10.dp else 0.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(m3Surface)
                .border(1.dp, m3Border, RoundedCornerShape(22.dp))
                .padding(horizontal = 13.dp, vertical = 11.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Header: Bold Day + Date | [‹] Relative Pill [›] | Clock | Refresh
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = previewDateLabel,
                    color = m3TextPrimary,
                    fontSize = 12.sp,
                    lineHeight = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                if (scrollMode == WidgetScrollMode.BUTTONS) {
                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .size(width = 24.dp, height = 24.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(m3SecondaryContainer)
                            .clickable {
                                previewDayOffset = (previewDayOffset - 1)
                                    .coerceIn(WidgetScheduleStore.MIN_DAY_OFFSET, WidgetScheduleStore.MAX_DAY_OFFSET)
                            }
                            .testTag("preview_prev_day_btn"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "‹",
                            color = m3Primary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(Modifier.width(3.dp))
                }

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (isToday) m3Primary else m3SecondaryContainer)
                        .clickable { previewDayOffset = 0 }
                        .padding(horizontal = 8.dp, vertical = 3.5.dp)
                        .testTag("preview_today_btn")
                ) {
                    Text(
                        text = relativeLabel,
                        color = if (isToday) m3OnPrimary else m3OnSecondaryContainer,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }

                if (scrollMode == WidgetScrollMode.BUTTONS) {
                    Spacer(Modifier.width(3.dp))
                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .size(width = 24.dp, height = 24.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(m3SecondaryContainer)
                            .clickable {
                                previewDayOffset = (previewDayOffset + 1)
                                    .coerceIn(WidgetScheduleStore.MIN_DAY_OFFSET, WidgetScheduleStore.MAX_DAY_OFFSET)
                            }
                            .testTag("preview_next_day_btn"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "›",
                            color = m3Primary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Spacer(Modifier.width(5.dp))
                Text(
                    text = previewClock,
                    color = m3TextSecondary,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    maxLines = 1
                )
                Spacer(Modifier.width(5.dp))
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(m3SecondaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = null,
                        tint = m3Primary,
                        modifier = Modifier.size(13.dp)
                    )
                }
            }

            // Block 1: Hero Status Card
            val heroBg = if (isOngoing && isToday) m3PrimaryContainer else m3SurfaceContainerLow
            val heroFg = if (isOngoing && isToday) m3OnPrimaryContainer else m3TextPrimary
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(15.dp))
                    .background(heroBg)
                    .border(
                        1.dp,
                        if (isOngoing && isToday) m3Primary.copy(alpha = 0.5f) else m3Border.copy(alpha = 0.65f),
                        RoundedCornerShape(15.dp)
                    )
                    .padding(horizontal = 11.dp, vertical = 9.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = if (isToday) countdownLabel else "ПЕРВАЯ ПАРА В 13:50",
                    color = heroFg,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.ExtraBold,
                    style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                    maxLines = 1
                )
                Text(
                    text = titleLabel,
                    color = heroFg.copy(alpha = 0.9f),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    modifier = Modifier
                        .fillMaxWidth()
                        .basicMarquee(iterations = Int.MAX_VALUE)
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.LocationOn,
                        contentDescription = null,
                        tint = m3TextSecondary,
                        modifier = Modifier.size(11.dp)
                    )
                    Text(
                        text = roomLabel,
                        color = m3TextSecondary,
                        fontSize = 10.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(m3Secondary)
                            .padding(horizontal = 6.dp, vertical = 1.5.dp)
                    ) {
                        Text(
                            text = badgeLabel,
                            color = m3OnSecondary,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }
                }
            }

            // Block 2: Numbered Schedule List with Framed Rows
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(15.dp))
                    .background(m3SurfaceContainerLow)
                    .border(1.dp, m3Border.copy(alpha = 0.45f), RoundedCornerShape(15.dp))
                    .padding(6.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                // Row 1 (muted past sample)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .alpha(0.55f)
                        .clip(RoundedCornerShape(11.dp))
                        .background(m3Surface)
                        .border(1.dp, m3Border.copy(alpha = 0.4f), RoundedCornerShape(11.dp))
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "1",
                        color = m3TextSecondary,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.width(14.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Математический анализ",
                        color = m3TextPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        modifier = Modifier
                            .weight(1f)
                            .basicMarquee(iterations = Int.MAX_VALUE)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "11:20–12:50",
                        color = m3TextSecondary,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        maxLines = 1
                    )
                }

                // Row 2 (active/next highlighted sample)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(11.dp))
                        .background(if (isOngoing && isToday) m3PrimaryContainer else m3Surface)
                        .border(
                            1.dp,
                            if (isOngoing && isToday) m3Primary else m3Border.copy(alpha = 0.75f),
                            RoundedCornerShape(11.dp)
                        )
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "2",
                        color = if (isOngoing && isToday) m3Primary else m3TextSecondary,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.width(14.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = titleLabel,
                        color = m3TextPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        modifier = Modifier
                            .weight(1f)
                            .basicMarquee(iterations = Int.MAX_VALUE)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = timeLabel,
                        color = if (isOngoing && isToday) m3Primary else m3TextSecondary,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        maxLines = 1
                    )
                }
            }

            // Footer line: "Расписание" + "2 пары" (+ swipe pill)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Расписание",
                    color = m3TextSecondary.copy(alpha = 0.85f),
                    fontSize = 10.sp,
                    maxLines = 1,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "2 пары",
                    color = m3TextSecondary.copy(alpha = 0.85f),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
                if (scrollMode != WidgetScrollMode.BUTTONS) {
                    Spacer(Modifier.width(6.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(m3SecondaryContainer)
                            .padding(horizontal = 7.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = "↕ ${feedIdx + 1}/${WidgetScheduleStore.STACK_DAYS_COUNT}",
                            color = m3TextPrimary,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}
