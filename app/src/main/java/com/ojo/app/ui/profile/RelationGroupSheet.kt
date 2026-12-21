package com.ojo.app.ui.profile

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ojo.app.data.discover.AssignableGroupItem
import com.ojo.app.data.discover.DiscoverRepository
import com.ojo.app.diagnostics.OjoAppLogger
import com.ojo.app.ui.components.OjoDangoWaveLoadingIndicator
import com.ojo.app.ui.components.OjoDialogTokens
import com.ojo.app.ui.components.OjoModalBottomSheet
import kotlinx.coroutines.launch

/**
 * Shared 3-section bottom sheet for managing a followed user's custom groups (and optional special follow).
 * Reused across both [RelationListScreen] and [UserProfileScreen].
 *
 * Strictly backed by Weibo V7 packet-captured APIs using `idstr` throughout:
 * - Load: `GET weibo.com/ajax/profile/getGroups` + `getGroupList` (+ `profile/info` `special_follow`)
 * - Save: `POST weibo.com/ajax/profile/setGroup` (`Uids`, `list_ids`, `origin_list_ids`)
 * - Create: `POST weibo.com/ajax/profile/createGroup` (`name`)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RelationGroupSheet(
    targetUid: String,
    targetName: String,
    repository: DiscoverRepository,
    onDismiss: () -> Unit,
    onSaved: (selectedListIds: Set<String>) -> Unit,
) {
    val scope = rememberCoroutineScope()

    var isLoading by remember(targetUid) { mutableStateOf(true) }
    var isSaving by remember(targetUid) { mutableStateOf(false) }
    var loadError by remember(targetUid) { mutableStateOf<String?>(null) }

    var customGroups by remember(targetUid) { mutableStateOf<List<AssignableGroupItem>>(emptyList()) }
    var specialGroup by remember(targetUid) { mutableStateOf<AssignableGroupItem?>(null) }
    var specialMemberCount by remember(targetUid) { mutableStateOf(0) }
    var originListIds by remember(targetUid) { mutableStateOf<Set<String>>(emptySet()) }
    var selectedListIds by remember(targetUid) { mutableStateOf<Set<String>>(emptySet()) }
    var initialSpecialFollowed by remember(targetUid) { mutableStateOf(false) }
    var draftSpecialFollowed by remember(targetUid) { mutableStateOf(false) }

    var errorMessage by remember(targetUid) { mutableStateOf<String?>(null) }
    var noticeMessage by remember(targetUid) { mutableStateOf<String?>(null) }

    var showCreateDialog by remember(targetUid) { mutableStateOf(false) }
    var newGroupNameInput by remember(targetUid) { mutableStateOf("") }
    var isCreatingGroup by remember(targetUid) { mutableStateOf(false) }
    var createGroupError by remember(targetUid) { mutableStateOf<String?>(null) }

    fun loadGroups() {
        isLoading = true
        loadError = null
        errorMessage = null
        scope.launch {
            repository.fetchAssignableGroups(targetUid)
                .onSuccess { snapshot ->
                    customGroups = snapshot.customGroups
                    specialGroup = snapshot.specialGroup
                    specialMemberCount = snapshot.specialMemberCount
                    originListIds = snapshot.originListIds
                    selectedListIds = snapshot.originListIds
                    initialSpecialFollowed = snapshot.isSpecialFollowed
                    draftSpecialFollowed = snapshot.isSpecialFollowed
                }
                .onFailure { err ->
                    val msg = err.message?.takeIf { it.isNotBlank() } ?: "加载关注分组失败，请重试"
                    loadError = msg
                    OjoAppLogger.w("Relation", "RelationGroupSheet 加载失败 uid=$targetUid: $msg")
                }
            isLoading = false
        }
    }

    LaunchedEffect(targetUid) {
        loadGroups()
    }

    val displayName = targetName.ifBlank { targetUid }

    OjoModalBottomSheet(
        onDismissRequest = {
            if (!isSaving && !isCreatingGroup) onDismiss()
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp),
        ) {
            // Section 1: Fixed header with title + "+ 新增分组"
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "设置 @$displayName 的关注分组",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp),
                )
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .clickable(enabled = !isSaving) {
                            newGroupNameInput = ""
                            createGroupError = null
                            showCreateDialog = true
                        },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "新增分组",
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = "新增分组",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "勾选或取消后点击「保存」生效；留空则仅保留在「全部关注」中。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(10.dp))

            // Section 2: Scrollable list bounded by maxHeight so footer buttons never clip off-screen
            when {
                isLoading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(128.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            OjoDangoWaveLoadingIndicator(compact = true)
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "正在读取已有分组…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                loadError != null && customGroups.isEmpty() -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = loadError.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        TextButton(onClick = ::loadGroups) {
                            Text("点击重试")
                        }
                    }
                }

                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        // Always render standalone "特别关注" row at top (aligned member count, blank if unknown)
                        item(key = "fixed_special_follow") {
                            GroupCheckboxRow(
                                title = specialGroup?.name?.ifBlank { "特别关注" } ?: "特别关注",
                                trailingHint = if (specialMemberCount > 0) "${specialMemberCount}人" else "",
                                checked = draftSpecialFollowed,
                                enabled = !isSaving,
                                highlight = true,
                                onToggle = { next ->
                                    errorMessage = null
                                    draftSpecialFollowed = next
                                },
                            )
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                thickness = 0.5.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                            )
                        }

                        if (customGroups.isEmpty()) {
                            item(key = "empty_custom_groups_hint") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 20.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = "暂无自定义分组，点击右上角「+ 新增分组」创建",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        } else {
                            items(
                                items = customGroups,
                                key = { "cg_${it.idstr}" },
                            ) { group ->
                                val checked = group.idstr in selectedListIds
                                GroupCheckboxRow(
                                    title = group.name,
                                    trailingHint = if (group.memberCount > 0) "${group.memberCount}人" else "",
                                    checked = checked,
                                    enabled = !isSaving,
                                    highlight = false,
                                    onToggle = { next ->
                                        errorMessage = null
                                        selectedListIds = if (next) {
                                            selectedListIds + group.idstr
                                        } else {
                                            selectedListIds - group.idstr
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }

            // Inline feedback banner inside sheet window (never obscured by ModalBottomSheet)
            val activeError = errorMessage
            val activeNotice = noticeMessage
            if (!activeError.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = activeError,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            } else if (!activeNotice.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = activeNotice,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }

            // Section 3: Fixed bottom action bar
            Spacer(modifier = Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    enabled = !isSaving,
                    onClick = onDismiss,
                ) {
                    Text("取消")
                }
                Spacer(modifier = Modifier.width(8.dp))
                Button(
                    enabled = !isSaving && !isLoading && (loadError == null || customGroups.isNotEmpty()),
                    shape = RoundedCornerShape(20.dp),
                    onClick = {
                        isSaving = true
                        errorMessage = null
                        val nextSelected = selectedListIds
                        val origin = originListIds
                        val specialChanged = if (draftSpecialFollowed != initialSpecialFollowed) {
                            draftSpecialFollowed
                        } else {
                            null
                        }
                        scope.launch {
                            repository.updateUserGroups(
                                targetUid = targetUid,
                                selectedListIds = nextSelected,
                                originListIds = origin,
                                specialFollowChanged = specialChanged,
                            ).onSuccess {
                                onSaved(nextSelected)
                            }.onFailure { err ->
                                errorMessage = err.message ?: "保存分组失败，请稍后重试"
                            }
                            isSaving = false
                        }
                    },
                ) {
                    Text(if (isSaving) "保存中…" else "保存")
                }
            }
        }
    }

    if (showCreateDialog) {
        val submitCreate: () -> Unit = {
            val cleanName = newGroupNameInput.trim()
            if (cleanName.isBlank()) {
                createGroupError = "请输入分组名称"
            } else if (!isCreatingGroup) {
                isCreatingGroup = true
                createGroupError = null
                scope.launch {
                    repository.createUserGroup(cleanName, refererUid = targetUid)
                        .onSuccess { created ->
                            customGroups = (listOf(created) + customGroups).distinctBy { it.idstr }
                            selectedListIds = selectedListIds + created.idstr
                            loadError = null
                            errorMessage = null
                            noticeMessage = "已创建「${created.name}」并自动勾选，点击「保存」生效"
                            showCreateDialog = false
                        }
                        .onFailure { err ->
                            createGroupError = err.message ?: "创建分组失败，请稍后重试"
                        }
                    isCreatingGroup = false
                }
            }
        }

        AlertDialog(
            onDismissRequest = { if (!isCreatingGroup) showCreateDialog = false },
            shape = OjoDialogTokens.DialogShape,
            tonalElevation = OjoDialogTokens.DialogTonalElevation,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            title = { Text("新建关注分组") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = newGroupNameInput,
                        onValueChange = {
                            newGroupNameInput = it
                            createGroupError = null
                        },
                        label = { Text("分组名称") },
                        placeholder = { Text("例如：科技资讯、摄影好友") },
                        singleLine = true,
                        enabled = !isCreatingGroup,
                        isError = !createGroupError.isNullOrBlank(),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { submitCreate() }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (!createGroupError.isNullOrBlank()) {
                        Text(
                            text = createGroupError.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !isCreatingGroup && newGroupNameInput.trim().isNotEmpty(),
                    onClick = submitCreate,
                ) {
                    Text(if (isCreatingGroup) "创建中…" else "创建")
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !isCreatingGroup,
                    onClick = { showCreateDialog = false },
                ) {
                    Text("取消")
                }
            },
        )
    }
}

@Composable
private fun GroupCheckboxRow(
    title: String,
    trailingHint: String,
    checked: Boolean,
    enabled: Boolean,
    highlight: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled) { onToggle(!checked) }
            .padding(vertical = 3.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onToggle,
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (highlight) FontWeight.Medium else FontWeight.Normal,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (trailingHint.isNotBlank()) {
            Text(
                text = trailingHint,
                fontSize = 11.5.sp,
                color = if (highlight) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
                },
                modifier = Modifier.padding(end = 8.dp),
            )
        }
    }
}
