package com.ojo.app.ui.components

import android.content.ClipData
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.NativeClipboard
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.ojo.app.data.ai.AiEngineMode
import com.ojo.app.data.ai.XiaoAiIconLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt

/**
 * Controller returned by [rememberOjoSelectionController] so the hosting screen can hide
 * the floating toolbar and clear selection immediately when a `LazyColumn` begins scrolling.
 */
class OjoSelectionController {
    internal var onHideToolbar: (() -> Unit)? = null
    internal var onClearFocus: (() -> Unit)? = null

    fun dismissAndClearSelection() {
        onHideToolbar?.invoke()
        onClearFocus?.invoke()
    }
}

@Composable
fun rememberOjoSelectionController(): OjoSelectionController =
    remember { OjoSelectionController() }

private data class SelectionMenuState(
    val rect: Rect,
    val onCopyRequested: (() -> Unit)?,
)

/**
 * Provides a HyperOS-hardened custom text selection toolbar (`问小爱 / 问 AI | 复制`)
 * and dual clipboard proxies (`LocalClipboard` + legacy `LocalClipboardManager`) so
 * tapping「问小爱 / 问 AI」NEVER pollutes the user's system clipboard.
 *
 * Important usage rule:
 * - Mount ONLY inside `PostDetailScreen` (and its floor-reply sheet).
 * - Wrap individual selectable body/comment texts with `SelectionContainer` inside this host;
 *   NEVER wrap the home feed `LazyColumn` with `SelectionContainer`.
 */
@Composable
fun OjoSelectionToolbarHost(
    controller: OjoSelectionController,
    pageScope: CoroutineScope,
    aiEnabled: Boolean,
    aiEngineMode: AiEngineMode,
    onAskAi: (selectedText: String) -> Unit,
    onCopiedHint: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val realClipboard = LocalClipboard.current
    @Suppress("DEPRECATION")
    val realLegacyClipboard = LocalClipboardManager.current

    var menuState by remember { mutableStateOf<SelectionMenuState?>(null) }
    var xiaoAiIcon by remember { mutableStateOf<ImageBitmap?>(null) }

    // Holds one-shot intercept callback when user taps「问小爱 / 问 AI」; null means normal Copy
    val pendingCapture = remember { AtomicReference<((String) -> Unit)?>(null) }

    LaunchedEffect(aiEnabled, aiEngineMode) {
        if (aiEnabled && aiEngineMode == AiEngineMode.SYSTEM_AI && xiaoAiIcon == null) {
            xiaoAiIcon = XiaoAiIconLoader.loadIcon(context)
        }
    }

    val customToolbar = remember {
        object : TextToolbar {
            override val status: TextToolbarStatus
                get() = if (menuState != null) TextToolbarStatus.Shown else TextToolbarStatus.Hidden

            override fun showMenu(
                rect: Rect,
                onCopyRequested: (() -> Unit)?,
                onPasteRequested: (() -> Unit)?,
                onCutRequested: (() -> Unit)?,
                onSelectAllRequested: (() -> Unit)?,
            ) {
                menuState = SelectionMenuState(
                    rect = rect,
                    onCopyRequested = onCopyRequested,
                )
            }

            override fun hide() {
                menuState = null
            }
        }
    }

    val proxyClipboard = remember(realClipboard, context) {
        object : Clipboard {
            override suspend fun getClipEntry(): ClipEntry? = realClipboard.getClipEntry()

            override suspend fun setClipEntry(clipEntry: ClipEntry?) {
                val intercept = pendingCapture.getAndSet(null)
                if (intercept != null) {
                    val extracted = extractTextFromClipData(clipEntry?.clipData, context)
                    intercept(extracted)
                    // Intentionally do NOT write to realClipboard to keep system clipboard clean
                    return
                }
                realClipboard.setClipEntry(clipEntry)
            }

            override val nativeClipboard: NativeClipboard
                get() = realClipboard.nativeClipboard
        }
    }

    @Suppress("DEPRECATION")
    val proxyLegacyClipboard = remember(realLegacyClipboard) {
        object : ClipboardManager {
            override fun setText(annotatedString: AnnotatedString) {
                val intercept = pendingCapture.getAndSet(null)
                if (intercept != null) {
                    intercept(annotatedString.text)
                    return
                }
                realLegacyClipboard.setText(annotatedString)
            }

            override fun getText(): AnnotatedString? = realLegacyClipboard.getText()

            override fun hasText(): Boolean = realLegacyClipboard.hasText()
        }
    }

    DisposableEffect(controller, focusManager) {
        controller.onHideToolbar = {
            menuState = null
            pendingCapture.set(null)
        }
        controller.onClearFocus = {
            runCatching { focusManager.clearFocus(force = true) }
        }
        onDispose {
            controller.onHideToolbar = null
            controller.onClearFocus = null
            pendingCapture.set(null)
            menuState = null
        }
    }

    val triggerAskFromSelection: (SelectionMenuState) -> Unit = { active ->
        val copyAction = active.onCopyRequested
        if (copyAction != null) {
            pendingCapture.set { captured ->
                menuState = null
                runCatching { focusManager.clearFocus(force = true) }
                val clean = captured.trim()
                if (clean.isNotEmpty()) {
                    pageScope.launch {
                        onAskAi(clean)
                    }
                }
            }
            copyAction.invoke()
            // Safety reset in case onCopyRequested did not emit a clip entry
            pageScope.launch {
                delay(280L)
                pendingCapture.getAndSet(null)
            }
        } else {
            menuState = null
        }
    }

    val triggerNormalCopy: (SelectionMenuState) -> Unit = { active ->
        pendingCapture.set(null)
        active.onCopyRequested?.invoke()
        menuState = null
        runCatching { focusManager.clearFocus(force = true) }
        onCopiedHint?.invoke()
    }

    CompositionLocalProvider(
        LocalTextToolbar provides customToolbar,
        LocalClipboard provides proxyClipboard,
        @Suppress("DEPRECATION")
        LocalClipboardManager provides proxyLegacyClipboard,
    ) {
        Box {
            content()

            val activeMenu = menuState
            if (activeMenu != null) {
                val gapPx = with(density) { 10.dp.roundToPx() }
                val edgeMarginPx = with(density) { 12.dp.roundToPx() }
                val statusBarTopPx = WindowInsets.statusBars.getTop(density) +
                    with(density) { 8.dp.roundToPx() }

                val positionProvider = remember(activeMenu.rect, gapPx, edgeMarginPx, statusBarTopPx) {
                    object : PopupPositionProvider {
                        override fun calculatePosition(
                            anchorBounds: IntRect,
                            windowSize: IntSize,
                            layoutDirection: LayoutDirection,
                            popupContentSize: IntSize,
                        ): IntOffset {
                            val centerX = ((activeMenu.rect.left + activeMenu.rect.right) / 2f).roundToInt()
                            val maxX = (windowSize.width - popupContentSize.width - edgeMarginPx)
                                .coerceAtLeast(edgeMarginPx)
                            val x = (centerX - popupContentSize.width / 2).coerceIn(edgeMarginPx, maxX)

                            val aboveY = activeMenu.rect.top.roundToInt() - popupContentSize.height - gapPx
                            val belowY = activeMenu.rect.bottom.roundToInt() + gapPx
                            val maxY = (windowSize.height - popupContentSize.height - edgeMarginPx)
                                .coerceAtLeast(statusBarTopPx)
                            val y = if (aboveY >= statusBarTopPx) {
                                aboveY
                            } else {
                                belowY.coerceIn(statusBarTopPx, maxY)
                            }
                            return IntOffset(x, y)
                        }
                    }
                }

                Popup(
                    popupPositionProvider = positionProvider,
                    properties = PopupProperties(
                        focusable = false,
                        dismissOnBackPress = false,
                        dismissOnClickOutside = false,
                    ),
                ) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shadowElevation = 6.dp,
                        border = BorderStroke(
                            width = 0.75.dp,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.28f),
                        ),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (aiEnabled) {
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .clickable { triggerAskFromSelection(activeMenu) }
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    if (aiEngineMode == AiEngineMode.SYSTEM_AI && xiaoAiIcon != null) {
                                        Image(
                                            bitmap = xiaoAiIcon!!,
                                            contentDescription = "问小爱",
                                            contentScale = ContentScale.Fit,
                                            colorFilter = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    } else {
                                        OjoDangoAiIcon(
                                            onClick = { triggerAskFromSelection(activeMenu) },
                                            iconSize = 17.dp,
                                            touchTargetSize = 18.dp,
                                        )
                                    }
                                    Text(
                                        text = if (aiEngineMode == AiEngineMode.SYSTEM_AI) "问小爱" else "问 AI",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }

                                Box(
                                    modifier = Modifier
                                        .width(0.75.dp)
                                        .height(16.dp)
                                        .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.25f)),
                                )
                            }

                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable { triggerNormalCopy(activeMenu) }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "复制",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun extractTextFromClipData(
    clipData: ClipData?,
    context: android.content.Context,
): String {
    if (clipData == null || clipData.itemCount <= 0) return ""
    return buildString {
        for (i in 0 until clipData.itemCount) {
            val part = runCatching { clipData.getItemAt(i)?.coerceToText(context)?.toString() }
                .getOrNull()
                .orEmpty()
            if (part.isNotEmpty()) {
                if (isNotEmpty()) append('\n')
                append(part)
            }
        }
    }
}
