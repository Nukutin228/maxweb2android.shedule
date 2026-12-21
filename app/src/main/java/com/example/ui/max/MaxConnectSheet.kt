package com.example.ui.max

import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.ContentPasteGo
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.DesktopWindows
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.model.ScheduleLesson
import com.example.data.sync.MaxBackgroundWebSyncService
import com.example.data.sync.MaxHtmlScheduleService
import com.example.data.sync.ScheduleImportEngine
import com.example.ui.schedule.lessonAccentColor
import com.example.util.DateTimeUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONTokener
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLHandshakeException

private enum class MaxBridgeMode(val label: String) {
    WEB_MAX("MAX Web + Виджет"),
    SHARE_AND_CLIPBOARD("Из приложения MAX")
}

private const val MAX_WEB_URL = "https://web.max.ru"
private const val MAX_BOT_URL = "https://max.ru/vuz_schedule_bot"

private const val DESKTOP_CHROME_UA =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Safari/537.36"

private const val MOBILE_CHROME_UA =
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Mobile Safari/537.36"

private val CLEAN_WEB_HEADERS = mapOf(
    "X-Requested-With" to "",
    "Accept-Language" to "ru-RU,ru;q=0.9,en-US;q=0.8,en;q=0.7"
)

/**
 * Lightweight, non-invasive bridge:
 * - On max.ru / web.max.ru: NEVER touches window.fetch or XHR; only watches for Mini App iframes.
 * - Inside an opened Mini App widget domain: captures session initData, hooks JSON fetch/XHR responses,
 *   and snapshots hydrated DOM HTML so MaxHtmlScheduleService extracts schedule + building numbers automatically.
 */
private const val MINI_APP_BRIDGE_JS = """
(function() {
  if (window.__vuzMaxBridgeInstalled) return;
  window.__vuzMaxBridgeInstalled = true;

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

  function scanIframes() {
    try {
      var frames = document.querySelectorAll('iframe[src]');
      for (var i = 0; i < frames.length; i++) {
        var src = frames[i].src || frames[i].getAttribute('src');
        if (isMiniAppUrl(src) && window.VuzMaxBridge) {
          window.VuzMaxBridge.onMiniAppFrameFound(src);
          return src;
        }
      }
    } catch (e) {}
    return '';
  }

  if (isMaxHost) {
    try {
      var obs = new MutationObserver(function() { scanIframes(); });
      if (document.documentElement) {
        obs.observe(document.documentElement, { childList: true, subtree: true, attributes: true, attributeFilter: ['src'] });
      }
      setInterval(scanIframes, 2000);
      scanIframes();
    } catch (e) {}
    return;
  }

  // Inside Mini App widget domain: capture MAX WebApp initData + DOM HTML + JSON schedule endpoints
  function reportSessionMeta() {
    try {
      var initData = (window.WebApp && window.WebApp.initData) ? String(window.WebApp.initData) : '';
      if (initData && window.VuzMaxBridge) {
        window.VuzMaxBridge.onSessionMeta(location.href, initData, '');
      }
    } catch (e) {}
  }

  var lastHtmlLen = 0;
  function reportDomHtml() {
    try {
      if (!document.documentElement || !window.VuzMaxBridge) return;
      var txt = (document.body && document.body.innerText) ? document.body.innerText : '';
      if (txt.indexOf(':') !== -1 && Math.abs(txt.length - lastHtmlLen) > 15) {
        lastHtmlLen = txt.length;
        window.VuzMaxBridge.onDomHtmlCaptured(location.href, document.documentElement.outerHTML);
      }
    } catch (e) {}
  }

  function looksLikeScheduleJson(text) {
    if (!text || text.length < 25 || text.length > 900000) return false;
    var trimmed = text.trim();
    if (trimmed[0] !== '{' && trimmed[0] !== '[') return false;
    var lower = trimmed.toLowerCase();
    return lower.indexOf('lesson') !== -1 ||
      lower.indexOf('schedule') !== -1 ||
      lower.indexOf('timetable') !== -1 ||
      lower.indexOf('discipline') !== -1 ||
      lower.indexOf('subject') !== -1 ||
      lower.indexOf('auditor') !== -1 ||
      lower.indexOf('building') !== -1 ||
      lower.indexOf('start_time') !== -1 ||
      lower.indexOf('time_start') !== -1 ||
      lower.indexOf('starttime') !== -1 ||
      lower.indexOf('beginlesson') !== -1 ||
      lower.indexOf('teacher') !== -1;
  }

  try {
    var origFetch = window.fetch;
    if (typeof origFetch === 'function') {
      window.fetch = function() {
        var reqUrl = '';
        var authHdr = '';
        try {
          reqUrl = typeof arguments[0] === 'string' ? arguments[0] : (arguments[0] && arguments[0].url) || '';
          var opts = arguments[1];
          if (opts && opts.headers) {
            if (typeof opts.headers.get === 'function') {
              authHdr = opts.headers.get('Authorization') || opts.headers.get('authorization') || '';
            } else {
              authHdr = opts.headers['Authorization'] || opts.headers['authorization'] || '';
            }
          }
          if (authHdr && window.VuzMaxBridge) {
            window.VuzMaxBridge.onSessionMeta(location.href, '', String(authHdr));
          }
        } catch (e) {}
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
    var origSetHeader = XMLHttpRequest.prototype.setRequestHeader;
    XMLHttpRequest.prototype.open = function(method, url) {
      this.__vuzUrl = url || '';
      return origOpen.apply(this, arguments);
    };
    XMLHttpRequest.prototype.setRequestHeader = function(name, value) {
      try {
        if (name && name.toLowerCase() === 'authorization' && value && window.VuzMaxBridge) {
          window.VuzMaxBridge.onSessionMeta(location.href, '', String(value));
        }
      } catch (e) {}
      return origSetHeader.apply(this, arguments);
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

  reportSessionMeta();
  setInterval(reportDomHtml, 2500);
  setTimeout(reportDomHtml, 1200);
})();
"""

private class MaxWebJsBridge(
    private val mainHandler: Handler,
    private val onMiniAppUrl: (String) -> Unit,
    private val onSessionMeta: (pageUrl: String, initData: String, authHeader: String) -> Unit,
    private val onDomHtml: (pageUrl: String, html: String) -> Unit,
    private val onSvgCards: (pageUrl: String, cardsJson: String) -> Unit,
    private val onJsonCaptured: (url: String, json: String) -> Unit
) {
    @JavascriptInterface
    fun onMiniAppFrameFound(url: String?) {
        if (!url.isNullOrBlank()) {
            mainHandler.post { onMiniAppUrl(url) }
        }
    }

    @JavascriptInterface
    fun onSessionMeta(pageUrl: String?, initData: String?, authHeader: String?) {
        mainHandler.post {
            onSessionMeta(pageUrl.orEmpty(), initData.orEmpty(), authHeader.orEmpty())
        }
    }

    @JavascriptInterface
    fun onDomHtmlCaptured(pageUrl: String?, html: String?) {
        if (!html.isNullOrBlank()) {
            mainHandler.post { onDomHtml(pageUrl.orEmpty(), html) }
        }
    }

    @JavascriptInterface
    fun onSvgCardsExtracted(pageUrl: String?, cardsJson: String?) {
        if (!cardsJson.isNullOrBlank()) {
            mainHandler.post { onSvgCards(pageUrl.orEmpty(), cardsJson) }
        }
    }

    @JavascriptInterface
    fun onJsonPayload(url: String?, body: String?) {
        if (!body.isNullOrBlank()) {
            mainHandler.post { onJsonCaptured(url.orEmpty(), body) }
        }
    }
}

private data class ProbeResult(
    val reachable: Boolean,
    val summary: String,
    val detail: String
)

private suspend fun probeMaxWebConnectivity(): ProbeResult = withContext(Dispatchers.IO) {
    val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()
    try {
        val req = Request.Builder()
            .url(MAX_WEB_URL)
            .header("User-Agent", DESKTOP_CHROME_UA)
            .header("Accept-Language", "ru-RU,ru;q=0.9")
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
            val code = resp.code
            when {
                code in 200..399 -> ProbeResult(
                    reachable = true,
                    summary = "HTTP $code",
                    detail = "Сервер web.max.ru доступен"
                )
                code == 403 || code == 451 -> ProbeResult(
                    reachable = false,
                    summary = "Доступ ограничен (HTTP $code)",
                    detail = "Сервер web.max.ru отклонил запрос с этого IP. Если ранее была сохранена сессия виджета, можно извлечь расписание напрямую через HTML-сервис."
                )
                else -> ProbeResult(
                    reachable = false,
                    summary = "Ошибка сервера MAX (HTTP $code)",
                    detail = "Сервер web.max.ru вернул код $code. Попробуйте обновить страницу или извлечь данные по сохранённой сессии."
                )
            }
        }
    } catch (e: SSLHandshakeException) {
        ProbeResult(
            reachable = false,
            summary = "Блокировка SSL-сертификата",
            detail = "Android не доверяет TLS-сертификату web.max.ru (${e.localizedMessage ?: "SSLHandshakeException"}). Установите корневой сертификат Минцифры на устройство."
        )
    } catch (_: UnknownHostException) {
        ProbeResult(
            reachable = false,
            summary = "DNS не находит web.max.ru",
            detail = "Проверьте подключение к интернету или DNS/VPN на устройстве."
        )
    } catch (_: SocketTimeoutException) {
        ProbeResult(
            reachable = false,
            summary = "Превышено время ожидания (таймаут)",
            detail = "web.max.ru не отвечает из этой сети. Проверьте VPN или используйте сохранённую сессию HTML-сервиса."
        )
    } catch (e: Exception) {
        ProbeResult(
            reachable = false,
            summary = "Сетевая ошибка",
            detail = e.localizedMessage ?: "Не удалось соединиться с web.max.ru"
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun MaxConnectFullScreenDialog(
    onDismiss: () -> Unit,
    onCapturedPayload: (
        rawText: String,
        rawHtml: String,
        interceptedJsons: List<String>,
        svgCardsJson: String,
        accumulatedLessons: List<com.example.data.model.ScheduleLesson>,
        accumulatedGroup: String?
    ) -> Unit,
    onExtractViaSavedSession: (onSuccess: () -> Unit) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val importEngine = remember { ScheduleImportEngine() }
    val htmlService = remember { MaxHtmlScheduleService(importEngine) }

    var mode by remember { mutableStateOf(MaxBridgeMode.WEB_MAX) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var canGoBack by remember { mutableStateOf(false) }
    var currentUrl by remember { mutableStateOf(MAX_WEB_URL) }
    var loadProgress by remember { mutableIntStateOf(0) }
    var useDesktopMode by remember { mutableStateOf(true) }
    var loadErrorTitle by remember { mutableStateOf<String?>(null) }
    var loadErrorDetail by remember { mutableStateOf<String?>(null) }
    var subresourceDiagnostic by remember { mutableStateOf<String?>(null) }
    var reloadNonce by remember { mutableIntStateOf(0) }
    var detectedMiniAppUrl by remember { mutableStateOf<String?>(null) }
    var latestCapturedHtml by remember { mutableStateOf("") }
    var latestSvgCardsJson by remember { mutableStateOf("") }
    val interceptedJsons = remember { mutableStateListOf<String>() }
    val capturedResults = remember { mutableStateListOf<ScheduleImportEngine.MaxParseResult>() }
    var accumulatedLessons by remember { mutableStateOf<List<com.example.data.model.ScheduleLesson>>(emptyList()) }
    var accumulatedGroup by remember { mutableStateOf<String?>(null) }
    var autoCapturedCount by remember { mutableIntStateOf(0) }
    var autoCapturedDaysCount by remember { mutableIntStateOf(0) }
    var currentWeekCapturedDays by remember { mutableIntStateOf(0) }
    var nextWeekCapturedDays by remember { mutableIntStateOf(0) }
    var autoBotStatusText by remember { mutableStateOf<String?>(null) }
    var autoWeekStage by remember { mutableIntStateOf(0) } // 0 = Current week, 1 = Next week, 2 = Done
    var isExtractingSession by remember { mutableStateOf(false) }
    var hasSavedSession by remember { mutableStateOf(htmlService.hasAnyMaxAuthSession(context)) }
    var manualPaste by remember { mutableStateOf("") }

    fun recordCapturedResult(parsed: ScheduleImportEngine.MaxParseResult) {
        if (parsed.lessons.isEmpty()) return
        capturedResults.add(parsed)
        val merged = importEngine.mergeMaxParseResults(capturedResults)
        accumulatedLessons = merged.lessons
        if (!merged.detectedGroup.isNullOrBlank()) {
            accumulatedGroup = merged.detectedGroup
        }
        val nowMs = System.currentTimeMillis()
        val currWeekStart = com.example.util.DateTimeUtils.startOfWeekMillis(nowMs)
        val nextWeekStart = com.example.util.DateTimeUtils.shiftDays(currWeekStart, 7)
        val afterNextWeekStart = com.example.util.DateTimeUtils.shiftDays(currWeekStart, 14)
        val allDays = mutableSetOf<String>()
        val currDays = mutableSetOf<String>()
        val nextDays = mutableSetOf<String>()
        merged.lessons.forEach { l ->
            val bucket = l.specificDate.ifBlank { "d${l.dayOfWeek}" }
            allDays.add(bucket)
            val ms = com.example.util.DateTimeUtils.parseIsoDateMillis(l.specificDate)
            if (ms != null) {
                when {
                    ms in currWeekStart until nextWeekStart -> currDays.add(l.specificDate)
                    ms in nextWeekStart until afterNextWeekStart -> nextDays.add(l.specificDate)
                }
            }
        }
        autoCapturedCount = merged.lessons.size
        autoCapturedDaysCount = allDays.size
        currentWeekCapturedDays = currDays.size
        nextWeekCapturedDays = nextDays.size
    }

    val isInsideMiniApp = remember(currentUrl) {
        currentUrl.startsWith("https://") &&
            !currentUrl.contains("web.max.ru", ignoreCase = true) &&
            !currentUrl.contains("://max.ru", ignoreCase = true)
    }

    // Automatic 2-week pipeline inside interactive WebView:
    // 1) On web.max.ru -> auto-open @vuz_schedule_bot & launch Mini App iframe automatically
    // 2) Inside Mini App widget -> auto-click Calendar -> "Текущая неделя", then "Следующая неделя" & merge both!
    LaunchedEffect(mode, isInsideMiniApp) {
        if (mode != MaxBridgeMode.WEB_MAX) return@LaunchedEffect
        if (!isInsideMiniApp) {
            autoWeekStage = 0
            // Poll gently on web.max.ru to auto-open bot chat -> launch Mini App
            repeat(45) {
                delay(1_400L)
                val wv = webViewRef ?: return@LaunchedEffect
                if (loadErrorTitle != null) return@repeat
                wv.evaluateJavascript(MaxBackgroundWebSyncService.MAX_WEB_AUTO_OPEN_WIDGET_JS) { raw ->
                    val status = runCatching {
                        org.json.JSONObject(decodeJsString(raw)).optString("status")
                    }.getOrDefault("")
                    when (status) {
                        "CLICKED_BOT_CHAT" -> autoBotStatusText = "Открываю чат @vuz_schedule_bot..."
                        "SEARCHED_BOT_IN_CHATS" -> autoBotStatusText = "Ищу @vuz_schedule_bot в списке чатов..."
                        "CLICKED_LAUNCH_BUTTON", "WAITING_MINIAPP_LAUNCH" -> autoBotStatusText = "Открываю мини-приложение расписания..."
                        "CLICKED_CONFIRM_DIALOG" -> autoBotStatusText = "Подтверждаю запуск мини-приложения..."
                        "EXITED_BOT_INFO" -> autoBotStatusText = "Возвращаюсь в чат @vuz_schedule_bot..."
                        "CLOSED_SEARCH" -> autoBotStatusText = "Закрываю поиск в чате..."
                        "WAITING_IN_BOT_CHAT" -> autoBotStatusText = "Чат бота открыт, ищу кнопку приложения..."
                        "IFRAME_FOUND" -> autoBotStatusText = "Виджет запущен, перехожу в расписание..."
                        "LOGIN_REQUIRED" -> autoBotStatusText = "Войдите в MAX — дальше всё откроется автоматически"
                    }
                }
            }
        } else {
            autoBotStatusText = "Открываю «Текущая неделя»..."
            var stage0Ticks = 0
            var stage1Ticks = 0
            repeat(30) {
                delay(1_150L)
                val wv = webViewRef ?: return@LaunchedEffect
                if (autoWeekStage >= 2) return@LaunchedEffect

                if (autoWeekStage == 0) {
                    stage0Ticks++
                    if (currentWeekCapturedDays >= 2 || stage0Ticks >= 8) {
                        autoWeekStage = 1
                        autoBotStatusText = "Текущая неделя собрана, открываю «Следующая неделя»..."
                    }
                } else if (autoWeekStage == 1) {
                    stage1Ticks++
                    if (nextWeekCapturedDays >= 2 || stage1Ticks >= 10) {
                        autoWeekStage = 2
                        autoBotStatusText = if (nextWeekCapturedDays > 0) {
                            "Обе недели загружены ($autoCapturedCount пар)"
                        } else {
                            "Сбор расписания завершён ($autoCapturedCount пар)"
                        }
                        return@LaunchedEffect
                    }
                }

                val navJs = if (autoWeekStage == 0) {
                    MaxBackgroundWebSyncService.AUTO_OPEN_CURRENT_WEEK_JS
                } else {
                    MaxBackgroundWebSyncService.AUTO_OPEN_NEXT_WEEK_JS
                }
                wv.evaluateJavascript(navJs) { raw ->
                    val obj = runCatching { org.json.JSONObject(decodeJsString(raw)) }.getOrNull()
                    when (obj?.optString("status")) {
                        "CLICKED_CALENDAR" -> autoBotStatusText = if (autoWeekStage == 0) {
                            "Календарь открыт, выбираю «Текущая неделя»..."
                        } else {
                            "Календарь открыт, выбираю «Следующая неделя»..."
                        }
                        "CLICKED_CURRENT_WEEK" -> autoBotStatusText = "Загружаю «Текущая неделя»..."
                        "CLICKED_TARGET_WEEK" -> autoBotStatusText = "Загружаю «Следующая неделя»..."
                        "WEEK_READY" -> {
                            val days = obj.optInt("daysCount", 0)
                            autoBotStatusText = if (autoWeekStage == 0) {
                                "«Текущая неделя» открыта ($days дн.), скоро перейду к следующей..."
                            } else {
                                "«Следующая неделя» открыта ($days дн.)"
                            }
                        }
                    }
                }
                wv.evaluateJavascript(MaxBackgroundWebSyncService.PROFESSOR_HAT_DOM_EXTRACTOR_JS, null)
            }
        }
    }

    // Active connectivity probe & 10-second blank-screen watchdog
    LaunchedEffect(mode, reloadNonce) {
        if (mode != MaxBridgeMode.WEB_MAX) return@LaunchedEffect
        val probe = probeMaxWebConnectivity()
        if (!probe.reachable && loadErrorTitle == null) {
            loadErrorTitle = probe.summary
            loadErrorDetail = probe.detail
            return@LaunchedEffect
        }
        delay(10_000L)
        if (loadErrorTitle == null) {
            webViewRef?.evaluateJavascript(
                "(function(){ return (document.body && document.body.innerText) ? document.body.innerText.trim().length : 0; })()"
            ) { lenRaw ->
                val textLen = lenRaw?.trim('"')?.toIntOrNull() ?: 0
                if (textLen < 12 && loadErrorTitle == null) {
                    val diag = subresourceDiagnostic
                    loadErrorTitle = "Страница web.max.ru не отрисовалась"
                    loadErrorDetail = buildString {
                        if (!diag.isNullOrBlank()) {
                            append("Обнаружена блокировка ресурса: $diag\n")
                        }
                        append(
                            "Попробуйте выключить VPN или использовать автоматическое извлечение через сохранённую сессию HTML-сервиса."
                        )
                    }
                }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { CookieManager.getInstance().flush() }
            webViewRef?.destroy()
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        BackHandler {
            if (mode == MaxBridgeMode.WEB_MAX && canGoBack && webViewRef != null) {
                webViewRef?.goBack()
            } else {
                onDismiss()
            }
        }

        Surface(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Header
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
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Outlined.Close, contentDescription = "Закрыть")
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (isInsideMiniApp) "Виджет расписания MAX" else "Привязка MAX",
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (isInsideMiniApp) {
                                    "HTML-парсер и сессия виджета активны"
                                } else {
                                    "@vuz_schedule_bot • ${if (useDesktopMode) "ПК-режим" else "Моб. Chrome"}"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    if (isInsideMiniApp) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(
                                onClick = {
                                    autoWeekStage = 1
                                    autoBotStatusText = "Переключаюсь на «Следующая неделя»..."
                                    webViewRef?.evaluateJavascript(
                                        MaxBackgroundWebSyncService.AUTO_OPEN_NEXT_WEEK_JS,
                                        null
                                    )
                                }
                            ) {
                                Text("След. нед.")
                            }
                            TextButton(
                                onClick = {
                                    loadErrorTitle = null
                                    loadErrorDetail = null
                                    webViewRef?.loadUrl(MAX_WEB_URL, CLEAN_WEB_HEADERS)
                                }
                            ) {
                                Text("В MAX")
                            }
                        }
                    } else {
                        TextButton(
                            onClick = {
                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(MAX_BOT_URL))
                                runCatching { context.startActivity(intent) }
                            }
                        ) {
                            Icon(
                                Icons.AutoMirrored.Outlined.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("Приложение")
                        }
                    }
                }

                // Mode Switcher
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        MaxBridgeMode.entries.forEachIndexed { idx, item ->
                            SegmentedButton(
                                selected = mode == item,
                                onClick = { mode = item },
                                shape = SegmentedButtonDefaults.itemShape(
                                    index = idx,
                                    count = MaxBridgeMode.entries.size
                                )
                            ) {
                                Text(item.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                when (mode) {
                    MaxBridgeMode.WEB_MAX -> {
                        // Action Bar for MAX Web & Mini App Capture
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surface)
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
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
                                onClick = {
                                    loadErrorTitle = null
                                    loadErrorDetail = null
                                    subresourceDiagnostic = null
                                    reloadNonce++
                                    webViewRef?.loadUrl(currentUrl.ifBlank { MAX_WEB_URL }, CLEAN_WEB_HEADERS)
                                }
                            ) {
                                Icon(
                                    Icons.Outlined.Refresh,
                                    contentDescription = "Обновить",
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            IconButton(
                                onClick = {
                                    useDesktopMode = !useDesktopMode
                                    loadErrorTitle = null
                                    loadErrorDetail = null
                                    subresourceDiagnostic = null
                                    reloadNonce++
                                    webViewRef?.let { wv ->
                                        wv.settings.userAgentString =
                                            if (useDesktopMode) DESKTOP_CHROME_UA else MOBILE_CHROME_UA
                                        wv.loadUrl(MAX_WEB_URL, CLEAN_WEB_HEADERS)
                                    }
                                    onShowMessage(
                                        if (useDesktopMode) "Включён режим ПК Chrome" else "Включён мобильный Chrome"
                                    )
                                }
                            ) {
                                Icon(
                                    imageVector = if (useDesktopMode) Icons.Outlined.DesktopWindows else Icons.Outlined.PhoneAndroid,
                                    contentDescription = "Переключить User-Agent",
                                    modifier = Modifier.size(20.dp)
                                )
                            }

                            Button(
                                onClick = {
                                    val wv = webViewRef
                                    if (wv == null) {
                                        onShowMessage("Дождитесь загрузки MAX Web")
                                        return@Button
                                    }
                                    val miniUrl = detectedMiniAppUrl
                                    if (!isInsideMiniApp && !miniUrl.isNullOrBlank() && interceptedJsons.isEmpty() && autoCapturedCount == 0) {
                                        onShowMessage("Открываю виджет расписания для автоматического сбора...")
                                        loadErrorTitle = null
                                        loadErrorDetail = null
                                        wv.loadUrl(miniUrl, CLEAN_WEB_HEADERS)
                                        return@Button
                                    }
                                    // Run Professor's Hat SVG DOM selector + hydrated HTML/innerText capture
                                    wv.evaluateJavascript(MaxBackgroundWebSyncService.PROFESSOR_HAT_DOM_EXTRACTOR_JS) { svgRaw ->
                                        val svgJson = decodeJsString(svgRaw).ifBlank { latestSvgCardsJson }
                                        wv.evaluateJavascript(
                                            """
                                            (function(){
                                              var frames = document.querySelectorAll('iframe[src]');
                                              for (var i = 0; i < frames.length; i++) {
                                                var s = frames[i].src || '';
                                                if (s.indexOf('https://') === 0 && s.indexOf('max.ru') === -1 && s.indexOf('yandex') === -1) {
                                                  return JSON.stringify({ iframe: s });
                                                }
                                              }
                                              return JSON.stringify({
                                                text: document.body ? document.body.innerText : '',
                                                html: document.documentElement ? document.documentElement.outerHTML : ''
                                              });
                                            })()
                                            """.trimIndent()
                                        ) { rawJsString ->
                                            val decoded = decodeJsString(rawJsString)
                                            val obj = runCatching { org.json.JSONObject(decoded) }.getOrNull()
                                            val frameUrl = obj?.optString("iframe").orEmpty()
                                            if (frameUrl.startsWith("https://")) {
                                                detectedMiniAppUrl = frameUrl
                                                htmlService.saveSessionFromWebView(
                                                    context = context,
                                                    widgetUrl = frameUrl,
                                                    userAgent = if (useDesktopMode) DESKTOP_CHROME_UA else MOBILE_CHROME_UA
                                                )
                                                hasSavedSession = true
                                                onShowMessage("Найден виджет расписания — открываю для сбора...")
                                                wv.loadUrl(frameUrl, CLEAN_WEB_HEADERS)
                                            } else {
                                                val text = obj?.optString("text").orEmpty()
                                                val html = obj?.optString("html").orEmpty().ifBlank { latestCapturedHtml }
                                                if (text.isBlank() && html.isBlank() && svgJson.isBlank() && interceptedJsons.isEmpty() && accumulatedLessons.isEmpty()) {
                                                    onShowMessage("Экран пуст — откройте чат или виджет @vuz_schedule_bot")
                                                } else {
                                                    onCapturedPayload(
                                                        text,
                                                        html,
                                                        interceptedJsons.toList(),
                                                        svgJson,
                                                        accumulatedLessons,
                                                        accumulatedGroup
                                                    )
                                                }
                                            }
                                        }
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("capture_max_web_button")
                            ) {
                                Icon(
                                    Icons.Outlined.Download,
                                    contentDescription = null,
                                    modifier = Modifier.size(17.dp)
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = if (autoCapturedCount > 0) "Забрать ($autoCapturedCount)" else "Забрать пары",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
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
                        }

                        // Live Banner: Auto-Captured Widget HTML/JSON Ready!
                        if (autoCapturedCount > 0) {
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(
                                            Icons.Outlined.AutoAwesome,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Text(
                                            text = when {
                                                currentWeekCapturedDays >= 1 && nextWeekCapturedDays >= 1 ->
                                                    "2 недели готовы: $autoCapturedCount пар ($autoCapturedDaysCount дн.)!"
                                                nextWeekCapturedDays >= 1 ->
                                                    "Следующая неделя готова: $autoCapturedCount пар ($autoCapturedDaysCount дн.)!"
                                                autoCapturedDaysCount >= 2 ->
                                                    "Текущая неделя: $autoCapturedCount пар (загружаю след. неделю...)"
                                                else ->
                                                    "Найдено пар: $autoCapturedCount (переключаю на всю неделю...)"
                                            },
                                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                            color = MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                    }
                                    Button(
                                        onClick = {
                                            onCapturedPayload(
                                                "",
                                                latestCapturedHtml,
                                                interceptedJsons.toList(),
                                                latestSvgCardsJson,
                                                accumulatedLessons,
                                                accumulatedGroup
                                            )
                                        },
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                        modifier = Modifier.testTag("auto_import_widget_button")
                                    ) {
                                        Text("Распределить")
                                    }
                                }
                            }
                        } else if (!isInsideMiniApp && !detectedMiniAppUrl.isNullOrBlank()) {
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(
                                            Icons.Outlined.Widgets,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Text(
                                            text = "Обнаружен виджет расписания",
                                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                            color = MaterialTheme.colorScheme.onSecondaryContainer
                                        )
                                    }
                                    FilledTonalButton(
                                        onClick = {
                                            detectedMiniAppUrl?.let { url ->
                                                loadErrorTitle = null
                                                loadErrorDetail = null
                                                webViewRef?.loadUrl(url, CLEAN_WEB_HEADERS)
                                            }
                                        },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        modifier = Modifier.testTag("open_detected_widget_button")
                                    ) {
                                        Text("Открыть для сбора")
                                    }
                                }
                            }
                        } else {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = autoBotStatusText ?: if (isInsideMiniApp) {
                                            "Открываю «Текущая неделя» и считываю пары и корпуса..."
                                        } else {
                                            "Войдите в MAX — приложение само откроет @vuz_schedule_bot и загрузит текущую неделю."
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (hasSavedSession && !isInsideMiniApp) {
                                        TextButton(
                                            enabled = !isExtractingSession,
                                            onClick = {
                                                isExtractingSession = true
                                                onExtractViaSavedSession {
                                                    isExtractingSession = false
                                                }
                                            },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                            modifier = Modifier.testTag("quick_session_extract_button")
                                        ) {
                                            if (isExtractingSession) {
                                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                            } else {
                                                Text("По сессии", style = MaterialTheme.typography.labelSmall)
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // WebView + Diagnostic Recovery Overlay (with direct HTML-service session bypass!)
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
                                            userAgentString = DESKTOP_CHROME_UA
                                        }

                                        addJavascriptInterface(
                                            MaxWebJsBridge(
                                                mainHandler = mainHandler,
                                                onMiniAppUrl = { url ->
                                                    if (detectedMiniAppUrl != url) {
                                                        detectedMiniAppUrl = url
                                                        val saved = htmlService.saveSessionFromWebView(
                                                            context = context,
                                                            widgetUrl = url,
                                                            userAgent = if (useDesktopMode) DESKTOP_CHROME_UA else MOBILE_CHROME_UA
                                                        )
                                                        hasSavedSession = saved.hasUsableSession()
                                                        // Automatically enter the detected widget iframe to open "Текущая неделя"
                                                        if (!isInsideMiniApp) {
                                                            autoBotStatusText = "Запускаю виджет и «Текущая неделя»..."
                                                            loadErrorTitle = null
                                                            loadErrorDetail = null
                                                            webViewRef?.loadUrl(url, CLEAN_WEB_HEADERS)
                                                        }
                                                    }
                                                },
                                                onSessionMeta = { pageUrl, initData, authHeader ->
                                                    val saved = htmlService.saveSessionFromWebView(
                                                        context = context,
                                                        widgetUrl = pageUrl,
                                                        authorizationHeader = authHeader,
                                                        initData = initData,
                                                        userAgent = if (useDesktopMode) DESKTOP_CHROME_UA else MOBILE_CHROME_UA
                                                    )
                                                    hasSavedSession = saved.hasUsableSession()
                                                },
                                                onDomHtml = { pageUrl, html ->
                                                    latestCapturedHtml = html
                                                    val saved = htmlService.saveSessionFromWebView(
                                                        context = context,
                                                        widgetUrl = pageUrl,
                                                        userAgent = if (useDesktopMode) DESKTOP_CHROME_UA else MOBILE_CHROME_UA
                                                    )
                                                    hasSavedSession = saved.hasUsableSession()
                                                    recordCapturedResult(htmlService.parseScheduleHtml(html))
                                                },
                                                onSvgCards = { pageUrl, cardsJson ->
                                                    latestSvgCardsJson = cardsJson
                                                    val saved = htmlService.saveSessionFromWebView(
                                                        context = context,
                                                        widgetUrl = pageUrl,
                                                        userAgent = if (useDesktopMode) DESKTOP_CHROME_UA else MOBILE_CHROME_UA
                                                    )
                                                    hasSavedSession = saved.hasUsableSession()
                                                    recordCapturedResult(importEngine.parseProfessorHatCardsJson(cardsJson))
                                                },
                                                onJsonCaptured = { apiUrl, body ->
                                                    val parsed = htmlService.parseRawResponse(body)
                                                    if (parsed.lessons.isNotEmpty()) {
                                                        if (apiUrl.startsWith("https://")) {
                                                            val saved = htmlService.saveSessionFromWebView(
                                                                context = context,
                                                                widgetUrl = currentUrl,
                                                                apiEndpointUrl = apiUrl,
                                                                userAgent = if (useDesktopMode) DESKTOP_CHROME_UA else MOBILE_CHROME_UA
                                                            )
                                                            hasSavedSession = saved.hasUsableSession()
                                                        }
                                                        if (!interceptedJsons.contains(body)) {
                                                            interceptedJsons.add(body)
                                                        }
                                                        recordCapturedResult(parsed)
                                                    }
                                                }
                                            ),
                                            "VuzMaxBridge"
                                        )

                                        webChromeClient = object : WebChromeClient() {
                                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                                loadProgress = newProgress
                                            }

                                            override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                                                if (consoleMessage?.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                                                    val msg = consoleMessage.message().orEmpty()
                                                    if (subresourceDiagnostic == null && msg.isNotBlank()) {
                                                        subresourceDiagnostic = msg.take(140)
                                                    }
                                                }
                                                return super.onConsoleMessage(consoleMessage)
                                            }

                                            override fun onCreateWindow(
                                                view: WebView?,
                                                isDialog: Boolean,
                                                isUserGesture: Boolean,
                                                resultMsg: Message?
                                            ): Boolean {
                                                val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                                                val tempWebView = WebView(ctx).apply {
                                                    settings.userAgentString = view?.settings?.userAgentString ?: DESKTOP_CHROME_UA
                                                    webViewClient = object : WebViewClient() {
                                                        override fun shouldOverrideUrlLoading(
                                                            popupView: WebView?,
                                                            request: WebResourceRequest?
                                                        ): Boolean {
                                                            val popupUrl = request?.url?.toString().orEmpty()
                                                            if (popupUrl.startsWith("https://") || popupUrl.startsWith("http://")) {
                                                                if (popupUrl.startsWith("https://") &&
                                                                    !popupUrl.contains("web.max.ru", ignoreCase = true) &&
                                                                    !popupUrl.contains("://max.ru", ignoreCase = true)
                                                                ) {
                                                                    detectedMiniAppUrl = popupUrl
                                                                    val saved = htmlService.saveSessionFromWebView(
                                                                        context = context,
                                                                        widgetUrl = popupUrl,
                                                                        userAgent = if (useDesktopMode) DESKTOP_CHROME_UA else MOBILE_CHROME_UA
                                                                    )
                                                                    hasSavedSession = saved.hasUsableSession()
                                                                }
                                                                view?.loadUrl(popupUrl, CLEAN_WEB_HEADERS)
                                                            }
                                                            popupView?.destroy()
                                                            return true
                                                        }
                                                    }
                                                }
                                                transport.webView = tempWebView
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
                                                    // Persist session automatically whenever a widget page finishes loading
                                                    if (!url.contains("web.max.ru", ignoreCase = true) && !url.contains("://max.ru", ignoreCase = true)) {
                                                        val saved = htmlService.saveSessionFromWebView(
                                                            context = context,
                                                            widgetUrl = url,
                                                            userAgent = view?.settings?.userAgentString ?: DESKTOP_CHROME_UA
                                                        )
                                                        hasSavedSession = saved.hasUsableSession()
                                                    }
                                                }
                                                view?.evaluateJavascript(MINI_APP_BRIDGE_JS, null)
                                                if (!url.isNullOrBlank() &&
                                                    !url.contains("web.max.ru", ignoreCase = true) &&
                                                    !url.contains("://max.ru", ignoreCase = true)
                                                ) {
                                                    mainHandler.postDelayed({
                                                        view?.evaluateJavascript(
                                                            MaxBackgroundWebSyncService.AUTO_OPEN_CURRENT_WEEK_JS,
                                                            null
                                                        )
                                                    }, 700L)
                                                    mainHandler.postDelayed({
                                                        view?.evaluateJavascript(
                                                            MaxBackgroundWebSyncService.PROFESSOR_HAT_DOM_EXTRACTOR_JS,
                                                            null
                                                        )
                                                    }, 1500L)
                                                }
                                                runCatching { CookieManager.getInstance().flush() }
                                                hasSavedSession = htmlService.hasAnyMaxAuthSession(context)
                                            }

                                            override fun onReceivedSslError(
                                                view: WebView?,
                                                handler: SslErrorHandler?,
                                                error: SslError?
                                            ) {
                                                handler?.cancel()
                                                val badUrl = error?.url.orEmpty()
                                                val errCode = error?.primaryError ?: -1
                                                val msg = "SSL-сертификат отклонён (код $errCode) для $badUrl"
                                                if (badUrl.contains("max.ru", ignoreCase = true) || loadErrorTitle == null) {
                                                    loadErrorTitle = "Ошибка SSL-сертификата"
                                                    loadErrorDetail =
                                                        "$msg.\nУстановите корневой сертификат Минцифры в настройках Android или извлеките данные по сохранённой сессии."
                                                } else if (subresourceDiagnostic == null) {
                                                    subresourceDiagnostic = msg
                                                }
                                            }

                                            override fun onReceivedError(
                                                view: WebView?,
                                                request: WebResourceRequest?,
                                                error: WebResourceError?
                                            ) {
                                                val desc = error?.description?.toString().orEmpty()
                                                val code = error?.errorCode ?: 0
                                                val reqUrl = request?.url?.host.orEmpty()
                                                if (request?.isForMainFrame == true) {
                                                    loadErrorTitle = "Основная страница заблокирована ($code)"
                                                    loadErrorDetail =
                                                        "Ошибка: $desc ($reqUrl).\nВы можете напрямую извлечь расписание по сохранённой сессии HTML-сервиса или повторить загрузку."
                                                } else if (subresourceDiagnostic == null) {
                                                    subresourceDiagnostic = "$reqUrl: $desc ($code)"
                                                }
                                            }

                                            override fun onReceivedHttpError(
                                                view: WebView?,
                                                request: WebResourceRequest?,
                                                errorResponse: WebResourceResponse?
                                            ) {
                                                val status = errorResponse?.statusCode ?: 0
                                                val reqHost = request?.url?.host.orEmpty()
                                                if (request?.isForMainFrame == true && status >= 400) {
                                                    loadErrorTitle = "Основная страница вернула HTTP $status"
                                                    loadErrorDetail =
                                                        "Узел $reqHost ограничил загрузку. Если сессия виджета сохранена, HTML-сервис извлечёт пары напрямую."
                                                } else if (status >= 400 && subresourceDiagnostic == null) {
                                                    subresourceDiagnostic = "$reqHost вернул HTTP $status"
                                                }
                                            }

                                            override fun onRenderProcessGone(
                                                view: WebView?,
                                                detail: RenderProcessGoneDetail?
                                            ): Boolean {
                                                loadErrorTitle = "WebView перезагрузился"
                                                loadErrorDetail = "Нажмите «Повторить» или извлеките пары по сохранённой сессии."
                                                return true
                                            }
                                        }

                                        loadUrl(MAX_WEB_URL, CLEAN_WEB_HEADERS)
                                        webViewRef = this
                                    }
                                }
                            )

                            val errTitle = loadErrorTitle
                            if (errTitle != null) {
                                Surface(
                                    modifier = Modifier.fillMaxSize(),
                                    color = MaterialTheme.colorScheme.background.copy(alpha = 0.97f)
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .verticalScroll(rememberScrollState())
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
                                            text = errTitle,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.onBackground
                                        )
                                        Spacer(Modifier.height(8.dp))
                                        Text(
                                            text = loadErrorDetail.orEmpty(),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Spacer(Modifier.height(16.dp))

                                        // Direct HTML-service session bypass when main page is blocked!
                                        if (hasSavedSession) {
                                            Button(
                                                enabled = !isExtractingSession,
                                                onClick = {
                                                    isExtractingSession = true
                                                    onExtractViaSavedSession {
                                                        isExtractingSession = false
                                                    }
                                                },
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .testTag("extract_saved_session_bypass_button")
                                            ) {
                                                if (isExtractingSession) {
                                                    CircularProgressIndicator(
                                                        modifier = Modifier.size(16.dp),
                                                        strokeWidth = 2.dp,
                                                        color = MaterialTheme.colorScheme.onPrimary
                                                    )
                                                } else {
                                                    Icon(Icons.Outlined.CloudSync, contentDescription = null, modifier = Modifier.size(18.dp))
                                                }
                                                Spacer(Modifier.width(8.dp))
                                                Text("Извлечь расписание по сохранённой сессии")
                                            }
                                            Spacer(Modifier.height(10.dp))
                                        }

                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Button(
                                                onClick = {
                                                    loadErrorTitle = null
                                                    loadErrorDetail = null
                                                    subresourceDiagnostic = null
                                                    reloadNonce++
                                                    webViewRef?.loadUrl(MAX_WEB_URL, CLEAN_WEB_HEADERS)
                                                }
                                            ) {
                                                Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text("Повторить")
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    loadErrorTitle = null
                                                    loadErrorDetail = null
                                                    subresourceDiagnostic = null
                                                    reloadNonce++
                                                    webViewRef?.apply {
                                                        clearCache(true)
                                                        loadUrl(MAX_WEB_URL, CLEAN_WEB_HEADERS)
                                                    }
                                                }
                                            ) {
                                                Icon(Icons.Outlined.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text("Сбросить кэш")
                                            }
                                        }
                                        Spacer(Modifier.height(8.dp))
                                        OutlinedButton(
                                            onClick = {
                                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(MAX_WEB_URL))
                                                runCatching { context.startActivity(intent) }
                                            }
                                        ) {
                                            Icon(Icons.Outlined.Language, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("Открыть web.max.ru в браузере")
                                        }
                                        Spacer(Modifier.height(6.dp))
                                        TextButton(
                                            onClick = { mode = MaxBridgeMode.SHARE_AND_CLIPBOARD }
                                        ) {
                                            Text("Передать расписание из приложения MAX →")
                                        }
                                    }
                                }
                            }
                        }
                    }

                    MaxBridgeMode.SHARE_AND_CLIPBOARD -> {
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
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            Icons.Outlined.Share,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                        Text(
                                            "Прямая отправка из приложения MAX",
                                            style = MaterialTheme.typography.titleMedium
                                        )
                                    }
                                    Text(
                                        text = "1. Откройте @vuz_schedule_bot в приложении MAX и запросите расписание.\n" +
                                            "2. Нажмите и удерживайте сообщение бота → «Поделиться».\n" +
                                            "3. Выберите «ВУЗ Таймлайн» — пары, корпуса и аудитории (например, 3-6а → 3 • ауд. 6а) распознаются автоматически.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(
                                            onClick = {
                                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(MAX_BOT_URL))
                                                runCatching { context.startActivity(intent) }
                                            },
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Icon(
                                                Icons.AutoMirrored.Outlined.OpenInNew,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text("Открыть бота")
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                val clipText = clipboard.primaryClip?.getItemAt(0)
                                                    ?.coerceToText(context)?.toString().orEmpty()
                                                if (clipText.isBlank()) {
                                                    onShowMessage("Буфер обмена пуст — сначала скопируйте сообщение из MAX")
                                                } else {
                                                    onCapturedPayload(clipText, "", emptyList(), "", emptyList(), null)
                                                }
                                            },
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("read_clipboard_max_button")
                                        ) {
                                            Icon(
                                                Icons.Outlined.ContentPasteGo,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text("Из буфера")
                                        }
                                    }
                                }
                            }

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
                                    Text(
                                        text = "Или вставьте текст / HTML расписания вручную",
                                        style = MaterialTheme.typography.titleSmall
                                    )
                                    OutlinedTextField(
                                        value = manualPaste,
                                        onValueChange = { manualPaste = it.take(12000) },
                                        placeholder = {
                                            Text(
                                                "C261-02\nПЯТНИЦА, 20 НОЯБРЯ\n13:50 - 15:20\nЛабораторная работа\nФизика, п/г 1\n3-6а (УДЦ)\nСмирнов С.Г."
                                            )
                                        },
                                        minLines = 5,
                                        maxLines = 10,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("max_manual_paste_input")
                                    )
                                    Button(
                                        onClick = {
                                            val isHtml = manualPaste.contains("<div", ignoreCase = true) ||
                                                manualPaste.contains("<html", ignoreCase = true)
                                            onCapturedPayload(
                                                if (isHtml) "" else manualPaste,
                                                if (isHtml) manualPaste else "",
                                                emptyList(),
                                                "",
                                                emptyList(),
                                                null
                                            )
                                        },
                                        enabled = manualPaste.isNotBlank(),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("parse_manual_max_button")
                                    ) {
                                        Text("Распознать расписание")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MaxImportPreviewDialog(
    parseResult: ScheduleImportEngine.MaxParseResult,
    onDismiss: () -> Unit,
    onConfirm: (selected: List<ScheduleLesson>, replaceMatchingDays: Boolean, detectedGroup: String?) -> Unit
) {
    val selectedFlags = remember(parseResult) {
        mutableStateListOf<Boolean>().apply {
            repeat(parseResult.lessons.size) { add(true) }
        }
    }
    var replaceMatchingDays by remember { mutableStateOf(true) }
    val selectedCount = selectedFlags.count { it }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text("Найдено пар из MAX: ${parseResult.lessons.size}")
                parseResult.detectedGroup?.let { grp ->
                    Text(
                        text = "Определена группа: $grp",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Обновить эти дни", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Заменит старые пары в распознанных днях недели",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = replaceMatchingDays,
                        onCheckedChange = { replaceMatchingDays = it }
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    itemsIndexed(parseResult.lessons) { idx, lesson ->
                        val checked = selectedFlags.getOrElse(idx) { true }
                        val accent = lessonAccentColor(lesson.resolvedType())
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 6.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { selectedFlags[idx] = it }
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        val dateLabel = if (lesson.specificDate.isNotBlank()) {
                                            "${DateTimeUtils.shortDayName(lesson.dayOfWeek.toInt())}, ${DateTimeUtils.formatShortIsoDateRu(lesson.specificDate)}"
                                        } else {
                                            DateTimeUtils.shortDayName(lesson.dayOfWeek.toInt())
                                        }
                                        Text(
                                            text = "$dateLabel • ${lesson.startTime}–${lesson.endTime}",
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = accent
                                        )
                                        Text(
                                            text = lesson.resolvedTypeLabel(),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Text(
                                        text = lesson.title,
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val displayLocation = lesson.formattedLocation()
                                    if (displayLocation.isNotBlank()) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.School,
                                                contentDescription = "Корпус и аудитория",
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(13.dp)
                                            )
                                            Text(
                                                text = displayLocation,
                                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    if (lesson.teacher.isNotBlank()) {
                                        Text(
                                            text = lesson.teacher,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val chosen = parseResult.lessons.filterIndexed { i, _ ->
                        selectedFlags.getOrElse(i) { false }
                    }
                    onConfirm(chosen, replaceMatchingDays, parseResult.detectedGroup)
                },
                enabled = selectedCount > 0,
                modifier = Modifier.testTag("confirm_max_preview_save_button")
            ) {
                Text("Сохранить ($selectedCount)")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Отмена")
            }
        }
    )
}

private fun decodeJsString(raw: String?): String {
    if (raw.isNullOrBlank() || raw == "null") return ""
    return try {
        val parsed = JSONTokener(raw).nextValue()
        parsed as? String ?: raw.trim('"')
    } catch (_: Exception) {
        raw.trim('"')
            .replace("\\n", "\n")
            .replace("\\t", " ")
            .replace("\\\"", "\"")
    }
}
