package com.example.ui.max

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
import android.os.Message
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
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.DesktopWindows
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.data.sync.MaxBackgroundWebSyncService
import com.example.data.sync.MaxHtmlScheduleService
import com.example.data.sync.ScheduleImportEngine
import kotlinx.coroutines.delay
import org.json.JSONObject
import org.json.JSONTokener

private const val TAB_MAX_WEB_URL = "https://web.max.ru"
private const val TAB_DESKTOP_UA =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Safari/537.36"
private const val TAB_MOBILE_UA =
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Mobile Safari/537.36"

private val TAB_WEB_HEADERS = mapOf(
    "X-Requested-With" to "",
    "Accept-Language" to "ru-RU,ru;q=0.9,en-US;q=0.8,en;q=0.7"
)

private const val TAB_IFRAME_WATCHER_JS = """
(function() {
  if (window.__vuzMaxTabWatcher) return;
  window.__vuzMaxTabWatcher = true;
  var host = (location && location.hostname ? location.hostname : '').toLowerCase();
  var isMaxHost = host === 'max.ru' || host.endsWith('.max.ru') || host.endsWith('.oneme.ru');
  var exactIgnored = ['web.max.ru', 'max.ru', 'www.max.ru', 'id.max.ru', 'auth.max.ru', 'api.max.ru'];
  var suffixIgnored = ['yandex.ru', 'google.com', 'googletagmanager.com', 'top-fwz1.mail.ru', 'sentry.io'];

  function isMiniAppUrl(url) {
    if (!url || typeof url !== 'string' || !url.startsWith('https://')) return false;
    try {
      var u = new URL(url);
      var h = u.hostname.toLowerCase();
      if (exactIgnored.indexOf(h) !== -1) return false;
      for (var i = 0; i < suffixIgnored.length; i++) {
        if (h === suffixIgnored[i] || h.endsWith('.' + suffixIgnored[i])) return false;
      }
      return true;
    } catch (e) { return false; }
  }

  function scan() {
    try {
      var frames = document.querySelectorAll('iframe[src]');
      for (var i = 0; i < frames.length; i++) {
        var src = frames[i].src || frames[i].getAttribute('src');
        if (isMiniAppUrl(src) && window.VuzMaxTabBridge) {
          window.VuzMaxTabBridge.onMiniAppFrameFound(src);
          return;
        }
      }
    } catch (e) {}
  }

  if (isMaxHost) {
    try {
      var obs = new MutationObserver(scan);
      if (document.documentElement) {
        obs.observe(document.documentElement, { childList: true, subtree: true, attributes: true, attributeFilter: ['src'] });
      }
      setInterval(scan, 1800);
      scan();
    } catch (e) {}
  } else {
    try {
      var initData = (window.WebApp && window.WebApp.initData) ? String(window.WebApp.initData) : '';
      if (initData && window.VuzMaxTabBridge) {
        window.VuzMaxTabBridge.onSessionMeta(location.href, initData);
      }
    } catch (e) {}
  }
})();
"""

private class MaxTabJsBridge(
    private val mainHandler: Handler,
    private val onMiniAppUrl: (String) -> Unit,
    private val onSessionMeta: (pageUrl: String, initData: String) -> Unit
) {
    @JavascriptInterface
    fun onMiniAppFrameFound(url: String?) {
        if (!url.isNullOrBlank()) {
            mainHandler.post { onMiniAppUrl(url) }
        }
    }

    @JavascriptInterface
    fun onSessionMeta(pageUrl: String?, initData: String?) {
        mainHandler.post {
            onSessionMeta(pageUrl.orEmpty(), initData.orEmpty())
        }
    }
}

private fun decodeTabJsString(raw: String?): String {
    if (raw.isNullOrBlank() || raw == "null") return ""
    return runCatching {
        val parsed = JSONTokener(raw).nextValue()
        parsed as? String ?: raw
    }.getOrDefault(raw)
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun MaxScheduleWebTabScreen(
    onOpenFullWeekImport: () -> Unit,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val htmlService = remember { MaxHtmlScheduleService(ScheduleImportEngine()) }

    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var canGoBack by remember { mutableStateOf(false) }
    var useDesktopMode by remember { mutableStateOf(true) }
    var loadProgress by remember { mutableIntStateOf(0) }
    var currentUrl by remember { mutableStateOf(TAB_MAX_WEB_URL) }
    var statusText by remember { mutableStateOf("Открываю MAX Web и @vuz_schedule_bot...") }
    var loadError by remember { mutableStateOf<String?>(null) }
    var switchedToToday by remember { mutableStateOf(false) }
    var navigatedToWidgetUrl by remember { mutableStateOf<String?>(null) }

    val isInsideMiniApp = remember(currentUrl) {
        currentUrl.startsWith("https://") &&
            !currentUrl.contains("web.max.ru", ignoreCase = true) &&
            !currentUrl.contains("://max.ru", ignoreCase = true)
    }

    // Auto-open @vuz_schedule_bot -> Mini App -> automatically switch to "Сегодня"
    LaunchedEffect(isInsideMiniApp) {
        if (!isInsideMiniApp) {
            switchedToToday = false
            repeat(45) {
                delay(1_400L)
                val wv = webViewRef ?: return@LaunchedEffect
                if (loadError != null) return@repeat
                wv.evaluateJavascript(MaxBackgroundWebSyncService.MAX_WEB_AUTO_OPEN_WIDGET_JS) { raw ->
                    val status = runCatching {
                        JSONObject(decodeTabJsString(raw)).optString("status")
                    }.getOrDefault("")
                    when (status) {
                        "CLICKED_BOT_CHAT" -> statusText = "Открываю чат @vuz_schedule_bot..."
                        "SEARCHED_BOT_IN_CHATS" -> statusText = "Ищу @vuz_schedule_bot в чатах..."
                        "CLICKED_LAUNCH_BUTTON", "WAITING_MINIAPP_LAUNCH" -> statusText = "Запускаю виджет расписания..."
                        "CLICKED_CONFIRM_DIALOG" -> statusText = "Подтверждаю запуск виджета..."
                        "EXITED_BOT_INFO" -> statusText = "Возвращаюсь в чат @vuz_schedule_bot..."
                        "CLOSED_SEARCH" -> statusText = "Закрываю поиск в чате..."
                        "IFRAME_FOUND" -> statusText = "Виджет найден, открываю «Сегодня»..."
                        "LOGIN_REQUIRED" -> statusText = "Войдите в аккаунт MAX"
                    }
                }
            }
        } else {
            statusText = "Переключаю виджет на «Сегодня»..."
            repeat(12) {
                delay(900L)
                val wv = webViewRef ?: return@LaunchedEffect
                if (switchedToToday) return@LaunchedEffect
                wv.evaluateJavascript(MaxBackgroundWebSyncService.AUTO_OPEN_TODAY_JS) { raw ->
                    val status = runCatching {
                        JSONObject(decodeTabJsString(raw)).optString("status")
                    }.getOrDefault("")
                    if (status == "CLICKED_TODAY" || status == "TODAY_ALREADY_SET") {
                        switchedToToday = true
                        statusText = "Расписание MAX • Сегодня"
                    }
                }
            }
        }
    }

    BackHandler(enabled = canGoBack && webViewRef != null) {
        webViewRef?.goBack()
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { CookieManager.getInstance().flush() }
            webViewRef?.destroy()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("max_web_tab_root")
    ) {
        // Compact Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                IconButton(
                    onClick = { webViewRef?.goBack() },
                    enabled = canGoBack,
                    modifier = Modifier.testTag("max_tab_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "Назад",
                        modifier = Modifier.size(20.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "MAX Расписание",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = {
                        loadError = null
                        switchedToToday = false
                        navigatedToWidgetUrl = null
                        webViewRef?.evaluateJavascript("window.__vuzTodaySelectedOnce = false;", null)
                        webViewRef?.loadUrl(currentUrl.ifBlank { TAB_MAX_WEB_URL }, TAB_WEB_HEADERS)
                    },
                    modifier = Modifier.testTag("max_tab_refresh_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = "Обновить",
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(
                    onClick = {
                        useDesktopMode = !useDesktopMode
                        loadError = null
                        switchedToToday = false
                        navigatedToWidgetUrl = null
                        webViewRef?.let { wv ->
                            wv.settings.userAgentString = if (useDesktopMode) TAB_DESKTOP_UA else TAB_MOBILE_UA
                            wv.loadUrl(TAB_MAX_WEB_URL, TAB_WEB_HEADERS)
                        }
                        onShowMessage(if (useDesktopMode) "Режим ПК Chrome" else "Мобильный Chrome")
                    },
                    modifier = Modifier.testTag("max_tab_ua_toggle_button")
                ) {
                    Icon(
                        imageVector = if (useDesktopMode) Icons.Outlined.DesktopWindows else Icons.Outlined.PhoneAndroid,
                        contentDescription = "Переключить режим браузера",
                        modifier = Modifier.size(20.dp)
                    )
                }
                FilledTonalButton(
                    onClick = onOpenFullWeekImport,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.testTag("max_tab_sync_week_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.CloudSync,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Неделя", style = MaterialTheme.typography.labelMedium)
                }
            }
        }

        if (loadProgress in 1..99) {
            LinearProgressIndicator(
                progress = { loadProgress / 100f },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        val cookieManager = CookieManager.getInstance()
                        cookieManager.setAcceptCookie(true)
                        cookieManager.setAcceptThirdPartyCookies(this, true)

                        settings.apply {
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
                            setSupportZoom(true)
                            builtInZoomControls = true
                            displayZoomControls = false
                            allowFileAccess = false
                            allowContentAccess = false
                            userAgentString = TAB_DESKTOP_UA
                        }

                        addJavascriptInterface(
                            MaxTabJsBridge(
                                mainHandler = mainHandler,
                                onMiniAppUrl = { url ->
                                    if (navigatedToWidgetUrl != url) {
                                        navigatedToWidgetUrl = url
                                        htmlService.saveSessionFromWebView(
                                            context = context,
                                            widgetUrl = url,
                                            userAgent = if (useDesktopMode) TAB_DESKTOP_UA else TAB_MOBILE_UA
                                        )
                                        if (!isInsideMiniApp) {
                                            loadError = null
                                            switchedToToday = false
                                            statusText = "Открываю виджет на «Сегодня»..."
                                            webViewRef?.loadUrl(url, TAB_WEB_HEADERS)
                                        }
                                    }
                                },
                                onSessionMeta = { pageUrl, initData ->
                                    htmlService.saveSessionFromWebView(
                                        context = context,
                                        widgetUrl = pageUrl,
                                        initData = initData,
                                        userAgent = if (useDesktopMode) TAB_DESKTOP_UA else TAB_MOBILE_UA
                                    )
                                }
                            ),
                            "VuzMaxTabBridge"
                        )

                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                loadProgress = newProgress
                            }

                            override fun onCreateWindow(
                                view: WebView?,
                                isDialog: Boolean,
                                isUserGesture: Boolean,
                                resultMsg: Message?
                            ): Boolean {
                                val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                                val popup = WebView(ctx).apply {
                                    settings.userAgentString = view?.settings?.userAgentString ?: TAB_DESKTOP_UA
                                    webViewClient = object : WebViewClient() {
                                        override fun shouldOverrideUrlLoading(
                                            popupView: WebView?,
                                            request: WebResourceRequest?
                                        ): Boolean {
                                            val popupUrl = request?.url?.toString().orEmpty()
                                            if (popupUrl.startsWith("https://") || popupUrl.startsWith("http://")) {
                                                view?.loadUrl(popupUrl, TAB_WEB_HEADERS)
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

                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): Boolean {
                                val target = request?.url?.toString().orEmpty()
                                return !(target.startsWith("https://") || target.startsWith("http://"))
                            }

                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                if (!url.isNullOrBlank()) currentUrl = url
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                canGoBack = view?.canGoBack() == true
                                if (!url.isNullOrBlank()) {
                                    currentUrl = url
                                    val isMiniApp = url.startsWith("https://") &&
                                        !url.contains("web.max.ru", ignoreCase = true) &&
                                        !url.contains("://max.ru", ignoreCase = true)
                                    if (isMiniApp) {
                                        htmlService.saveSessionFromWebView(
                                            context = context,
                                            widgetUrl = url,
                                            userAgent = view?.settings?.userAgentString ?: TAB_DESKTOP_UA
                                        )
                                        mainHandler.postDelayed({
                                            view?.evaluateJavascript(MaxBackgroundWebSyncService.AUTO_OPEN_TODAY_JS) { raw ->
                                                val status = runCatching {
                                                    JSONObject(decodeTabJsString(raw)).optString("status")
                                                }.getOrDefault("")
                                                if (status == "CLICKED_TODAY" || status == "TODAY_ALREADY_SET") {
                                                    switchedToToday = true
                                                    statusText = "Расписание MAX • Сегодня"
                                                }
                                            }
                                        }, 700L)
                                    }
                                }
                                view?.evaluateJavascript(TAB_IFRAME_WATCHER_JS, null)
                                runCatching { CookieManager.getInstance().flush() }
                            }

                            override fun onReceivedSslError(
                                view: WebView?,
                                handler: SslErrorHandler?,
                                error: SslError?
                            ) {
                                handler?.cancel()
                                loadError = "Ошибка SSL-сертификата. Проверьте сертификат Минцифры или VPN."
                            }

                            override fun onReceivedError(
                                view: WebView?,
                                request: WebResourceRequest?,
                                error: WebResourceError?
                            ) {
                                if (request?.isForMainFrame == true) {
                                    loadError = "Не удалось загрузить страницу: ${error?.description ?: "нет соединения"}"
                                }
                            }
                        }

                        // Use fresh cached widget URL (< 5 min) directly if available, otherwise start from web.max.ru
                        val saved = htmlService.loadSavedSession(context)
                        val ageMs = System.currentTimeMillis() - saved.capturedAtMillis
                        val startUrl = if (saved.widgetUrl.startsWith("https://") && ageMs in 0L..(5 * 60_000L)) {
                            saved.widgetUrl
                        } else {
                            TAB_MAX_WEB_URL
                        }
                        currentUrl = startUrl
                        loadUrl(startUrl, TAB_WEB_HEADERS)
                        webViewRef = this
                    }
                }
            )

            val err = loadError
            if (err != null) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background.copy(alpha = 0.96f)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(44.dp)
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Spacer(Modifier.height(16.dp))
                        Button(
                            onClick = {
                                loadError = null
                                switchedToToday = false
                                navigatedToWidgetUrl = null
                                webViewRef?.loadUrl(TAB_MAX_WEB_URL, TAB_WEB_HEADERS)
                            }
                        ) {
                            Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Повторить загрузку MAX Web")
                        }
                    }
                }
            }
        }
    }
}
