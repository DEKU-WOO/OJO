package com.ojo.app.ui.web

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import com.ojo.app.data.feed.WeiboWebLinkHelper
import com.ojo.app.diagnostics.OjoAppLogger
import com.ojo.app.ui.components.OjoDialogTokens
import com.ojo.app.ui.components.ojoDropdownMenuBorder
import com.ojo.app.ui.components.rememberDisplayCornerRadius
import com.ojo.app.ui.theme.OjoMotion
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Floating 4-rounded-corner in-app browser popup with a bottom action bar.
 *
 * - Strictly avoids system status bar / punch-hole cutout & navigation gesture bar.
 * - Uses concentric physical screen corner radius across all four corners.
 * - Moves navigation controls to a compact bottom bar for one-handed ergonomics.
 * - Silently intercepts non-http(s) third-party App schemes to prevent ERR_UNKNOWN_URL_SCHEME.
 */
@Composable
fun InAppWebViewScreen(
    url: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val initialUrl = remember(url) { WeiboWebLinkHelper.resolveTargetUrl(url).ifBlank { url.trim() } }

    val scope = rememberCoroutineScope()
    var visible by remember { mutableStateOf(false) }
    var isClosing by remember { mutableStateOf(false) }
    var currentUrl by remember(initialUrl) { mutableStateOf(initialUrl) }
    var pageTitle by remember(initialUrl) { mutableStateOf("正在加载…") }
    var loadProgress by remember(initialUrl) { mutableIntStateOf(0) }
    var canGoBack by remember { mutableStateOf(false) }
    var showMoreMenu by remember { mutableStateOf(false) }
    var toastMessage by remember { mutableStateOf<String?>(null) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    LaunchedEffect(Unit) {
        visible = true
    }

    LaunchedEffect(toastMessage) {
        if (toastMessage != null) {
            delay(1_800L)
            toastMessage = null
        }
    }

    val displayRadius = rememberDisplayCornerRadius()
    val cardRadius = (displayRadius - 10.dp).coerceAtLeast(24.dp)
    val cardShape = RoundedCornerShape(cardRadius)

    val hostLabel = remember(currentUrl) {
        runCatching { Uri.parse(currentUrl).host.orEmpty() }
            .getOrDefault("")
            .removePrefix("www.")
            .ifBlank { currentUrl }
    }

    val copyCurrentUrl: () -> Unit = {
        runCatching {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText("OJO 网页链接", currentUrl))
            toastMessage = "已复制链接"
        }.onFailure {
            toastMessage = "复制失败"
        }
    }

    val dismissAnimated: () -> Unit = {
        if (!isClosing) {
            isClosing = true
            visible = false
            scope.launch {
                delay(OjoMotion.SheetExitMs.toLong())
                onDismiss()
            }
        }
    }

    BackHandler(enabled = true) {
        val wv = webViewRef
        if (wv != null && wv.canGoBack()) {
            wv.goBack()
        } else {
            dismissAnimated()
        }
    }

    // Properly destroy WebView when leaving composition to prevent memory leaks
    DisposableEffect(Unit) {
        onDispose {
            runCatching {
                webViewRef?.apply {
                    stopLoading()
                    clearHistory()
                    removeAllViews()
                    destroy()
                }
            }
            webViewRef = null
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .zIndex(20f),
    ) {
        // Full-screen translucent dark backdrop (tap outside card to dismiss)
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(OjoMotion.sheetEnterFadeSpec()),
            exit = fadeOut(OjoMotion.sheetExitFadeSpec()),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.48f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = dismissAnimated,
                    ),
            )
        }

        // Concentric 4-rounded-corner floating dialog card
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(OjoMotion.sheetEnterFadeSpec()) +
                scaleIn(initialScale = 0.96f, animationSpec = OjoMotion.sheetEnterFloatSpec()) +
                slideInVertically(initialOffsetY = { it / 20 }, animationSpec = OjoMotion.sheetEnterIntOffsetSpec()),
            exit = fadeOut(OjoMotion.sheetExitFadeSpec()) +
                scaleOut(targetScale = 0.96f, animationSpec = OjoMotion.sheetExitFloatSpec()) +
                slideOutVertically(targetOffsetY = { it / 20 }, animationSpec = OjoMotion.sheetExitIntOffsetSpec()),
            modifier = Modifier.fillMaxSize(),
        ) {
            Surface(
                shape = cardShape,
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 12.dp,
                border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .imePadding()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(cardShape),
                ) {
                    // Upper pure WebView area (unobstructed by any top bar)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surface),
                    ) {
                        AndroidView(
                            factory = { ctx ->
                                createConfiguredWebView(
                                    context = ctx,
                                    initialUrl = initialUrl,
                                    onUrlChanged = { newUrl ->
                                        currentUrl = newUrl
                                    },
                                    onTitleChanged = { title ->
                                        if (title.isNotBlank()) pageTitle = title
                                    },
                                    onProgressChanged = { progress ->
                                        loadProgress = progress
                                    },
                                    onHistoryChanged = { backAvailable ->
                                        canGoBack = backAvailable
                                    },
                                ).also { webViewRef = it }
                            },
                            modifier = Modifier.fillMaxSize(),
                        )

                        // Lightweight floating feedback pill inside the popup
                        val activeToast = toastMessage
                        androidx.compose.animation.AnimatedVisibility(
                            visible = activeToast != null,
                            enter = fadeIn(OjoMotion.microEnterFadeSpec()),
                            exit = fadeOut(OjoMotion.microExitFadeSpec()),
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 14.dp),
                        ) {
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.92f),
                                shadowElevation = 4.dp,
                            ) {
                                Text(
                                    text = activeToast.orEmpty(),
                                    color = MaterialTheme.colorScheme.inverseOnSurface,
                                    fontSize = 12.5.sp,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                )
                            }
                        }
                    }

                    // Slim 2.dp progress bar at the junction between WebView and bottom bar
                    if (loadProgress in 0..99) {
                        LinearProgressIndicator(
                            progress = { (loadProgress / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.surfaceContainer,
                        )
                    }

                    // Bottom action bar (56.dp) for effortless one-handed control
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp)
                            .background(MaterialTheme.colorScheme.surfaceContainer)
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        IconButton(onClick = dismissAnimated) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "关闭网页",
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }

                        // Compact rounded title/host pill (tap to copy URL)
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable(onClick = copyCurrentUrl),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Text(
                                    text = pageTitle.ifBlank { hostLabel },
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = hostLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        // Open in external browser
                        IconButton(
                            onClick = { WeiboWebLinkHelper.openWebUrl(context, currentUrl) },
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.OpenInBrowser,
                                contentDescription = "在浏览器中打开",
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }

                        // More actions menu
                        Box {
                            IconButton(onClick = { showMoreMenu = true }) {
                                Icon(
                                    imageVector = Icons.Rounded.MoreVert,
                                    contentDescription = "更多选项",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                            DropdownMenu(
                                expanded = showMoreMenu,
                                onDismissRequest = { showMoreMenu = false },
                                shape = OjoDialogTokens.DropdownMenuShape,
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                tonalElevation = OjoDialogTokens.DropdownMenuTonalElevation,
                                shadowElevation = OjoDialogTokens.DropdownMenuShadowElevation,
                                border = ojoDropdownMenuBorder(),
                            ) {
                                DropdownMenuItem(
                                    text = { Text("刷新页面") },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.Refresh,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    },
                                    onClick = {
                                        showMoreMenu = false
                                        webViewRef?.reload()
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("网页后退") },
                                    enabled = canGoBack,
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.ArrowBack,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    },
                                    onClick = {
                                        showMoreMenu = false
                                        webViewRef?.takeIf { it.canGoBack() }?.goBack()
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("复制链接") },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.ContentCopy,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    },
                                    onClick = {
                                        showMoreMenu = false
                                        copyCurrentUrl()
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun createConfiguredWebView(
    context: Context,
    initialUrl: String,
    onUrlChanged: (String) -> Unit,
    onTitleChanged: (String) -> Unit,
    onProgressChanged: (Int) -> Unit,
    onHistoryChanged: (Boolean) -> Unit,
): WebView = WebView(context).apply {
    layoutParams = ViewGroup.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT,
    )
    settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        useWideViewPort = true
        loadWithOverviewMode = true
        setSupportZoom(true)
        builtInZoomControls = true
        displayZoomControls = false
        mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
    }
    webChromeClient = object : WebChromeClient() {
        override fun onReceivedTitle(view: WebView?, title: String?) {
            if (!title.isNullOrBlank()) {
                onTitleChanged(title)
            }
        }

        override fun onProgressChanged(view: WebView?, newProgress: Int) {
            onProgressChanged(newProgress.coerceIn(0, 100))
        }
    }
    webViewClient = object : WebViewClient() {
        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
            if (!url.isNullOrBlank()) onUrlChanged(url)
            onHistoryChanged(view?.canGoBack() == true)
        }

        override fun onPageFinished(view: WebView?, url: String?) {
            if (!url.isNullOrBlank()) onUrlChanged(url)
            onHistoryChanged(view?.canGoBack() == true)
        }

        override fun shouldOverrideUrlLoading(
            view: WebView?,
            request: WebResourceRequest?,
        ): Boolean {
            val targetUri = request?.url ?: return false
            val scheme = targetUri.scheme?.lowercase().orEmpty()
            // Silently block non-http(s) third-party app schemes to prevent ERR_UNKNOWN_URL_SCHEME
            if (scheme != "http" && scheme != "https") {
                OjoAppLogger.i("WebView", "已静默拦截第三方 scheme: $scheme")
                return true
            }
            return false
        }
    }
    if (initialUrl.isNotBlank()) {
        loadUrl(initialUrl)
    }
}
