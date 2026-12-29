package com.ojo.app.ui.components

import android.content.ClipData
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuItem
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuKeys
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuSession
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuToolbarProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuDataProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuProvider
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
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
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
import kotlinx.coroutines.CompletableDeferred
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
    internal var isToolbarVisibleProvider: (() -> Boolean)? = null

    val hasActiveToolbar: Boolean
        get() = isToolbarVisibleProvider?.invoke() == true

    fun dismissToolbarOnly() {
        onHideToolbar?.invoke()
    }

    fun dismissAndClearSelection() {
        onHideToolbar?.invoke()
        onClearFocus?.invoke()
    }
}

@Composable
fun rememberOjoSelectionController(): OjoSelectionController =
    remember { OjoSelectionController() }

private data class LegacySelectionMenuState(
    val rect: Rect,
    val onCopyRequested: (() -> Unit)?,
)

private class ActiveContextMenuSession(
    val closeSignal: CompletableDeferred<Unit>,
    val dataProvider: TextContextMenuDataProvider,
) : TextContextMenuSession {
    override fun close() {
        closeSignal.complete(Unit)
    }
}

/**
 * Provides a HyperOS-hardened custom text selection toolbar (`问小爱 / 问 AI | 复制`)
 * for BOTH the new Compose Foundation `LocalTextContextMenuToolbarProvider` pipeline
 * (default in Compose BOM `2026.11.01`) AND legacy `LocalTextToolbar`, completely
 * blocking Android's system floating `ActionMode` (`复制 / 全选 / 朗读 / 问问 DeepSeek`).
 *
 * Also wraps dual clipboard proxies (`LocalClipboard` + legacy `LocalClipboardManager`)
 * so tapping「问小爱 / 问 AI」NEVER pollutes the user's system clipboard.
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

    var hostCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var activeContextSession by remember { mutableStateOf<ActiveContextMenuSession?>(null) }
    var legacyMenuState by remember { mutableStateOf<LegacySelectionMenuState?>(null) }
    var xiaoAiIcon by remember { mutableStateOf<ImageBitmap?>(null) }

    // Holds one-shot intercept callback when user taps「问小爱 / 问 AI」; null means normal Copy
    val pendingCapture = remember { AtomicReference<((String) -> Unit)?>(null) }

    LaunchedEffect(aiEnabled, aiEngineMode) {
        if (aiEnabled && aiEngineMode == AiEngineMode.SYSTEM_AI && xiaoAiIcon == null) {
            xiaoAiIcon = XiaoAiIconLoader.loadIcon(context)
        }
    }

    // New Compose Foundation 1.9+/1.10+ text context menu toolbar provider
    val customContextMenuProvider = remember {
        object : TextContextMenuProvider {
            override suspend fun showTextContextMenu(dataProvider: TextContextMenuDataProvider) {
                val session = ActiveContextMenuSession(
                    closeSignal = CompletableDeferred(),
                    dataProvider = dataProvider,
                )
                activeContextSession?.close()
                activeContextSession = session
                try {
                    session.closeSignal.await()
                } finally {
                    if (activeContextSession === session) {
                        activeContextSession = null
                    }
                }
            }
        }
    }

    // Legacy TextToolbar fallback (in case isNewContextMenuEnabled is toggled off externally)
    val customLegacyToolbar = remember {
        object : TextToolbar {
            override val status: TextToolbarStatus
                get() = if (legacyMenuState != null) TextToolbarStatus.Shown else TextToolbarStatus.Hidden

            override fun showMenu(
                rect: Rect,
                onCopyRequested: (() -> Unit)?,
                onPasteRequested: (() -> Unit)?,
                onCutRequested: (() -> Unit)?,
                onSelectAllRequested: (() -> Unit)?,
            ) {
                legacyMenuState = LegacySelectionMenuState(
                    rect = rect,
                    onCopyRequested = onCopyRequested,
                )
            }

            override fun hide() {
                legacyMenuState = null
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

    fun dismissMenus() {
        activeContextSession?.close()
        activeContextSession = null
        legacyMenuState = null
        pendingCapture.set(null)
    }

    DisposableEffect(controller, focusManager) {
        controller.onHideToolbar = { dismissMenus() }
        controller.onClearFocus = {
            runCatching { focusManager.clearFocus(force = true) }
        }
        controller.isToolbarVisibleProvider = {
            activeContextSession != null || legacyMenuState != null
        }
        onDispose {
            controller.onHideToolbar = null
            controller.onClearFocus = null
            controller.isToolbarVisibleProvider = null
            dismissMenus()
        }
    }

    val invokeAskFromAction: (triggerCopy: (() -> Unit)?, closeMenu: () -> Unit) -> Unit =
        { triggerCopy, closeMenu ->
            if (triggerCopy != null) {
                pendingCapture.set { captured ->
                    closeMenu()
                    runCatching { focusManager.clearFocus(force = true) }
                    val clean = captured.trim()
                    if (clean.isNotEmpty()) {
                        pageScope.launch {
                            onAskAi(clean)
                        }
                    }
                }
                triggerCopy.invoke()
                // Safety reset in case copy callback did not emit a clip entry
                pageScope.launch {
                    delay(280L)
                    pendingCapture.getAndSet(null)
                }
            } else {
                closeMenu()
            }
        }

    val invokeNormalCopy: (triggerCopy: (() -> Unit)?, closeMenu: () -> Unit) -> Unit =
        { triggerCopy, closeMenu ->
            pendingCapture.set(null)
            triggerCopy?.invoke()
            closeMenu()
            runCatching { focusManager.clearFocus(force = true) }
            onCopiedHint?.invoke()
        }

    CompositionLocalProvider(
        LocalTextContextMenuToolbarProvider provides customContextMenuProvider,
        LocalTextToolbar provides customLegacyToolbar,
        LocalClipboard provides proxyClipboard,
        @Suppress("DEPRECATION")
        LocalClipboardManager provides proxyLegacyClipboard,
    ) {
        Box(
            modifier = Modifier.onGloballyPositioned { coords ->
                hostCoordinates = coords
            },
        ) {
            content()

            // Resolve active selection rect (root/window coordinates) & copy action from whichever pipeline fired
            val ctxSession = activeContextSession
            val legMenu = legacyMenuState
            val resolvedPopupTarget: Triple<Rect, (() -> Unit)?, () -> Unit>? = when {
                ctxSession != null -> {
                    val coords = hostCoordinates
                    val rawBounds = if (coords != null && coords.isAttached) {
                        runCatching {
                            val localRect = ctxSession.dataProvider.contentBounds(coords)
                            val rootOrigin = coords.positionInRoot()
                            localRect.translate(rootOrigin.x, rootOrigin.y)
                        }.getOrNull()
                    } else {
                        null
                    }
                    val copyItem = runCatching {
                        ctxSession.dataProvider.data().components
                            .filterIsInstance<TextContextMenuItem>()
                            .firstOrNull { it.key == TextContextMenuKeys.CopyKey }
                    }.getOrNull()
                    val triggerCopy: (() -> Unit)? = copyItem?.let { item ->
                        { item.onClick(ctxSession) }
                    }
                    if (rawBounds != null && rawBounds != Rect.Zero) {
                        Triple(rawBounds, triggerCopy, { ctxSession.close() })
                    } else {
                        null
                    }
                }

                legMenu != null -> {
                    Triple(legMenu.rect, legMenu.onCopyRequested, { legacyMenuState = null })
                }

                else -> null
            }

            if (resolvedPopupTarget != null) {
                val (targetRect, triggerCopy, closeMenu) = resolvedPopupTarget
                val gapPx = with(density) { 10.dp.roundToPx() }
                val edgeMarginPx = with(density) { 12.dp.roundToPx() }
                val statusBarTopPx = WindowInsets.statusBars.getTop(density) +
                    with(density) { 8.dp.roundToPx() }

                val positionProvider = remember(targetRect, gapPx, edgeMarginPx, statusBarTopPx) {
                    object : PopupPositionProvider {
                        override fun calculatePosition(
                            anchorBounds: IntRect,
                            windowSize: IntSize,
                            layoutDirection: LayoutDirection,
                            popupContentSize: IntSize,
                        ): IntOffset {
                            val centerX = ((targetRect.left + targetRect.right) / 2f).roundToInt()
                            val maxX = (windowSize.width - popupContentSize.width - edgeMarginPx)
                                .coerceAtLeast(edgeMarginPx)
                            val x = (centerX - popupContentSize.width / 2).coerceIn(edgeMarginPx, maxX)

                            val aboveY = targetRect.top.roundToInt() - popupContentSize.height - gapPx
                            val belowY = targetRect.bottom.roundToInt() + gapPx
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
                                        .clickable { invokeAskFromAction(triggerCopy, closeMenu) }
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
                                            onClick = { invokeAskFromAction(triggerCopy, closeMenu) },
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
                                    .clickable { invokeNormalCopy(triggerCopy, closeMenu) }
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
    context: Context,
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
