package com.ojo.app.ui.login

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Message
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.ojo.app.data.network.WeiboHttpClient
import com.ojo.app.data.session.SessionStorage
import com.ojo.app.diagnostics.OjoAppLogger
import com.ojo.app.ui.components.OjoDangoWaveLoadingIndicator
import com.ojo.app.ui.components.OjoDialogTokens
import com.ojo.app.ui.components.OjoSnackbarHost
import kotlinx.coroutines.launch

private const val WEIBO_MOBILE_LOGIN_URL =
    "https://passport.weibo.cn/signin/login?entry=mweibo&r=https%3A%2F%2Fm.weibo.cn%2F"

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun LoginScreen(
    weiboHttpClient: WeiboHttpClient,
    sessionStorage: SessionStorage,
    expiredReason: String? = null,
) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var loadProgress by remember { mutableIntStateOf(0) }
    var isValidating by remember { mutableStateOf(false) }
    var showManualDialog by remember { mutableStateOf(false) }
    var manualCookieInput by remember { mutableStateOf("") }
    var manualDesktopCookieInput by remember { mutableStateOf("") }
    var lastValidatedSignature by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        OjoAppLogger.setCurrentRoute("login")
    }

    LaunchedEffect(expiredReason) {
        if (!expiredReason.isNullOrBlank()) {
            snackbarHostState.showSnackbar(expiredReason)
        }
    }

    // Release WebView memory immediately once LoginScreen leaves composition (after auth succeeds)
    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.let { wv ->
                runCatching {
                    wv.stopLoading()
                    wv.webChromeClient = null
                    wv.webViewClient = WebViewClient()
                    wv.loadUrl("about:blank")
                    wv.clearHistory()
                    wv.removeAllViews()
                    wv.destroy()
                }
            }
            webViewRef = null
            OjoAppLogger.i("Login", "登录 WebView 已销毁并释放内存")
        }
    }

    fun submitCookiesForValidation(
        mobileCookies: String,
        desktopCookies: String,
        source: String,
        showErrorSnackbar: Boolean = true,
    ) {
        if (isValidating) return
        val cleanMobile = SessionStorage.normalizeCookieHeader(mobileCookies)
        val cleanDesktop = SessionStorage.normalizeCookieHeader(desktopCookies)
        if (cleanMobile.isBlank()) {
            if (showErrorSnackbar) {
                scope.launch { snackbarHostState.showSnackbar("未检测到有效 Cookie，请完成登录或手动粘贴") }
            }
            return
        }

        val signature = "${cleanMobile.hashCode()}_${cleanDesktop.hashCode()}"
        if (source == "webview_auto" && signature == lastValidatedSignature) {
            return
        }
        lastValidatedSignature = signature

        isValidating = true
        scope.launch {
            OjoAppLogger.i("Login", "开始验证微博登录凭证 ($source, mobile=${cleanMobile.isNotBlank()}, desktop=${cleanDesktop.isNotBlank()})")
            val result = runCatching {
                weiboHttpClient.validateLogin(
                    rawMobileCookies = cleanMobile,
                    rawDesktopCookies = cleanDesktop,
                )
            }
            result.onSuccess { session ->
                sessionStorage.saveSession(session)
                OjoAppLogger.i("Login", "双域名 Cookie 验证通过，已切入主页 (uid=${session.userProfile.uid})")
            }.onFailure { throwable ->
                isValidating = false
                OjoAppLogger.w("Login", "登录凭证校验未通过 ($source): ${throwable.message}")
                if (showErrorSnackbar) {
                    snackbarHostState.showSnackbar(throwable.message ?: "登录校验失败，请重试")
                }
            }
        }
    }

    fun tryHarvestDualDomainCookies(currentUrl: String?) {
        if (isValidating) return
        val url = currentUrl.orEmpty()
        if (!url.contains("m.weibo.cn", ignoreCase = true) && !url.contains("weibo.com", ignoreCase = true)) {
            return
        }
        if (
            url.contains("passport.weibo", ignoreCase = true) ||
            url.contains("login.sina.com.cn", ignoreCase = true) ||
            url.contains("/signin/", ignoreCase = true)
        ) {
            return
        }
        val cookieManager = CookieManager.getInstance()
        cookieManager.flush()
        val mobileCookies = cookieManager.getCookie("https://m.weibo.cn").orEmpty()
        val desktopCookies = cookieManager.getCookie("https://weibo.com").orEmpty()
        val hasMobileSub = mobileCookies.contains("SUB=")
        val hasDesktopSub = desktopCookies.contains("SUB=")
        if (hasMobileSub || hasDesktopSub) {
            val effectiveMobile = if (hasMobileSub) mobileCookies else desktopCookies
            submitCookiesForValidation(
                mobileCookies = effectiveMobile,
                desktopCookies = desktopCookies,
                source = "webview_auto",
                showErrorSnackbar = false,
            )
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { OjoSnackbarHost(hostState = snackbarHostState) },
        topBar = {
            Column {
                CenterAlignedTopAppBar(
                    title = {
                        Text(
                            text = "登录大眼仔",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                    },
                    navigationIcon = {
                        IconButton(
                            onClick = {
                                lastValidatedSignature = ""
                                webViewRef?.reload()
                            },
                            enabled = !isValidating,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Refresh,
                                contentDescription = "刷新登录页",
                            )
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = { showManualDialog = true },
                            enabled = !isValidating,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Key,
                                contentDescription = "手动粘贴 Cookie",
                            )
                        }
                    },
                    colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                        titleContentColor = MaterialTheme.colorScheme.onSurface,
                        navigationIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        actionIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                )

                if (loadProgress in 1..99 || isValidating) {
                    if (isValidating) {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().height(2.5.dp),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        )
                    } else {
                        LinearProgressIndicator(
                            progress = { loadProgress / 100f },
                            modifier = Modifier.fillMaxWidth().height(2.5.dp),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(MaterialTheme.colorScheme.background),
            contentAlignment = Alignment.Center,
        ) {
            val isWideScreen = maxWidth >= 600.dp

            Surface(
                shape = RoundedCornerShape(if (isWideScreen) 20.dp else 0.dp),
                color = MaterialTheme.colorScheme.surface,
                border = if (isWideScreen) {
                    BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
                } else {
                    null
                },
                shadowElevation = if (isWideScreen) 2.dp else 0.dp,
                modifier = if (isWideScreen) {
                    Modifier
                        .padding(vertical = 16.dp)
                        .widthIn(max = 440.dp)
                        .fillMaxHeight()
                } else {
                    Modifier.fillMaxSize()
                },
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            val cm = CookieManager.getInstance()
                            cm.setAcceptCookie(true)
                            cm.setAcceptThirdPartyCookies(this, true)

                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.databaseEnabled = true
                            settings.javaScriptCanOpenWindowsAutomatically = true
                            settings.setSupportMultipleWindows(true)
                            settings.useWideViewPort = true
                            settings.loadWithOverviewMode = true
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                            settings.userAgentString = WeiboHttpClient.MOBILE_USER_AGENT

                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    loadProgress = newProgress
                                }

                                override fun onCreateWindow(
                                    view: WebView?,
                                    isDialog: Boolean,
                                    isUserGesture: Boolean,
                                    resultMsg: Message?,
                                ): Boolean {
                                    val hostView = view ?: return false
                                    val directHref = hostView.hitTestResult.extra
                                    if (!directHref.isNullOrBlank() &&
                                        (directHref.startsWith("http://") || directHref.startsWith("https://"))
                                    ) {
                                        hostView.loadUrl(directHref)
                                        return false
                                    }
                                    val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                                    val tempWebView = WebView(hostView.context).apply {
                                        settings.javaScriptEnabled = true
                                        webViewClient = object : WebViewClient() {
                                            override fun shouldOverrideUrlLoading(
                                                popupView: WebView?,
                                                request: WebResourceRequest?,
                                            ): Boolean {
                                                val popupUrl = request?.url?.toString().orEmpty()
                                                if (popupUrl.startsWith("http://") || popupUrl.startsWith("https://")) {
                                                    hostView.loadUrl(popupUrl)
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
                                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                    super.onPageStarted(view, url, favicon)
                                    tryHarvestDualDomainCookies(url)
                                }

                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                ): Boolean {
                                    val targetUrl = request?.url?.toString().orEmpty()
                                    val scheme = request?.url?.scheme?.lowercase().orEmpty()
                                    // Only block external app-launch schemes; allow all http/https including subframes & redirects
                                    if (scheme == "http" || scheme == "https") {
                                        if (request?.isForMainFrame != false) {
                                            tryHarvestDualDomainCookies(targetUrl)
                                        }
                                        return false
                                    }
                                    if (
                                        scheme == "sinaweibo" ||
                                        scheme == "intent" ||
                                        scheme == "market" ||
                                        scheme.isNotBlank()
                                    ) {
                                        OjoAppLogger.d("Login", "已拦截外部协议跳转: $scheme://")
                                        return true
                                    }
                                    return false
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    super.onPageFinished(view, url)
                                    loadProgress = 100
                                    tryHarvestDualDomainCookies(url)
                                }
                            }

                            webViewRef = this
                            loadUrl(WEIBO_MOBILE_LOGIN_URL)
                        }
                    },
                )
            }

            if (isValidating) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f),
                    tonalElevation = 4.dp,
                    modifier = Modifier.align(Alignment.Center),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        OjoDangoWaveLoadingIndicator(compact = true)
                        Text(
                            text = "正在校验微博登录态与令牌…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }

    if (showManualDialog) {
        AlertDialog(
            onDismissRequest = { if (!isValidating) showManualDialog = false },
            shape = OjoDialogTokens.DialogShape,
            tonalElevation = OjoDialogTokens.DialogTonalElevation,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            title = {
                Text(
                    text = "手动粘贴 Cookie 登录",
                    style = MaterialTheme.typography.titleMedium,
                )
            },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        text = "请输入包含 SUB= 的 m.weibo.cn Cookie 字符串，验证通过后将加密保存至 Android Keystore。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = manualCookieInput,
                        onValueChange = { manualCookieInput = it },
                        label = { Text("m.weibo.cn Cookie（必填）") },
                        placeholder = { Text("SUB=...; SUBP=...; XSRF-TOKEN=...") },
                        minLines = 3,
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = manualDesktopCookieInput,
                        onValueChange = { manualDesktopCookieInput = it },
                        label = { Text("weibo.com Cookie（可选，用于自定义分组）") },
                        placeholder = { Text("SUB=...; XSRF-TOKEN=...") },
                        minLines = 2,
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = manualCookieInput.isNotBlank() && !isValidating,
                    onClick = {
                        showManualDialog = false
                        submitCookiesForValidation(
                            mobileCookies = manualCookieInput,
                            desktopCookies = manualDesktopCookieInput,
                            source = "manual_paste",
                            showErrorSnackbar = true,
                        )
                    },
                ) {
                    Text("验证并登录")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showManualDialog = false },
                ) {
                    Text("取消")
                }
            },
        )
    }
}
