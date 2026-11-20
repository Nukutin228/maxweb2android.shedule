package com.example.data.sync

import android.annotation.SuppressLint
import android.content.Context
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.example.util.DateTimeUtils
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.lang.ref.WeakReference
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Background offscreen WebView synchronization service for MAX (@vuz_schedule_bot).
 *
 * Key fixes for reliable background execution:
 * 1. Attaches the hidden WebView to an offscreen 1080x1920 container in MainActivity (with fallback
 *    explicit measure/layout), so Chromium performs full layout, React hydration, and accurate
 *    getBoundingClientRect() hit-testing identically to the visible WebView.
 * 2. Starts from https://web.max.ru whenever the cached Mini App URL is older than 5 minutes
 *    (so MAX Web generates a fresh signed initData token for the schedule widget iframe).
 * 3. Inside the schedule widget, locates the Calendar icon button on the same horizontal row
 *    to the right of "Завтра" across the full document + elementFromPoint hit-testing, clicks it,
 *    then clicks "Текущая неделя" to load the entire current week.
 */
class MaxBackgroundWebSyncService(
    private val importEngine: ScheduleImportEngine = ScheduleImportEngine(),
    private val htmlScheduleService: MaxHtmlScheduleService = MaxHtmlScheduleService(importEngine)
) {

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun syncInBackground(
        context: Context,
        parityOffset: Int = 0,
        defaultDayOfWeek: Int = 1,
        timeoutMillis: Long = 45_000L,
        onProgress: (String) -> Unit = {}
    ): Result<ScheduleImportEngine.MaxParseResult> {
        val appContext = context.applicationContext
        val session = htmlScheduleService.loadSavedSession(appContext)
        if (!htmlScheduleService.hasAnyMaxAuthSession(appContext)) {
            return Result.failure(
                IllegalStateException("Сначала войдите в MAX один раз через «Привязать MAX», чтобы включить фоновую синхронизацию.")
            )
        }

        onProgress("Подключение к MAX…")

        // Fast OkHttp path only if it already returns BOTH current week and next week
        if (session.hasUsableSession() && isFreshWidgetSession(session)) {
            onProgress("Проверка кэша расписания MAX…")
            val fastResult = htmlScheduleService.fetchScheduleUsingSession(
                session = session,
                defaultDayOfWeek = defaultDayOfWeek,
                parityOffset = parityOffset
            )
            val parsed = fastResult.getOrNull()
            if (parsed != null && hasBothCurrentAndNextWeek(parsed)) {
                onProgress("Сохранение расписания…")
                return fastResult
            }
        }

        return runHiddenWebViewExtraction(
            context = appContext,
            session = session,
            parityOffset = parityOffset,
            defaultDayOfWeek = defaultDayOfWeek,
            timeoutMillis = timeoutMillis,
            onProgress = onProgress
        )
    }

    private fun isFreshWidgetSession(session: MaxWebSession): Boolean {
        if (!session.widgetUrl.startsWith("https://")) return false
        val ageMs = System.currentTimeMillis() - session.capturedAtMillis
        return ageMs in 0L..WIDGET_TOKEN_TTL_MS
    }

    private fun hasBothCurrentAndNextWeek(
        result: ScheduleImportEngine.MaxParseResult,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        val currentWeekStart = DateTimeUtils.startOfWeekMillis(nowMillis)
        val nextWeekStart = DateTimeUtils.shiftDays(currentWeekStart, 7)
        val afterNextWeekStart = DateTimeUtils.shiftDays(currentWeekStart, 14)
        var currentDays = 0
        var nextDays = 0
        val seenCurrent = mutableSetOf<String>()
        val seenNext = mutableSetOf<String>()
        for (l in result.lessons) {
            val ms = DateTimeUtils.parseIsoDateMillis(l.specificDate) ?: continue
            when {
                ms in currentWeekStart until nextWeekStart -> if (seenCurrent.add(l.specificDate)) currentDays++
                ms in nextWeekStart until afterNextWeekStart -> if (seenNext.add(l.specificDate)) nextDays++
            }
        }
        return currentDays >= 2 && nextDays >= 2
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun runHiddenWebViewExtraction(
        context: Context,
        session: MaxWebSession,
        parityOffset: Int,
        defaultDayOfWeek: Int,
        timeoutMillis: Long,
        onProgress: (String) -> Unit
    ): Result<ScheduleImportEngine.MaxParseResult> = withContext(Dispatchers.Main) {
        val resultDeferred = CompletableDeferred<Result<ScheduleImportEngine.MaxParseResult>>()
        val finished = AtomicBoolean(false)
        val mainHandler = Handler(Looper.getMainLooper())
        var navigatedToWidget = false

        val nowMillis = System.currentTimeMillis()
        val currentWeekStart = DateTimeUtils.startOfWeekMillis(nowMillis)
        val nextWeekStart = DateTimeUtils.shiftDays(currentWeekStart, 7)
        val afterNextWeekStart = DateTimeUtils.shiftDays(currentWeekStart, 14)
        val currentWeekNavJs = buildAutoOpenWeekJs(targetWeekOffset = 0, referenceMillis = nowMillis)
        val nextWeekNavJs = buildAutoOpenWeekJs(targetWeekOffset = 1, referenceMillis = nowMillis)

        // Always start from web.max.ru if the cached widget URL is stale (> 5 min) so MAX issues a fresh token!
        var currentPageUrl = if (isFreshWidgetSession(session)) session.widgetUrl else MAX_WEB_URL
        var fellBackToMaxShell = currentPageUrl == MAX_WEB_URL
        var lastErrorMsg: String? = null
        onProgress(
            if (fellBackToMaxShell) "Открытие MAX WebView в фоне…"
            else "Загрузка виджета расписания MAX…"
        )

        // Two-phase sync: Phase 0 = Current Week ("Текущая неделя"), Phase 1 = Next Week ("Следующая неделя")
        var phase = 0
        var clickedCurrentWeekAt = 0L
        var currentWeekReady = false
        var phase1StartedAt = 0L
        var clickedNextWeekAt = 0L
        var nextWeekReady = false

        val capturedResults = mutableListOf<ScheduleImportEngine.MaxParseResult>()
        val currentWeekDates = mutableSetOf<String>()
        val nextWeekDates = mutableSetOf<String>()
        var totalMergedLessons = 0

        fun buildMergedResult(): ScheduleImportEngine.MaxParseResult =
            importEngine.mergeMaxParseResults(capturedResults, referenceMillis = nowMillis)

        fun completeIfOpen(result: Result<ScheduleImportEngine.MaxParseResult>) {
            if (finished.compareAndSet(false, true)) {
                resultDeferred.complete(result)
            }
        }

        fun switchToNextWeekPhase() {
            if (phase == 0 && !finished.get()) {
                phase = 1
                phase1StartedAt = System.currentTimeMillis()
                onProgress("Загрузка следующей недели…")
            }
        }

        fun considerCandidate(candidate: ScheduleImportEngine.MaxParseResult, saveWidgetUrl: String = currentPageUrl) {
            if (candidate.lessons.isEmpty() || finished.get()) return
            capturedResults.add(candidate)

            for (lesson in candidate.lessons) {
                val ms = DateTimeUtils.parseIsoDateMillis(lesson.specificDate)
                when {
                    ms != null && ms in currentWeekStart until nextWeekStart -> currentWeekDates.add(lesson.specificDate)
                    ms != null && ms in nextWeekStart until afterNextWeekStart -> nextWeekDates.add(lesson.specificDate)
                }
            }
            val mergedNow = buildMergedResult()
            totalMergedLessons = mergedNow.lessons.size

            if (saveWidgetUrl.startsWith("https://") && !isMaxShellUrl(saveWidgetUrl)) {
                htmlScheduleService.saveSessionFromWebView(
                    context = context,
                    widgetUrl = saveWidgetUrl,
                    userAgent = MaxWebSession.DEFAULT_UA
                )
            }

            val now = System.currentTimeMillis()
            if (phase == 0) {
                val currentSettled = currentWeekReady ||
                    (clickedCurrentWeekAt > 0L && (now - clickedCurrentWeekAt) >= 2_200L)
                if (currentWeekDates.size >= 2 && nextWeekDates.size >= 2) {
                    // Both weeks already received (e.g. from full JSON API response)
                    completeIfOpen(Result.success(mergedNow))
                    return
                }
                if ((currentWeekDates.size >= 2 && (currentSettled || clickedCurrentWeekAt > 0L)) ||
                    (clickedCurrentWeekAt > 0L && (now - clickedCurrentWeekAt) >= 5_500L)
                ) {
                    switchToNextWeekPhase()
                }
            } else {
                val nextSettled = nextWeekReady ||
                    (clickedNextWeekAt > 0L && (now - clickedNextWeekAt) >= 2_000L)
                if (nextWeekDates.size >= 2 && (nextSettled || clickedNextWeekAt > 0L)) {
                    completeIfOpen(Result.success(mergedNow))
                } else if (clickedNextWeekAt > 0L && (now - clickedNextWeekAt) >= 6_500L) {
                    completeIfOpen(Result.success(mergedNow))
                }
            }
        }

        val hostContainer = hostContainerRef?.get()
        val webViewContext = hostContainer?.context ?: context
        val webView = try {
            WebView(webViewContext)
        } catch (e: Exception) {
            return@withContext Result.failure(
                IllegalStateException("Не удалось запустить фоновый WebView: ${e.localizedMessage}")
            )
        }

        // Give the offscreen WebView real 1080x1920 dimensions so CSS layout & getBoundingClientRect() work!
        val vpWidth = 1080
        val vpHeight = 1920
        webView.layoutParams = ViewGroup.LayoutParams(vpWidth, vpHeight)
        if (hostContainer != null) {
            runCatching { hostContainer.addView(webView) }
        }
        webView.measure(
            View.MeasureSpec.makeMeasureSpec(vpWidth, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(vpHeight, View.MeasureSpec.EXACTLY)
        )
        webView.layout(0, 0, vpWidth, vpHeight)

        val pollingJob = launch(Dispatchers.Main) {
            val startAt = System.currentTimeMillis()
            while (!finished.get() && (System.currentTimeMillis() - startAt) < timeoutMillis - 1_500L) {
                delay(1_100L)
                if (finished.get()) break

                val now = System.currentTimeMillis()
                val elapsed = now - startAt

                // If direct widget URL produced nothing after 8 seconds (expired token), fall back to web.max.ru!
                if (!fellBackToMaxShell && !isMaxShellUrl(currentPageUrl) && totalMergedLessons == 0 && elapsed > 8_000L) {
                    fellBackToMaxShell = true
                    navigatedToWidget = false
                    currentPageUrl = MAX_WEB_URL
                    webView.loadUrl(MAX_WEB_URL, CLEAN_WEB_HEADERS)
                    continue
                }

                // Gracefully advance or complete if a week happens to be empty (e.g. vacation / weekend)
                if (phase == 0 && clickedCurrentWeekAt > 0L && (now - clickedCurrentWeekAt) >= 5_800L) {
                    switchToNextWeekPhase()
                } else if (phase == 1) {
                    val timedOutAfterClick = clickedNextWeekAt > 0L && (now - clickedNextWeekAt) >= 6_500L
                    val timedOutPhase1 = phase1StartedAt > 0L && (now - phase1StartedAt) >= 12_500L
                    if ((timedOutAfterClick || timedOutPhase1) && totalMergedLessons > 0) {
                        completeIfOpen(Result.success(buildMergedResult()))
                        break
                    }
                }

                if (isMaxShellUrl(currentPageUrl)) {
                    onProgress("Поиск бота расписания в MAX…")
                    webView.evaluateJavascript(MAX_WEB_AUTO_OPEN_WIDGET_JS, null)
                } else {
                    val activeNavJs = if (phase == 0) currentWeekNavJs else nextWeekNavJs
                    // 1. Navigate Calendar -> "Текущая неделя" (phase 0) then "Следующая неделя" (phase 1)
                    webView.evaluateJavascript(activeNavJs) { navRaw ->
                        if (finished.get()) return@evaluateJavascript
                        val navObj = runCatching { JSONObject(decodeJsResultString(navRaw)) }.getOrNull()
                        when (navObj?.optString("status")) {
                            "CLICKED_CALENDAR", "OPENED_CALENDAR" -> {
                                onProgress(
                                    if (phase == 0) "Открытие календаря (текущая неделя)…"
                                    else "Открытие календаря (следующая неделя)…"
                                )
                            }
                            "CLICKED_CURRENT_WEEK", "CLICKED_TARGET_WEEK" -> {
                                if (phase == 0) {
                                    onProgress("Загрузка текущей недели…")
                                    if (clickedCurrentWeekAt == 0L) clickedCurrentWeekAt = System.currentTimeMillis()
                                } else {
                                    onProgress("Загрузка следующей недели…")
                                    if (clickedNextWeekAt == 0L) clickedNextWeekAt = System.currentTimeMillis()
                                }
                            }
                            "WEEK_READY" -> {
                                if (phase == 0) {
                                    onProgress("Парсинг текущей недели…")
                                    currentWeekReady = true
                                    if (clickedCurrentWeekAt == 0L) {
                                        clickedCurrentWeekAt = System.currentTimeMillis() - 2_600L
                                    }
                                } else {
                                    onProgress("Парсинг следующей недели…")
                                    nextWeekReady = true
                                    if (clickedNextWeekAt == 0L) {
                                        clickedNextWeekAt = System.currentTimeMillis() - 2_600L
                                    }
                                }
                            }
                        }

                        // 2. Extract full-week cards using Professor's Hat SVG DOM selector
                        webView.evaluateJavascript(PROFESSOR_HAT_DOM_EXTRACTOR_JS) { raw ->
                            if (finished.get()) return@evaluateJavascript
                            val jsonStr = decodeJsResultString(raw)
                            if (jsonStr.startsWith("{")) {
                                val parsed = importEngine.parseProfessorHatCardsJson(
                                    cardsJson = jsonStr,
                                    defaultDayOfWeek = defaultDayOfWeek
                                )
                                considerCandidate(parsed, currentPageUrl)
                            }
                            if (finished.get()) return@evaluateJavascript

                            // 3. Fallback: parse full hydrated outerHTML
                            webView.evaluateJavascript(
                                "(function(){ return document.documentElement ? document.documentElement.outerHTML : ''; })()"
                            ) { htmlRaw ->
                                if (finished.get()) return@evaluateJavascript
                                val html = decodeJsResultString(htmlRaw)
                                if (html.length > 200) {
                                    val parsed = htmlScheduleService.parseScheduleHtml(
                                        html = html,
                                        defaultDayOfWeek = defaultDayOfWeek,
                                        parityOffset = parityOffset
                                    )
                                    considerCandidate(parsed, currentPageUrl)
                                }
                            }
                        }
                    }
                }
            }
            val merged = buildMergedResult()
            if (!finished.get() && merged.lessons.isNotEmpty()) {
                completeIfOpen(Result.success(merged))
            }
        }

        try {
            val cookieManager = CookieManager.getInstance()
            cookieManager.setAcceptCookie(true)
            cookieManager.setAcceptThirdPartyCookies(webView, true)

            webView.settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                @Suppress("DEPRECATION")
                databaseEnabled = true
                javaScriptCanOpenWindowsAutomatically = true
                setSupportMultipleWindows(true)
                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                mediaPlaybackRequiresUserGesture = false
                cacheMode = WebSettings.LOAD_DEFAULT
                loadWithOverviewMode = true
                useWideViewPort = true
                allowFileAccess = false
                allowContentAccess = false
                userAgentString = session.userAgent.ifBlank { MaxWebSession.DEFAULT_UA }
            }

            webView.webChromeClient = object : WebChromeClient() {
                override fun onCreateWindow(
                    view: WebView?,
                    isDialog: Boolean,
                    isUserGesture: Boolean,
                    resultMsg: Message?
                ): Boolean {
                    val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                    val popup = WebView(webViewContext).apply {
                        settings.userAgentString = view?.settings?.userAgentString ?: MaxWebSession.DEFAULT_UA
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                popupView: WebView?,
                                request: WebResourceRequest?
                            ): Boolean {
                                val popupUrl = request?.url?.toString().orEmpty()
                                if (popupUrl.startsWith("https://") && !finished.get()) {
                                    currentPageUrl = popupUrl
                                    view?.loadUrl(popupUrl, CLEAN_WEB_HEADERS)
                                }
                                popupView?.destroy()
                                return true
                            }
                        }
                    }
                    transport.webView = popup
                    resultMsg.sendToTarget()
                    return true
                }
            }

            webView.addJavascriptInterface(
                object {
                    @JavascriptInterface
                    fun onMiniAppFrameFound(url: String?) {
                        val widgetUrl = url?.trim().orEmpty()
                        if (widgetUrl.startsWith("https://") && !navigatedToWidget && !finished.get()) {
                            navigatedToWidget = true
                            mainHandler.post {
                                if (!finished.get()) {
                                    onProgress("Открытие мини-приложения расписания…")
                                    currentPageUrl = widgetUrl
                                    htmlScheduleService.saveSessionFromWebView(
                                        context = context,
                                        widgetUrl = widgetUrl,
                                        userAgent = MaxWebSession.DEFAULT_UA
                                    )
                                    webView.loadUrl(widgetUrl, CLEAN_WEB_HEADERS)
                                }
                            }
                        }
                    }

                    @JavascriptInterface
                    fun onJsonPayload(apiUrl: String?, body: String?) {
                        val json = body?.trim().orEmpty()
                        if (json.isBlank() || finished.get()) return
                        val parsed = importEngine.parseMiniAppJson(json, parityOffset = parityOffset)
                        if (parsed.lessons.isNotEmpty()) {
                            mainHandler.post {
                                if (!finished.get()) {
                                    if (apiUrl?.startsWith("https://") == true) {
                                        htmlScheduleService.saveSessionFromWebView(
                                            context = context,
                                            widgetUrl = currentPageUrl,
                                            apiEndpointUrl = apiUrl,
                                            userAgent = MaxWebSession.DEFAULT_UA
                                        )
                                    }
                                    considerCandidate(parsed, currentPageUrl)
                                }
                            }
                        }
                    }

                    @JavascriptInterface
                    fun onSvgCardsExtracted(pageUrl: String?, cardsJson: String?) {
                        val json = cardsJson?.trim().orEmpty()
                        if (json.isBlank() || finished.get()) return
                        val parsed = importEngine.parseProfessorHatCardsJson(
                            cardsJson = json,
                            defaultDayOfWeek = defaultDayOfWeek
                        )
                        if (parsed.lessons.isNotEmpty()) {
                            mainHandler.post {
                                considerCandidate(
                                    parsed,
                                    pageUrl?.takeIf { it.startsWith("https://") } ?: currentPageUrl
                                )
                            }
                        }
                    }

                    @JavascriptInterface
                    fun onDomHtmlCaptured(pageUrl: String?, html: String?) {
                        val raw = html.orEmpty()
                        if (raw.length < 200 || finished.get()) return
                        val parsed = htmlScheduleService.parseScheduleHtml(
                            html = raw,
                            defaultDayOfWeek = defaultDayOfWeek,
                            parityOffset = parityOffset
                        )
                        if (parsed.lessons.isNotEmpty()) {
                            mainHandler.post {
                                considerCandidate(
                                    parsed,
                                    pageUrl?.takeIf { it.startsWith("https://") } ?: currentPageUrl
                                )
                            }
                        }
                    }

                    @JavascriptInterface
                    fun onSessionMeta(pageUrl: String?, initData: String?, authHeader: String?) {
                        mainHandler.post {
                            htmlScheduleService.saveSessionFromWebView(
                                context = context,
                                widgetUrl = pageUrl?.takeIf { it.startsWith("https://") } ?: currentPageUrl,
                                authorizationHeader = authHeader.orEmpty(),
                                initData = initData.orEmpty(),
                                userAgent = MaxWebSession.DEFAULT_UA
                            )
                        }
                    }
                },
                "VuzMaxBridge"
            )

            webView.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val target = request?.url?.toString().orEmpty()
                    return !(target.startsWith("https://") || target.startsWith("http://"))
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    if (!url.isNullOrBlank()) currentPageUrl = url
                    view?.evaluateJavascript(BACKGROUND_BRIDGE_JS, null)
                    if (isMaxShellUrl(currentPageUrl)) {
                        view?.evaluateJavascript(MAX_WEB_AUTO_OPEN_WIDGET_JS, null)
                    } else {
                        mainHandler.postDelayed({
                            if (!finished.get()) {
                                val navJs = if (phase == 0) currentWeekNavJs else nextWeekNavJs
                                view?.evaluateJavascript(navJs, null)
                            }
                        }, 600L)
                    }
                    runCatching { CookieManager.getInstance().flush() }
                }

                override fun onReceivedSslError(
                    view: WebView?,
                    handler: SslErrorHandler?,
                    error: SslError?
                ) {
                    handler?.cancel()
                    lastErrorMsg = "Ошибка SSL-сертификата при фоновом подключении к MAX"
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?
                ) {
                    if (request?.isForMainFrame == true) {
                        lastErrorMsg = "Фоновая загрузка прервана: ${error?.description ?: "нет соединения"}"
                    }
                }
            }

            webView.loadUrl(currentPageUrl, CLEAN_WEB_HEADERS)

            val awaited = withTimeoutOrNull(timeoutMillis) { resultDeferred.await() }
            val mergedFallback = buildMergedResult()
            awaited ?: mergedFallback.takeIf { it.lessons.isNotEmpty() }?.let { Result.success(it) }
                ?: Result.failure(
                    IllegalStateException(
                        lastErrorMsg
                            ?: "Не удалось получить расписание недель в фоне. Откройте «Привязать MAX» один раз для обновления входа."
                    )
                )
        } finally {
            finished.set(true)
            pollingJob.cancel()
            runCatching { CookieManager.getInstance().flush() }
            runCatching {
                webView.stopLoading()
                webView.removeJavascriptInterface("VuzMaxBridge")
                (webView.parent as? ViewGroup)?.removeView(webView)
                webView.destroy()
            }
        }
    }

    private fun isMaxShellUrl(url: String): Boolean =
        url.contains("web.max.ru", ignoreCase = true) || url.contains("://max.ru", ignoreCase = true)

    companion object {
        const val MAX_WEB_URL = "https://web.max.ru"
        private const val WIDGET_TOKEN_TTL_MS = 5 * 60_000L

        @Volatile
        private var hostContainerRef: WeakReference<ViewGroup>? = null

        /**
         * Registers an invisible offscreen ViewGroup hosted inside MainActivity so background
         * WebView sync runs with a real Chromium window, viewport, and layout engine.
         */
        fun attachHostContainer(container: ViewGroup?) {
            hostContainerRef = container?.let { WeakReference(it) }
        }

        val CLEAN_WEB_HEADERS: Map<String, String> = mapOf(
            "X-Requested-With" to "",
            "Accept-Language" to "ru-RU,ru;q=0.9,en-US;q=0.8,en;q=0.7"
        )

        /**
         * Automates opening the @vuz_schedule_bot ("Расписание занятий") Mini App inside web.max.ru.
         */
        const val MAX_WEB_AUTO_OPEN_WIDGET_JS = """
(function() {
  try {
    function isVisible(el) {
      if (!el) return false;
      var st = window.getComputedStyle(el);
      if (st.display === 'none' || st.visibility === 'hidden' || st.opacity === '0') return false;
      var r = el.getBoundingClientRect();
      if (window.innerWidth > 0 && (r.width < 4 || r.height < 4)) return false;
      return true;
    }

    function dispatchRealClick(el) {
      if (!el) return;
      try { el.scrollIntoView({ block: 'center', inline: 'center' }); } catch (e) {}
      var r = el.getBoundingClientRect();
      var cx = r.left + r.width / 2;
      var cy = r.top + r.height / 2;
      var hit = (cx > 0 && cy > 0 && document.elementFromPoint) ? (document.elementFromPoint(cx, cy) || el) : el;
      var targets = (hit !== el) ? [hit, el] : [el];
      var evOpts = { bubbles: true, cancelable: true, view: window, clientX: cx, clientY: cy };
      for (var t = 0; t < targets.length; t++) {
        var trg = targets[t];
        try { trg.dispatchEvent(new PointerEvent('pointerdown', evOpts)); } catch (e) {}
        try { trg.dispatchEvent(new MouseEvent('mousedown', evOpts)); } catch (e) {}
        try { trg.dispatchEvent(new PointerEvent('pointerup', evOpts)); } catch (e) {}
        try { trg.dispatchEvent(new MouseEvent('mouseup', evOpts)); } catch (e) {}
        try { trg.click(); } catch (e) {}
      }
    }

    var ignoredHosts = ['web.max.ru', 'max.ru', 'mc.yandex.ru', 'yandex.ru', 'google.com', 'googletagmanager.com', 'top-fwz1.mail.ru', 'sentry.io'];
    var frames = document.querySelectorAll('iframe[src]');
    for (var i = 0; i < frames.length; i++) {
      var src = frames[i].src || frames[i].getAttribute('src') || '';
      if (src.indexOf('https://') === 0) {
        try {
          var u = new URL(src);
          var h = u.hostname.toLowerCase();
          var ignored = false;
          for (var j = 0; j < ignoredHosts.length; j++) {
            if (h === ignoredHosts[j] || h.endsWith('.' + ignoredHosts[j])) { ignored = true; break; }
          }
          if (!ignored && window.VuzMaxBridge) {
            window.VuzMaxBridge.onMiniAppFrameFound(src);
            return JSON.stringify({ status: 'IFRAME_FOUND', url: src });
          }
        } catch (e) {}
      }
    }

    var now = Date.now();
    var bodyTxt = ((document.body && document.body.innerText) ? document.body.innerText : '').toLowerCase();
    if (/введите номер|код из смс|войти по qr|регистрация/.test(bodyTxt) && bodyTxt.indexOf('расписание') === -1) {
      return JSON.stringify({ status: 'LOGIN_REQUIRED' });
    }

    if (!window.__vuzLastLaunchClick || (now - window.__vuzLastLaunchClick) > 3200) {
      var launchBtns = document.querySelectorAll('button, a, [role="button"]');
      var bestLaunch = null;
      var bestScore = 0;
      for (var m = 0; m < launchBtns.length; m++) {
        var btn = launchBtns[m];
        if (!isVisible(btn)) continue;
        var bt = (btn.innerText || btn.getAttribute('aria-label') || btn.getAttribute('title') || '').replace(/\s+/g, ' ').trim();
        var lowerBt = bt.toLowerCase();
        var cls = ((btn.className || '') + ' ' + (btn.getAttribute('data-testid') || '')).toLowerCase();
        if (bt.length > 48) continue;
        var score = 0;
        if (/^(открыть|запустить|открыть приложение|мини-приложение|расписание|смотреть расписание)$/i.test(lowerBt)) score = 10;
        else if (/открыть|мини-прилож|веб-прилож|приложение|запустить/i.test(lowerBt)) score = 7;
        else if (/webapp|miniapp|mini-app|bot-menu|app-button/.test(cls)) score = 8;
        if (score > bestScore) {
          var rect = btn.getBoundingClientRect();
          if (window.innerWidth === 0 || rect.left > window.innerWidth * 0.20 || score >= 8) {
            bestScore = score;
            bestLaunch = btn;
          }
        }
      }
      if (bestLaunch) {
        window.__vuzLastLaunchClick = now;
        dispatchRealClick(bestLaunch);
        return JSON.stringify({ status: 'CLICKED_LAUNCH_BUTTON' });
      }
    }

    if (!window.__vuzLastBotClick || (now - window.__vuzLastBotClick) > 3600) {
      var chatCandidates = document.querySelectorAll('[role="listitem"], [role="option"], a, button, li, div');
      var bestChat = null;
      var bestChatLen = 9999;
      for (var k = 0; k < chatCandidates.length; k++) {
        var el = chatCandidates[k];
        if (!isVisible(el)) continue;
        var txt = (el.innerText || '').replace(/\s+/g, ' ').trim();
        if (txt.length < 6 || txt.length > 140) continue;
        if (/расписание\s*занятий|vuz_schedule_bot/i.test(txt)) {
          if (txt.length < bestChatLen) {
            bestChatLen = txt.length;
            bestChat = el;
          }
        }
      }
      if (bestChat) {
        window.__vuzLastBotClick = now;
        dispatchRealClick(bestChat);
        return JSON.stringify({ status: 'CLICKED_BOT_CHAT' });
      }
    }

    return JSON.stringify({ status: 'WAITING' });
  } catch (e) {
    return JSON.stringify({ status: 'ERROR', message: String(e) });
  }
})();
"""

        private val monthStemsRu = arrayOf(
            "январ", "феврал", "март", "апрел", "ма", "июн",
            "июл", "август", "сентябр", "октябр", "ноябр", "декабр"
        )

        /**
         * Builds a JS navigation script for the MAX Schedule Mini App widget that clicks the Calendar
         * icon button (to the right of "Завтра") and selects either "Текущая неделя" (offset 0) or
         * "Следующая неделя" (offset 1), verifying that actual dates from the requested week appear.
         */
        fun buildAutoOpenWeekJs(
            targetWeekOffset: Int,
            referenceMillis: Long = System.currentTimeMillis()
        ): String {
            val isNextWeek = targetWeekOffset > 0
            val baseMonday = DateTimeUtils.shiftDays(
                DateTimeUtils.startOfWeekMillis(referenceMillis),
                targetWeekOffset * 7
            )
            val dateTokens = JSONArray()
            for (dayIdx in 0..6) {
                val dayMs = DateTimeUtils.shiftDays(baseMonday, dayIdx)
                val cal = Calendar.getInstance().apply { timeInMillis = dayMs }
                val dom = cal.get(Calendar.DAY_OF_MONTH)
                val monthIdx = cal.get(Calendar.MONTH)
                val stem = monthStemsRu[monthIdx]
                dateTokens.put("$dom $stem")
                dateTokens.put(String.format(Locale.US, "%02d.%02d", dom, monthIdx + 1))
                dateTokens.put(DateTimeUtils.formatIsoDate(dayMs))
            }
            val tokenArrayJs = dateTokens.toString()
            val statePrefix = if (isNextWeek) "__vuzNextWeek" else "__vuzCurrWeek"
            val targetRegexJs = if (isNextWeek) {
                "/^(?:на\\s+)?след\\S*\\s+недел/i"
            } else {
                "/^(?:на\\s+)?текущ\\S*\\s+недел/i"
            }
            val clickedStatus = if (isNextWeek) "CLICKED_TARGET_WEEK" else "CLICKED_CURRENT_WEEK"
            val minReadyHeadings = if (isNextWeek) 2 else 2

            return """
(function() {
  try {
    var targetTokens = $tokenArrayJs;
    var targetRegex = $targetRegexJs;
    var calKey = '${statePrefix}CalendarAt';
    var itemKey = '${statePrefix}ItemAt';

    function isVisible(el) {
      if (!el) return false;
      var st = window.getComputedStyle(el);
      if (st.display === 'none' || st.visibility === 'hidden' || st.opacity === '0') return false;
      var r = el.getBoundingClientRect();
      return r.width >= 6 && r.height >= 6;
    }

    function dispatchRealTap(el) {
      if (!el) return;
      var r = el.getBoundingClientRect();
      var cx = r.left + r.width / 2;
      var cy = r.top + r.height / 2;
      var hit = (cx > 0 && cy > 0 && document.elementFromPoint) ? (document.elementFromPoint(cx, cy) || el) : el;
      var target = (hit && hit.closest ? hit.closest('button, a, [role="button"], [role="menuitem"], [role="option"], li') : null)
        || (el.closest ? el.closest('button, a, [role="button"], [role="menuitem"], [role="option"], li') : null)
        || el;
      if (target && target.tagName && target.tagName.toLowerCase() === 'svg' && target.parentElement) {
        target = target.parentElement;
      }
      var evOpts = { bubbles: true, cancelable: true, view: window, clientX: cx, clientY: cy, button: 0, buttons: 1 };
      try { target.dispatchEvent(new PointerEvent('pointerdown', evOpts)); } catch (e) {}
      try { target.dispatchEvent(new MouseEvent('mousedown', evOpts)); } catch (e) {}
      try { target.dispatchEvent(new PointerEvent('pointerup', evOpts)); } catch (e) {}
      try { target.dispatchEvent(new MouseEvent('mouseup', evOpts)); } catch (e) {}
      try {
        if (typeof target.click === 'function') {
          target.click();
        } else {
          target.dispatchEvent(new MouseEvent('click', evOpts));
        }
      } catch (e) {}
    }

    // 1. Check if dates belonging specifically to the requested week are already displayed
    var bodyTextLower = ((document.body && document.body.innerText) ? document.body.innerText : '').toLowerCase();
    var matchedDays = 0;
    for (var dayIdx = 0; dayIdx < 7; dayIdx++) {
      var t0 = targetTokens[dayIdx * 3];
      var t1 = targetTokens[dayIdx * 3 + 1];
      var t2 = targetTokens[dayIdx * 3 + 2];
      if ((t0 && bodyTextLower.indexOf(t0) !== -1) ||
          (t1 && bodyTextLower.indexOf(t1) !== -1) ||
          (t2 && bodyTextLower.indexOf(t2) !== -1)) {
        matchedDays++;
      }
    }
    if (matchedDays >= $minReadyHeadings) {
      return JSON.stringify({ status: 'WEEK_READY', daysCount: matchedDays });
    }

    var now = Date.now();

    // 2. If dropdown menu is open and target week option is visible anywhere in the document (including portals!), click it!
    var allMenuCandidates = document.querySelectorAll('button, a, li, div, span, p, [role="menuitem"], [role="option"], [role="button"]');
    var targetWeekEl = null;
    for (var i = 0; i < allMenuCandidates.length; i++) {
      var el = allMenuCandidates[i];
      if (!isVisible(el)) continue;
      var t = (el.innerText || el.textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
      if (t.length > 0 && t.length <= 40 && targetRegex.test(t)) {
        var childMatches = false;
        for (var c = 0; c < el.children.length; c++) {
          var ct = (el.children[c].innerText || '').replace(/\s+/g, ' ').trim().toLowerCase();
          if (ct.length > 0 && ct.length <= 40 && targetRegex.test(ct)) { childMatches = true; break; }
        }
        if (!childMatches) {
          targetWeekEl = el;
          break;
        }
      }
    }
    if (targetWeekEl) {
      if (!window[itemKey] || (now - window[itemKey]) > 2200) {
        window[itemKey] = now;
        dispatchRealTap(targetWeekEl);
        return JSON.stringify({ status: '$clickedStatus' });
      }
      return JSON.stringify({ status: 'WAITING_WEEK_RENDER' });
    }

    if (window[itemKey] && (now - window[itemKey]) < 3500) {
      return JSON.stringify({ status: 'WAITING_WEEK_RENDER' });
    }

    // 3. Locate the Calendar icon button to the RIGHT of "Завтра" across the ENTIRE document!
    if (window[calKey] && (now - window[calKey]) < 1600) {
      return JSON.stringify({ status: 'WAITING_MENU' });
    }

    var calendarBtn = null;

    // Strategy A: Find innermost "Завтра" (or fallback "Сегодня") and scan the FULL document for the rightmost
    // compact icon/button on the exact same horizontal row to the right of it!
    var anchorRect = null;
    var tabEls = document.querySelectorAll('button, a, div, span, [role="tab"], [role="button"]');
    var anchorKeywords = ['завтра', 'сегодня'];
    for (var ak = 0; ak < anchorKeywords.length && !anchorRect; ak++) {
      var kw = anchorKeywords[ak];
      var bestArea = 9999999;
      for (var z = 0; z < tabEls.length; z++) {
        var ze = tabEls[z];
        if (!isVisible(ze)) continue;
        var zt = (ze.innerText || '').trim().toLowerCase();
        if (zt === kw) {
          var zr = ze.getBoundingClientRect();
          if (zr.width < 220 && zr.height < 90 && zr.top < 380) {
            var area = zr.width * zr.height;
            if (area < bestArea) {
              bestArea = area;
              anchorRect = zr;
            }
          }
        }
      }
    }

    if (anchorRect) {
      var zCenterY = anchorRect.top + anchorRect.height / 2;
      var rowCandidates = document.querySelectorAll('button, [role="button"], a, svg, img, i, div, span');
      var bestRight = -1;
      var bestTarget = null;
      for (var rIdx = 0; rIdx < rowCandidates.length; rIdx++) {
        var cand = rowCandidates[rIdx];
        if (!isVisible(cand)) continue;
        var cr = cand.getBoundingClientRect();
        if (cr.width < 12 || cr.width > 104 || cr.height < 12 || cr.height > 104) continue;
        if (cr.left < anchorRect.right - 6) continue;
        var cCenterY = cr.top + cr.height / 2;
        if (Math.abs(cCenterY - zCenterY) > 44) continue;

        var tag = cand.tagName.toLowerCase();
        var hasIcon = tag === 'svg' || tag === 'img' || tag === 'i' || !!cand.querySelector('svg, img, i');
        var textClean = (cand.innerText || '').trim();
        if (!hasIcon && textClean.length > 0) continue;
        if (textClean.length > 0 && /[а-яё]{2,}/i.test(textClean)) continue;

        var clickable = (cand.closest ? cand.closest('button, a, [role="button"]') : null)
          || (tag === 'svg' && cand.parentElement ? cand.parentElement : cand);
        var clickRect = clickable.getBoundingClientRect();
        if (clickRect.width <= 116 && clickRect.height <= 116 && clickRect.right >= bestRight) {
          bestRight = clickRect.right;
          bestTarget = clickable;
        }
      }
      if (bestTarget) {
        calendarBtn = bestTarget;
      }
    }

    // Strategy B: Explicit calendar/date aria-label or title selector
    if (!calendarBtn) {
      var sem = document.querySelector(
        'button[aria-label*="календар" i], button[aria-label*="недел" i], button[aria-label*="дат" i], ' +
        'button[aria-label*="calendar" i], button[title*="календар" i], [data-testid*="calendar" i]'
      );
      if (sem && isVisible(sem)) calendarBtn = sem;
    }

    // Strategy C: Direct SVG / icon-only button on the far right of the top 280px strip
    if (!calendarBtn) {
      var topSvgs = document.querySelectorAll('svg');
      var bestSvgRight = -1;
      for (var s = 0; s < topSvgs.length; s++) {
        var sv = topSvgs[s];
        if (!isVisible(sv)) continue;
        var sr = sv.getBoundingClientRect();
        if (sr.top >= 8 && sr.top <= 280 && sr.width >= 12 && sr.width <= 52 && sr.left > window.innerWidth * 0.68) {
          if (sr.right > bestSvgRight) {
            bestSvgRight = sr.right;
            calendarBtn = (sv.closest ? sv.closest('button, a, [role="button"]') : null) || sv.parentElement || sv;
          }
        }
      }
    }

    if (calendarBtn) {
      window[calKey] = now;
      dispatchRealTap(calendarBtn);
      return JSON.stringify({ status: 'CLICKED_CALENDAR' });
    }

    return JSON.stringify({ status: 'CALENDAR_NOT_FOUND' });
  } catch (e) {
    return JSON.stringify({ status: 'ERROR', message: String(e) });
  }
})();
""".trimIndent()
        }

        val AUTO_OPEN_CURRENT_WEEK_JS: String
            get() = buildAutoOpenWeekJs(targetWeekOffset = 0)

        val AUTO_OPEN_NEXT_WEEK_JS: String
            get() = buildAutoOpenWeekJs(targetWeekOffset = 1)

        /**
         * Inside the MAX Schedule Mini App widget (used by the bottom MAX tab):
         * Automatically finds and clicks the "Сегодня" tab in the top navigation row
         * so the user immediately sees today's live schedule.
         */
        const val AUTO_OPEN_TODAY_JS = """
(function() {
  try {
    function isVisible(el) {
      if (!el) return false;
      var st = window.getComputedStyle(el);
      if (st.display === 'none' || st.visibility === 'hidden' || st.opacity === '0') return false;
      var r = el.getBoundingClientRect();
      return r.width >= 10 && r.height >= 10;
    }

    function dispatchSingleTap(el) {
      if (!el) return;
      var r = el.getBoundingClientRect();
      var cx = r.left + r.width / 2;
      var cy = r.top + r.height / 2;
      var hit = (cx > 0 && cy > 0 && document.elementFromPoint) ? (document.elementFromPoint(cx, cy) || el) : el;
      var target = (hit && hit.closest ? hit.closest('button, a, [role="tab"], [role="button"]') : null)
        || (el.closest ? el.closest('button, a, [role="tab"], [role="button"]') : null)
        || el;
      var evOpts = { bubbles: true, cancelable: true, view: window, clientX: cx, clientY: cy, button: 0, buttons: 1 };
      try { target.dispatchEvent(new PointerEvent('pointerdown', evOpts)); } catch (e) {}
      try { target.dispatchEvent(new MouseEvent('mousedown', evOpts)); } catch (e) {}
      try { target.dispatchEvent(new PointerEvent('pointerup', evOpts)); } catch (e) {}
      try { target.dispatchEvent(new MouseEvent('mouseup', evOpts)); } catch (e) {}
      try {
        if (typeof target.click === 'function') {
          target.click();
        } else {
          target.dispatchEvent(new MouseEvent('click', evOpts));
        }
      } catch (e) {}
    }

    if (window.__vuzTodaySelectedOnce) {
      return JSON.stringify({ status: 'TODAY_ALREADY_SET' });
    }

    var candidates = document.querySelectorAll('button, a, div, span, [role="tab"], [role="button"]');
    var todayEl = null;
    var bestArea = 9999999;
    for (var i = 0; i < candidates.length; i++) {
      var el = candidates[i];
      if (!isVisible(el)) continue;
      var t = (el.innerText || el.textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
      if (t === 'сегодня') {
        var r = el.getBoundingClientRect();
        if (r.width < 220 && r.height < 90 && r.top < 380) {
          var area = r.width * r.height;
          if (area < bestArea) {
            bestArea = area;
            todayEl = el;
          }
        }
      }
    }

    if (!todayEl) {
      return JSON.stringify({ status: 'TODAY_NOT_FOUND' });
    }

    window.__vuzTodaySelectedOnce = true;
    dispatchSingleTap(todayEl);
    return JSON.stringify({ status: 'CLICKED_TODAY' });
  } catch (e) {
    return JSON.stringify({ status: 'ERROR', message: String(e) });
  }
})();
"""

        /**
         * DOM CSS/SVG selector script targeting the graduation cap / professor's hat SVG icon
         * inside each card across all days of the week.
         */
        const val PROFESSOR_HAT_DOM_EXTRACTOR_JS = """
(function() {
  try {
    var timeRegex = /(\d{1,2})[:.](\d{2})\s*[-–—]\s*(\d{1,2})[:.](\d{2})/;
    var bldgRoomRegex = /^([0-9]{1,2}[А-Яа-яЁёA-Za-z]?)\s*[-–—]\s*([0-9]{1,4}[А-Яа-яЁёA-Za-z]?(?:\s*[/,][\s0-9А-Яа-яЁёA-Za-z]+)?(?:\s*\([^)]{1,40}\))?)$/;
    var fioRegex = /(?:(?:доц\.|проф\.|ст\.\s*преп\.|асс\.|преп\.)\s*)?[А-ЯЁ][а-яё]+\s+[А-ЯЁ]\.[\s]?[А-ЯЁ]\./;
    var groupRegex = /^[A-Za-zА-Яа-яЁё]{1,5}\d{2,4}[-/]\d{1,3}[A-Za-zА-Яа-яЁё]?$/;
    var dateHeadingRegex = /(?:понедельник|вторник|среда|четверг|пятница|суббота|воскресенье)[,\s]+\d{1,2}\s+(?:январ|феврал|март|апрел|ма[йя]|июн|июл|август|сентябр|октябр|ноябр|декабр)[а-яё]*|\d{1,2}\.\d{2}\.\d{4}|\d{4}-\d{2}-\d{2}/i;
    var pureTypeSet = {
      'лекция':1,'лекции':1,'практика':1,'практическое занятие':1,'практические занятия':1,
      'лабораторная':1,'лабораторная работа':1,'лабораторное занятие':1,
      'семинар':1,'семинарское занятие':1,'экзамен':1,'зачет':1,'зачёт':1,'консультация':1
    };

    var bodyLines = ((document.body && document.body.innerText) ? document.body.innerText : '')
      .split(/\r?\n/).map(function(s){ return s.trim(); }).filter(Boolean);

    var detectedGroup = '';
    var globalDateText = '';
    for (var b = 0; b < bodyLines.length; b++) {
      if (!detectedGroup && groupRegex.test(bodyLines[b])) {
        detectedGroup = bodyLines[b];
      }
      if (!globalDateText && dateHeadingRegex.test(bodyLines[b]) && !timeRegex.test(bodyLines[b])) {
        globalDateText = bodyLines[b];
      }
    }

    var headingNodes = [];
    var allHeadingCandidates = document.querySelectorAll('div, h1, h2, h3, h4, h5, h6, p, span, header, section');
    for (var h = 0; h < allHeadingCandidates.length; h++) {
      var hEl = allHeadingCandidates[h];
      var hTxt = (hEl.innerText || '').replace(/\s+/g, ' ').trim();
      if (hTxt.length < 6 || hTxt.length > 70) continue;
      if (timeRegex.test(hTxt)) continue;
      if (!dateHeadingRegex.test(hTxt)) continue;
      var hasChildHeading = false;
      for (var hc = 0; hc < hEl.children.length; hc++) {
        var cTxt = (hEl.children[hc].innerText || '').replace(/\s+/g, ' ').trim();
        if (cTxt.length >= 6 && cTxt.length <= 70 && dateHeadingRegex.test(cTxt)) {
          hasChildHeading = true;
          break;
        }
      }
      if (!hasChildHeading) {
        headingNodes.push({ el: hEl, text: hTxt });
      }
    }

    function findNearestPrecedingDateHeading(cardEl) {
      var chosen = globalDateText;
      for (var idx = 0; idx < headingNodes.length; idx++) {
        var pos = headingNodes[idx].el.compareDocumentPosition(cardEl);
        if (pos & 4) {
          chosen = headingNodes[idx].text;
        } else {
          break;
        }
      }
      return chosen;
    }

    function looksLikeProfessorHatSvg(svgEl) {
      if (!svgEl) return false;
      var attrs = ((svgEl.getAttribute('class') || '') + ' ' +
                   (svgEl.getAttribute('data-icon') || '') + ' ' +
                   (svgEl.getAttribute('aria-label') || '') + ' ' +
                   (svgEl.getAttribute('id') || '')).toLowerCase();
      if (/cap|hat|grad|mortar|school|edu|academic|campus|build|room|location/.test(attrs)) {
        return true;
      }
      var paths = svgEl.querySelectorAll('path, polygon, polyline');
      var pathData = '';
      for (var p = 0; p < paths.length; p++) {
        pathData += ' ' + (paths[p].getAttribute('d') || '') + ' ' + (paths[p].getAttribute('points') || '');
      }
      var hasCircle = svgEl.querySelectorAll('circle').length > 0;
      return pathData.trim().length > 10 && !hasCircle;
    }

    function readRightSideTextOfSvg(svgEl) {
      if (!svgEl) return '';
      var parts = [];
      var sib = svgEl.nextSibling;
      while (sib) {
        var t = (sib.textContent || '').trim();
        if (t) parts.push(t);
        sib = sib.nextSibling;
      }
      if (parts.length > 0) return parts.join(' ').replace(/\s+/g, ' ').trim();
      var parent = svgEl.parentElement;
      if (parent) {
        var txt = (parent.innerText || parent.textContent || '').replace(/\s+/g, ' ').trim();
        if (txt.length > 0 && txt.length <= 80) return txt;
      }
      return '';
    }

    var allEls = document.querySelectorAll('div, article, section, li');
    var cardCandidates = [];
    for (var i = 0; i < allEls.length; i++) {
      var el = allEls[i];
      var txt = (el.innerText || '').trim();
      if (txt.length < 12 || txt.length > 700) continue;
      if (!timeRegex.test(txt)) continue;
      var allTimes = txt.match(/\d{1,2}[:.]\d{2}\s*[-–—]\s*\d{1,2}[:.]\d{2}/g) || [];
      if (allTimes.length !== 1) continue;
      var childHasSameTime = false;
      for (var c = 0; c < el.children.length; c++) {
        var cTxt = (el.children[c].innerText || '').trim();
        if (timeRegex.test(cTxt) && cTxt.length >= txt.length * 0.75) {
          childHasSameTime = true;
          break;
        }
      }
      if (!childHasSameTime) {
        cardCandidates.push(el);
      }
    }

    var cards = [];
    var seenKeys = {};

    for (var k = 0; k < cardCandidates.length; k++) {
      var card = cardCandidates[k];
      var cardLines = (card.innerText || '').split(/\r?\n/).map(function(s){ return s.trim(); }).filter(Boolean);
      if (cardLines.length < 2) continue;

      var tMatch = (card.innerText || '').match(timeRegex);
      if (!tMatch) continue;
      var startTime = ('0' + tMatch[1]).slice(-2) + ':' + tMatch[2];
      var endTime = ('0' + tMatch[3]).slice(-2) + ':' + tMatch[4];

      var building = '';
      var room = '';
      var rawLocation = '';
      var teacher = '';

      var hatSelector = 'svg[class*="cap" i], svg[class*="hat" i], svg[class*="grad" i], svg[class*="school" i], svg[class*="edu" i], svg[class*="build" i], svg[data-icon*="cap" i], svg[data-icon*="hat" i], svg';
      var svgs = card.querySelectorAll(hatSelector);

      for (var s = 0; s < svgs.length; s++) {
        var svg = svgs[s];
        var rightText = readRightSideTextOfSvg(svg);
        if (!rightText) continue;

        var br = rightText.match(bldgRoomRegex);
        if (!building && br) {
          building = br[1];
          room = br[2];
          rawLocation = rightText;
          continue;
        }
        if (!rawLocation && looksLikeProfessorHatSvg(svg) && !fioRegex.test(rightText) && !timeRegex.test(rightText)) {
          if (/^(?:ауд|корп|каб|зд|\d)/i.test(rightText)) {
            rawLocation = rightText;
            var br2 = rightText.match(bldgRoomRegex);
            if (br2) { building = br2[1]; room = br2[2]; }
            continue;
          }
        }
        if (!teacher && fioRegex.test(rightText)) {
          var fm = rightText.match(fioRegex);
          if (fm) teacher = fm[0].trim();
        }
      }

      var lessonType = '';
      var title = '';
      for (var l = 0; l < cardLines.length; l++) {
        var ln = cardLines[l];
        var low = ln.toLowerCase();
        if (timeRegex.test(ln)) {
          var rest = ln.replace(timeRegex, '').trim();
          if (rest && pureTypeSet[rest.toLowerCase()]) lessonType = rest;
          continue;
        }
        if (pureTypeSet[low]) {
          if (!lessonType) lessonType = ln;
          continue;
        }
        var brLine = ln.match(bldgRoomRegex);
        if (brLine) {
          if (!building) { building = brLine[1]; room = brLine[2]; rawLocation = ln; }
          continue;
        }
        if (rawLocation && ln === rawLocation) continue;
        if (fioRegex.test(ln)) {
          if (!teacher) {
            var fm2 = ln.match(fioRegex);
            if (fm2) teacher = fm2[0].trim();
          }
          continue;
        }
        if (!title && !/^\d{1,2}\.?$/.test(ln)) {
          title = ln;
        }
      }

      if (!title) continue;

      var cardDateText = findNearestPrecedingDateHeading(card);

      var key = cardDateText + '|' + startTime + '|' + endTime + '|' + title;
      if (!seenKeys[key]) {
        seenKeys[key] = true;
        cards.push({
          dateText: cardDateText,
          startTime: startTime,
          endTime: endTime,
          lessonType: lessonType,
          title: title,
          building: building,
          room: room,
          rawLocation: rawLocation,
          teacher: teacher
        });
      }
    }

    var payload = JSON.stringify({
      group: detectedGroup,
      dateText: globalDateText,
      cards: cards
    });
    if (cards.length > 0 && window.VuzMaxBridge && typeof window.VuzMaxBridge.onSvgCardsExtracted === 'function') {
      window.VuzMaxBridge.onSvgCardsExtracted(location.href, payload);
    }
    return payload;
  } catch (e) {
    return '';
  }
})();
"""

        private const val BACKGROUND_BRIDGE_JS = """
(function() {
  if (window.__vuzBgBridgeInstalled) return;
  window.__vuzBgBridgeInstalled = true;
  var host = (location && location.hostname ? location.hostname : '').toLowerCase();
  var isMaxHost = host === 'max.ru' || host.endsWith('.max.ru') || host.endsWith('.oneme.ru');
  if (isMaxHost) return;

  function looksLikeScheduleJson(text) {
    if (!text || text.length < 25 || text.length > 900000) return false;
    var trimmed = text.trim();
    if (trimmed[0] !== '{' && trimmed[0] !== '[') return false;
    var lower = trimmed.toLowerCase();
    return lower.indexOf('lesson') !== -1 || lower.indexOf('schedule') !== -1 ||
      lower.indexOf('discipline') !== -1 || lower.indexOf('subject') !== -1 ||
      lower.indexOf('auditor') !== -1 || lower.indexOf('building') !== -1 ||
      lower.indexOf('start_time') !== -1 || lower.indexOf('time_start') !== -1 ||
      lower.indexOf('starttime') !== -1 || lower.indexOf('teacher') !== -1;
  }

  try {
    var initData = (window.WebApp && window.WebApp.initData) ? String(window.WebApp.initData) : '';
    if (initData && window.VuzMaxBridge) {
      window.VuzMaxBridge.onSessionMeta(location.href, initData, '');
    }
  } catch (e) {}

  try {
    var origFetch = window.fetch;
    if (typeof origFetch === 'function') {
      window.fetch = function() {
        var reqUrl = typeof arguments[0] === 'string' ? arguments[0] : (arguments[0] && arguments[0].url) || '';
        return origFetch.apply(this, arguments).then(function(resp) {
          try {
            var ct = (resp.headers && resp.headers.get('content-type')) || '';
            if (ct.indexOf('json') !== -1 || ct.indexOf('text') !== -1) {
              resp.clone().text().then(function(txt) {
                if (looksLikeScheduleJson(txt) && window.VuzMaxBridge) {
                  window.VuzMaxBridge.onJsonPayload(reqUrl, txt);
                }
              }).catch(function(){});
            }
          } catch (e) {}
          return resp;
        });
      };
    }
  } catch (e) {}

  try {
    var origOpen = XMLHttpRequest.prototype.open;
    var origSend = XMLHttpRequest.prototype.send;
    XMLHttpRequest.prototype.open = function(method, url) {
      this.__vuzUrl = url || '';
      return origOpen.apply(this, arguments);
    };
    XMLHttpRequest.prototype.send = function() {
      this.addEventListener('load', function() {
        try {
          if (this.responseType === '' || this.responseType === 'text') {
            var txt = this.responseText || '';
            if (looksLikeScheduleJson(txt) && window.VuzMaxBridge) {
              window.VuzMaxBridge.onJsonPayload(this.__vuzUrl || '', txt);
            }
          }
        } catch (e) {}
      });
      return origSend.apply(this, arguments);
    };
  } catch (e) {}
})();
"""

        private fun decodeJsResultString(raw: String?): String {
            if (raw.isNullOrBlank() || raw == "null") return ""
            return try {
                val parsed = JSONTokener(raw).nextValue()
                parsed as? String ?: raw.trim('"')
            } catch (_: Exception) {
                raw.trim('"')
            }
        }
    }
}
