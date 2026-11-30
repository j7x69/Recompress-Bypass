package com.recompress.bypass

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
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
import java.util.UUID

/**
 * Giao diện Tải Video Đa Nền Tảng Toàn Diện bằng `yt-dlp` + `FFmpeg` + `Aria2c` (như app Seal):
 * - Hỗ trợ 1.800+ trang (YouTube, TikTok không logo, Douyin, Instagram, Facebook, X/Twitter, Bilibili, Threads...)
 * - Cho phép chọn chính xác Độ Phân Giải (4K, 2K, 1080p, 720p, 480p, 360p) + FPS + Codec + Audio M4A/MP3
 * - Đầy đủ tùy chọn nâng cao của `yt-dlp`: Aria2c 16 luồng siêu tốc, Ưu tiên H.264, Phụ đề, Metadata, Playlist, Cắt đoạn thời gian, Cookies & Custom Flags
 * - Cập nhật OTA lõi `yt-dlp` trực tiếp (Stable / Nightly)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoDownloadDialog(
    strings: AppStringsData,
    onDismiss: () -> Unit,
    onOptimizeDownloadedUri: (Uri) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val appColors = LocalAppColors.current
    val currentLanguage = LocalAppLanguage.current
    val isVi = (currentLanguage == AppLanguage.VI)
    val haptic = LocalHapticFeedback.current

    var inputUrl by remember { mutableStateOf("") }
    var isPluginReady by remember { mutableStateOf(YtDlpPluginManager.isPluginInstalled(context)) }
    var isInstallingPlugin by remember { mutableStateOf(false) }
    var pluginInstallPct by remember { mutableIntStateOf(0) }
    var pluginInstallStage by remember { mutableStateOf("") }
    var pluginDiskSize by remember { mutableStateOf("") }

    var isResolving by remember { mutableStateOf(false) }
    var isDownloading by remember { mutableStateOf(false) }
    var isUpdatingEngine by remember { mutableStateOf(false) }
    var ytdlpVersion by remember { mutableStateOf("...") }

    var downloadProgress by remember { mutableIntStateOf(0) }
    var downloadEtaSec by remember { mutableLongStateOf(0L) }
    var liveConsoleLine by remember { mutableStateOf("") }
    var activeJob by remember { mutableStateOf<Job?>(null) }
    var activeProcessId by remember { mutableStateOf<String?>(null) }

    var showAdvancedPanel by remember { mutableStateOf(false) }
    var advOptions by remember { mutableStateOf(YtDlpAdvancedOptions()) }

    var resolvedMedia by remember { mutableStateOf<ResolvedSocialMedia?>(null) }
    var selectedStreamIndex by remember { mutableIntStateOf(0) }
    var downloadOutcome by remember { mutableStateOf<DownloadedVideoOutcome?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val isBusy = isResolving || isDownloading || isInstallingPlugin
    val detectedAbi = remember { YtDlpPluginManager.detectDeviceAbi(context) }
    val estPluginMb = remember { YtDlpPluginManager.estimatedDownloadSizeMb(context) }

    LaunchedEffect(isPluginReady) {
        if (isPluginReady) {
            ytdlpVersion = SocialVideoDownloader.getYtDlpVersion(context)
            pluginDiskSize = YtDlpPluginManager.getInstalledDiskSizeMb(context)
        } else {
            ytdlpVersion = if (isVi) "Chưa tải plugin" else "Plugin not installed"
            pluginDiskSize = ""
        }
    }

    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { targetValue ->
            if (isBusy && targetValue == SheetValue.Hidden) false else true
        }
    )

    fun triggerResolve(rawText: String) {
        if (rawText.isBlank() || isBusy) return
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        isResolving = true
        errorMessage = null
        resolvedMedia = null
        downloadOutcome = null
        selectedStreamIndex = 0
        val procId = "info_${UUID.randomUUID()}"
        activeProcessId = procId

        activeJob = scope.launch {
            try {
                val res = SocialVideoDownloader.resolveMediaWithYtDlp(
                    context = context,
                    rawInput = rawText,
                    options = advOptions,
                    processId = procId
                )
                isResolving = false
                activeProcessId = null
                res.onSuccess { media ->
                    resolvedMedia = media
                    selectedStreamIndex = 0
                }.onFailure { err ->
                    errorMessage = err.message ?: strings.downloadFailedTitle
                }
            } catch (_: CancellationException) {
                isResolving = false
                activeProcessId = null
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = { if (!isBusy) onDismiss() },
        sheetState = sheetState,
        containerColor = appColors.dialogSurface,
        scrimColor = Color.Black.copy(alpha = 0.68f),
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
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
        ) {
            // ================= HEADER + YT-DLP VERSION & UPDATE BUTTON =================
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
                            Icon(
                                imageVector = Icons.Default.Bolt,
                                contentDescription = null,
                                tint = appColors.accent,
                                modifier = Modifier.size(12.dp)
                            )
                            Spacer(modifier = Modifier.width(2.dp))
                            Text(
                                text = "Aria2c 16x",
                                color = appColors.accentText,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = if (isVi) {
                            "1.800+ nền tảng · Chọn mọi độ phân giải 4K/1080p/Audio · v$ytdlpVersion"
                        } else {
                            "1,800+ sites · Full resolution & codec picker · v$ytdlpVersion"
                        },
                        color = appColors.textMuted,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp
                    )
                }

                // Nút Cập nhật OTA yt-dlp & Gỡ Plugin dọn bộ nhớ khi đã cài
                if (isPluginReady) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                if (!isUpdatingEngine && !isBusy) {
                                    isUpdatingEngine = true
                                    scope.launch {
                                        val upd = SocialVideoDownloader.updateYtDlpEngine(context, nightly = false)
                                        isUpdatingEngine = false
                                        ytdlpVersion = SocialVideoDownloader.getYtDlpVersion(context)
                                        upd.onSuccess { msg ->
                                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                        }.onFailure { e ->
                                            Toast.makeText(
                                                context,
                                                e.message ?: "Update failed",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                }
                            },
                            enabled = !isBusy && !isUpdatingEngine,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, appColors.borderFocus),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(34.dp)
                        ) {
                            if (isUpdatingEngine) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(13.dp),
                                    strokeWidth = 1.8.dp,
                                    color = appColors.accent
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.Sync,
                                    contentDescription = null,
                                    tint = appColors.accentText,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = if (isVi) "Cập nhật lõi" else "Update",
                                    color = appColors.textPrimary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }

                        IconButton(
                            onClick = {
                                if (!isBusy) {
                                    scope.launch {
                                        YtDlpPluginManager.uninstallPlugin(context)
                                        SocialVideoDownloader.resetInitializationState()
                                        resolvedMedia = null
                                        downloadOutcome = null
                                        isPluginReady = false
                                        val msg = if (isVi) {
                                            "Đã gỡ gói Plugin yt-dlp để giải phóng bộ nhớ!"
                                        } else {
                                            "Removed yt-dlp plugin to free storage!"
                                        }
                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                    }
                                }
                            },
                            enabled = !isBusy,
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
            }

            Spacer(modifier = Modifier.height(14.dp))

            // ================= ON-DEMAND PLUGIN INSTALLER CARD (KHI CHƯA CÀI PLUGIN) =================
            if (!isPluginReady) {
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
                                Icon(
                                    imageVector = Icons.Default.CloudDownload,
                                    contentDescription = null,
                                    tint = appColors.accent,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (isVi) {
                                        "Cài đặt Plugin Tải Video (~$estPluginMb MB)"
                                    } else {
                                        "Install Downloader Plugin (~$estPluginMb MB)"
                                    },
                                    color = appColors.textPrimary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = if (isVi) {
                                        "Kiến trúc thiết bị: $detectedAbi · Chỉ tải đúng 1 lần duy nhất"
                                    } else {
                                        "Device ABI: $detectedAbi · One-time on-demand download"
                                    },
                                    color = appColors.accentText,
                                    fontSize = 11.5.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = if (isVi) {
                                "Để giữ bộ cài đặt gốc siêu nhẹ (~14 MB) và chạy mượt trên cả máy 32-bit lẫn 64-bit, trọn bộ nhân Python 3.11 + FFmpeg 4K + Aria2c 16 luồng được tách thành gói Plugin tải theo nhu cầu. Bạn có thể gỡ bỏ bất cứ lúc nào."
                            } else {
                                "To keep the base APK ultra-light (~14 MB) for both 32-bit and 64-bit phones, Python 3.11 + FFmpeg 4K + Aria2c 16x are delivered on-demand. You can uninstall the plugin anytime."
                            },
                            color = appColors.textSecondary,
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp
                        )

                        if (errorMessage != null) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = errorMessage!!,
                                color = appColors.danger,
                                fontSize = 12.sp
                            )
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        if (isInstallingPlugin) {
                            Column {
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
                                    onClick = {
                                        activeJob?.cancel()
                                        isInstallingPlugin = false
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(38.dp),
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, appColors.borderFocus)
                                ) {
                                    Text(
                                        text = strings.compressCancelBtn,
                                        color = appColors.textSecondary,
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        } else {
                            Button(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    errorMessage = null
                                    isInstallingPlugin = true
                                    pluginInstallPct = 1
                                    pluginInstallStage = if (isVi) "Đang kết nối kho gói..." else "Connecting..."
                                    activeJob = scope.launch {
                                        try {
                                            val res = YtDlpPluginManager.downloadAndInstallPlugin(context) { pct, label ->
                                                pluginInstallPct = pct
                                                pluginInstallStage = label
                                            }
                                            isInstallingPlugin = false
                                            res.onSuccess {
                                                isPluginReady = true
                                                val okMsg = if (isVi) {
                                                    "Đã cài đặt thành công bộ Plugin yt-dlp + FFmpeg + Aria2c!"
                                                } else {
                                                    "Successfully installed yt-dlp + FFmpeg + Aria2c plugin!"
                                                }
                                                Toast.makeText(context, okMsg, Toast.LENGTH_SHORT).show()
                                            }.onFailure { err ->
                                                errorMessage = err.message ?: "Plugin installation failed"
                                            }
                                        } catch (_: CancellationException) {
                                            isInstallingPlugin = false
                                        }
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(46.dp),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = appColors.primaryCtaBg,
                                    contentColor = appColors.primaryCtaContent
                                )
                            ) {
                                Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = if (isVi) {
                                        "Tải & Kích hoạt Plugin ngay (~$estPluginMb MB)"
                                    } else {
                                        "Download & Enable Plugin (~$estPluginMb MB)"
                                    },
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
                return@Column
            }

            // ================= URL INPUT FIELD + 1-TAP PASTE =================
            OutlinedTextField(
                value = inputUrl,
                onValueChange = {
                    inputUrl = it
                    errorMessage = null
                },
                enabled = !isBusy,
                placeholder = {
                    Text(
                        text = if (isVi) {
                            "Dán link YouTube, TikTok, Douyin, IG, FB, X, Bilibili..."
                        } else {
                            "Paste YouTube, TikTok, Douyin, IG, FB, X, Bilibili link..."
                        },
                        color = appColors.textMuted,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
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
                    if (inputUrl.isNotBlank() && !isBusy) {
                        IconButton(onClick = {
                            inputUrl = ""
                            resolvedMedia = null
                            downloadOutcome = null
                            errorMessage = null
                        }) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = strings.downloadClearBtn,
                                tint = appColors.textMuted,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    } else if (!isBusy) {
                        TextButton(
                            onClick = {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                val pasted = clipboard.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()
                                if (!pasted.isNullOrBlank()) {
                                    inputUrl = pasted
                                    triggerResolve(pasted)
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.ContentPaste,
                                contentDescription = null,
                                tint = appColors.accentText,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = strings.downloadPasteBtn,
                                color = appColors.accentText,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(10.dp))

            // ================= NGĂN TÙY CHỌN NÂNG CAO CHUẨN SEAL (COLLAPSIBLE) =================
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(appColors.dialogSurfaceElevated)
                    .border(1.dp, appColors.borderSubtle, RoundedCornerShape(14.dp))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !isBusy) { showAdvancedPanel = !showAdvancedPanel }
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Tune,
                            contentDescription = null,
                            tint = appColors.accent,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (isVi) {
                                "Tùy chọn yt-dlp nâng cao (Aria2c, Codec, Phụ đề, Cắt đoạn, Cookies)"
                            } else {
                                "Advanced yt-dlp Options (Aria2c, Codec, Subs, Clip, Cookies)"
                            },
                            color = appColors.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                    }
                    Icon(
                        imageVector = if (showAdvancedPanel) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null,
                        tint = appColors.textMuted,
                        modifier = Modifier.size(18.dp)
                    )
                }

                AnimatedVisibility(visible = showAdvancedPanel) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp)
                            .padding(bottom = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        HorizontalDivider(color = appColors.borderSubtle)

                        YtDlpSwitchRow(
                            title = if (isVi) "Tăng tốc đa luồng Aria2c (16 kết nối)" else "Aria2c 16-Thread Turbo Download",
                            subtitle = if (isVi) "Phá bóp băng thông CDN, tải siêu tốc 1–2 giây" else "Bypass CDN throttling with 16 parallel connections",
                            checked = advOptions.useAria2cTurbo,
                            onCheckedChange = { advOptions = advOptions.copy(useAria2cTurbo = it) }
                        )

                        YtDlpSwitchRow(
                            title = if (isVi) "Ưu tiên Codec H.264 (AVC) chuẩn TikTok" else "Prefer H.264 (AVC) Codec",
                            subtitle = if (isVi) "Tương thích 100% để chuyển thẳng sang Tối ưu v4.6 không cần encode lại" else "Directly compatible with lossless MP4 v4.6 optimization",
                            checked = advOptions.preferH264ForTikTok,
                            onCheckedChange = { advOptions = advOptions.copy(preferH264ForTikTok = it) }
                        )

                        YtDlpSwitchRow(
                            title = if (isVi) "Nhúng Phụ đề vào video (--embed-subs)" else "Embed Subtitles (--embed-subs)",
                            subtitle = if (isVi) "Tự động tải và đóng gói phụ đề đa ngôn ngữ nếu có" else "Mux available subtitles into the MP4 container",
                            checked = advOptions.embedSubtitles,
                            onCheckedChange = { advOptions = advOptions.copy(embedSubtitles = it) }
                        )

                        YtDlpSwitchRow(
                            title = if (isVi) "Nhúng Ảnh bìa & Metadata (--embed-thumbnail)" else "Embed Thumbnail & Metadata",
                            subtitle = if (isVi) "Lưu thông tin tác giả và ảnh bìa gốc vào tệp" else "Attach cover artwork and stream metadata",
                            checked = advOptions.embedThumbnailAndMetadata,
                            onCheckedChange = { advOptions = advOptions.copy(embedThumbnailAndMetadata = it) }
                        )

                        YtDlpSwitchRow(
                            title = if (isVi) "Tải toàn bộ Playlist (--yes-playlist)" else "Download Entire Playlist",
                            subtitle = if (isVi) "Bật khi muốn tải cả danh sách phát thay vì 1 video lẻ" else "Fetch all items when URL points to a playlist",
                            checked = advOptions.downloadPlaylist,
                            onCheckedChange = { advOptions = advOptions.copy(downloadPlaylist = it) }
                        )

                        // Cắt đoạn video theo thời gian
                        OutlinedTextField(
                            value = advOptions.clipTimeRange,
                            onValueChange = { advOptions = advOptions.copy(clipTimeRange = it) },
                            label = {
                                Text(
                                    if (isVi) "Cắt đoạn thời gian (tùy chọn, VD: 00:05-00:25)"
                                    else "Clip Time Section (optional, e.g. 00:05-00:25)",
                                    fontSize = 11.sp
                                )
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        )

                        // Custom Command Flags
                        OutlinedTextField(
                            value = advOptions.customCommandArgs,
                            onValueChange = { advOptions = advOptions.copy(customCommandArgs = it) },
                            label = {
                                Text(
                                    if (isVi) "Cờ lệnh yt-dlp tùy chỉnh (VD: --geo-bypass --proxy ...)"
                                    else "Custom yt-dlp Flags (e.g. --geo-bypass --proxy ...)",
                                    fontSize = 11.sp
                                )
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        )

                        // Cookies.txt
                        OutlinedTextField(
                            value = advOptions.rawCookiesTxt,
                            onValueChange = { advOptions = advOptions.copy(rawCookiesTxt = it) },
                            label = {
                                Text(
                                    if (isVi) "Netscape cookies.txt (dành cho video riêng tư / giới hạn tuổi)"
                                    else "Netscape cookies.txt (for login / age-gated videos)",
                                    fontSize = 11.sp
                                )
                            },
                            maxLines = 3,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            // ================= ANALYZE BUTTON =================
            if (!isResolving && downloadOutcome == null) {
                Spacer(modifier = Modifier.height(12.dp))
                if (resolvedMedia == null) {
                    Button(
                        onClick = { triggerResolve(inputUrl) },
                        enabled = inputUrl.isNotBlank() && !isBusy,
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
                        Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (isVi) "Lấy danh sách Độ phân giải" else "Fetch Resolutions & Formats",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                } else if (!isDownloading) {
                    TextButton(
                        onClick = { triggerResolve(inputUrl) },
                        modifier = Modifier.align(Alignment.End),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Icon(Icons.Default.Sync, contentDescription = null, tint = appColors.accentText, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (isVi) "Quét lại định dạng" else "Re-scan formats",
                            color = appColors.accentText,
                            fontSize = 11.5.sp
                        )
                    }
                }
            }

            // ================= RESOLVING SPINNER =================
            if (isResolving) {
                Spacer(modifier = Modifier.height(14.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(appColors.dialogSurfaceElevated)
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.2.dp,
                        color = appColors.accent
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = if (isVi) "yt-dlp đang lấy danh sách độ phân giải (4K / 1080p / Audio)..."
                        else "yt-dlp is fetching all resolutions & codecs...",
                        color = appColors.textPrimary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            // ================= VIDEO PREVIEW + FULL RESOLUTION PICKER =================
            val media = resolvedMedia
            if (media != null) {
                Spacer(modifier = Modifier.height(10.dp))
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
                            .size(64.dp)
                            .clip(RoundedCornerShape(12.dp))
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
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = media.platform,
                                color = appColors.accentText,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(appColors.accentSoft)
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = media.durationFormatted,
                                color = appColors.textMuted,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                            if (media.author.isNotBlank()) {
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "· ${media.author}",
                                    color = appColors.textSecondary,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = media.title,
                            color = appColors.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // Danh sách chọn Độ Phân Giải & Audio
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = if (isVi) "Chọn Độ Phân Giải / Định Dạng (${media.streams.size})"
                    else "Select Resolution / Format (${media.streams.size})",
                    color = appColors.textSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(8.dp))

                media.streams.forEachIndexed { idx, stream ->
                    val isSelected = (selectedStreamIndex == idx)
                    val cardBg by animateColorAsState(
                        targetValue = if (isSelected) appColors.accentSoft else appColors.dialogSurfaceElevated,
                        animationSpec = tween(150),
                        label = "ytdlpResBg"
                    )
                    val cardBorder by animateColorAsState(
                        targetValue = if (isSelected) appColors.accent.copy(alpha = 0.75f) else Color.Transparent,
                        animationSpec = tween(150),
                        label = "ytdlpResBorder"
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(13.dp))
                            .background(cardBg)
                            .border(1.dp, cardBorder, RoundedCornerShape(13.dp))
                            .clickable(enabled = !isDownloading) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                selectedStreamIndex = idx
                            }
                            .padding(horizontal = 13.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (stream.kind == YtDlpFormatKind.AUDIO_ONLY) {
                                    Icons.Default.AudioFile
                                } else {
                                    Icons.Default.HighQuality
                                },
                                contentDescription = null,
                                tint = if (isSelected) appColors.accent else appColors.textMuted,
                                modifier = Modifier.size(19.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stream.qualityLabel,
                                    color = appColors.textPrimary,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${stream.resolution} · ${stream.codecSummary}",
                                    color = appColors.textMuted,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (stream.estimatedSizeLabel.isNotBlank()) {
                                Text(
                                    text = stream.estimatedSizeLabel,
                                    color = if (isSelected) appColors.accentText else appColors.textSecondary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
                                )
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
                    Spacer(modifier = Modifier.height(7.dp))
                }
            }

            // ================= LIVE ARIA2C / YT-DLP PROGRESS BOX =================
            if (isDownloading) {
                Spacer(modifier = Modifier.height(8.dp))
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
                            text = if (advOptions.useAria2cTurbo) {
                                if (isVi) "Đang tải bằng Aria2c 16 luồng..." else "Downloading via Aria2c 16x..."
                            } else {
                                strings.downloadProgressLabel
                            },
                            color = appColors.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        val etaText = if (downloadEtaSec > 0) " · ETA ${downloadEtaSec}s" else ""
                        Text(
                            text = "$downloadProgress%$etaText",
                            color = appColors.accentText,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                            style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
                        )
                    }
                    Spacer(modifier = Modifier.height(9.dp))
                    LinearProgressIndicator(
                        progress = { downloadProgress / 100f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(CircleShape),
                        color = appColors.accent,
                        trackColor = appColors.borderSubtle
                    )
                    if (liveConsoleLine.isNotBlank()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = liveConsoleLine,
                            color = appColors.textMuted,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // ================= ERROR BOX =================
            if (!isBusy && errorMessage != null) {
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(appColors.dangerSoft)
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Error,
                        contentDescription = null,
                        tint = appColors.danger,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = strings.downloadFailedTitle,
                            color = appColors.danger,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = errorMessage!!,
                            color = appColors.textSecondary,
                            fontSize = 11.5.sp,
                            maxLines = 5,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // ================= DOWNLOAD COMPLETE CARD =================
            val done = downloadOutcome
            if (!isBusy && done != null) {
                Spacer(modifier = Modifier.height(10.dp))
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
                            text = "${strings.downloadSuccessTitle} (${done.fileSizeMb} MB)",
                            color = appColors.success,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold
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
                }
            }

            // ================= BOTTOM ACTIONS =================
            if (isBusy) {
                Spacer(modifier = Modifier.height(14.dp))
                TextButton(
                    onClick = {
                        SocialVideoDownloader.cancelProcess(activeProcessId)
                        activeProcessId = null
                        activeJob?.cancel()
                        activeJob = null
                        isResolving = false
                        isDownloading = false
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
            } else if (done != null) {
                Spacer(modifier = Modifier.height(14.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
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
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.textButtonColors(
                            containerColor = appColors.dialogSurfaceElevated,
                            contentColor = appColors.textPrimary
                        )
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (done.isAudioOnly) (if (isVi) "Nghe nhạc" else "Play Audio") else strings.historyPlayVideo,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    if (!done.isAudioOnly) {
                        Button(
                            onClick = { onOptimizeDownloadedUri(done.galleryUri) },
                            modifier = Modifier
                                .weight(1.35f)
                                .fillMaxHeight(),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = appColors.primaryCtaBg,
                                contentColor = appColors.primaryCtaContent
                            )
                        ) {
                            Text(
                                text = strings.downloadOptimizeNowBtn,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                    } else {
                        Button(
                            onClick = onDismiss,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = appColors.primaryCtaBg,
                                contentColor = appColors.primaryCtaContent
                            )
                        ) {
                            Text(strings.close, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            } else if (media != null && media.streams.isNotEmpty()) {
                Spacer(modifier = Modifier.height(14.dp))
                Button(
                    onClick = {
                        val chosen = media.streams.getOrNull(selectedStreamIndex) ?: media.streams.first()
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        isDownloading = true
                        downloadProgress = 0
                        downloadEtaSec = 0L
                        liveConsoleLine = ""
                        errorMessage = null
                        val dlProcId = "dl_${UUID.randomUUID()}"
                        activeProcessId = dlProcId

                        activeJob = scope.launch {
                            try {
                                val res = SocialVideoDownloader.executeYtDlpDownload(
                                    context = context,
                                    media = media,
                                    selectedOption = chosen,
                                    advOptions = advOptions,
                                    processId = dlProcId,
                                    onProgress = { pct, eta, line ->
                                        downloadProgress = pct
                                        downloadEtaSec = eta
                                        liveConsoleLine = line
                                    }
                                )
                                isDownloading = false
                                activeProcessId = null
                                res.onSuccess { out ->
                                    downloadOutcome = out
                                }.onFailure { err ->
                                    errorMessage = err.message ?: strings.downloadFailedTitle
                                }
                            } catch (_: CancellationException) {
                                isDownloading = false
                                activeProcessId = null
                            }
                        }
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
                    Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(strings.downloadStartBtn, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun YtDlpSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val appColors = LocalAppColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 10.dp)
        ) {
            Text(
                text = title,
                color = appColors.textPrimary,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = subtitle,
                color = appColors.textMuted,
                fontSize = 10.5.sp,
                lineHeight = 14.sp
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = appColors.accent,
                uncheckedThumbColor = appColors.textMuted,
                uncheckedTrackColor = appColors.surfaceInput
            )
        )
    }
}
