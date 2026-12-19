package com.ojo.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.allowRgb565
import com.ojo.app.data.db.entity.PostEntity
import com.ojo.app.data.media.GeneratedLongImage
import com.ojo.app.data.media.LongImageShareGenerator
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LongImageShareSheet(
    post: PostEntity,
    okHttpClient: OkHttpClient,
    fetchFullText: suspend (String) -> Result<String>,
    onDismiss: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var isGenerating by remember(post.id) { mutableStateOf(true) }
    var isSaving by remember(post.id) { mutableStateOf(false) }
    var errorMessage by remember(post.id) { mutableStateOf<String?>(null) }
    var generatedImage by remember(post.id) { mutableStateOf<GeneratedLongImage?>(null) }

    LaunchedEffect(post.id) {
        isGenerating = true
        errorMessage = null
        LongImageShareGenerator.generate(
            context = context,
            post = post,
            okHttpClient = okHttpClient,
            fetchFullText = fetchFullText,
        ).onSuccess { result ->
            generatedImage = result
            isGenerating = false
            if (result.wasTruncated) {
                onMessage("图片较多，已按高清长图上限截取")
            }
        }.onFailure { t ->
            errorMessage = t.message ?: "生成长图失败，请稍后重试"
            isGenerating = false
        }
    }

    OjoModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
        ) {
            Text(
                text = "长图分享预览",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(12.dp))

            when {
                isGenerating -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(260.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerLow),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            OjoDangoWaveLoadingIndicator()
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = "正在本地离线渲染高清长图…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                errorMessage != null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(200.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerLow),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = errorMessage.orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                generatedImage != null -> {
                    val img = generatedImage!!
                    val ratio = (img.width.toFloat() / img.height.toFloat()).coerceAtLeast(0.05f)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 460.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerLow)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        AsyncImage(
                            model = remember(img.file, context) {
                                ImageRequest.Builder(context)
                                    .data(img.file)
                                    .allowRgb565(false)
                                    .build()
                            },
                            contentDescription = "长图预览",
                            contentScale = ContentScale.FillWidth,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(ratio),
                        )
                    }
                    if (img.wasTruncated) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "原博配图较多，已按 16000px 上限截取，底部二维码可扫码查看完整内容。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        OutlinedButton(
                            enabled = !isSaving,
                            onClick = {
                                isSaving = true
                                scope.launch {
                                    LongImageShareGenerator.saveToGalleryDownloads(context, img)
                                        .onSuccess { path ->
                                            onMessage("已保存至 $path")
                                        }
                                        .onFailure { t ->
                                            onMessage(t.message ?: "保存失败")
                                        }
                                    isSaving = false
                                }
                            },
                            shape = RoundedCornerShape(24.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Download,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (isSaving) "保存中…" else "保存到相册")
                        }
                        Button(
                            onClick = {
                                LongImageShareGenerator.launchSystemShare(context, img)
                                    .onFailure { t ->
                                        onMessage(t.message ?: "拉起分享面板失败")
                                    }
                            },
                            shape = RoundedCornerShape(24.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Share,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("分享长图")
                        }
                    }
                }
            }
        }
    }
}
