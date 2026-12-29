package com.ojo.app.ui.components

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ojo.app.data.network.CaptchaChallenge
import com.ojo.app.data.network.WeiboHttpClient
import com.ojo.app.data.session.SessionStorage
import com.ojo.app.diagnostics.OjoAppLogger
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun CaptchaDialog(
    challenge: CaptchaChallenge,
    initialMobileCookies: String,
    onSolved: (mobileCookies: String?, desktopCookies: String?, xsrfToken: String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var progress by remember { mutableIntStateOf(0) }
    var resolvedOnce by remember { mutableStateOf(false) }

    fun harvestAndComplete() {
        if (resolvedOnce) return
        resolvedOnce = true
        val cm = CookieManager.getInstance()
        cm.flush()
        val mobile = cm.getCookie("https://m.weibo.cn")
        val desktop = cm.getCookie("https://weibo.com")
        val xsrf = mobile?.let { SessionStorage.extractCookieValue(it, "XSRF-TOKEN") }
        OjoAppLogger.i("Captcha", "滑块验证页收割最新 Cookie 完成，唤醒原请求")
        onSolved(mobile, desktop, xsrf)
    }

    DisposableEffect(challenge.captchaUrl) {
        onDispose {
            webViewRef?.let { wv ->
                runCatching {
                    wv.stopLoading()
                    wv.webChromeClient = null
                    wv.webViewClient = WebViewClient()
                    wv.loadUrl("about:blank")
                    wv.removeAllViews()
                    wv.destroy()
                }
            }
            webViewRef = null
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
        ),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .fillMaxHeight(0.78f),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                text = "微博安全验证",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = challenge.message.ifBlank { "完成滑块验证后将自动恢复原请求" },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "取消验证",
                            )
                        }
                    },
                    actions = {
                        TextButton(onClick = { harvestAndComplete() }) {
                            Text("已完成")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                    ),
                )

                if (progress in 1..99) {
                    LinearProgressIndicator(
                        progress = { progress / 100f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    )
                } else {
                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant,
                    )
                }

                AndroidView(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(bottom = 4.dp),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            val cm = CookieManager.getInstance()
                            cm.setAcceptCookie(true)
                            cm.setAcceptThirdPartyCookies(this, true)
                            if (initialMobileCookies.isNotBlank()) {
                                initialMobileCookies.split(";").forEach { pair ->
                                    val trimmed = pair.trim()
                                    if (trimmed.contains("=")) {
                                        cm.setCookie("https://m.weibo.cn", trimmed)
                                    }
                                }
                                cm.flush()
                            }

                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.useWideViewPort = true
                            settings.loadWithOverviewMode = true
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                            settings.userAgentString = WeiboHttpClient.MOBILE_USER_AGENT

                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    progress = newProgress
                                }
                            }

                            webViewClient = object : WebViewClient() {
                                override fun onPageStarted(
                                    view: WebView?,
                                    url: String?,
                                    favicon: Bitmap?,
                                ) {
                                    super.onPageStarted(view, url, favicon)
                                    view?.evaluateJavascript(WEIBO_VERIFY_BRIDGE_SHIM_JS, null)
                                }

                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                ): Boolean {
                                    val url = request?.url?.toString().orEmpty().trim()
                                    if (url.isBlank()) return true
                                    if (isWeiboCloseScheme(url)) {
                                        OjoAppLogger.i(
                                            "Captcha",
                                            "安全验证触发关闭协议 (${sanitizeSchemeForLog(url)})，自动收割 Cookie 并恢复请求",
                                        )
                                        harvestAndComplete()
                                        return true
                                    }
                                    if (isLoginWeiboAccountScheme(url)) {
                                        OjoAppLogger.d("Captcha", "拦截 loginWeiboAccount 协议以防验证页白屏")
                                        return true
                                    }
                                    val nestedHttpUrl = extractNestedHttpUrl(url)
                                    if (nestedHttpUrl != null) {
                                        view?.loadUrl(nestedHttpUrl)
                                        return true
                                    }
                                    return !(url.startsWith("http://", ignoreCase = true) ||
                                        url.startsWith("https://", ignoreCase = true))
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    super.onPageFinished(view, url)
                                    progress = 100
                                    view?.evaluateJavascript(WEIBO_VERIFY_BRIDGE_SHIM_JS, null)
                                    val current = url.orEmpty().trim().lowercase(Locale.ROOT)
                                    if (current.isBlank() || current == "about:blank") return
                                    val stillOnRiskPage = current.contains("captcha") ||
                                        current.contains("verify") ||
                                        current.contains("security") ||
                                        current.contains("geetest") ||
                                        current.contains("loginweiboaccount")
                                    val returnedToWeibo = current.contains("m.weibo.cn") ||
                                        current.contains("weibo.com")
                                    if (returnedToWeibo && !stillOnRiskPage) {
                                        harvestAndComplete()
                                    }
                                }
                            }

                            webViewRef = this
                            loadUrl(challenge.captchaUrl)
                        }
                    },
                )
            }
        }
    }
}

private fun isWeiboCloseScheme(rawUrl: String): Boolean {
    val trimmed = rawUrl.trim()
    val lower = trimmed.lowercase(Locale.ROOT)
    val isWeiboScheme = lower.startsWith("sinaweibo://") || lower.startsWith("weibo://")
    if (!isWeiboScheme) return false
    if (lower.startsWith("sinaweibo://browser/close") ||
        lower.startsWith("sinaweibo://close") ||
        lower.startsWith("sinaweibo://finish") ||
        lower.startsWith("weibo://browser/close") ||
        lower.startsWith("weibo://close") ||
        lower.startsWith("weibo://finish")
    ) {
        return true
    }
    val typeParam = runCatching { Uri.parse(trimmed).getQueryParameter("type") }.getOrNull()
    return typeParam.equals("close", ignoreCase = true)
}

private fun isLoginWeiboAccountScheme(rawUrl: String): Boolean {
    val lower = rawUrl.trim().lowercase(Locale.ROOT)
    val isWeiboScheme = lower.startsWith("sinaweibo://") || lower.startsWith("weibo://")
    return isWeiboScheme && lower.contains("loginweiboaccount")
}

private fun extractNestedHttpUrl(rawUrl: String): String? {
    val trimmed = rawUrl.trim()
    val lower = trimmed.lowercase(Locale.ROOT)
    if (!lower.startsWith("sinaweibo://") && !lower.startsWith("weibo://")) return null
    val uri = runCatching { Uri.parse(trimmed) }.getOrNull() ?: return null
    for (param in listOf("url", "href", "target")) {
        val candidate = uri.getQueryParameter(param)?.trim().orEmpty()
        if (candidate.startsWith("http://", ignoreCase = true) ||
            candidate.startsWith("https://", ignoreCase = true)
        ) {
            return candidate
        }
    }
    return null
}

private fun sanitizeSchemeForLog(rawUrl: String): String =
    OjoAppLogger.redact(rawUrl.trim().substringBefore('?').substringBefore('#').take(64))

/**
 * Lightweight JS bridge shim for Weibo risk-verification pages:
 * - Returns status 500 for `loginWeiboAccount` probes so pages never stall on a blank screen
 *   waiting for native client session sync.
 * - Routes `closeBrowser` / `close` / `closePlatformWebViewHandle` / `dismiss` to `weibo://browser/close`
 *   so [WebViewClient.shouldOverrideUrlLoading] harvests cookies and dismisses cleanly.
 */
private const val WEIBO_VERIFY_BRIDGE_SHIM_JS = """
(function() {
  if (window.__ojoCaptchaBridgeInstalled) return;
  window.__ojoCaptchaBridgeInstalled = true;
  var closeActions = {
    closeBrowser: true,
    close: true,
    closePlatformWebViewHandle: true,
    dismiss: true
  };
  var orig = window.WeiboJSBridge;
  var shimInvoke = function(action, params, callback) {
    var name = (typeof action === 'string') ? action : '';
    if (name === 'loginWeiboAccount') {
      if (typeof callback === 'function') {
        try { callback({ status: 500, result: false }, false); } catch (e) {}
      }
      return;
    }
    if (closeActions[name]) {
      if (typeof callback === 'function') {
        try { callback({ status: 100, result: true }, true); } catch (e) {}
      }
      try { window.location.href = 'weibo://browser/close'; } catch (e) {}
      return;
    }
    if (orig && typeof orig.invoke === 'function') {
      return orig.invoke.apply(orig, arguments);
    }
  };
  if (orig && typeof orig === 'object') {
    orig.invoke = shimInvoke;
  } else {
    window.WeiboJSBridge = { invoke: shimInvoke };
  }
})();
"""
