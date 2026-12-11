package com.example.data.sync

import android.content.Context
import android.webkit.CookieManager
import com.example.data.model.ScheduleLesson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Captured WebView session snapshot allowing background HTML/JSON schedule extraction
 * directly via OkHttp even when the main web.max.ru WebView shell is blocked or unavailable.
 */
data class MaxWebSession(
    val widgetUrl: String = "",
    val apiEndpointUrl: String = "",
    val cookies: String = "",
    val authorizationHeader: String = "",
    val initData: String = "",
    val userAgent: String = DEFAULT_UA,
    val capturedAtMillis: Long = 0L
) {
    fun hasUsableSession(): Boolean =
        (widgetUrl.startsWith("https://") || apiEndpointUrl.startsWith("https://")) &&
            (cookies.isNotBlank() || initData.isNotBlank() || widgetUrl.contains("?") || apiEndpointUrl.isNotBlank())

    companion object {
        const val DEFAULT_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Safari/537.36"
    }
}

/**
 * Service that persists the user's MAX Mini App WebView session (cookies, widget URL, API endpoint,
 * initData) and performs direct OkHttp + multi-strategy HTML/JSON schedule extraction,
 * including building & audience numbers (e.g. "3-6а (УДЦ)" -> "Корп. 3 • ауд. 6а (УДЦ)").
 */
class MaxHtmlScheduleService(
    private val importEngine: ScheduleImportEngine = ScheduleImportEngine(),
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()
) {
    /**
     * Captures and persists the active WebView session for a MAX Mini App widget or schedule page.
     */
    fun saveSessionFromWebView(
        context: Context,
        widgetUrl: String,
        apiEndpointUrl: String = "",
        authorizationHeader: String = "",
        initData: String = "",
        userAgent: String = MaxWebSession.DEFAULT_UA
    ): MaxWebSession {
        val existing = loadSavedSession(context)
        val mergedCookies = collectCookiesForUrl(widgetUrl, apiEndpointUrl).ifBlank { existing.cookies }
        val resolvedWidgetUrl = widgetUrl.takeIf { it.startsWith("https://") } ?: existing.widgetUrl
        val resolvedApiUrl = apiEndpointUrl.takeIf { it.startsWith("https://") } ?: existing.apiEndpointUrl
        val resolvedAuth = authorizationHeader.ifBlank { existing.authorizationHeader }
        val resolvedInitData = initData.ifBlank { existing.initData }

        val updated = MaxWebSession(
            widgetUrl = resolvedWidgetUrl,
            apiEndpointUrl = resolvedApiUrl,
            cookies = mergedCookies,
            authorizationHeader = resolvedAuth,
            initData = resolvedInitData,
            userAgent = userAgent.ifBlank { MaxWebSession.DEFAULT_UA },
            capturedAtMillis = System.currentTimeMillis()
        )

        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_WIDGET_URL, updated.widgetUrl)
            .putString(KEY_API_URL, updated.apiEndpointUrl)
            .putString(KEY_COOKIES, updated.cookies)
            .putString(KEY_AUTH_HEADER, updated.authorizationHeader)
            .putString(KEY_INIT_DATA, updated.initData)
            .putString(KEY_USER_AGENT, updated.userAgent)
            .putLong(KEY_CAPTURED_AT, updated.capturedAtMillis)
            .apply()

        return updated
    }

    fun loadSavedSession(context: Context): MaxWebSession {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return MaxWebSession(
            widgetUrl = prefs.getString(KEY_WIDGET_URL, "").orEmpty(),
            apiEndpointUrl = prefs.getString(KEY_API_URL, "").orEmpty(),
            cookies = prefs.getString(KEY_COOKIES, "").orEmpty(),
            authorizationHeader = prefs.getString(KEY_AUTH_HEADER, "").orEmpty(),
            initData = prefs.getString(KEY_INIT_DATA, "").orEmpty(),
            userAgent = prefs.getString(KEY_USER_AGENT, MaxWebSession.DEFAULT_UA).orEmpty(),
            capturedAtMillis = prefs.getLong(KEY_CAPTURED_AT, 0L)
        )
    }

    fun clearSavedSession(context: Context) {
        val autoSync = isAutoSyncEnabled(context)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .clear()
            .putBoolean(KEY_AUTO_SYNC_ENABLED, autoSync)
            .apply()
    }

    fun isAutoSyncEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_AUTO_SYNC_ENABLED, true)

    fun setAutoSyncEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_AUTO_SYNC_ENABLED, enabled)
            .apply()
    }

    fun getLastSuccessfulSyncMillis(context: Context): Long =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getLong(KEY_LAST_SYNC_AT, 0L)

    fun markSuccessfulSync(context: Context, timestampMillis: Long = System.currentTimeMillis()) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putLong(KEY_LAST_SYNC_AT, timestampMillis)
            .apply()
    }

    /**
     * Returns true if either a saved MAX Mini App session exists OR WebView CookieManager
     * already has authenticated MAX Web cookies (allowing background headless WebView sync).
     */
    fun hasAnyMaxAuthSession(context: Context): Boolean {
        if (loadSavedSession(context).hasUsableSession()) return true
        val webMaxCookies = runCatching {
            CookieManager.getInstance().getCookie("https://web.max.ru").orEmpty()
        }.getOrDefault("")
        return webMaxCookies.contains("=")
    }

    private fun collectCookiesForUrl(vararg urls: String): String {
        val cookieManager = runCatching { CookieManager.getInstance() }.getOrNull() ?: return ""
        val parts = linkedSetOf<String>()
        val allUrls = urls.filter { it.startsWith("https://") } + listOf("https://web.max.ru", "https://max.ru")
        for (url in allUrls) {
            val raw = runCatching { cookieManager.getCookie(url) }.getOrNull().orEmpty()
            raw.split(";").map { it.trim() }.filter { it.contains("=") }.forEach { parts.add(it) }
        }
        return parts.joinToString("; ")
    }

    /**
     * Fetches the schedule directly via OkHttp using the captured WebView session (cookies + auth),
     * bypassing a blocked main WebView page. Tries direct API endpoint first, then widget HTML.
     */
    suspend fun fetchScheduleUsingSession(
        session: MaxWebSession,
        defaultDayOfWeek: Int = 1,
        parityOffset: Int = 0
    ): Result<ScheduleImportEngine.MaxParseResult> = withContext(Dispatchers.IO) {
        if (!session.hasUsableSession()) {
            return@withContext Result.failure(
                IllegalStateException("Нет сохранённой сессии MAX-виджета. Откройте виджет расписания один раз для захвата сессии.")
            )
        }

        val candidates = listOf(session.apiEndpointUrl, session.widgetUrl)
            .filter { it.startsWith("https://") }
            .distinct()

        var lastError: Throwable? = null
        for (targetUrl in candidates) {
            try {
                val reqBuilder = Request.Builder()
                    .url(targetUrl)
                    .header("User-Agent", session.userAgent.ifBlank { MaxWebSession.DEFAULT_UA })
                    .header("Accept", "application/json, text/html, application/xhtml+xml, */*;q=0.9")
                    .header("Accept-Language", "ru-RU,ru;q=0.9,en-US;q=0.8")
                    .header("Referer", session.widgetUrl.ifBlank { "https://web.max.ru/" })

                if (session.cookies.isNotBlank()) {
                    reqBuilder.header("Cookie", session.cookies)
                }
                if (session.authorizationHeader.isNotBlank()) {
                    reqBuilder.header("Authorization", session.authorizationHeader)
                }
                if (session.initData.isNotBlank()) {
                    reqBuilder.header("X-Max-Init-Data", session.initData)
                }

                httpClient.newCall(reqBuilder.build()).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (response.isSuccessful && body.isNotBlank()) {
                        val parsed = parseRawResponse(body, defaultDayOfWeek, parityOffset)
                        if (parsed.lessons.isNotEmpty()) {
                            return@withContext Result.success(parsed)
                        }
                    } else if (!response.isSuccessful) {
                        lastError = IllegalStateException("Сервер расписания вернул HTTP ${response.code}")
                    }
                }
            } catch (e: Exception) {
                lastError = e
            }
        }

        Result.failure(
            lastError ?: IllegalStateException(
                "Страница виджета загружена, но пары не найдены в ответе. Откройте день с парами в виджете и нажмите «Забрать пары»."
            )
        )
    }

    /**
     * Parses either a JSON payload or an HTML document (raw SSR HTML or hydrated WebView outerHTML).
     */
    fun parseRawResponse(
        rawBody: String,
        defaultDayOfWeek: Int = 1,
        parityOffset: Int = 0,
        referenceMillis: Long = System.currentTimeMillis(),
        dropPastWeeks: Boolean = true
    ): ScheduleImportEngine.MaxParseResult {
        val trimmed = rawBody.trim()
        if (trimmed.isEmpty()) return ScheduleImportEngine.MaxParseResult(emptyList(), null)

        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            val fromJson = importEngine.parseMiniAppJson(
                rawJson = trimmed,
                parityOffset = parityOffset,
                referenceMillis = referenceMillis,
                dropPastWeeks = dropPastWeeks
            )
            if (fromJson.lessons.isNotEmpty()) return fromJson
        }
        return parseScheduleHtml(
            html = trimmed,
            defaultDayOfWeek = defaultDayOfWeek,
            parityOffset = parityOffset,
            referenceMillis = referenceMillis,
            dropPastWeeks = dropPastWeeks
        )
    }

    /**
     * Multi-layer HTML parser for MAX schedule widgets & university portals:
     * 1) Extracts embedded hydration JSON (<script id="__NEXT_DATA__">, application/json, window.__INITIAL_STATE__)
     * 2) Preserves semantic building/room icons (<svg> professor's hat adjacent to "3-6а (УДЦ)", "2-2", "2-26")
     * 3) Decodes HTML entities and parses all lesson cards, exact dates, building numbers, rooms, teachers, types, and group.
     */
    fun parseScheduleHtml(
        html: String,
        defaultDayOfWeek: Int = 1,
        parityOffset: Int = 0,
        referenceMillis: Long = System.currentTimeMillis(),
        dropPastWeeks: Boolean = true
    ): ScheduleImportEngine.MaxParseResult {
        if (html.isBlank()) return ScheduleImportEngine.MaxParseResult(emptyList(), null)

        // Layer 1: Check embedded JSON blobs inside <script> tags (Next.js / Nuxt / Vite hydration)
        val embeddedLessons = mutableListOf<ScheduleLesson>()
        val seenKeys = mutableSetOf<String>()
        var detectedGroup: String? = null

        val jsonScriptRegex = Regex(
            "<script[^>]*(?:type=[\"']application/(?:ld\\+)?json[\"']|id=[\"']__NEXT_DATA__[\"'])[^>]*>([\\s\\S]*?)</script>",
            RegexOption.IGNORE_CASE
        )
        jsonScriptRegex.findAll(html).forEach { match ->
            val blob = match.groupValues[1].trim()
            if (blob.startsWith("{") || blob.startsWith("[")) {
                val parsed = importEngine.parseMiniAppJson(
                    rawJson = blob,
                    parityOffset = parityOffset,
                    referenceMillis = referenceMillis,
                    dropPastWeeks = dropPastWeeks
                )
                if (detectedGroup == null && !parsed.detectedGroup.isNullOrBlank()) {
                    detectedGroup = parsed.detectedGroup
                }
                parsed.lessons.forEach { lesson ->
                    val bucket = lesson.specificDate.ifBlank { "dow_${lesson.dayOfWeek}" }
                    val k = "${bucket}_${lesson.startTime}_${lesson.title.lowercase(Locale("ru", "RU"))}"
                    if (seenKeys.add(k)) embeddedLessons.add(lesson)
                }
            }
        }
        if (embeddedLessons.isNotEmpty()) {
            return ScheduleImportEngine.MaxParseResult(
                lessons = importEngine.filterStalePastWeeks(embeddedLessons, referenceMillis, dropPastWeeks),
                detectedGroup = detectedGroup
            )
        }

        // Layer 2: Check inline window.__INITIAL_STATE__ / __PRELOADED_STATE__ JSON
        val stateRegex = Regex(
            "window\\.__[A-Z_]*STATE__\\s*=\\s*(\\{[\\s\\S]*?\\});",
            RegexOption.IGNORE_CASE
        )
        stateRegex.findAll(html).forEach { match ->
            val parsed = importEngine.parseMiniAppJson(
                rawJson = match.groupValues[1],
                parityOffset = parityOffset,
                referenceMillis = referenceMillis,
                dropPastWeeks = dropPastWeeks
            )
            if (parsed.lessons.isNotEmpty()) {
                return parsed
            }
        }

        // Layer 3: Structural HTML -> semantic newline-separated text extraction
        val structuredText = extractStructuredTextFromHtml(html)
        return importEngine.parseMaxBotText(
            rawText = structuredText,
            defaultDayOfWeek = defaultDayOfWeek,
            referenceMillis = referenceMillis,
            dropPastWeeks = dropPastWeeks
        )
    }

    /**
     * Converts HTML into clean block-separated text while stripping <script>/<style>/<svg> paths
     * and preserving card boundaries, building-dash-room tokens (next to graduation-cap SVGs),
     * and teacher names (next to person SVGs).
     */
    internal fun extractStructuredTextFromHtml(html: String): String {
        var working = html
            // Drop scripts, styles, noscript, head
            .replace(Regex("(?is)<head\\b[^>]*>.*?</head>"), "\n")
            .replace(Regex("(?is)<script\\b[^>]*>.*?</script>"), "\n")
            .replace(Regex("(?is)<style\\b[^>]*>.*?</style>"), "\n")
            .replace(Regex("(?is)<noscript\\b[^>]*>.*?</noscript>"), "\n")
            // Replace inline SVGs (like graduation cap / professor hat or teacher icon) with a space
            // so adjacent "3-6а (УДЦ)" stays cleanly on its own line!
            .replace(Regex("(?is)<svg\\b[^>]*>.*?</svg>"), " ")
            // Convert block-level tags & line breaks into explicit newlines
            .replace(Regex("(?i)<br\\s*/?>"), "\n")
            .replace(
                Regex("(?i)</?(?:div|p|li|ul|ol|tr|td|th|section|article|header|footer|main|aside|h[1-6]|span|a|button|label)\\b[^>]*>"),
                "\n"
            )
            // Strip any remaining inline tags
            .replace(Regex("<[^>]+>"), " ")

        working = decodeHtmlEntities(working)

        return working
            .lines()
            .map { it.replace(Regex("\\s+"), " ").trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
    }

    private fun decodeHtmlEntities(input: String): String {
        var s = input
            .replace("&nbsp;", " ")
            .replace("&#160;", " ")
            .replace("&ndash;", "–")
            .replace("&mdash;", "—")
            .replace("&minus;", "-")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&laquo;", "«")
            .replace("&raquo;", "»")
        s = Regex("&#(\\d+);").replace(s) { m ->
            val cp = m.groupValues[1].toIntOrNull()
            if (cp != null && cp in 32..0x10FFFF) String(Character.toChars(cp)) else ""
        }
        s = Regex("&#x([0-9a-fA-F]+);").replace(s) { m ->
            val cp = m.groupValues[1].toIntOrNull(16)
            if (cp != null && cp in 32..0x10FFFF) String(Character.toChars(cp)) else ""
        }
        return s
    }

    private companion object {
        const val PREFS_NAME = "vuz_max_html_session_prefs"
        const val KEY_WIDGET_URL = "widget_url"
        const val KEY_API_URL = "api_endpoint_url"
        const val KEY_COOKIES = "cookies"
        const val KEY_AUTH_HEADER = "auth_header"
        const val KEY_INIT_DATA = "init_data"
        const val KEY_USER_AGENT = "user_agent"
        const val KEY_CAPTURED_AT = "captured_at"
        const val KEY_AUTO_SYNC_ENABLED = "auto_sync_enabled"
        const val KEY_LAST_SYNC_AT = "last_sync_at"
    }
}
