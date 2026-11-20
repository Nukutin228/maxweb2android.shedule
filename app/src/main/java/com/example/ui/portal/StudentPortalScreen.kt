package com.example.ui.portal

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.AssignmentTurnedIn
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.School
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.data.model.DeadlinePriority
import com.example.data.model.DefaultPortalPresets
import com.example.data.model.GradeRecord
import com.example.data.model.ScheduleLesson
import com.example.data.model.StudentDeadline
import com.example.data.model.StudentProfile
import com.example.data.model.UiState
import com.example.ui.theme.AccentExam
import com.example.ui.theme.AccentPractice
import com.example.ui.theme.AccentWarning
import com.example.util.DateTimeUtils
import java.util.Locale

private enum class PortalTab(val label: String) {
    WEBVIEW("Портал"),
    GRADES("Оценки"),
    DEADLINES("Дедлайны")
}

@Composable
fun StudentPortalScreen(
    profile: StudentProfile?,
    lessons: List<ScheduleLesson>,
    gradesState: UiState<List<GradeRecord>>,
    deadlinesState: UiState<List<StudentDeadline>>,
    onUpdatePortalUrl: (String) -> Unit,
    onSaveGrade: (GradeRecord, () -> Unit) -> Unit,
    onDeleteGrade: (String) -> Unit,
    onSaveDeadline: (StudentDeadline, () -> Unit) -> Unit,
    onToggleDeadline: (StudentDeadline) -> Unit,
    onDeleteDeadline: (String) -> Unit
) {
    var selectedTab by remember { mutableStateOf(PortalTab.WEBVIEW) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Minimalist Header + Segmented Switcher
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Личный кабинет студента",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )

            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                PortalTab.entries.forEachIndexed { idx, tab ->
                    SegmentedButton(
                        selected = selectedTab == tab,
                        onClick = { selectedTab = tab },
                        shape = SegmentedButtonDefaults.itemShape(
                            index = idx,
                            count = PortalTab.entries.size
                        ),
                        modifier = Modifier.testTag("portal_tab_${tab.name.lowercase()}")
                    ) {
                        Text(tab.label, maxLines = 1)
                    }
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        when (selectedTab) {
            PortalTab.WEBVIEW -> PortalWebViewTab(
                portalUrl = profile?.portalUrl.orEmpty(),
                onSaveUrl = onUpdatePortalUrl
            )

            PortalTab.GRADES -> GradesTab(
                gradesState = gradesState,
                knownSubjects = remember(lessons) { lessons.map { it.title }.distinct() },
                onSaveGrade = onSaveGrade,
                onDeleteGrade = onDeleteGrade
            )

            PortalTab.DEADLINES -> DeadlinesTab(
                deadlinesState = deadlinesState,
                knownSubjects = remember(lessons) { lessons.map { it.title }.distinct() },
                onSaveDeadline = onSaveDeadline,
                onToggleDeadline = onToggleDeadline,
                onDeleteDeadline = onDeleteDeadline
            )
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun PortalWebViewTab(
    portalUrl: String,
    onSaveUrl: (String) -> Unit
) {
    val context = LocalContext.current
    var showUrlDialog by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var loadProgress by remember { mutableIntStateOf(100) }
    var currentLoadedUrl by remember(portalUrl) { mutableStateOf(portalUrl) }

    BackHandler(enabled = canGoBack && webViewRef != null) {
        webViewRef?.goBack()
    }

    if (portalUrl.isBlank()) {
        // Clean Portal Setup View with real Russian university presets
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            Icons.Outlined.Language,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "Подключите личный кабинет вуза",
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                    Text(
                        text = "Укажите адрес веб-портала вашего университета — он откроется прямо внутри приложения с сохранением сессии входа.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = { showUrlDialog = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("set_portal_url_button")
                    ) {
                        Text("Указать адрес личного кабинета")
                    }
                }
            }

            Text(
                text = "Быстрый выбор портала вуза",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            DefaultPortalPresets.forEach { preset ->
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.medium)
                        .clickable { onSaveUrl(preset.portalUrl) }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = preset.shortName,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = preset.portalUrl,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Icon(
                            Icons.AutoMirrored.Outlined.ArrowForward,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    } else {
        Column(modifier = Modifier.fillMaxSize()) {
            // Compact Browser Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = { webViewRef?.goBack() },
                    enabled = canGoBack
                ) {
                    Icon(
                        Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "Назад",
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(
                    onClick = { webViewRef?.goForward() },
                    enabled = canGoForward
                ) {
                    Icon(
                        Icons.AutoMirrored.Outlined.ArrowForward,
                        contentDescription = "Вперёд",
                        modifier = Modifier.size(20.dp)
                    )
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { showUrlDialog = true }
                        .testTag("portal_url_bar")
                ) {
                    Text(
                        text = currentLoadedUrl.removePrefix("https://").removePrefix("http://"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                    )
                }
                IconButton(onClick = { webViewRef?.reload() }) {
                    Icon(
                        Icons.Outlined.Refresh,
                        contentDescription = "Обновить",
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(
                    onClick = {
                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(currentLoadedUrl))
                        runCatching { context.startActivity(intent) }
                    }
                ) {
                    Icon(
                        Icons.AutoMirrored.Outlined.OpenInNew,
                        contentDescription = "Открыть в браузере",
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            if (loadProgress in 1..99) {
                LinearProgressIndicator(
                    progress = { loadProgress / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                )
            } else {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }

            AndroidView(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                factory = { ctx ->
                    WebView(ctx).apply {
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.loadWithOverviewMode = true
                        settings.useWideViewPort = true
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false

                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                loadProgress = newProgress
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): Boolean {
                                val target = request?.url?.toString().orEmpty()
                                return !(target.startsWith("https://") || target.startsWith("http://"))
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                canGoBack = view?.canGoBack() == true
                                canGoForward = view?.canGoForward() == true
                                if (!url.isNullOrBlank()) currentLoadedUrl = url
                            }
                        }
                        loadUrl(portalUrl)
                        webViewRef = this
                    }
                },
                update = { view ->
                    if (view.url == null && portalUrl.isNotBlank()) {
                        view.loadUrl(portalUrl)
                    }
                }
            )
        }
    }

    if (showUrlDialog) {
        PortalUrlDialog(
            initialUrl = portalUrl,
            onDismiss = { showUrlDialog = false },
            onSave = { newUrl ->
                showUrlDialog = false
                onSaveUrl(newUrl)
                if (newUrl.isNotBlank()) {
                    val normalized = if (newUrl.startsWith("http://") || newUrl.startsWith("https://")) {
                        newUrl
                    } else {
                        "https://$newUrl"
                    }
                    currentLoadedUrl = normalized
                    webViewRef?.loadUrl(normalized)
                }
            }
        )
    }
}

@Composable
private fun PortalUrlDialog(
    initialUrl: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var urlInput by remember { mutableStateOf(initialUrl) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Адрес личного кабинета") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it.take(500) },
                    label = { Text("URL портала вуза") },
                    placeholder = { Text("https://lk.university.ru") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    DefaultPortalPresets.forEach { preset ->
                        FilterChip(
                            selected = urlInput.equals(preset.portalUrl, ignoreCase = true),
                            onClick = { urlInput = preset.portalUrl },
                            label = { Text(preset.shortName) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSave(urlInput.trim()) }) {
                Text("Открыть")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Отмена")
            }
        }
    )
}

@Composable
private fun GradesTab(
    gradesState: UiState<List<GradeRecord>>,
    knownSubjects: List<String>,
    onSaveGrade: (GradeRecord, () -> Unit) -> Unit,
    onDeleteGrade: (String) -> Unit
) {
    var selectedSemester by remember { mutableStateOf<Long?>(null) }
    var editingGrade by remember { mutableStateOf<GradeRecord?>(null) }
    var showCreate by remember { mutableStateOf(false) }

    when (gradesState) {
        is UiState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(strokeWidth = 2.5.dp)
        }

        is UiState.Error -> Box(Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) {
            Text(gradesState.message, color = MaterialTheme.colorScheme.error)
        }

        is UiState.Success -> {
            val allGrades = gradesState.data
            val semesters = remember(allGrades) { allGrades.map { it.semester }.distinct().sorted() }
            val filtered = remember(allGrades, selectedSemester) {
                val base = if (selectedSemester == null) allGrades else allGrades.filter { it.semester == selectedSemester }
                base.sortedWith(compareByDescending<GradeRecord> { it.semester }.thenBy { it.subject })
            }

            val gradedNumeric = filtered.filter { it.numericScore in 2..5 }
            val gpa = if (gradedNumeric.isNotEmpty()) {
                gradedNumeric.map { it.numericScore.toDouble() }.average()
            } else {
                0.0
            }
            val totalCredits = filtered.sumOf { it.credits }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item(key = "gpa_summary") {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                                Column {
                                    Text(
                                        text = if (gradedNumeric.isEmpty()) "—" else String.format(Locale.US, "%.2f", gpa),
                                        style = MaterialTheme.typography.headlineMedium,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = "Средний балл",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Column {
                                    Text(
                                        text = "$totalCredits ЗЕТ",
                                        style = MaterialTheme.typography.headlineMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "Записей: ${filtered.size}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Button(
                                onClick = { showCreate = true },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                modifier = Modifier.testTag("add_grade_button")
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Оценка")
                            }
                        }
                    }
                }

                if (semesters.isNotEmpty()) {
                    item(key = "semester_chips") {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            FilterChip(
                                selected = selectedSemester == null,
                                onClick = { selectedSemester = null },
                                label = { Text("Все семестры") }
                            )
                            semesters.forEach { sem ->
                                FilterChip(
                                    selected = selectedSemester == sem,
                                    onClick = { selectedSemester = sem },
                                    label = { Text("$sem сем.") }
                                )
                            }
                        }
                    }
                }

                if (filtered.isEmpty()) {
                    item(key = "empty_grades") {
                        Surface(
                            shape = MaterialTheme.shapes.large,
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    Icons.Outlined.School,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(32.dp)
                                )
                                Text("Зачётная книжка пока пуста", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "Добавляйте оценки по семестрам — средний балл и ЗЕТ посчитаются автоматически.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                } else {
                    items(filtered, key = { it.id }) { grade ->
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                val badgeColor = when (grade.numericScore) {
                                    5L -> AccentPractice
                                    4L -> MaterialTheme.colorScheme.primary
                                    3L -> AccentWarning
                                    2L -> AccentExam
                                    else -> MaterialTheme.colorScheme.secondary
                                }
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = badgeColor.copy(alpha = 0.14f)
                                ) {
                                    Text(
                                        text = grade.gradeLabel,
                                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                        color = badgeColor,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                    )
                                }

                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = grade.subject,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = buildString {
                                            append("${grade.semester} сем. • ${grade.resolvedAssessmentType().labelRu}")
                                            if (grade.credits > 0) append(" • ${grade.credits} ЗЕТ")
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                IconButton(onClick = { editingGrade = grade }) {
                                    Icon(
                                        Icons.Outlined.Edit,
                                        contentDescription = "Изменить оценку",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                IconButton(onClick = { onDeleteGrade(grade.id) }) {
                                    Icon(
                                        Icons.Outlined.DeleteOutline,
                                        contentDescription = "Удалить оценку",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreate || editingGrade != null) {
        GradeEditorDialog(
            initial = editingGrade ?: GradeRecord(),
            knownSubjects = knownSubjects,
            onDismiss = {
                showCreate = false
                editingGrade = null
            },
            onSave = { updated ->
                onSaveGrade(updated) {
                    showCreate = false
                    editingGrade = null
                }
            }
        )
    }
}

@Composable
private fun DeadlinesTab(
    deadlinesState: UiState<List<StudentDeadline>>,
    knownSubjects: List<String>,
    onSaveDeadline: (StudentDeadline, () -> Unit) -> Unit,
    onToggleDeadline: (StudentDeadline) -> Unit,
    onDeleteDeadline: (String) -> Unit
) {
    var showCompleted by remember { mutableStateOf(false) }
    var editingDeadline by remember { mutableStateOf<StudentDeadline?>(null) }
    var showCreate by remember { mutableStateOf(false) }

    when (deadlinesState) {
        is UiState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(strokeWidth = 2.5.dp)
        }

        is UiState.Error -> Box(Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) {
            Text(deadlinesState.message, color = MaterialTheme.colorScheme.error)
        }

        is UiState.Success -> {
            val all = deadlinesState.data
            val activeCount = all.count { !it.completed }
            val doneCount = all.count { it.completed }
            val filtered = remember(all, showCompleted) {
                all.filter { it.completed == showCompleted }.sortedBy { it.dueDateMillis }
            }
            val nowMillis = System.currentTimeMillis()

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item(key = "deadlines_bar") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = !showCompleted,
                                onClick = { showCompleted = false },
                                label = { Text("Активные ($activeCount)") }
                            )
                            FilterChip(
                                selected = showCompleted,
                                onClick = { showCompleted = true },
                                label = { Text("Сданные ($doneCount)") }
                            )
                        }
                        Button(
                            onClick = { showCreate = true },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier.testTag("add_deadline_button")
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Задача")
                        }
                    }
                }

                if (filtered.isEmpty()) {
                    item(key = "empty_deadlines") {
                        Surface(
                            shape = MaterialTheme.shapes.large,
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    Icons.Outlined.AssignmentTurnedIn,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(32.dp)
                                )
                                Text(
                                    text = if (showCompleted) "Нет выполненных задач" else "Активных дедлайнов нет",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = "Фиксируйте лабораторные, отчёты и курсовые с привязкой к предметам из расписания.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                } else {
                    items(filtered, key = { it.id }) { item ->
                        val isOverdue = !item.completed && item.dueDateMillis > 0L && item.dueDateMillis < nowMillis
                        val isUrgent = !item.completed && !isOverdue &&
                            item.dueDateMillis > 0L && (item.dueDateMillis - nowMillis) <= 48 * 3600_000L

                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(
                                1.dp,
                                when {
                                    isOverdue -> AccentExam.copy(alpha = 0.6f)
                                    isUrgent -> AccentWarning.copy(alpha = 0.6f)
                                    else -> MaterialTheme.colorScheme.outlineVariant
                                }
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.medium)
                                .clickable { editingDeadline = item }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = item.completed,
                                    onCheckedChange = { onToggleDeadline(item) },
                                    modifier = Modifier.testTag("deadline_checkbox_${item.id}")
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.title,
                                        style = MaterialTheme.typography.titleSmall.copy(
                                            textDecoration = if (item.completed) TextDecoration.LineThrough else TextDecoration.None
                                        ),
                                        color = if (item.completed) {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        }
                                    )
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        if (item.subject.isNotBlank()) {
                                            Text(
                                                text = item.subject,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                        }
                                        val dueColor = when {
                                            isOverdue -> AccentExam
                                            isUrgent -> AccentWarning
                                            else -> MaterialTheme.colorScheme.primary
                                        }
                                        Text(
                                            text = (if (isOverdue) "Просрочено • " else "") +
                                                DateTimeUtils.formatShortDateRu(item.dueDateMillis),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = dueColor
                                        )
                                    }
                                    if (item.resolvedPriority() == DeadlinePriority.HIGH && !item.completed) {
                                        Text(
                                            text = "Высокий приоритет",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = AccentExam
                                        )
                                    }
                                }
                                IconButton(onClick = { onDeleteDeadline(item.id) }) {
                                    Icon(
                                        Icons.Outlined.DeleteOutline,
                                        contentDescription = "Удалить дедлайн",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreate || editingDeadline != null) {
        DeadlineEditorDialog(
            initial = editingDeadline ?: StudentDeadline(
                dueDateMillis = DateTimeUtils.shiftDays(DateTimeUtils.startOfDayMillis(), 3) + 18 * 3600_000L
            ),
            knownSubjects = knownSubjects,
            onDismiss = {
                showCreate = false
                editingDeadline = null
            },
            onSave = { updated ->
                onSaveDeadline(updated) {
                    showCreate = false
                    editingDeadline = null
                }
            }
        )
    }
}
