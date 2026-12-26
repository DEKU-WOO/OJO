package com.ojo.app.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import com.ojo.app.ui.theme.OjoMotion
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.FilterAlt
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.ojo.app.BuildConfig
import com.ojo.app.data.discover.RelationType
import com.ojo.app.data.session.UserProfile
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs

private const val DRAWER_OPEN_WIDTH_FRACTION = 0.83f
private const val DRAWER_MIN_SCALE = 0.95f

@Stable
class OjoParallaxDrawerState(initialProgress: Float = 0f) {
    private val progressAnimatable = Animatable(initialProgress.coerceIn(0f, 1f))

    val progress: Float
        get() = progressAnimatable.value

    val isOpen: Boolean
        get() = progress > 0.01f

    suspend fun open(velocityX: Float = 0f) {
        val remaining = (1f - progress).coerceIn(0f, 1f)
        val durationMs = OjoMotion.gestureSettleDurationMs(
            distanceFraction = remaining,
            velocityPxPerSec = velocityX,
        ).coerceAtLeast(OjoMotion.GestureSettleMinMs)
        progressAnimatable.animateTo(
            targetValue = 1f,
            animationSpec = tween(
                durationMillis = durationMs,
                easing = OjoMotion.EnterEasing,
            ),
        )
    }

    suspend fun close(velocityX: Float = 0f) {
        val remaining = progress.coerceIn(0f, 1f)
        val durationMs = OjoMotion.gestureSettleDurationMs(
            distanceFraction = remaining,
            velocityPxPerSec = velocityX,
        ).coerceAtLeast(OjoMotion.GestureSettleMinMs)
        progressAnimatable.animateTo(
            targetValue = 0f,
            animationSpec = tween(
                durationMillis = durationMs,
                easing = OjoMotion.ExitEasing,
            ),
        )
    }

    suspend fun snapTo(target: Float) {
        progressAnimatable.snapTo(target.coerceIn(0f, 1f))
    }

    suspend fun settle(velocityX: Float) {
        when {
            velocityX > 420f -> open(velocityX)
            velocityX < -420f -> close(velocityX)
            progress >= 0.35f -> open(velocityX)
            else -> close(velocityX)
        }
    }
}

@Composable
fun rememberOjoParallaxDrawerState(): OjoParallaxDrawerState = remember {
    OjoParallaxDrawerState(0f)
}

/**
 * Isolates horizontal overscroll from propagating to parent HorizontalPager / parallax drawer,
 * while leaving vertical scroll gestures 100% untouched for parent LazyColumn.
 */
@Composable
fun Modifier.isolateHorizontalScroll(): Modifier {
    val connection = remember {
        object : NestedScrollConnection {
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset = Offset(x = available.x, y = 0f)

            override suspend fun onPostFling(
                consumed: Velocity,
                available: Velocity,
            ): Velocity = Velocity(x = available.x, y = 0f)
        }
    }
    return this.nestedScroll(connection)
}

/**
 * Dual-layer parallax push drawer:
 * - Bottom layer: fixed full-screen menu that smoothly scales from 95% -> 100% with gentle alpha reveal.
 * - Top layer: main screen translates horizontally to ~83% width, leaving ~17% exposed edge on the right
 *   with hardware-aligned dynamic display corner radius and subtle elevation shadow.
 * - Gesture routing:
 *   1) When nested inside/above a HorizontalPager, right-swipe handoff occurs ONLY when [canOpenBySwipe]
 *      is true (settled at page == 0) via NestedScrollConnection without breaking child horizontal galleries.
 *   2) Non-scrollable areas (e.g. top bar) and close-drag on the exposed right edge still run on Main pass
 *      and immediately yield on vertical intent so upward feed scrolling has zero touchSlop delay.
 */
@Composable
fun OjoParallaxDrawerLayout(
    drawerState: OjoParallaxDrawerState,
    gesturesEnabled: Boolean = true,
    canOpenBySwipe: Boolean = true,
    drawerContent: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val displayCornerRadius = rememberDisplayCornerRadius()
    val cornerShape = remember(displayCornerRadius) {
        RoundedCornerShape(displayCornerRadius)
    }
    val maxShadowPx = remember(density) { with(density) { 18.dp.toPx() } }

    var containerWidthPx by remember { mutableFloatStateOf(0f) }
    val maxOffsetPx = containerWidthPx * DRAWER_OPEN_WIDTH_FRACTION

    val latestGesturesEnabled by rememberUpdatedState(gesturesEnabled)
    val latestCanOpenBySwipe by rememberUpdatedState(canOpenBySwipe)

    var nestedGestureEvaluated by remember { mutableStateOf(false) }
    var nestedGestureEligible by remember { mutableStateOf(false) }
    var nestedDownEligible by remember { mutableStateOf(false) }
    var isNestedDrawerDragging by remember { mutableStateOf(false) }

    val drawerNestedScrollConnection = remember(maxOffsetPx, drawerState) {
        object : NestedScrollConnection {
            private fun resetNestedState() {
                nestedGestureEvaluated = false
                nestedGestureEligible = false
                isNestedDrawerDragging = false
            }

            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (!latestGesturesEnabled || maxOffsetPx <= 0f) return Offset.Zero
                if (source != NestedScrollSource.UserInput) return Offset.Zero

                if (isNestedDrawerDragging || drawerState.progress > 0.001f) {
                    if (available.x != 0f) {
                        val nextProgress = (drawerState.progress + available.x / maxOffsetPx).coerceIn(0f, 1f)
                        scope.launch { drawerState.snapTo(nextProgress) }
                        if (nextProgress <= 0.0001f && available.x < 0f) {
                            isNestedDrawerDragging = false
                        }
                        return Offset(x = available.x, y = 0f)
                    }
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (!latestGesturesEnabled || maxOffsetPx <= 0f) return Offset.Zero
                if (source != NestedScrollSource.UserInput) return Offset.Zero

                if (!nestedGestureEvaluated && (consumed.x != 0f || available.x != 0f)) {
                    nestedGestureEvaluated = true
                    nestedGestureEligible = nestedDownEligible &&
                        latestCanOpenBySwipe &&
                        consumed.x == 0f &&
                        available.x > 0f &&
                        drawerState.progress <= 0.5f
                }

                if (nestedGestureEligible && available.x > 0f) {
                    isNestedDrawerDragging = true
                    val nextProgress = (drawerState.progress + available.x / maxOffsetPx).coerceIn(0f, 1f)
                    scope.launch { drawerState.snapTo(nextProgress) }
                    return Offset(x = available.x, y = 0f)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                val shouldSettle = isNestedDrawerDragging || drawerState.progress > 0.001f
                resetNestedState()
                if (shouldSettle && latestGesturesEnabled) {
                    scope.launch { drawerState.settle(available.x) }
                    return Velocity(x = available.x, y = 0f)
                }
                return Velocity.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                resetNestedState()
                return Velocity.Zero
            }
        }
    }

    BackHandler(enabled = drawerState.isOpen) {
        scope.launch { drawerState.close() }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .onSizeChanged { size ->
                containerWidthPx = size.width.toFloat()
            }
            .pointerInput(gesturesEnabled, maxOffsetPx) {
                if (!gesturesEnabled) return@pointerInput
                val touchSlop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val pointerId = down.id
                    val wasOpen = drawerState.progress > 0.5f
                    val canOpenOnThisGesture = latestCanOpenBySwipe
                    var totalDx = 0f
                    var totalDy = 0f
                    var draggingDrawer = false
                    var startProgress = drawerState.progress
                    val velocityTracker = VelocityTracker()
                    velocityTracker.addPosition(down.uptimeMillis, down.position)

                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        val change = event.changes.firstOrNull { it.id == pointerId } ?: break

                        if (!change.pressed) {
                            if (draggingDrawer) {
                                val velocityX = velocityTracker.calculateVelocity().x
                                scope.launch { drawerState.settle(velocityX) }
                            }
                            break
                        }

                        if (!draggingDrawer && change.isConsumed) {
                            // Yield immediately to child scrollables (e.g., horizontal media LazyRow, HorizontalPager or LazyColumn)
                            break
                        }

                        val delta = change.positionChange()
                        if (!draggingDrawer) {
                            totalDx += delta.x
                            totalDy += delta.y

                            // Immediately abandon on vertical intent so upward/downward feed scroll has zero delay
                            if (abs(totalDy) > touchSlop * 0.55f && abs(totalDy) >= abs(totalDx)) {
                                break
                            }

                            val shouldStartOpenDrag = !wasOpen &&
                                canOpenOnThisGesture &&
                                totalDx > touchSlop &&
                                totalDx > abs(totalDy) * 1.35f
                            val shouldStartCloseDrag = wasOpen &&
                                totalDx < -touchSlop &&
                                abs(totalDx) > abs(totalDy) * 1.2f

                            if (shouldStartOpenDrag || shouldStartCloseDrag) {
                                draggingDrawer = true
                                startProgress = drawerState.progress
                                change.consume()
                                velocityTracker.addPosition(change.uptimeMillis, change.position)
                                if (maxOffsetPx > 0f) {
                                    val effectiveDx = if (totalDx > 0f) totalDx - touchSlop else totalDx + touchSlop
                                    val nextProgress = (startProgress + effectiveDx / maxOffsetPx).coerceIn(0f, 1f)
                                    scope.launch { drawerState.snapTo(nextProgress) }
                                }
                            }
                        } else {
                            change.consume()
                            velocityTracker.addPosition(change.uptimeMillis, change.position)
                            if (maxOffsetPx > 0f && delta.x != 0f) {
                                val nextProgress = (drawerState.progress + delta.x / maxOffsetPx).coerceIn(0f, 1f)
                                scope.launch { drawerState.snapTo(nextProgress) }
                            }
                        }
                    }
                }
            },
    ) {
        val progress = drawerState.progress
        val drawerEndPadding = remember(containerWidthPx, density) {
            if (containerWidthPx > 0f) {
                with(density) { (containerWidthPx * (1f - DRAWER_OPEN_WIDTH_FRACTION)).toDp() }
            } else {
                64.dp
            }
        }

        // Bottom fixed drawer layer with 95% -> 100% scale & gentle alpha reveal
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val p = drawerState.progress
                    val scale = DRAWER_MIN_SCALE + (1f - DRAWER_MIN_SCALE) * p
                    scaleX = scale
                    scaleY = scale
                    transformOrigin = TransformOrigin.Center
                    alpha = if (p <= 0.001f) 0f else (0.55f + 0.45f * p)
                }
                .padding(end = drawerEndPadding),
        ) {
            drawerContent()
        }

        // Top main screen layer translated right with dynamic display corner radius & soft shadow
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val p = drawerState.progress
                    translationX = maxOffsetPx * p
                    if (p > 0.001f) {
                        shape = cornerShape
                        clip = true
                        shadowElevation = maxShadowPx * p
                    } else {
                        clip = false
                        shadowElevation = 0f
                    }
                }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        nestedGestureEvaluated = false
                        nestedGestureEligible = false
                        nestedDownEligible = latestCanOpenBySwipe && drawerState.progress <= 0.5f
                        if (drawerState.progress <= 0.001f) {
                            isNestedDrawerDragging = false
                        }
                    }
                }
                .nestedScroll(drawerNestedScrollConnection),
        ) {
            content()

            // Exposed right-edge scrim: intercepts clicks to smoothly close drawer
            if (progress > 0.01f) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.08f * progress))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { scope.launch { drawerState.close() } },
                        ),
                )
            }
        }
    }
}

/**
 * Minimal X-style drawer menu:
 * Top profile summary -> Primary navigation items -> Bottom divider -> Fixed bottom-left Settings button.
 */
@Composable
fun OjoDrawerContent(
    userProfile: UserProfile,
    onMenuClick: (String) -> Unit,
    onOpenMyProfile: () -> Unit,
    onOpenMyRelations: (RelationType) -> Unit = {},
    onOpenInteractions: (initialTabIndex: Int) -> Unit,
    onSettingsClick: () -> Unit,
    onSignOutClick: () -> Unit,
) {
    var showSignOutConfirm by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxHeight()
            .fillMaxWidth()
            .stableStatusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(top = 16.dp, bottom = 12.dp),
        ) {
            // Top profile header backed by real SessionStorage UserProfile
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer)
                        .clickable(onClick = onOpenMyProfile),
                    contentAlignment = Alignment.Center,
                ) {
                    if (userProfile.avatarUrl.isNotBlank()) {
                        AsyncImage(
                            model = userProfile.avatarUrl,
                            contentDescription = userProfile.screenName,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Text(
                            text = userProfile.screenName.firstOrNull()?.toString() ?: "眼",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                Text(
                    text = userProfile.screenName.ifBlank { "微博用户" },
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = userProfile.description.ifBlank { "UID ${userProfile.uid}" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )

                Spacer(modifier = Modifier.height(12.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    ProfileStat(
                        count = formatCompactStat(userProfile.followingCount),
                        label = "关注",
                        onClick = { onOpenMyRelations(RelationType.FOLLOWING) },
                    )
                    ProfileStat(
                        count = formatCompactStat(userProfile.followersCount),
                        label = "粉丝",
                        onClick = { onOpenMyRelations(RelationType.FOLLOWERS) },
                    )
                    if (userProfile.statusesCount > 0L) {
                        ProfileStat(count = formatCompactStat(userProfile.statusesCount), label = "微博")
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 24.dp),
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
            )
            Spacer(modifier = Modifier.height(8.dp))

            // Core navigation entries aligned strictly with card action bar order (Comment -> Like -> Favorite)
            DrawerPrimaryItem(
                icon = Icons.Outlined.PersonOutline,
                title = "个人主页",
                onClick = onOpenMyProfile,
            )
            DrawerPrimaryItem(
                icon = Icons.Outlined.ChatBubbleOutline,
                title = "我的评论",
                onClick = { onOpenInteractions(0) },
            )
            DrawerPrimaryCustomItem(
                title = "我的点赞",
                onClick = { onOpenInteractions(1) },
            ) {
                OjoThumbUpIcon(
                    liked = false,
                    size = 21.dp,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    contentDescription = "我的点赞",
                )
            }
            DrawerPrimaryCustomItem(
                title = "我的收藏",
                onClick = { onOpenInteractions(2) },
            ) {
                OjoFavoriteStarIcon(
                    favorited = false,
                    size = 21.dp,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    contentDescription = "我的收藏",
                )
            }
            DrawerPrimaryItem(
                icon = Icons.Outlined.FilterAlt,
                title = "屏蔽词与降噪",
                onClick = { onMenuClick("请在微博右下角「更多 ⋮」添加屏蔽博主或关键词") },
            )
            DrawerPrimaryItem(
                icon = Icons.AutoMirrored.Outlined.Logout,
                title = "退出登录 / 切换账号",
                onClick = { showSignOutConfirm = true },
            )
        }

        // Bottom inset symmetric divider + fixed bottom-left Settings & bottom-right Version
        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 24.dp),
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant,
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 24.dp, top = 10.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom,
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(onClick = onSettingsClick)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Settings,
                    contentDescription = "设置",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(21.dp),
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = "设置",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }

            Text(
                text = BuildConfig.VERSION_NAME,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                modifier = Modifier.padding(bottom = 10.dp),
            )
        }
    }

    if (showSignOutConfirm) {
        AlertDialog(
            onDismissRequest = { showSignOutConfirm = false },
            shape = OjoDialogTokens.DialogShape,
            tonalElevation = OjoDialogTokens.DialogTonalElevation,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            title = { Text("退出当前账号？") },
            text = {
                Text(
                    text = "仅清除 Android Keystore 中的加密登录凭证，本地已缓存的微博时间线与阅读位置锚点将完整保留。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showSignOutConfirm = false
                        onSignOutClick()
                    },
                ) {
                    Text("安全退出")
                }
            },
            dismissButton = {
                TextButton(onClick = { showSignOutConfirm = false }) {
                    Text("取消")
                }
            },
        )
    }
}

private fun formatCompactStat(value: Long): String = when {
    value >= 100_000_000L -> String.format(Locale.US, "%.1f亿", value / 100_000_000.0)
    value >= 10_000L -> String.format(Locale.US, "%.1f万", value / 10_000.0)
    else -> value.toString()
}

@Composable
private fun ProfileStat(
    count: String,
    label: String,
    onClick: (() -> Unit)? = null,
) {
    Row(
        modifier = if (onClick != null) {
            Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onClick)
                .padding(horizontal = 2.dp, vertical = 2.dp)
        } else {
            Modifier
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = count,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun DrawerPrimaryItem(
    icon: ImageVector,
    title: String,
    onClick: () -> Unit,
) {
    DrawerPrimaryCustomItem(title = title, onClick = onClick) {
        Icon(
            imageVector = icon,
            contentDescription = title,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
private fun DrawerPrimaryCustomItem(
    title: String,
    onClick: () -> Unit,
    iconContent: @Composable () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        iconContent()
        Spacer(modifier = Modifier.width(18.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}
