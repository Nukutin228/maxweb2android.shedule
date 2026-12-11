package com.example.ui.schedule

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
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
import androidx.compose.ui.util.lerp
import kotlin.math.abs
import kotlin.math.roundToInt
import com.example.data.model.ScheduleLesson
import com.example.data.model.StudentDeadline
import com.example.data.model.StudentProfile
import com.example.data.model.UiState
import com.example.data.model.WeekParity
import com.example.util.DateTimeUtils
import com.example.util.DaySlot

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimelineScreen(
    profile: StudentProfile?,
    lessonsState: UiState<List<ScheduleLesson>>,
    deadlines: List<StudentDeadline>,
    selectedDateMillis: Long,
    nowTickMillis: Long,
    isSyncing: Boolean,
    syncStatusText: String? = null,
    isViewingSharedSchedule: Boolean = false,
    sharedHostGroup: String? = null,
    sharedHostUni: String? = null,
    sharedParityOffset: Int? = null,
    onSelectDate: (Long) -> Unit,
    onSelectWeekOffset: (Int) -> Unit,
    onJumpToToday: () -> Unit,
    onSyncNow: () -> Unit,
    onOpenMaxConnect: () -> Unit,
    onSaveLesson: (ScheduleLesson, () -> Unit) -> Unit,
    onDeleteLesson: (String) -> Unit
) {
    val parityOffset = sharedParityOffset ?: (profile?.weekParityOffset ?: 0L).toInt()
    val effectiveGroupName = sharedHostGroup?.takeIf { it.isNotBlank() } ?: profile?.groupName.orEmpty()
    val effectiveUniversityName = sharedHostUni?.takeIf { it.isNotBlank() } ?: profile?.universityName.orEmpty()
    val selectedSubgroup = profile?.subgroup.orEmpty()
    val normalizedSubgroupNum = remember(selectedSubgroup) {
        ScheduleLesson.normalizeSelectedSubgroup(selectedSubgroup)
    }

    val weekSlots = remember(selectedDateMillis) { DateTimeUtils.buildWeekSlots(selectedDateMillis) }
    val selectedSlot = remember(weekSlots, selectedDateMillis) {
        weekSlots.firstOrNull { it.dateMillis == selectedDateMillis } ?: weekSlots.first()
    }
    val selectedWeekOffset = remember(selectedDateMillis) {
        DateTimeUtils.weekOffsetFromCurrent(selectedDateMillis).coerceIn(-1, 1)
    }

    var inspectedLesson by remember { mutableStateOf<ScheduleLesson?>(null) }
    var editingLesson by remember { mutableStateOf<ScheduleLesson?>(null) }
    var showCreateSheet by remember { mutableStateOf(false) }
    var isScrubbingDayStrip by remember { mutableStateOf(false) }

    val allLessons = (lessonsState as? UiState.Success)?.data.orEmpty()
    val todayMillis = DateTimeUtils.startOfDayMillis(nowTickMillis)
    val baseMondayMillis = remember(todayMillis) {
        DateTimeUtils.shiftDays(DateTimeUtils.startOfWeekMillis(todayMillis), -7)
    }
    val totalWindowDays = 21
    val targetPage = remember(selectedDateMillis, baseMondayMillis) {
        DateTimeUtils.daysBetween(baseMondayMillis, selectedDateMillis).coerceIn(0, totalWindowDays - 1)
    }
    val nowMinutes = DateTimeUtils.currentMinutesOfDay(nowTickMillis)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // --- Clean, Friendly Header ---
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = effectiveGroupName.takeIf { it.isNotBlank() } ?: "Расписание",
                                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (normalizedSubgroupNum != null) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.secondaryContainer
                                ) {
                                    Text(
                                        text = "п/г $normalizedSubgroupNum",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            if (isViewingSharedSchedule) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.tertiaryContainer,
                                    modifier = Modifier.testTag("shared_schedule_badge")
                                ) {
                                    Text(
                                        text = "Сервер",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                        Text(
                            text = buildString {
                                append(selectedSlot.fullDateTitle)
                                if (effectiveUniversityName.isNotBlank()) append(" • $effectiveUniversityName")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (!selectedSlot.isToday) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.75f),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable(onClick = onJumpToToday)
                                    .testTag("jump_today_button")
                            ) {
                                Text(
                                    text = "Сегодня",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }

                        if (!isViewingSharedSchedule) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable(onClick = onOpenMaxConnect)
                                    .testTag("open_max_connect_header_button")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Link,
                                        contentDescription = "Открыть импорт MAX",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = "MAX",
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }

                            IconButton(
                                onClick = onSyncNow,
                                enabled = !isSyncing,
                                modifier = Modifier.testTag("sync_schedule_button")
                            ) {
                                if (isSyncing) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Outlined.Refresh,
                                        contentDescription = "Обновить расписание из MAX",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                // Soft Pill 3-Week Selector: Прошлая / Текущая / Следующая
                WeekPillSelector(
                    selectedWeekOffset = selectedWeekOffset,
                    onSelectWeekOffset = onSelectWeekOffset
                )

                Spacer(Modifier.height(10.dp))

                // Spacious 7-Day Strip with Slider-Style Hold & Slide Scrubbing
                WeekStripRow(
                    slots = weekSlots,
                    selectedDateMillis = selectedDateMillis,
                    allLessons = allLessons,
                    parityOffset = parityOffset,
                    selectedSubgroup = selectedSubgroup,
                    isScrubbing = isScrubbingDayStrip,
                    onScrubbingChange = { isScrubbingDayStrip = it },
                    onSelectDate = onSelectDate
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f))

            // --- Prominent Visual Progress Indicator during Automatic WebView Parsing ---
            AnimatedVisibility(
                visible = isSyncing,
                enter = fadeIn(tween(180)) + expandVertically(tween(220)),
                exit = fadeOut(tween(160)) + shrinkVertically(tween(200))
            ) {
                WebViewSyncProgressBanner(statusText = syncStatusText)
            }

            // --- Schedule Body ---
            when (lessonsState) {
                is UiState.Loading -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(strokeWidth = 2.5.dp)
                    }
                }

                is UiState.Error -> {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = lessonsState.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }

                is UiState.Success -> {
                    val pagerState = rememberPagerState(
                        initialPage = targetPage,
                        pageCount = { totalWindowDays }
                    )
                    val latestSelectedDate by rememberUpdatedState(selectedDateMillis)
                    val latestIsScrubbing by rememberUpdatedState(isScrubbingDayStrip)

                    LaunchedEffect(pagerState, baseMondayMillis) {
                        snapshotFlow { pagerState.settledPage }
                            .distinctUntilChanged()
                            .collect { page ->
                                if (latestIsScrubbing) return@collect
                                val swipedDate = DateTimeUtils.shiftDays(baseMondayMillis, page)
                                if (swipedDate != DateTimeUtils.startOfDayMillis(latestSelectedDate)) {
                                    onSelectDate(swipedDate)
                                }
                            }
                    }

                    LaunchedEffect(targetPage, isScrubbingDayStrip) {
                        if (pagerState.currentPage != targetPage) {
                            if (isScrubbingDayStrip || abs(pagerState.currentPage - targetPage) > 3) {
                                pagerState.scrollToPage(targetPage)
                            } else {
                                pagerState.animateScrollToPage(targetPage)
                            }
                        }
                    }

                    HorizontalPager(
                        state = pagerState,
                        beyondViewportPageCount = 1,
                        key = { page -> "day_page_$page" },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .testTag("day_horizontal_pager")
                    ) { page ->
                        val pageDateMillis = remember(baseMondayMillis, page) {
                            DateTimeUtils.shiftDays(baseMondayMillis, page)
                        }
                        val pageIsToday = pageDateMillis == todayMillis
                        val pageSlotTitle = remember(pageDateMillis) {
                            val dow = DateTimeUtils.isoDayOfWeek(pageDateMillis)
                            "${DateTimeUtils.fullDayName(dow)}, ${DateTimeUtils.formatShortDateRu(pageDateMillis)}"
                        }
                        val lessonsForPageDay = remember(allLessons, pageDateMillis, parityOffset) {
                            DateTimeUtils.lessonsForDate(allLessons, pageDateMillis, parityOffset, null)
                        }
                        val activePageLessons = remember(lessonsForPageDay, selectedSubgroup) {
                            lessonsForPageDay.filterNot { it.isOtherSubgroupFor(selectedSubgroup) }
                        }

                        if (lessonsForPageDay.isEmpty()) {
                            EmptyDayView(
                                hasAnyLessonsOverall = allLessons.isNotEmpty(),
                                dayTitle = pageSlotTitle,
                                isSharedReadOnly = isViewingSharedSchedule,
                                onAddLesson = { showCreateSheet = true },
                                onOpenMaxBot = onOpenMaxConnect
                            )
                        } else {
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(
                                    start = 14.dp,
                                    end = 14.dp,
                                    top = 12.dp,
                                    bottom = 88.dp
                                ),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                item(key = "day_summary") {
                                    DaySummaryStrip(
                                        allDayLessons = lessonsForPageDay,
                                        myDayLessons = activePageLessons
                                    )
                                }

                                if (pageIsToday && activePageLessons.isNotEmpty()) {
                                    item(key = "live_banner") {
                                        LiveStatusBanner(
                                            lessons = activePageLessons,
                                            nowMinutes = nowMinutes,
                                            nowClock = DateTimeUtils.formatCurrentClock(nowTickMillis)
                                        )
                                    }
                                }

                                itemsIndexed(
                                    items = lessonsForPageDay,
                                    key = { idx, item -> item.id.ifBlank { "${page}_${idx}_${item.startTime}" } }
                                ) { index, lesson ->
                                    val isOtherSubgroup = lesson.isOtherSubgroupFor(selectedSubgroup)
                                    val startMin = DateTimeUtils.parseMinutesOfDay(lesson.startTime)
                                    val endMin = DateTimeUtils.parseMinutesOfDay(lesson.endTime)
                                    val isCurrent = !isOtherSubgroup && pageIsToday && nowMinutes in startMin until endMin
                                    val isPast = pageIsToday && nowMinutes >= endMin

                                    val prevEnd = if (index > 0) {
                                        DateTimeUtils.parseMinutesOfDay(lessonsForPageDay[index - 1].endTime)
                                    } else {
                                        -1
                                    }
                                    if (pageIsToday && prevEnd in 0..nowMinutes && nowMinutes < startMin) {
                                        NowDividerLine(
                                            clockLabel = DateTimeUtils.formatCurrentClock(nowTickMillis),
                                            breakMinutes = startMin - nowMinutes
                                        )
                                    }

                                    val pendingDeadlinesCount = deadlines.count {
                                        !it.completed && it.subject.isNotBlank() &&
                                            it.subject.equals(lesson.title, ignoreCase = true)
                                    }

                                    TimelineLessonRow(
                                        lesson = lesson,
                                        lessonNumber = index + 1,
                                        isCurrent = isCurrent,
                                        isPast = isPast,
                                        isOtherSubgroup = isOtherSubgroup,
                                        pendingDeadlinesCount = pendingDeadlinesCount,
                                        onClick = { inspectedLesson = lesson },
                                        modifier = Modifier.animateItem(
                                            fadeInSpec = tween(220),
                                            fadeOutSpec = tween(160),
                                            placementSpec = spring(
                                                dampingRatio = Spring.DampingRatioNoBouncy,
                                                stiffness = Spring.StiffnessMediumLow
                                            )
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Clean Floating Action Button for adding a manual lesson (hidden for read-only server subscribers)
        if (!isViewingSharedSchedule) {
            FloatingActionButton(
                onClick = { showCreateSheet = true },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 3.dp),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp)
                    .testTag("add_lesson_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = "Добавить пару"
                )
            }
        }
    }

    // --- Inspect Lesson BottomSheet ---
    val activeDetail = inspectedLesson
    if (activeDetail != null) {
        ModalBottomSheet(
            onDismissRequest = { inspectedLesson = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            LessonDetailSheetContent(
                lesson = activeDetail,
                isOtherSubgroup = activeDetail.isOtherSubgroupFor(selectedSubgroup),
                isSharedReadOnly = isViewingSharedSchedule,
                relatedDeadlines = deadlines.filter {
                    !it.completed && it.subject.isNotBlank() &&
                        it.subject.equals(activeDetail.title, ignoreCase = true)
                },
                onEdit = {
                    inspectedLesson = null
                    editingLesson = activeDetail
                },
                onDelete = {
                    val id = activeDetail.id
                    inspectedLesson = null
                    onDeleteLesson(id)
                }
            )
        }
    }

    // --- Add / Edit Lesson Sheet ---
    if (showCreateSheet || editingLesson != null) {
        LessonEditorSheet(
            initial = editingLesson ?: ScheduleLesson(
                dayOfWeek = selectedSlot.dayOfWeekIso.toLong(),
                weekParity = WeekParity.ALL.name,
                startTime = "09:40",
                endTime = "11:10"
            ),
            onDismiss = {
                showCreateSheet = false
                editingLesson = null
            },
            onSave = { updated ->
                onSaveLesson(updated) {
                    showCreateSheet = false
                    editingLesson = null
                }
            }
        )
    }
}

@Composable
private fun WeekPillSelector(
    selectedWeekOffset: Int,
    onSelectWeekOffset: (Int) -> Unit
) {
    val weekOptions = listOf(
        -1 to "Прошлая",
        0 to "Текущая",
        1 to "Следующая"
    )
    val selectedIdx = weekOptions.indexOfFirst { it.first == selectedWeekOffset }.coerceAtLeast(0)

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("week_selector_row")
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .padding(3.dp)
                .height(34.dp)
        ) {
            val segmentWidth = maxWidth / weekOptions.size
            val indicatorOffset by animateDpAsState(
                targetValue = segmentWidth * selectedIdx,
                animationSpec = spring(
                    dampingRatio = 0.72f,
                    stiffness = 400f
                ),
                label = "week_pill_indicator_offset"
            )

            // Smoothly gliding Material You indicator capsule
            Surface(
                shape = RoundedCornerShape(13.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                shadowElevation = 1.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.24f)),
                modifier = Modifier
                    .offset(x = indicatorOffset)
                    .width(segmentWidth)
                    .fillMaxHeight()
            ) {}

            Row(modifier = Modifier.fillMaxSize()) {
                weekOptions.forEach { (offset, label) ->
                    val selected = selectedWeekOffset == offset
                    val textColor by animateColorAsState(
                        targetValue = if (selected) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        animationSpec = tween(durationMillis = 180),
                        label = "week_pill_text_color_$offset"
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(13.dp))
                            .clickable { onSelectWeekOffset(offset) }
                            .testTag("week_option_$offset"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            ),
                            color = textColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DaySummaryStrip(
    allDayLessons: List<ScheduleLesson>,
    myDayLessons: List<ScheduleLesson>
) {
    val dimmedCount = (allDayLessons.size - myDayLessons.size).coerceAtLeast(0)
    val spanLessons = myDayLessons.ifEmpty { allDayLessons }
    val firstStart = spanLessons.firstOrNull()?.startTime.orEmpty()
    val lastEnd = spanLessons.lastOrNull()?.endTime.orEmpty()

    val countText = formatLessonCountRu(myDayLessons.size)
    val summary = buildString {
        append(countText)
        if (firstStart.isNotBlank() && lastEnd.isNotBlank() && myDayLessons.isNotEmpty()) {
            append(" • $firstStart – $lastEnd")
        }
        if (dimmedCount > 0) {
            append(" • +$dimmedCount др. п/г")
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = summary,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private fun formatLessonCountRu(count: Int): String {
    val mod100 = count % 100
    val mod10 = count % 10
    val noun = when {
        mod100 in 11..14 -> "пар"
        mod10 == 1 -> "пара"
        mod10 in 2..4 -> "пары"
        else -> "пар"
    }
    return "$count $noun"
}

@Composable
private fun WeekStripRow(
    slots: List<DaySlot>,
    selectedDateMillis: Long,
    allLessons: List<ScheduleLesson>,
    parityOffset: Int,
    selectedSubgroup: String,
    isScrubbing: Boolean,
    onScrubbingChange: (Boolean) -> Unit,
    onSelectDate: (Long) -> Unit
) {
    if (slots.isEmpty()) return

    val selectedIndex = slots.indexOfFirst { it.dateMillis == selectedDateMillis }.coerceAtLeast(0)
    val coroutineScope = rememberCoroutineScope()
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current

    val pillPosition = remember { Animatable(selectedIndex.toFloat()) }
    val currentSlots by rememberUpdatedState(slots)
    val currentSelectedMillis by rememberUpdatedState(selectedDateMillis)
    val currentOnSelectDate by rememberUpdatedState(onSelectDate)
    val currentOnScrubbingChange by rememberUpdatedState(onScrubbingChange)

    LaunchedEffect(selectedIndex, isScrubbing) {
        if (!isScrubbing) {
            pillPosition.animateTo(
                targetValue = selectedIndex.toFloat(),
                animationSpec = spring(
                    dampingRatio = 0.72f,
                    stiffness = 420f
                )
            )
        }
    }

    val pillScaleX by animateFloatAsState(
        targetValue = if (isScrubbing) 1.12f else 1f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 460f),
        label = "day_slider_pill_scale_x"
    )
    val pillScaleY by animateFloatAsState(
        targetValue = if (isScrubbing) 1.09f else 1f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 460f),
        label = "day_slider_pill_scale_y"
    )
    val trackColor by animateColorAsState(
        targetValue = if (isScrubbing) {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.62f)
        } else {
            Color.Transparent
        },
        animationSpec = tween(durationMillis = 160),
        label = "day_slider_track_color"
    )

    val colorScheme = MaterialTheme.colorScheme

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = trackColor,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("week_day_slider_strip")
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp, vertical = 2.dp)
                .height(60.dp)
        ) {
            val trackWidthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
            val slotWidthDp = maxWidth / slots.size
            val slotWidthPx = trackWidthPx / slots.size
            val pillOffsetPx = (pillPosition.value * slotWidthPx).roundToInt()

            // Smooth gliding Material You active day pill
            Box(
                modifier = Modifier
                    .offset { IntOffset(x = pillOffsetPx, y = 0) }
                    .width(slotWidthDp)
                    .fillMaxHeight()
                    .padding(horizontal = 2.dp)
                    .graphicsLayer {
                        scaleX = pillScaleX
                        scaleY = pillScaleY
                    }
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                colorScheme.primary,
                                lerp(colorScheme.primary, colorScheme.primaryContainer, 0.14f)
                            )
                        )
                    )
                    .border(
                        width = if (isScrubbing) 1.5.dp else 0.dp,
                        color = if (isScrubbing) colorScheme.onPrimary.copy(alpha = 0.35f) else Color.Transparent,
                        shape = RoundedCornerShape(14.dp)
                    )
            )

            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(slots.size, trackWidthPx) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val initialSlots = currentSlots
                            if (initialSlots.isEmpty()) return@awaitEachGesture

                            val count = initialSlots.size
                            val slotW = (size.width.toFloat() / count).coerceAtLeast(1f)

                            fun indexForX(x: Float, c: Int): Int =
                                ((x / size.width.toFloat().coerceAtLeast(1f)) * c)
                                    .toInt()
                                    .coerceIn(0, (c - 1).coerceAtLeast(0))

                            fun continuousIndexForX(x: Float): Float {
                                val raw = (x / slotW) - 0.5f
                                return when {
                                    raw < 0f -> raw * 0.2f
                                    raw > (count - 1).toFloat() ->
                                        (count - 1).toFloat() + (raw - (count - 1).toFloat()) * 0.2f
                                    else -> raw
                                }
                            }

                            var lastIdx = indexForX(down.position.x, count)
                            var scrubbing = false
                            var cancelledByVerticalScroll = false
                            var lastUpPos = down.position
                            var elapsedMs = 0L
                            val touchSlop = viewConfiguration.touchSlop
                            val holdDelayMs = 155L

                            try {
                                while (true) {
                                    val event = if (!scrubbing) {
                                        val remaining = (holdDelayMs - elapsedMs).coerceAtLeast(1L)
                                        withTimeoutOrNull(remaining) { awaitPointerEvent() }
                                    } else {
                                        awaitPointerEvent()
                                    }

                                    if (event == null) {
                                        scrubbing = true
                                        currentOnScrubbingChange(true)
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        coroutineScope.launch {
                                            pillPosition.animateTo(
                                                targetValue = lastIdx.toFloat(),
                                                animationSpec = spring(dampingRatio = 0.78f, stiffness = 620f)
                                            )
                                        }
                                        val slot = currentSlots.getOrNull(lastIdx)
                                        if (slot != null && slot.dateMillis != currentSelectedMillis) {
                                            currentOnSelectDate(slot.dateMillis)
                                        }
                                        continue
                                    }

                                    val change = event.changes.firstOrNull { it.id == down.id }
                                        ?: event.changes.firstOrNull()
                                        ?: break

                                    if (!change.pressed) {
                                        lastUpPos = change.position
                                        if (scrubbing) change.consume()
                                        break
                                    }

                                    elapsedMs = (change.uptimeMillis - down.uptimeMillis).coerceAtLeast(elapsedMs)
                                    val dx = abs(change.position.x - down.position.x)
                                    val dy = abs(change.position.y - down.position.y)

                                    if (!scrubbing) {
                                        if (dy > touchSlop && dy > dx * 1.4f) {
                                            cancelledByVerticalScroll = true
                                            break
                                        }
                                        if (dx > touchSlop * 0.5f || elapsedMs >= holdDelayMs) {
                                            scrubbing = true
                                            currentOnScrubbingChange(true)
                                            haptic.performHapticFeedback(
                                                if (dx > touchSlop * 0.5f) {
                                                    HapticFeedbackType.TextHandleMove
                                                } else {
                                                    HapticFeedbackType.LongPress
                                                }
                                            )
                                        }
                                    }

                                    if (scrubbing) {
                                        change.consume()
                                        val targetFloat = continuousIndexForX(change.position.x)
                                        coroutineScope.launch {
                                            pillPosition.snapTo(targetFloat)
                                        }
                                        val latestSlots = currentSlots
                                        if (latestSlots.isNotEmpty()) {
                                            val newIdx = targetFloat.roundToInt().coerceIn(0, latestSlots.lastIndex)
                                            val slot = latestSlots.getOrNull(newIdx)
                                            if (newIdx != lastIdx) {
                                                lastIdx = newIdx
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                if (slot != null) {
                                                    currentOnSelectDate(slot.dateMillis)
                                                }
                                            } else if (slot != null && slot.dateMillis != currentSelectedMillis) {
                                                currentOnSelectDate(slot.dateMillis)
                                            }
                                        }
                                    }
                                }

                                if (scrubbing) {
                                    val latestSlots = currentSlots
                                    val snapIdx = pillPosition.value.roundToInt().coerceIn(0, (latestSlots.size - 1).coerceAtLeast(0))
                                    latestSlots.getOrNull(snapIdx)?.let { slot ->
                                        if (slot.dateMillis != currentSelectedMillis) {
                                            currentOnSelectDate(slot.dateMillis)
                                        }
                                    }
                                    coroutineScope.launch {
                                        pillPosition.animateTo(
                                            targetValue = snapIdx.toFloat(),
                                            animationSpec = spring(dampingRatio = 0.70f, stiffness = 420f)
                                        )
                                    }
                                } else if (!cancelledByVerticalScroll) {
                                    val latestSlots = currentSlots
                                    if (latestSlots.isNotEmpty()) {
                                        val tapIdx = indexForX(lastUpPos.x, latestSlots.size)
                                        latestSlots.getOrNull(tapIdx)?.let { slot ->
                                            currentOnSelectDate(slot.dateMillis)
                                        }
                                    }
                                }
                            } finally {
                                if (scrubbing) {
                                    currentOnScrubbingChange(false)
                                }
                            }
                        }
                    }
            ) {
                slots.forEachIndexed { index, slot ->
                    val selected = slot.dateMillis == selectedDateMillis
                    val proximity = (1f - abs(pillPosition.value - index.toFloat())).coerceIn(0f, 1f)
                    val count = remember(allLessons, slot.dateMillis, parityOffset, selectedSubgroup) {
                        DateTimeUtils.lessonsForDate(
                            allLessons, slot.dateMillis, parityOffset, null
                        ).count { !it.isOtherSubgroupFor(selectedSubgroup) }
                    }
                    val border = if (proximity < 0.35f && slot.isToday) {
                        BorderStroke(1.dp, colorScheme.primary.copy(alpha = 0.55f))
                    } else {
                        null
                    }
                    val todayBg = if (proximity < 0.35f && slot.isToday) {
                        colorScheme.primaryContainer.copy(alpha = 0.35f)
                    } else {
                        Color.Transparent
                    }

                    val dayLabelColor = lerp(
                        start = if (slot.isToday) colorScheme.primary else colorScheme.onSurfaceVariant,
                        stop = colorScheme.onPrimary.copy(alpha = 0.88f),
                        fraction = proximity
                    )
                    val dayNumColor = lerp(
                        start = if (slot.isToday) colorScheme.primary else colorScheme.onSurface,
                        stop = colorScheme.onPrimary,
                        fraction = proximity
                    )
                    val dotColor = lerp(
                        start = colorScheme.primary.copy(alpha = 0.82f),
                        stop = colorScheme.onPrimary,
                        fraction = proximity
                    )
                    val contentScale = lerp(1f, if (isScrubbing) 1.09f else 1.04f, proximity)

                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = todayBg,
                        border = border,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .padding(horizontal = 2.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .semantics {
                                contentDescription = slot.fullDateTitle
                                role = Role.Tab
                                this.selected = selected
                                onClick {
                                    onSelectDate(slot.dateMillis)
                                    true
                                }
                            }
                            .testTag("day_slot_${slot.dayOfWeekIso}")
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    scaleX = contentScale
                                    scaleY = contentScale
                                }
                        ) {
                            Text(
                                text = slot.shortDayName,
                                style = MaterialTheme.typography.labelSmall,
                                color = dayLabelColor
                            )
                            Spacer(Modifier.height(1.dp))
                            Text(
                                text = slot.dayOfMonth.toString(),
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = dayNumColor
                            )
                            Spacer(Modifier.height(3.dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                                modifier = Modifier.height(5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                repeat(count.coerceAtMost(4)) {
                                    Box(
                                        modifier = Modifier
                                            .size(4.dp)
                                            .clip(CircleShape)
                                            .background(dotColor)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
