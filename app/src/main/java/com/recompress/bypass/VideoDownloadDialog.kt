package com.recompress.bypass

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.UUID

private enum class ConfigureDownloadTab {
    AUDIO,
    VIDEO,
    COMMANDS
}

private enum class StreamSelectionStyle {
    AUTO,
    CUSTOM
}

private enum class ActivePreferencePicker {
    NONE,
    VIDEO_QUALITY,
    VIDEO_CODEC,
    AUDIO_FORMAT,
    CONVERT_AUDIO,
    CLIP_AND_COOKIES
}

/**
 * Trình Tải Video Đa Nền Tảng Thế Hệ Mới (`yt-dlp` + `FFmpeg` + `Aria2c` 16x):
 * - Kiến trúc 1 ModalBottomSheet duy nhất (tuyệt đối không lồng 2 ModalBottomSheet hay 2 verticalScroll gây đứng app trên máy 32-bit).
 * - Tối giản gọn gàng theo chuẩn Seal:
 *   + Tab Audio đầy đủ: Định dạng ưu tiên (Default / OPUS / M4A) + Bitrate (Unlimited / 192K / 128K / 64K / 32K) + Convert (Unconverted / MP3 / M4A).
 *   + Tab Video gọn sạch: Chất lượng (Best / 2160p..360p / Lowest) + Codec (H.264 / Gốc) + Định dạng âm thanh.
 *   + Tùy chọn bổ sung: Aria2c 16x, Playlist, Phụ đề, Lưu ảnh bìa (Save thumbnail), Metadata, Cắt đoạn & Cookies.
 * - Hỗ trợ nhận thẳng link chia sẻ từ bất kỳ app nào (`initialSharedUrl`) và bật ngay màn hình Cấu hình trước khi tải.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoDownloadDialog(
    strings: AppStringsData,
    initialSharedUrl: String? = null,
    isOverlayMode: Boolean = false,
    onDismiss: () -> Unit,
    onOptimizeDownloadedUri: (Uri) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val appColors = LocalAppColors.current
    val currentLanguage = LocalAppLanguage.current
    val isVi = (currentLanguage == AppLanguage.VI)
    val haptic = LocalHapticFeedback.current

    val initialCleanUrl = remember(initialSharedUrl) {
        initialSharedUrl?.let { SocialVideoDownloader.extractFirstUrl(it) } ?: ""
    }

    var inputUrl by remember(initialCleanUrl) { mutableStateOf(initialCleanUrl) }
    var isPluginReady by remember { mutableStateOf(YtDlpPluginManager.isPluginInstalled(context)) }
    var isInstallingPlugin by remember { mutableStateOf(false) }
    var pluginInstallPct by remember { mutableIntStateOf(0) }
    var pluginInstallStage by remember { mutableStateOf("") }

    // Nếu mở từ Share Sheet của app khác & đã cài plugin -> vào thẳng màn hình Cấu hình trước khi tải
    var isConfigureStep by remember(initialCleanUrl) {
        mutableStateOf(initialCleanUrl.isNotBlank() && YtDlpPluginManager.isPluginInstalled(context))
    }
    var configTab by remember { mutableStateOf(ConfigureDownloadTab.VIDEO) }
    var selectionStyle by remember { mutableStateOf(StreamSelectionStyle.AUTO) }
    var videoQualityCap by remember { mutableStateOf(VideoQualityCap.BEST) }
    var activePicker by remember { mutableStateOf(ActivePreferencePicker.NONE) }

    var isResolving by remember { mutableStateOf(false) }
    var scanGeneration by remember { mutableIntStateOf(0) }
    var scanJob by remember { mutableStateOf<Job?>(null) }
    var scanProcessId by remember { mutableStateOf<String?>(null) }

    var isDownloading by remember { mutableStateOf(false) }
    var isUpdatingEngine by remember { mutableStateOf(false) }
    var ytdlpVersion by remember { mutableStateOf("...") }

    var downloadProgress by remember { mutableIntStateOf(0) }
    var downloadEtaSec by remember { mutableLongStateOf(0L) }
    var liveConsoleLine by remember { mutableStateOf("") }
    var downloadJob by remember { mutableStateOf<Job?>(null) }
    var downloadProcessId by remember { mutableStateOf<String?>(null) }

    var advOptions by remember { mutableStateOf(YtDlpAdvancedOptions()) }
    var resolvedMedia by remember { mutableStateOf<ResolvedSocialMedia?>(null) }
    var selectedStreamId by remember { mutableStateOf<String?>(null) }
    var downloadOutcome by remember { mutableStateOf<DownloadedVideoOutcome?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val isCriticalBusy = isDownloading || isInstallingPlugin
    val detectedAbi = remember { YtDlpPluginManager.detectDeviceAbi(context) }
    val estPluginMb = remember { YtDlpPluginManager.estimatedDownloadSizeMb(context) }

    // Hủy scan hoàn toàn bất đồng bộ trên IO thread -> không bao giờ treo Main thread trên máy 32-bit
    fun cancelActiveScanAsync() {
        scanGeneration += 1
        val pid = scanProcessId
        scanProcessId = null
        scanJob?.cancel()
        scanJob = null
        isResolving = false
        if (pid != null) {
            SocialVideoDownloader.cancelProcessAsync(pid)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            cancelActiveScanAsync()
        }
    }

    LaunchedEffect(isPluginReady) {
        ytdlpVersion = if (isPluginReady) {
            SocialVideoDownloader.getYtDlpVersion(context)
        } else {
            if (isVi) "Chưa cài plugin" else "Plugin required"
        }
    }

    val mainSheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { targetValue ->
            !(isCriticalBusy && targetValue == SheetValue.Hidden)
        }
    )

    fun openConfigureStepForUrl(rawText: String) {
        val extracted = SocialVideoDownloader.extractFirstUrl(rawText)
        if (extracted == null) {
            errorMessage = if (isVi) "Không tìm thấy đường dẫn hợp lệ trong văn bản." else "No valid HTTPS link found."
            return
        }
        if (!SocialVideoDownloader.isSafePublicHttpsUrl(extracted)) {
            errorMessage = if (isVi) "Chỉ hỗ trợ đường dẫn HTTPS công khai an toàn." else "Only safe public HTTPS links are supported."
            return
        }
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        inputUrl = extracted
        errorMessage = null
        downloadOutcome = null
        if (resolvedMedia?.sourceUrl != extracted) {
            cancelActiveScanAsync()
            resolvedMedia = null
            selectedStreamId = null
            selectionStyle = StreamSelectionStyle.AUTO
        }
        isConfigureStep = true
    }

    fun triggerCustomStreamScan() {
        if (inputUrl.isBlank() || isCriticalBusy) return
        cancelActiveScanAsync()
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        val myGen = scanGeneration
        isResolving = true
        errorMessage = null
        resolvedMedia = null
        selectedStreamId = null
        val procId = "info_${UUID.randomUUID()}"
        scanProcessId = procId

        scanJob = scope.launch {
            try {
                val res = SocialVideoDownloader.resolveMediaWithYtDlp(
                    context = context,
                    rawInput = inputUrl,
                    options = advOptions,
                    processId = procId
                )
                if (myGen != scanGeneration) return@launch
                isResolving = false
                scanProcessId = null
                res.onSuccess { media ->
                    resolvedMedia = media
                    val preferred = media.streams.firstOrNull { s ->
                        if (configTab == ConfigureDownloadTab.AUDIO) {
                            s.kind == YtDlpFormatKind.AUDIO_ONLY
                        } else {
                            s.kind != YtDlpFormatKind.AUDIO_ONLY
                        }
                    } ?: media.streams.firstOrNull()
                    selectedStreamId = preferred?.id
                }.onFailure { err ->
                    errorMessage = err.message ?: strings.downloadFailedTitle
                }
            } catch (_: CancellationException) {
                if (myGen == scanGeneration) {
                    isResolving = false
                    scanProcessId = null
                }
            }
        }
    }

    fun startConfiguredDownload() {
        if (isCriticalBusy || inputUrl.isBlank()) return
        // Nếu người dùng bấm Download ở Auto trong khi Custom scan cũ vẫn đang chạy nền -> hủy scan ngay!
        if (selectionStyle == StreamSelectionStyle.AUTO && isResolving) {
            cancelActiveScanAsync()
        }
        if (selectionStyle == StreamSelectionStyle.CUSTOM && isResolving) return

        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        isConfigureStep = false
        activePicker = ActivePreferencePicker.NONE
        isDownloading = true
        downloadProgress = 0
        downloadEtaSec = 0L
        liveConsoleLine = ""
        downloadOutcome = null
        errorMessage = null
        val dlProcId = "dl_${UUID.randomUUID()}"
        downloadProcessId = dlProcId

        val isAudioMode = (configTab == ConfigureDownloadTab.AUDIO)
        val chosenOption: DownloadStreamOption = when {
            configTab == ConfigureDownloadTab.COMMANDS -> {
                SocialVideoDownloader.buildQuickAutoPreset(
                    isAudioOnly = false,
                    videoQualityCap = VideoQualityCap.BEST,
                    preferredAudioFormat = advOptions.preferredAudioFormat,
                    audioQualityCap = advOptions.audioQualityCap,
                    audioConvertFormat = advOptions.audioConvertFormat,
                    preferH264 = advOptions.preferH264ForTikTok
                )
            }
            selectionStyle == StreamSelectionStyle.CUSTOM && resolvedMedia != null -> {
                resolvedMedia!!.streams.firstOrNull { it.id == selectedStreamId }
                    ?: SocialVideoDownloader.buildQuickAutoPreset(
                        isAudioOnly = isAudioMode,
                        videoQualityCap = videoQualityCap,
                        preferredAudioFormat = advOptions.preferredAudioFormat,
                        audioQualityCap = advOptions.audioQualityCap,
                        audioConvertFormat = advOptions.audioConvertFormat,
                        preferH264 = advOptions.preferH264ForTikTok
                    )
            }
            else -> {
                SocialVideoDownloader.buildQuickAutoPreset(
                    isAudioOnly = isAudioMode,
                    videoQualityCap = videoQualityCap,
                    preferredAudioFormat = advOptions.preferredAudioFormat,
                    audioQualityCap = advOptions.audioQualityCap,
                    audioConvertFormat = advOptions.audioConvertFormat,
                    preferH264 = advOptions.preferH264ForTikTok
                )
            }
        }

        val currentMedia = resolvedMedia
        downloadJob = scope.launch {
            try {
                val res = if (currentMedia != null && selectionStyle == StreamSelectionStyle.CUSTOM && configTab != ConfigureDownloadTab.COMMANDS) {
                    SocialVideoDownloader.executeYtDlpDownload(
                        context = context,
                        media = currentMedia,
                        selectedOption = chosenOption,
                        advOptions = advOptions,
                        processId = dlProcId,
                        onProgress = { pct, eta, line ->
                            downloadProgress = pct
                            downloadEtaSec = eta
                            liveConsoleLine = line
                        }
                    )
                } else {
                    SocialVideoDownloader.executeDirectUrlDownload(
                        context = context,
                        rawUrlInput = inputUrl,
                        selectedOption = chosenOption,
                        advOptions = advOptions,
                        processId = dlProcId,
                        onProgress = { pct, eta, line ->
                            downloadProgress = pct
                            downloadEtaSec = eta
                            liveConsoleLine = line
                        }
                    )
                }
                isDownloading = false
                downloadProcessId = null
                res.onSuccess { out ->
                    downloadOutcome = out
                }.onFailure { err ->
                    errorMessage = err.message ?: strings.downloadFailedTitle
                }
            } catch (_: CancellationException) {
                isDownloading = false
                downloadProcessId = null
            }
        }
    }

    // ================= 1 MODAL BOTTOM SHEET DUY NHẤT (SIÊU MƯỢT TRÊN CẢ 32-BIT & 64-BIT) =================
    ModalBottomSheet(
        onDismissRequest = {
            if (!isCriticalBusy) {
                cancelActiveScanAsync()
                onDismiss()
            }
        },
        sheetState = mainSheetState,
        containerColor = appColors.dialogSurface,
        scrimColor = Color.Black.copy(alpha = if (isOverlayMode) 0.56f else 0.72f),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = {
            BottomSheetDefaults.DragHandle(color = appColors.textMuted.copy(alpha = 0.38f))
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 22.dp)
        ) {
            if (!isPluginReady) {
                // ================= TRẠNG THÁI 0: CÀI ĐẶT PLUGIN ON-DEMAND =================
                PluginSetupSection(
                    isVi = isVi,
                    detectedAbi = detectedAbi,
                    estPluginMb = estPluginMb,
                    pendingSharedUrl = inputUrl.takeIf { it.isNotBlank() },
                    isInstallingPlugin = isInstallingPlugin,
                    pluginInstallPct = pluginInstallPct,
                    pluginInstallStage = pluginInstallStage,
                    errorMessage = errorMessage,
                    cancelLabel = strings.compressCancelBtn,
                    onCancelInstall = {
                        downloadJob?.cancel()
                        isInstallingPlugin = false
                    },
                    onStartInstall = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        errorMessage = null
                        isInstallingPlugin = true
                        pluginInstallPct = 1
                        pluginInstallStage = if (isVi) "Đang kết nối..." else "Connecting..."
                        downloadJob = scope.launch {
                            try {
                                val res = YtDlpPluginManager.downloadAndInstallPlugin(context) { pct, label ->
                                    pluginInstallPct = pct
                                    pluginInstallStage = label
                                }
                                isInstallingPlugin = false
                                res.onSuccess {
                                    isPluginReady = true
                                    if (inputUrl.isNotBlank()) {
                                        isConfigureStep = true
                                    }
                                }.onFailure { err ->
                                    errorMessage = err.message ?: "Plugin installation failed"
                                }
                            } catch (_: CancellationException) {
                                isInstallingPlugin = false
                            }
                        }
                    }
                )
            } else if (isConfigureStep) {
                // ================= TRẠNG THÁI 1: CẤU HÌNH TRƯỚC KHI TẢI (GỌN SẠCH PHONG CÁCH SEAL) =================
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .background(
                                Brush.linearGradient(
                                    colors = listOf(
                                        appColors.accent.copy(alpha = 0.24f),
                                        appColors.accentSoft
                                    )
                                )
                            )
                            .border(1.dp, appColors.accent.copy(alpha = 0.45f), RoundedCornerShape(13.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Tune,
                            contentDescription = null,
                            tint = appColors.accentText,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = if (isVi) "Cấu hình trước khi tải" else "Configure before download",
                        color = appColors.textPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.3).sp
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    // Thanh hiển thị link nhỏ gọn — chạm vào để sửa/đổi link
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(appColors.surfaceInput)
                            .border(1.dp, appColors.borderSubtle, RoundedCornerShape(10.dp))
                            .clickable {
                                cancelActiveScanAsync()
                                isConfigureStep = false
                            }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = inputUrl,
                            color = appColors.textSecondary,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.Default.Edit,
                            contentDescription = null,
                            tint = appColors.accentText,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // 1. Download type: Audio · Video · Commands
                ConfigSectionHeader(text = if (isVi) "Loại tải xuống" else "Download type")
                Spacer(modifier = Modifier.height(7.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(42.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(appColors.surfaceInput)
                        .border(1.dp, appColors.borderSubtle, RoundedCornerShape(13.dp))
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    val modeItems = listOf(
                        Triple(ConfigureDownloadTab.AUDIO, if (isVi) "Âm thanh" else "Audio", Icons.Default.MusicNote),
                        Triple(ConfigureDownloadTab.VIDEO, "Video", Icons.Default.Videocam),
                        Triple(ConfigureDownloadTab.COMMANDS, if (isVi) "Lệnh CLI" else "Commands", Icons.Default.Terminal)
                    )
                    modeItems.forEach { (tab, label, icon) ->
                        val active = (configTab == tab)
                        val bg by animateColorAsState(
                            targetValue = if (active) appColors.accentSoft else Color.Transparent,
                            animationSpec = tween(140),
                            label = "segBg"
                        )
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(10.dp))
                                .background(bg)
                                .then(
                                    if (active) Modifier.border(1.dp, appColors.accent.copy(alpha = 0.55f), RoundedCornerShape(10.dp))
                                    else Modifier
                                )
                                .clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    configTab = tab
                                    // Khi đổi tab trong Custom, tự khớp lại stream đang chọn theo tab
                                    if (selectionStyle == StreamSelectionStyle.CUSTOM && resolvedMedia != null) {
                                        val firstMatch = resolvedMedia!!.streams.firstOrNull { s ->
                                            if (tab == ConfigureDownloadTab.AUDIO) s.kind == YtDlpFormatKind.AUDIO_ONLY
                                            else s.kind != YtDlpFormatKind.AUDIO_ONLY
                                        }
                                        if (firstMatch != null) selectedStreamId = firstMatch.id
                                    }
                                },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = if (active) Icons.Default.Check else icon,
                                contentDescription = null,
                                tint = if (active) appColors.accentText else appColors.textMuted,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = label,
                                color = if (active) appColors.textPrimary else appColors.textSecondary,
                                fontSize = 12.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                if (configTab == ConfigureDownloadTab.COMMANDS) {
                    // Chế độ lệnh CLI nâng cao
                    ConfigSectionHeader(text = if (isVi) "Cờ lệnh yt-dlp tùy chỉnh" else "Custom yt-dlp arguments")
                    Spacer(modifier = Modifier.height(7.dp))
                    OutlinedTextField(
                        value = advOptions.customCommandArgs,
                        onValueChange = { advOptions = advOptions.copy(customCommandArgs = it) },
                        placeholder = {
                            Text(
                                text = "-f \"bv*+ba/b\" --remux-video mp4 --geo-bypass",
                                color = appColors.textMuted,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        },
                        maxLines = 3,
                        shape = RoundedCornerShape(13.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = appColors.surfaceInput,
                            unfocusedContainerColor = appColors.surfaceInput,
                            focusedBorderColor = appColors.accent,
                            unfocusedBorderColor = appColors.border,
                            focusedTextColor = appColors.textPrimary,
                            unfocusedTextColor = appColors.textPrimary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    // 2. Format selection: Auto vs Custom (An toàn tuyệt đối khi bấm qua lại liên tục!)
                    ConfigSectionHeader(text = if (isVi) "Chọn định dạng" else "Format selection")
                    Spacer(modifier = Modifier.height(7.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SelectableGlassChip(
                            label = if (isVi) "Tự động" else "Auto",
                            selected = selectionStyle == StreamSelectionStyle.AUTO,
                            icon = Icons.Default.Bolt,
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                // Hủy scan nền ngay lập tức trên IO thread để không bao giờ treo hay khóa nút Download
                                if (isResolving) {
                                    cancelActiveScanAsync()
                                }
                                selectionStyle = StreamSelectionStyle.AUTO
                                errorMessage = null
                            }
                        )
                        SelectableGlassChip(
                            label = if (isVi) "Tùy chọn luồng" else "Custom",
                            selected = selectionStyle == StreamSelectionStyle.CUSTOM,
                            icon = Icons.Default.HighQuality,
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                selectionStyle = StreamSelectionStyle.CUSTOM
                                if (resolvedMedia == null && !isResolving) {
                                    triggerCustomStreamScan()
                                }
                            }
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    if (selectionStyle == StreamSelectionStyle.AUTO) {
                        // 3A. Format preference — Đúng 1 hàng gọn đẹp, bấm vào mở mini-dialog chuyên sâu như Seal!
                        ConfigSectionHeader(text = if (isVi) "Tùy chọn chất lượng" else "Format preference")
                        Spacer(modifier = Modifier.height(8.dp))

                        if (configTab == ConfigureDownloadTab.VIDEO) {
                            val qualityChipLabel = if (videoQualityCap == VideoQualityCap.BEST) {
                                if (isVi) "Chất lượng · Cao nhất" else "Quality · Best"
                            } else {
                                videoQualityCap.shortLabel
                            }
                            val codecChipLabel = if (advOptions.preferredVideoCodec == PreferredVideoCodec.COMPATIBILITY_H264) {
                                "Codec"
                            } else {
                                "Codec · ${if (isVi) advOptions.preferredVideoCodec.shortLabelVi else advOptions.preferredVideoCodec.shortLabelEn}"
                            }
                            val audioFmtChipLabel = if (advOptions.preferredAudioFormat == PreferredAudioFormat.DEFAULT) {
                                if (isVi) "Âm thanh" else "Audio format"
                            } else {
                                "${if (isVi) "Âm thanh" else "Audio"}: ${advOptions.preferredAudioFormat.shortLabel}"
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                PreferenceActionChip(
                                    label = qualityChipLabel,
                                    icon = Icons.Default.HighQuality,
                                    highlighted = videoQualityCap != VideoQualityCap.BEST,
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        activePicker = ActivePreferencePicker.VIDEO_QUALITY
                                    }
                                )
                                PreferenceActionChip(
                                    label = codecChipLabel,
                                    icon = Icons.Default.Videocam,
                                    highlighted = advOptions.preferredVideoCodec != PreferredVideoCodec.COMPATIBILITY_H264,
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        activePicker = ActivePreferencePicker.VIDEO_CODEC
                                    }
                                )
                                PreferenceActionChip(
                                    label = audioFmtChipLabel,
                                    icon = Icons.Default.AudioFile,
                                    highlighted = advOptions.preferredAudioFormat != PreferredAudioFormat.DEFAULT,
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        activePicker = ActivePreferencePicker.AUDIO_FORMAT
                                    }
                                )
                            }
                        } else {
                            // TAB AUDIO ĐẦY ĐỦ TÙY CHỌN NHƯ SEAL:
                            // 1) Audio format (Preferred format: Default/OPUS/M4A + Audio quality: Unlimited/192K/128K/64K/32K)
                            // 2) Convert audio format (Unconverted / Convert to mp3 / Convert to m4a)
                            val audioFormatLabel = buildString {
                                if (advOptions.preferredAudioFormat == PreferredAudioFormat.DEFAULT &&
                                    advOptions.audioQualityCap == AudioQualityCap.UNLIMITED
                                ) {
                                    append(if (isVi) "Định dạng & Bitrate" else "Audio format")
                                } else {
                                    append(advOptions.preferredAudioFormat.shortLabel)
                                    append(" · ")
                                    append(advOptions.audioQualityCap.shortLabel)
                                }
                            }
                            val convertLabel = if (isVi) {
                                advOptions.audioConvertFormat.chipVi
                            } else {
                                advOptions.audioConvertFormat.chipEn
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                PreferenceActionChip(
                                    label = audioFormatLabel,
                                    icon = Icons.Default.AudioFile,
                                    highlighted = advOptions.preferredAudioFormat != PreferredAudioFormat.DEFAULT ||
                                            advOptions.audioQualityCap != AudioQualityCap.UNLIMITED,
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        activePicker = ActivePreferencePicker.AUDIO_FORMAT
                                    }
                                )
                                PreferenceActionChip(
                                    label = convertLabel,
                                    icon = Icons.Default.Sync,
                                    highlighted = advOptions.audioConvertFormat != AudioConvertFormat.UNCONVERTED,
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        activePicker = ActivePreferencePicker.CONVERT_AUDIO
                                    }
                                )
                            }
                        }
                    } else {
                        // 3B. Custom Streams (KHÔNG dùng nested verticalScroll để tránh đứng app 32-bit!)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ConfigSectionHeader(text = if (isVi) "Luồng khả dụng từ máy chủ" else "Available server streams")
                            if (!isResolving) {
                                Text(
                                    text = if (isVi) "Quét lại ↻" else "Rescan ↻",
                                    color = appColors.accentText,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.clickable { triggerCustomStreamScan() }
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))

                        if (isResolving) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(13.dp))
                                    .background(appColors.dialogSurfaceElevated)
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = appColors.accent
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = if (isVi) "Đang quét danh sách luồng..." else "Scanning available streams...",
                                    color = appColors.textPrimary,
                                    fontSize = 12.sp,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = if (isVi) "Dừng" else "Stop",
                                    color = appColors.danger,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable {
                                            cancelActiveScanAsync()
                                            selectionStyle = StreamSelectionStyle.AUTO
                                        }
                                        .padding(horizontal = 6.dp, vertical = 4.dp)
                                )
                            }
                        } else if (errorMessage != null) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(appColors.dangerSoft)
                                    .padding(11.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.Error, contentDescription = null, tint = appColors.danger, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = errorMessage!!,
                                    color = appColors.textSecondary,
                                    fontSize = 11.5.sp,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        } else if (resolvedMedia != null) {
                            val media = resolvedMedia!!
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(13.dp))
                                    .background(appColors.surfaceInput)
                                    .border(1.dp, appColors.borderSubtle, RoundedCornerShape(13.dp))
                                    .padding(9.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(9.dp))
                                        .background(Color.Black),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (media.thumbnailBitmap != null) {
                                        Image(
                                            bitmap = media.thumbnailBitmap.asImageBitmap(),
                                            contentDescription = null,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        Icon(Icons.Default.Movie, contentDescription = null, tint = appColors.textMuted, modifier = Modifier.size(18.dp))
                                    }
                                }
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = media.title,
                                        color = appColors.textPrimary,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${media.platform} · ${media.durationFormatted}",
                                        color = appColors.accentText,
                                        fontSize = 10.5.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            val visibleStreams = remember(media, configTab) {
                                val filtered = media.streams.filter { s ->
                                    if (configTab == ConfigureDownloadTab.AUDIO) {
                                        s.kind == YtDlpFormatKind.AUDIO_ONLY
                                    } else {
                                        s.kind != YtDlpFormatKind.AUDIO_ONLY
                                    }
                                }
                                filtered.ifEmpty { media.streams }
                            }

                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(13.dp))
                                    .background(appColors.surfaceInput)
                                    .border(1.dp, appColors.borderSubtle, RoundedCornerShape(13.dp))
                                    .padding(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                visibleStreams.forEach { stream ->
                                    val selected = (selectedStreamId == stream.id)
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(9.dp))
                                            .background(if (selected) appColors.accentSoft else Color.Transparent)
                                            .clickable {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                selectedStreamId = stream.id
                                            }
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = stream.qualityLabel,
                                                color = if (selected) appColors.accentText else appColors.textPrimary,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "${stream.resolution} · ${stream.codecSummary}",
                                                color = appColors.textMuted,
                                                fontSize = 10.5.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            if (stream.estimatedSizeLabel.isNotBlank()) {
                                                Text(
                                                    text = stream.estimatedSizeLabel,
                                                    color = appColors.textSecondary,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = FontFamily.Monospace
                                                )
                                            }
                                            if (selected) {
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Icon(Icons.Default.Check, contentDescription = null, tint = appColors.accent, modifier = Modifier.size(15.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // 4. Additional settings (1 dải chip ngang siêu gọn: Aria2c, Playlist, Phụ đề, Lưu ảnh bìa, Metadata, Cắt đoạn & Cookies)
                ConfigSectionHeader(text = if (isVi) "Cài đặt bổ sung" else "Additional settings")
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SelectableGlassChip(
                        label = "Aria2c 16x",
                        selected = advOptions.useAria2cTurbo,
                        icon = Icons.Default.Bolt,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            advOptions = advOptions.copy(useAria2cTurbo = !advOptions.useAria2cTurbo)
                        }
                    )
                    SelectableGlassChip(
                        label = if (isVi) "Tải playlist" else "Download playlist",
                        selected = advOptions.downloadPlaylist,
                        icon = Icons.AutoMirrored.Filled.PlaylistPlay,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            advOptions = advOptions.copy(downloadPlaylist = !advOptions.downloadPlaylist)
                        }
                    )
                    if (configTab != ConfigureDownloadTab.AUDIO) {
                        SelectableGlassChip(
                            label = if (isVi) "Tải phụ đề" else "Download subtitles",
                            selected = advOptions.embedSubtitles,
                            icon = Icons.Default.Subtitles,
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                advOptions = advOptions.copy(embedSubtitles = !advOptions.embedSubtitles)
                            }
                        )
                    }
                    SelectableGlassChip(
                        label = if (isVi) "Lưu ảnh bìa" else "Save thumbnail",
                        selected = advOptions.saveThumbnailToGallery,
                        icon = Icons.Default.Image,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            advOptions = advOptions.copy(saveThumbnailToGallery = !advOptions.saveThumbnailToGallery)
                        }
                    )
                    SelectableGlassChip(
                        label = if (isVi) "Nhúng Metadata" else "Embed metadata",
                        selected = advOptions.embedThumbnailAndMetadata,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            advOptions = advOptions.copy(embedThumbnailAndMetadata = !advOptions.embedThumbnailAndMetadata)
                        }
                    )
                    SelectableGlassChip(
                        label = if (isVi) "Cắt đoạn & Cookies" else "Clip & Cookies",
                        selected = advOptions.clipTimeRange.isNotBlank() || advOptions.rawCookiesTxt.isNotBlank(),
                        icon = Icons.Default.ContentCut,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            activePicker = ActivePreferencePicker.CLIP_AND_COOKIES
                        }
                    )
                }

                Spacer(modifier = Modifier.height(20.dp))

                // Hàng 2 nút đáy: Cancel & Download
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            cancelActiveScanAsync()
                            if (initialCleanUrl.isNotBlank()) {
                                onDismiss()
                            } else {
                                isConfigureStep = false
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = appColors.textSecondary),
                        border = BorderStroke(1.dp, appColors.border),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                    ) {
                        Text(
                            text = strings.compressCancelBtn,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    val canStartDownload = (selectionStyle == StreamSelectionStyle.AUTO) || !isResolving
                    Button(
                        onClick = { startConfiguredDownload() },
                        enabled = canStartDownload,
                        modifier = Modifier
                            .weight(1.35f)
                            .fillMaxHeight(),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = appColors.primaryCtaBg,
                            contentColor = appColors.primaryCtaContent
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                    ) {
                        Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isVi) "Tải xuống" else "Download",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            } else {
                // ================= TRẠNG THÁI 2: Ô DÁN LINK + TIẾN TRÌNH TẢI + HOÀN TẤT =================
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "yt-dlp Studio",
                                color = appColors.textPrimary,
                                fontSize = 19.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = (-0.3).sp
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(appColors.accentSoft)
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.Bolt, contentDescription = null, tint = appColors.accent, modifier = Modifier.size(12.dp))
                                Spacer(modifier = Modifier.width(2.dp))
                                Text(
                                    text = "Aria2c 16x",
                                    color = appColors.accentText,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = if (isVi) {
                                "1.800+ trang · 4K / 1080p / Audio · v$ytdlpVersion"
                            } else {
                                "1,800+ sites · 4K / 1080p / Audio · v$ytdlpVersion"
                            },
                            color = appColors.textMuted,
                            fontSize = 11.5.sp
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                if (!isUpdatingEngine && !isCriticalBusy) {
                                    isUpdatingEngine = true
                                    scope.launch {
                                        val upd = SocialVideoDownloader.updateYtDlpEngine(context, nightly = false)
                                        isUpdatingEngine = false
                                        ytdlpVersion = SocialVideoDownloader.getYtDlpVersion(context)
                                        upd.onSuccess { msg ->
                                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                        }.onFailure { e ->
                                            Toast.makeText(context, e.message ?: "Update failed", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                            },
                            enabled = !isCriticalBusy && !isUpdatingEngine,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, appColors.borderFocus),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier.height(34.dp)
                        ) {
                            if (isUpdatingEngine) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(13.dp),
                                    strokeWidth = 1.8.dp,
                                    color = appColors.accent
                                )
                            } else {
                                Icon(Icons.Default.Sync, contentDescription = null, tint = appColors.accentText, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = if (isVi) "Cập nhật" else "Update",
                                    color = appColors.textPrimary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }

                        IconButton(
                            onClick = {
                                if (!isCriticalBusy) {
                                    scope.launch {
                                        cancelActiveScanAsync()
                                        YtDlpPluginManager.uninstallPlugin(context)
                                        SocialVideoDownloader.resetInitializationState()
                                        resolvedMedia = null
                                        downloadOutcome = null
                                        isPluginReady = false
                                        val msg = if (isVi) "Đã gỡ gói Plugin yt-dlp!" else "Removed yt-dlp plugin!"
                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                    }
                                }
                            },
                            enabled = !isCriticalBusy,
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .border(1.dp, appColors.borderSubtle, RoundedCornerShape(10.dp))
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = if (isVi) "Gỡ plugin" else "Uninstall plugin",
                                tint = appColors.textMuted,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                OutlinedTextField(
                    value = inputUrl,
                    onValueChange = {
                        inputUrl = it
                        errorMessage = null
                    },
                    enabled = !isDownloading,
                    placeholder = {
                        Text(
                            text = if (isVi) "Dán link TikTok, YouTube, IG, FB, Douyin, X..."
                            else "Paste TikTok, YouTube, IG, FB, Douyin, X link...",
                            color = appColors.textMuted,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(15.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = appColors.surfaceInput,
                        unfocusedContainerColor = appColors.surfaceInput,
                        disabledContainerColor = appColors.surfaceInput.copy(alpha = 0.6f),
                        focusedBorderColor = appColors.accent,
                        unfocusedBorderColor = appColors.border,
                        focusedTextColor = appColors.textPrimary,
                        unfocusedTextColor = appColors.textPrimary,
                        cursorColor = appColors.accent
                    ),
                    trailingIcon = {
                        if (inputUrl.isNotBlank() && !isDownloading) {
                            IconButton(onClick = {
                                inputUrl = ""
                                resolvedMedia = null
                                downloadOutcome = null
                                errorMessage = null
                            }) {
                                Icon(Icons.Default.Close, contentDescription = strings.downloadClearBtn, tint = appColors.textMuted, modifier = Modifier.size(18.dp))
                            }
                        } else if (!isDownloading) {
                            TextButton(
                                onClick = {
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    val pasted = clipboard.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()
                                    if (!pasted.isNullOrBlank()) {
                                        inputUrl = pasted
                                        openConfigureStepForUrl(pasted)
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                            ) {
                                Icon(Icons.Default.ContentPaste, contentDescription = null, tint = appColors.accentText, modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(strings.downloadPasteBtn, color = appColors.accentText, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                if (isDownloading) {
                    Spacer(modifier = Modifier.height(14.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(appColors.dialogSurfaceElevated)
                            .border(1.dp, appColors.accent.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
                            .padding(15.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (advOptions.useAria2cTurbo) {
                                    if (isVi) "Đang tải siêu tốc (Aria2c 16x)..." else "Turbo downloading (Aria2c 16x)..."
                                } else {
                                    strings.downloadProgressLabel
                                },
                                color = appColors.textPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            val etaText = if (downloadEtaSec > 0) " · ${downloadEtaSec}s" else ""
                            Text(
                                text = "$downloadProgress%$etaText",
                                color = appColors.accentText,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        LinearProgressIndicator(
                            progress = { (downloadProgress / 100f).coerceIn(0.02f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(CircleShape),
                            color = appColors.accent,
                            trackColor = appColors.surfaceInput
                        )
                        if (liveConsoleLine.isNotBlank()) {
                            Spacer(modifier = Modifier.height(7.dp))
                            Text(
                                text = liveConsoleLine,
                                color = appColors.textMuted,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        TextButton(
                            onClick = {
                                val pid = downloadProcessId
                                downloadProcessId = null
                                downloadJob?.cancel()
                                downloadJob = null
                                isDownloading = false
                                SocialVideoDownloader.cancelProcessAsync(pid)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(40.dp),
                            shape = RoundedCornerShape(11.dp),
                            colors = ButtonDefaults.textButtonColors(
                                containerColor = appColors.dangerSoft,
                                contentColor = appColors.danger
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                        ) {
                            Text(strings.compressCancelBtn, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                        }
                    }
                }

                if (!isDownloading && errorMessage != null) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(appColors.dangerSoft)
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Error, contentDescription = null, tint = appColors.danger, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(strings.downloadFailedTitle, color = appColors.danger, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = errorMessage!!,
                                color = appColors.textSecondary,
                                fontSize = 11.5.sp,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                val done = downloadOutcome
                if (!isDownloading && done != null) {
                    Spacer(modifier = Modifier.height(14.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(appColors.successSoft)
                            .border(1.dp, appColors.success.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                            .padding(15.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Check, contentDescription = null, tint = appColors.success, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "${strings.downloadSuccessTitle} (${done.fileSizeMb} MB)",
                                color = appColors.success,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = done.galleryPath,
                            color = appColors.textSecondary,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (!done.savedThumbnailPath.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = "🖼 ${done.savedThumbnailPath}",
                                color = appColors.accentText,
                                fontSize = 10.5.sp,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            TextButton(
                                onClick = {
                                    val mime = if (done.isAudioOnly) "audio/*" else "video/*"
                                    val playIntent = Intent(Intent.ACTION_VIEW).apply {
                                        setDataAndType(done.galleryUri, mime)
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
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.textButtonColors(
                                    containerColor = appColors.dialogSurfaceElevated,
                                    contentColor = appColors.textPrimary
                                ),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = if (done.isAudioOnly) (if (isVi) "Nghe nhạc" else "Play") else strings.historyPlayVideo,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            if (!done.isAudioOnly) {
                                Button(
                                    onClick = { onOptimizeDownloadedUri(done.galleryUri) },
                                    modifier = Modifier
                                        .weight(1.35f)
                                        .fillMaxHeight(),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = appColors.primaryCtaBg,
                                        contentColor = appColors.primaryCtaContent
                                    ),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                                ) {
                                    Text(
                                        text = strings.downloadOptimizeNowBtn,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }

                if (!isDownloading) {
                    Spacer(modifier = Modifier.height(14.dp))
                    if (isOverlayMode && done != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = { openConfigureStepForUrl(inputUrl) },
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = appColors.textSecondary),
                                border = BorderStroke(1.dp, appColors.border),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                            ) {
                                Text(
                                    text = if (isVi) "Tải thêm" else "Download again",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Button(
                                onClick = onDismiss,
                                modifier = Modifier
                                    .weight(1.2f)
                                    .fillMaxHeight(),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = appColors.primaryCtaBg,
                                    contentColor = appColors.primaryCtaContent
                                ),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                            ) {
                                Text(
                                    text = if (isVi) "Xong · Quay lại" else "Done",
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    } else {
                        Button(
                            onClick = { openConfigureStepForUrl(inputUrl) },
                            enabled = inputUrl.isNotBlank(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = appColors.primaryCtaBg,
                                contentColor = appColors.primaryCtaContent,
                                disabledContainerColor = appColors.dialogSurfaceElevated,
                                disabledContentColor = appColors.textMuted
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                        ) {
                            Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (isVi) "Tùy chỉnh & Tải xuống" else "Configure & Download",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }
        }
    }

    // ================= CÁC MINI-DIALOG CHỌN THÔNG SỐ GỌN SẠCH (PHONG CÁCH SEAL) =================
    when (activePicker) {
        ActivePreferencePicker.VIDEO_QUALITY -> {
            VideoQualityPickerDialog(
                current = videoQualityCap,
                isVi = isVi,
                onDismiss = { activePicker = ActivePreferencePicker.NONE },
                onConfirm = { chosen ->
                    videoQualityCap = chosen
                    activePicker = ActivePreferencePicker.NONE
                }
            )
        }
        ActivePreferencePicker.VIDEO_CODEC -> {
            VideoCodecPickerDialog(
                current = advOptions.preferredVideoCodec,
                isVi = isVi,
                onDismiss = { activePicker = ActivePreferencePicker.NONE },
                onConfirm = { chosenCodec ->
                    advOptions = advOptions.copy(
                        preferredVideoCodec = chosenCodec,
                        preferH264ForTikTok = (chosenCodec == PreferredVideoCodec.COMPATIBILITY_H264)
                    )
                    activePicker = ActivePreferencePicker.NONE
                }
            )
        }
        ActivePreferencePicker.AUDIO_FORMAT -> {
            AudioFormatPickerDialog(
                currentFormat = advOptions.preferredAudioFormat,
                currentQuality = advOptions.audioQualityCap,
                isVi = isVi,
                onDismiss = { activePicker = ActivePreferencePicker.NONE },
                onConfirm = { fmt, qual ->
                    advOptions = advOptions.copy(
                        preferredAudioFormat = fmt,
                        audioQualityCap = qual
                    )
                    activePicker = ActivePreferencePicker.NONE
                }
            )
        }
        ActivePreferencePicker.CONVERT_AUDIO -> {
            ConvertAudioFormatDialog(
                current = advOptions.audioConvertFormat,
                isVi = isVi,
                onDismiss = { activePicker = ActivePreferencePicker.NONE },
                onConfirm = { convert ->
                    advOptions = advOptions.copy(audioConvertFormat = convert)
                    activePicker = ActivePreferencePicker.NONE
                }
            )
        }
        ActivePreferencePicker.CLIP_AND_COOKIES -> {
            ClipAndCookiesDialog(
                currentClip = advOptions.clipTimeRange,
                currentCookies = advOptions.rawCookiesTxt,
                isVi = isVi,
                onDismiss = { activePicker = ActivePreferencePicker.NONE },
                onConfirm = { clip, cookies ->
                    advOptions = advOptions.copy(
                        clipTimeRange = clip.trim(),
                        rawCookiesTxt = cookies
                    )
                    activePicker = ActivePreferencePicker.NONE
                }
            )
        }
        ActivePreferencePicker.NONE -> Unit
    }
}

@Composable
private fun PluginSetupSection(
    isVi: Boolean,
    detectedAbi: String,
    estPluginMb: Int,
    pendingSharedUrl: String?,
    isInstallingPlugin: Boolean,
    pluginInstallPct: Int,
    pluginInstallStage: String,
    errorMessage: String?,
    cancelLabel: String,
    onCancelInstall: () -> Unit,
    onStartInstall: () -> Unit
) {
    val appColors = LocalAppColors.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(appColors.surfaceElevated)
            .border(1.dp, appColors.accent.copy(alpha = 0.40f), RoundedCornerShape(18.dp))
            .padding(18.dp)
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(appColors.accentSoft),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.CloudDownload, contentDescription = null, tint = appColors.accent, modifier = Modifier.size(22.dp))
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isVi) "Cài đặt Plugin Tải Video (~$estPluginMb MB)"
                        else "Install Downloader Plugin (~$estPluginMb MB)",
                        color = appColors.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = if (isVi) "Chip: $detectedAbi · Tải 1 lần duy nhất"
                        else "ABI: $detectedAbi · One-time setup",
                        color = appColors.accentText,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }

            if (!pendingSharedUrl.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = (if (isVi) "Link đã nhận: " else "Shared link ready: ") + pendingSharedUrl,
                    color = appColors.accentText,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = if (isVi) {
                    "Trọn bộ Python 3.11 + FFmpeg 4K + Aria2c 16 luồng được tải theo nhu cầu để giữ ứng dụng gốc siêu nhẹ."
                } else {
                    "Python 3.11 + FFmpeg 4K + Aria2c 16x are installed on-demand so the base app stays ultra-light."
                },
                color = appColors.textSecondary,
                fontSize = 12.5.sp,
                lineHeight = 18.sp
            )

            if (errorMessage != null) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(text = errorMessage, color = appColors.danger, fontSize = 12.sp)
            }

            Spacer(modifier = Modifier.height(14.dp))

            if (isInstallingPlugin) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = pluginInstallStage,
                        color = appColors.textPrimary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "$pluginInstallPct%",
                        color = appColors.accentText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { (pluginInstallPct / 100f).coerceIn(0.02f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(CircleShape),
                    color = appColors.accent,
                    trackColor = appColors.surfaceInput
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(
                    onClick = onCancelInstall,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(40.dp),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, appColors.borderFocus),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                ) {
                    Text(cancelLabel, color = appColors.textSecondary, fontSize = 12.sp, maxLines = 1, softWrap = false)
                }
            } else {
                Button(
                    onClick = onStartInstall,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = appColors.primaryCtaBg,
                        contentColor = appColors.primaryCtaContent
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                ) {
                    Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isVi) "Tải & Kích hoạt Plugin (~$estPluginMb MB)"
                        else "Download & Enable Plugin (~$estPluginMb MB)",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

// ================= MINI-DIALOG 1: CHỌN CHẤT LƯỢNG VIDEO (Best -> 2160p -> ... -> Lowest) =================
@Composable
private fun VideoQualityPickerDialog(
    current: VideoQualityCap,
    isVi: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (VideoQualityCap) -> Unit
) {
    val appColors = LocalAppColors.current
    var tempSelected by remember(current) { mutableStateOf(current) }

    Dialog(onDismissRequest = onDismiss) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(appColors.dialogSurface)
                .border(1.dp, appColors.border, RoundedCornerShape(24.dp))
                .padding(20.dp)
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    imageVector = Icons.Default.HighQuality,
                    contentDescription = null,
                    tint = appColors.accentText,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = if (isVi) "Chất lượng video" else "Video quality",
                    color = appColors.textPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = if (isVi) "Giới hạn trần độ phân giải khi máy chủ có nhiều luồng"
                    else "Limit the video quality when multiple are present",
                    color = appColors.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(12.dp))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 310.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    VideoQualityCap.entries.forEach { cap ->
                        val selected = (tempSelected == cap)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selected) appColors.accentSoft.copy(alpha = 0.65f) else Color.Transparent)
                                .clickable { tempSelected = cap }
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = selected,
                                onClick = { tempSelected = cap },
                                colors = RadioButtonDefaults.colors(
                                    selectedColor = appColors.accent,
                                    unselectedColor = appColors.textMuted
                                ),
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = if (isVi) cap.labelVi else cap.labelEn,
                                color = if (selected) appColors.textPrimary else appColors.textSecondary,
                                fontSize = 13.5.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))
                DialogConfirmCancelRow(
                    isVi = isVi,
                    onCancel = onDismiss,
                    onConfirm = { onConfirm(tempSelected) }
                )
            }
        }
    }
}

// ================= MINI-DIALOG 1B: CHỌN CODEC VIDEO (Legacy H.264 / Quality / AV1 / VP9 / H.265) =================
@Composable
private fun VideoCodecPickerDialog(
    current: PreferredVideoCodec,
    isVi: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (PreferredVideoCodec) -> Unit
) {
    val appColors = LocalAppColors.current
    var tempSelected by remember(current) { mutableStateOf(current) }

    Dialog(onDismissRequest = onDismiss) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(appColors.dialogSurface)
                .border(1.dp, appColors.border, RoundedCornerShape(24.dp))
                .padding(20.dp)
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    imageVector = Icons.Default.Videocam,
                    contentDescription = null,
                    tint = appColors.accentText,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = if (isVi) "Định dạng Codec video" else "Preferred video codec",
                    color = appColors.textPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(14.dp))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    PreferredVideoCodec.entries.forEach { codec ->
                        val selected = (tempSelected == codec)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (selected) appColors.accentSoft.copy(alpha = 0.65f) else Color.Transparent)
                                .clickable { tempSelected = codec }
                                .padding(horizontal = 8.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            RadioButton(
                                selected = selected,
                                onClick = { tempSelected = codec },
                                colors = RadioButtonDefaults.colors(
                                    selectedColor = appColors.accent,
                                    unselectedColor = appColors.textMuted
                                ),
                                modifier = Modifier
                                    .padding(top = 2.dp)
                                    .size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (isVi) codec.titleVi else codec.titleEn,
                                    color = if (selected) appColors.textPrimary else appColors.textSecondary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = if (isVi) codec.descVi else codec.descEn,
                                    color = appColors.textMuted,
                                    fontSize = 11.5.sp,
                                    lineHeight = 16.sp
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))
                DialogConfirmCancelRow(
                    isVi = isVi,
                    onCancel = onDismiss,
                    onConfirm = { onConfirm(tempSelected) }
                )
            }
        }
    }
}

// ================= MINI-DIALOG 2: ĐỊNH DẠNG & CHẤT LƯỢNG ÂM THANH (Preferred format + Audio quality) =================
@Composable
private fun AudioFormatPickerDialog(
    currentFormat: PreferredAudioFormat,
    currentQuality: AudioQualityCap,
    isVi: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (PreferredAudioFormat, AudioQualityCap) -> Unit
) {
    val appColors = LocalAppColors.current
    var tempFormat by remember(currentFormat) { mutableStateOf(currentFormat) }
    var tempQuality by remember(currentQuality) { mutableStateOf(currentQuality) }
    var formatDropdownOpen by remember { mutableStateOf(false) }
    var qualityDropdownOpen by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onDismiss) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(appColors.dialogSurface)
                .border(1.dp, appColors.border, RoundedCornerShape(24.dp))
                .padding(20.dp)
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    imageVector = Icons.Default.AudioFile,
                    contentDescription = null,
                    tint = appColors.accentText,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = if (isVi) "Định dạng âm thanh" else "Audio format",
                    color = appColors.textPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(16.dp))

                // Dropdown 1: Preferred audio format (Not specified / OPUS / M4A)
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = if (isVi) "Định dạng âm thanh ưu tiên" else "Preferred audio format",
                        color = appColors.accentText,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(appColors.surfaceInput)
                                .border(
                                    1.dp,
                                    if (formatDropdownOpen) appColors.accent else appColors.border,
                                    RoundedCornerShape(12.dp)
                                )
                                .clickable { formatDropdownOpen = !formatDropdownOpen }
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.AudioFile, contentDescription = null, tint = appColors.textSecondary, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = if (isVi) tempFormat.labelVi else tempFormat.labelEn,
                                    color = appColors.textPrimary,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                imageVector = if (formatDropdownOpen) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                contentDescription = null,
                                tint = appColors.textSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        DropdownMenu(
                            expanded = formatDropdownOpen,
                            onDismissRequest = { formatDropdownOpen = false },
                            modifier = Modifier.background(appColors.dialogSurfaceElevated)
                        ) {
                            PreferredAudioFormat.entries.forEach { fmt ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = if (isVi) fmt.labelVi else fmt.labelEn,
                                            color = if (tempFormat == fmt) appColors.accentText else appColors.textPrimary,
                                            fontWeight = if (tempFormat == fmt) FontWeight.Bold else FontWeight.Normal,
                                            fontSize = 13.5.sp
                                        )
                                    },
                                    onClick = {
                                        tempFormat = fmt
                                        formatDropdownOpen = false
                                    }
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Dropdown 2: Audio quality (Unlimited / 192 / 128 / 64 / 32 Kbps)
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = if (isVi) "Chất lượng âm thanh (Bitrate)" else "Audio quality",
                        color = appColors.accentText,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(appColors.surfaceInput)
                                .border(
                                    1.dp,
                                    if (qualityDropdownOpen) appColors.accent else appColors.border,
                                    RoundedCornerShape(12.dp)
                                )
                                .clickable { qualityDropdownOpen = !qualityDropdownOpen }
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.HighQuality, contentDescription = null, tint = appColors.textSecondary, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = if (isVi) tempQuality.labelVi else tempQuality.labelEn,
                                    color = appColors.textPrimary,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                imageVector = if (qualityDropdownOpen) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                contentDescription = null,
                                tint = appColors.textSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        DropdownMenu(
                            expanded = qualityDropdownOpen,
                            onDismissRequest = { qualityDropdownOpen = false },
                            modifier = Modifier.background(appColors.dialogSurfaceElevated)
                        ) {
                            AudioQualityCap.entries.forEach { qual ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = if (isVi) qual.labelVi else qual.labelEn,
                                            color = if (tempQuality == qual) appColors.accentText else appColors.textPrimary,
                                            fontWeight = if (tempQuality == qual) FontWeight.Bold else FontWeight.Normal,
                                            fontSize = 13.5.sp
                                        )
                                    },
                                    onClick = {
                                        tempQuality = qual
                                        qualityDropdownOpen = false
                                    }
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))
                DialogConfirmCancelRow(
                    isVi = isVi,
                    onCancel = onDismiss,
                    onConfirm = { onConfirm(tempFormat, tempQuality) }
                )
            }
        }
    }
}

// ================= MINI-DIALOG 3: CHUYỂN ĐỔI ĐỊNH DẠNG ÂM THANH (Unconverted / MP3 / M4A) =================
@Composable
private fun ConvertAudioFormatDialog(
    current: AudioConvertFormat,
    isVi: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (AudioConvertFormat) -> Unit
) {
    val appColors = LocalAppColors.current
    var tempSelected by remember(current) { mutableStateOf(current) }

    Dialog(onDismissRequest = onDismiss) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(appColors.dialogSurface)
                .border(1.dp, appColors.border, RoundedCornerShape(24.dp))
                .padding(20.dp)
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    imageVector = Icons.Default.Sync,
                    contentDescription = null,
                    tint = appColors.accentText,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = if (isVi) "Chuyển đổi định dạng nhạc" else "Convert audio format",
                    color = appColors.textPrimary,
                    fontSize = 17.5.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = if (isVi) {
                        "Mã hóa lại file âm thanh sẽ làm giảm nhẹ chất lượng gốc và có thể tăng dung lượng tệp."
                    } else {
                        "Re-encoding audio files will cause loss in audio quality and increase in file size."
                    },
                    color = appColors.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.5.sp,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(12.dp))

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    AudioConvertFormat.entries.forEach { mode ->
                        val selected = (tempSelected == mode)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selected) appColors.accentSoft.copy(alpha = 0.65f) else Color.Transparent)
                                .clickable { tempSelected = mode }
                                .padding(horizontal = 8.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = selected,
                                onClick = { tempSelected = mode },
                                colors = RadioButtonDefaults.colors(
                                    selectedColor = appColors.accent,
                                    unselectedColor = appColors.textMuted
                                ),
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = if (isVi) mode.labelVi else mode.labelEn,
                                color = if (selected) appColors.textPrimary else appColors.textSecondary,
                                fontSize = 13.5.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))
                DialogConfirmCancelRow(
                    isVi = isVi,
                    onCancel = onDismiss,
                    onConfirm = { onConfirm(tempSelected) }
                )
            }
        }
    }
}

// ================= MINI-DIALOG 4: CẮT ĐOẠN & COOKIES (KHÔNG LÀM PHÌNH SHEET CHÍNH) =================
@Composable
private fun ClipAndCookiesDialog(
    currentClip: String,
    currentCookies: String,
    isVi: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String, String) -> Unit
) {
    val appColors = LocalAppColors.current
    var tempClip by remember(currentClip) { mutableStateOf(currentClip) }
    var tempCookies by remember(currentCookies) { mutableStateOf(currentCookies) }

    Dialog(onDismissRequest = onDismiss) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(appColors.dialogSurface)
                .border(1.dp, appColors.border, RoundedCornerShape(24.dp))
                .padding(20.dp)
        ) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.ContentCut, contentDescription = null, tint = appColors.accentText, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isVi) "Cắt đoạn & Cookies" else "Clip & Cookies",
                        color = appColors.textPrimary,
                        fontSize = 16.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Spacer(modifier = Modifier.height(14.dp))
                OutlinedTextField(
                    value = tempClip,
                    onValueChange = { tempClip = it },
                    leadingIcon = { Icon(Icons.Default.ContentCut, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    placeholder = {
                        Text(
                            text = if (isVi) "VD: 00:05-00:25" else "e.g. 00:05-00:25",
                            fontSize = 12.sp
                        )
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = tempCookies,
                    onValueChange = { tempCookies = it },
                    leadingIcon = { Icon(Icons.Default.Key, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    placeholder = {
                        Text(
                            text = if (isVi) "Dán Netscape cookies.txt (tùy chọn)"
                            else "Paste Netscape cookies.txt (optional)",
                            fontSize = 12.sp
                        )
                    },
                    maxLines = 4,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(16.dp))
                DialogConfirmCancelRow(
                    isVi = isVi,
                    onCancel = onDismiss,
                    onConfirm = { onConfirm(tempClip, tempCookies) }
                )
            }
        }
    }
}

@Composable
private fun DialogConfirmCancelRow(
    isVi: Boolean,
    onCancel: () -> Unit,
    onConfirm: () -> Unit
) {
    val appColors = LocalAppColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically
    ) {
        TextButton(
            onClick = onCancel,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
        ) {
            Text(
                text = if (isVi) "Hủy" else "Cancel",
                color = appColors.textSecondary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false
            )
        }
        Spacer(modifier = Modifier.width(6.dp))
        TextButton(
            onClick = onConfirm,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
        ) {
            Text(
                text = if (isVi) "Xác nhận" else "Confirm",
                color = appColors.accentText,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun ConfigSectionHeader(text: String) {
    val appColors = LocalAppColors.current
    Text(
        text = text,
        color = appColors.accentText,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.1).sp
    )
}

@Composable
private fun PreferenceActionChip(
    label: String,
    icon: ImageVector,
    highlighted: Boolean,
    onClick: () -> Unit
) {
    val appColors = LocalAppColors.current
    val bg by animateColorAsState(
        targetValue = if (highlighted) appColors.accentSoft else appColors.surfaceElevated,
        animationSpec = tween(140),
        label = "prefBg"
    )
    val borderCol by animateColorAsState(
        targetValue = if (highlighted) appColors.accent.copy(alpha = 0.65f) else appColors.borderSubtle,
        animationSpec = tween(140),
        label = "prefBorder"
    )
    Row(
        modifier = Modifier
            .height(38.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(bg)
            .border(1.dp, borderCol, RoundedCornerShape(11.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (highlighted) appColors.accentText else appColors.textSecondary,
            modifier = Modifier.size(15.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            color = if (highlighted) appColors.textPrimary else appColors.textSecondary,
            fontSize = 12.5.sp,
            fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun SelectableGlassChip(
    label: String,
    selected: Boolean,
    icon: ImageVector? = null,
    onClick: () -> Unit
) {
    val appColors = LocalAppColors.current
    val bg by animateColorAsState(
        targetValue = if (selected) appColors.accentSoft else appColors.surfaceInput,
        animationSpec = tween(140),
        label = "chipBg"
    )
    val borderCol by animateColorAsState(
        targetValue = if (selected) appColors.accent.copy(alpha = 0.70f) else appColors.borderSubtle,
        animationSpec = tween(140),
        label = "chipBorder"
    )

    Row(
        modifier = Modifier
            .height(36.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(bg)
            .border(1.dp, borderCol, RoundedCornerShape(11.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (selected) {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = null,
                tint = appColors.accentText,
                modifier = Modifier.size(14.dp)
            )
            Spacer(modifier = Modifier.width(5.dp))
        } else if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = appColors.textMuted,
                modifier = Modifier.size(14.dp)
            )
            Spacer(modifier = Modifier.width(5.dp))
        }
        Text(
            text = label,
            color = if (selected) appColors.textPrimary else appColors.textSecondary,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false
        )
    }
}
