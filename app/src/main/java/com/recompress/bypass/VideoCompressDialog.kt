package com.recompress.bypass

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File

/**
 * Bottom Sheet cảnh báo khi người dùng chọn video >= 100 MB trong luồng Tối ưu video.
 * Gợi ý nén trước để tránh TikTok load lâu gây giảm tương tác.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LargeVideoCompressPromptDialog(
    videoMeta: VideoMetadata,
    strings: AppStringsData,
    onContinueWithoutCompress: () -> Unit,
    onSwitchToCompress: () -> Unit,
    onDismiss: () -> Unit
) {
    val appColors = LocalAppColors.current
    val haptic = LocalHapticFeedback.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = appColors.dialogSurface,
        scrimColor = Color.Black.copy(alpha = 0.65f),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = {
            BottomSheetDefaults.DragHandle(color = appColors.textMuted.copy(alpha = 0.35f))
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 22.dp)
                .padding(bottom = 24.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(appColors.warningSoft),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = null,
                        tint = appColors.warning,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = String.format(strings.largeVideoPromptTitle, videoMeta.sizeMb),
                        color = appColors.textPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.2).sp
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "${videoMeta.name} · ${videoMeta.resolution}",
                        color = appColors.textMuted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = strings.largeVideoPromptBody,
                color = appColors.textSecondary,
                fontSize = 13.5.sp,
                lineHeight = 20.sp
            )

            Spacer(modifier = Modifier.height(22.dp))

            Button(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onSwitchToCompress()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = appColors.primaryCtaBg,
                    contentColor = appColors.primaryCtaContent
                )
            ) {
                Icon(
                    imageVector = Icons.Default.Compress,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = strings.largeVideoCompressBtn,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            TextButton(
                onClick = onContinueWithoutCompress,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.textButtonColors(
                    containerColor = appColors.dialogSurfaceElevated,
                    contentColor = appColors.textSecondary
                )
            ) {
                Text(
                    text = strings.largeVideoSkipBtn,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

/**
 * Bottom Sheet Nén Video (3 cấp độ: Nén ít, Nén vừa, Nén nhiều).
 * - Chế độ Standalone (`autoOptimizeAfterCompress = false`): lưu video nén vào Gallery và giữ nguyên (không thêm vào Recent Projects).
 * - Chế độ Chained (`autoOptimizeAfterCompress = true`): nén ra file tạm, tự động chuyển sang Optimize, sau khi Optimize xong sẽ xóa file nén tạm.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoCompressDialog(
    initialVideoMeta: VideoMetadata? = null,
    autoOptimizeAfterCompress: Boolean = false,
    strings: AppStringsData,
    onDismiss: () -> Unit,
    onCompressedForOptimize: (VideoMetadata, File) -> Unit,
    onOptimizeSavedUri: (Uri) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val appColors = LocalAppColors.current
    val haptic = LocalHapticFeedback.current

    var selectedMeta by remember { mutableStateOf(initialVideoMeta) }
    var selectedLevel by remember { mutableStateOf(CompressionLevel.MEDIUM) }
    var isWorking by remember { mutableStateOf(false) }
    var isSavingGallery by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var activeJob by remember { mutableStateOf<Job?>(null) }

    var outcome by remember { mutableStateOf<CompressionOutcome?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var errorLogs by remember { mutableStateOf<List<String>>(emptyList()) }
    var isSendingDiscord by remember { mutableStateOf(false) }
    var discordSentSuccess by remember { mutableStateOf(false) }

    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { targetValue ->
            if (isWorking && targetValue == SheetValue.Hidden) false else true
        }
    )

    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                selectedMeta = extractVideoMetadata(context, uri)
                outcome = null
                errorMessage = null
                errorLogs = emptyList()
                discordSentSuccess = false
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = { if (!isWorking) onDismiss() },
        sheetState = sheetState,
        containerColor = appColors.dialogSurface,
        scrimColor = Color.Black.copy(alpha = 0.65f),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = {
            BottomSheetDefaults.DragHandle(color = appColors.textMuted.copy(alpha = 0.35f))
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp)
                .padding(bottom = 24.dp)
        ) {
            // Header
            Text(
                text = strings.compressDialogTitle,
                color = appColors.textPrimary,
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.3).sp
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = if (autoOptimizeAfterCompress) {
                    strings.compressDialogChainedSubtitle
                } else {
                    strings.compressDialogSubtitle
                },
                color = appColors.textMuted,
                fontSize = 12.5.sp,
                lineHeight = 17.sp
            )

            Spacer(modifier = Modifier.height(18.dp))

            // Video Picker / Preview Card (tonal surface, no heavy border)
            val meta = selectedMeta
            if (meta != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(appColors.dialogSurfaceElevated)
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(54.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.Black),
                        contentAlignment = Alignment.Center
                    ) {
                        if (meta.thumbnail != null) {
                            Image(
                                bitmap = meta.thumbnail.asImageBitmap(),
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Movie,
                                contentDescription = null,
                                tint = appColors.textMuted,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = meta.name,
                            color = appColors.textPrimary,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = "${meta.sizeMb} MB · ${meta.resolution} · ${meta.durationSec}s",
                            color = appColors.textSecondary,
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }

                    if (!isWorking && !autoOptimizeAfterCompress) {
                        TextButton(
                            onClick = { videoPicker.launch("video/*") },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = strings.compressChangeVideoBtn,
                                color = appColors.accentText,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(appColors.dialogSurfaceElevated)
                        .clickable { videoPicker.launch("video/*") }
                        .padding(horizontal = 16.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(appColors.accentSoft),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.VideoFile,
                            contentDescription = null,
                            tint = appColors.accent,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = strings.compressSelectVideoBtn,
                            color = appColors.textPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = strings.compressNoVideoSelected,
                            color = appColors.textMuted,
                            fontSize = 11.5.sp
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            // 3 Compression Levels
            Text(
                text = strings.compressLevelSectionTitle,
                color = appColors.textSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(10.dp))

            CompressionLevel.entries.forEach { level ->
                val isSelected = (selectedLevel == level)
                val title = when (level) {
                    CompressionLevel.LIGHT -> strings.compressLevelLightTitle
                    CompressionLevel.MEDIUM -> strings.compressLevelMediumTitle
                    CompressionLevel.HIGH -> strings.compressLevelHighTitle
                }
                val desc = when (level) {
                    CompressionLevel.LIGHT -> strings.compressLevelLightDesc
                    CompressionLevel.MEDIUM -> strings.compressLevelMediumDesc
                    CompressionLevel.HIGH -> strings.compressLevelHighDesc
                }
                val estimate = remember(
                    selectedMeta?.uri,
                    selectedMeta?.sizeBytes,
                    selectedMeta?.durationSec,
                    selectedMeta?.bitrateBps,
                    selectedMeta?.fps,
                    level
                ) {
                    selectedMeta?.let { m ->
                        VideoCompressor.estimateCompressedSize(
                            sourceSizeBytes = m.sizeBytes,
                            resolution = m.resolution,
                            durationSec = m.durationSec.toDoubleOrNull() ?: 0.0,
                            level = level,
                            probedVideoBitrateBps = m.bitrateBps,
                            probedFps = m.fps
                        )
                    }
                }

                val cardBg by animateColorAsState(
                    targetValue = if (isSelected) appColors.accentSoft else appColors.dialogSurfaceElevated,
                    animationSpec = tween(180),
                    label = "compressLevelBg"
                )
                val cardBorder by animateColorAsState(
                    targetValue = if (isSelected) appColors.accent.copy(alpha = 0.7f) else Color.Transparent,
                    animationSpec = tween(180),
                    label = "compressLevelBorder"
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(cardBg)
                        .border(width = 1.dp, color = cardBorder, shape = RoundedCornerShape(14.dp))
                        .clickable(enabled = !isWorking) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            selectedLevel = level
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = title,
                                color = if (isSelected) appColors.textPrimary else appColors.textPrimary.copy(alpha = 0.9f),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            if (level == CompressionLevel.MEDIUM) {
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = strings.compressLevelMediumBadge,
                                    color = appColors.success,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(appColors.successSoft)
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = desc,
                            color = appColors.textMuted,
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp
                        )
                    }

                    Spacer(modifier = Modifier.width(10.dp))

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (estimate != null) {
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = "≈ ${estimate.estimatedMb} MB",
                                    color = if (isSelected) appColors.accentText else appColors.textPrimary,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
                                )
                                Text(
                                    text = "-${estimate.savedPercent}%",
                                    color = appColors.success,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
                                )
                            }
                        }
                        if (isSelected) {
                            Spacer(modifier = Modifier.width(8.dp))
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = null,
                                tint = appColors.accent,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
            }

            // Active Progress Area
            if (isWorking) {
                Spacer(modifier = Modifier.height(6.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(appColors.dialogSurfaceElevated)
                        .padding(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isSavingGallery) strings.compressSavingLabel else strings.compressProgressLabel,
                            color = appColors.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "$progress%",
                            color = appColors.accentText,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    LinearProgressIndicator(
                        progress = { progress / 100f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(CircleShape),
                        color = appColors.accent,
                        trackColor = appColors.borderSubtle
                    )
                }
            }

            // Error Box
            if (!isWorking && errorMessage != null) {
                Spacer(modifier = Modifier.height(6.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(appColors.dangerSoft)
                        .padding(14.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Error,
                            contentDescription = null,
                            tint = appColors.danger,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = strings.compressFailedTitle,
                            color = appColors.danger,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = errorMessage!!,
                        color = appColors.textSecondary,
                        fontSize = 12.sp
                    )
                    if (errorLogs.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedButton(
                            onClick = {
                                if (!isSendingDiscord && !discordSentSuccess) {
                                    isSendingDiscord = true
                                    scope.launch {
                                        val sent = DiscordWebhookManager.sendErrorLog(
                                            context = context,
                                            videoName = selectedMeta?.name ?: "Video_Unknown",
                                            videoSizeMb = selectedMeta?.sizeMb ?: "N/A",
                                            resolution = selectedMeta?.resolution ?: "N/A",
                                            durationSec = selectedMeta?.durationSec ?: "N/A",
                                            errorSummary = errorMessage ?: "Compression Error",
                                            logs = errorLogs,
                                            operationTag = "Nén Video Media3 (${selectedLevel.id})"
                                        )
                                        isSendingDiscord = false
                                        discordSentSuccess = sent
                                        Toast.makeText(
                                            context,
                                            if (sent) strings.logToastDiscordSuccess else strings.logToastDiscordFail,
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(38.dp),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, if (discordSentSuccess) appColors.success else appColors.danger.copy(alpha = 0.6f))
                        ) {
                            Icon(
                                imageVector = if (discordSentSuccess) Icons.Default.Check else Icons.Default.CloudUpload,
                                contentDescription = null,
                                tint = if (discordSentSuccess) appColors.success else appColors.danger,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = when {
                                    isSendingDiscord -> strings.logSendingDiscord
                                    discordSentSuccess -> strings.logSentDiscord
                                    else -> strings.logSendDiscord
                                },
                                color = if (discordSentSuccess) appColors.success else appColors.danger,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            // Standalone Success Result Card
            val done = outcome
            if (!isWorking && done != null && !autoOptimizeAfterCompress) {
                Spacer(modifier = Modifier.height(6.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(appColors.successSoft)
                        .padding(14.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = null,
                            tint = appColors.success,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = strings.compressSuccessTitle,
                            color = appColors.success,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    val pctLabel = if (done.savedPercent >= 0) "-${done.savedPercent}%" else "+${-done.savedPercent}%"
                    Text(
                        text = "${selectedMeta?.sizeMb ?: "?"} MB → ${done.outputSizeMb} MB ($pctLabel)",
                        color = appColors.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = done.galleryPath ?: strings.compressSavedGalleryNote,
                        color = appColors.textSecondary,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            // Bottom Actions
            if (isWorking) {
                TextButton(
                    onClick = {
                        activeJob?.cancel()
                        activeJob = null
                        isWorking = false
                        isSavingGallery = false
                        progress = 0
                        Toast.makeText(context, strings.compressCancelledMsg, Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.textButtonColors(
                        containerColor = appColors.dangerSoft,
                        contentColor = appColors.danger
                    )
                ) {
                    Text(strings.compressCancelBtn, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                }
            } else if (done != null && !autoOptimizeAfterCompress) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (done.galleryUri != null) {
                        TextButton(
                            onClick = {
                                val playIntent = Intent(Intent.ACTION_VIEW).apply {
                                    setDataAndType(done.galleryUri, "video/mp4")
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                try {
                                    context.startActivity(playIntent)
                                } catch (_: Exception) {
                                    Toast.makeText(context, strings.noVideoPlayerFound, Toast.LENGTH_SHORT).show()
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.textButtonColors(
                                containerColor = appColors.dialogSurfaceElevated,
                                contentColor = appColors.textPrimary
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(strings.historyPlayVideo, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }

                        Button(
                            onClick = { onOptimizeSavedUri(done.galleryUri) },
                            modifier = Modifier
                                .weight(1.3f)
                                .fillMaxHeight(),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = appColors.primaryCtaBg,
                                contentColor = appColors.primaryCtaContent
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                        ) {
                            Text(
                                text = strings.compressOptimizeNowBtn,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    } else {
                        TextButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .fillMaxWidth()
                                .fillMaxHeight(),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.textButtonColors(
                                containerColor = appColors.dialogSurfaceElevated,
                                contentColor = appColors.textPrimary
                            )
                        ) {
                            Text(strings.close, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            } else {
                Button(
                    onClick = {
                        val targetMeta = selectedMeta ?: return@Button
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        isWorking = true
                        isSavingGallery = false
                        progress = 0
                        outcome = null
                        errorMessage = null
                        errorLogs = emptyList()
                        discordSentSuccess = false

                        activeJob = scope.launch {
                            val tempCompressed = File(
                                context.cacheDir,
                                "temp_compressed_${System.currentTimeMillis()}.mp4"
                            )
                            try {
                                val result = VideoCompressor.compressToFile(
                                    context = context,
                                    inputUri = targetMeta.uri,
                                    originalSizeBytes = targetMeta.sizeBytes,
                                    outputFile = tempCompressed,
                                    level = selectedLevel,
                                    onProgress = { pct -> progress = pct }
                                )

                                if (autoOptimizeAfterCompress) {
                                    isWorking = false
                                    onCompressedForOptimize(targetMeta, tempCompressed)
                                } else {
                                    isSavingGallery = true
                                    val (savedUri, savedPath) = VideoCompressor.saveCompressedToGallery(
                                        context = context,
                                        tempCompressedFile = tempCompressed,
                                        originalName = targetMeta.name,
                                        level = selectedLevel
                                    )
                                    if (tempCompressed.exists()) tempCompressed.delete()
                                    outcome = result.copy(
                                        galleryUri = savedUri,
                                        galleryPath = savedPath
                                    )
                                    isWorking = false
                                    isSavingGallery = false
                                }
                            } catch (_: CancellationException) {
                                if (tempCompressed.exists()) tempCompressed.delete()
                                isWorking = false
                                isSavingGallery = false
                            } catch (e: Throwable) {
                                if (tempCompressed.exists()) tempCompressed.delete()
                                val stackLines = e.stackTrace.take(8).map { "  at $it" }
                                errorMessage = e.message ?: e.javaClass.simpleName
                                errorLogs = listOf(
                                    "[COMPRESS_ERR] ${e.javaClass.name}: ${e.message}",
                                    "[META] file=${targetMeta.name}, size=${targetMeta.sizeMb}MB, res=${targetMeta.resolution}, level=${selectedLevel.id}"
                                ) + stackLines
                                isWorking = false
                                isSavingGallery = false
                            }
                        }
                    },
                    enabled = selectedMeta != null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = appColors.primaryCtaBg,
                        contentColor = appColors.primaryCtaContent,
                        disabledContainerColor = appColors.dialogSurfaceElevated,
                        disabledContentColor = appColors.textMuted
                    )
                ) {
                    Text(
                        text = if (autoOptimizeAfterCompress) {
                            strings.compressAndOptimizeBtn
                        } else {
                            strings.compressStartBtn
                        },
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}
