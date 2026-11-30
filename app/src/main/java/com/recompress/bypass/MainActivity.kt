package com.recompress.bypass

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.edit
import androidx.core.graphics.toColorInt
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.math.max

data class VideoMetadata(
    val uri: Uri,
    val name: String,
    val sizeBytes: Long,
    val sizeMb: String,
    val resolution: String,
    val durationSec: String,
    val thumbnail: Bitmap?,
    val bitrateBps: Int = 0,
    val fps: Double = 30.0
)

data class OptimizeProcessResult(
    val record: CompressedVideoRecord?,
    val detailedLogs: List<String>,
    val rawErrorSummary: String? = null
)

object SponsorPromptManager {
    const val GITHUB_SPONSOR_URL = "https://github.com/sponsors/j7x69"
    private const val PREFS_NAME = "app_prefs"
    private const val KEY_OPT_COUNT = "sponsor_opt_success_count"
    private const val KEY_NEXT_PROMPT_AT = "sponsor_next_prompt_at"
    private const val KEY_LATER_COUNT = "sponsor_later_count"
    private const val KEY_SPONSOR_CLICKED = "sponsor_already_clicked"

    /**
     * Điều phối hiển thị popup Sponsor thông minh (không spam người dùng):
     * - Lần đầu tiên chạy fix video thành công (count == 1): hiện popup.
     * - Nếu ấn "Later" lần 1: hẹn hiển thị lại ở lần fix thứ 5 (cách 4 video).
     * - Nếu ấn "Later" lần 2: hẹn hiển thị lại ở lần fix thứ 11 (cách 6 video).
     * - Nếu ấn "Later" các lần tiếp theo: cứ mỗi 10 lần fix thành công mới hỏi lại 1 lần (21, 31, 41...).
     * - Nếu người dùng đã bấm nút Sponsor ủng hộ: không tự động hiện popup nữa.
     */
    fun onVideoOptimizeSuccess(context: Context): Boolean {
        val sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (sp.getBoolean(KEY_SPONSOR_CLICKED, false)) {
            return false
        }
        val count = sp.getInt(KEY_OPT_COUNT, 0) + 1
        val nextPromptAt = sp.getInt(KEY_NEXT_PROMPT_AT, 1)
        val shouldPrompt = count >= nextPromptAt

        sp.edit {
            putInt(KEY_OPT_COUNT, count)
            if (shouldPrompt) {
                val laterCount = sp.getInt(KEY_LATER_COUNT, 0) + 1
                val step = when (laterCount) {
                    1 -> 4   // Hiển thị lại ở lần thứ 5
                    2 -> 6   // Hiển thị lại ở lần thứ 11
                    else -> 10 // Các lần sau cách mỗi 10 video
                }
                putInt(KEY_LATER_COUNT, laterCount)
                putInt(KEY_NEXT_PROMPT_AT, count + step)
            }
        }
        return shouldPrompt
    }

    fun markSponsorClicked(context: Context) {
        val sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        sp.edit { putBoolean(KEY_SPONSOR_CLICKED, true) }
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Bảo vệ chống crash do bug nội bộ Compose AndroidComposeView với chuột / Device Mirroring hover event
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            if (throwable is IllegalStateException && throwable.message?.contains("ACTION_HOVER_EXIT") == true) {
                return@setDefaultUncaughtExceptionHandler
            }
            defaultHandler?.uncaughtException(thread, throwable)
        }

        enableEdgeToEdge()
        setContent {
            val context = LocalContext.current
            var currentAppearance by remember {
                mutableStateOf(AppearancePreferences.getAppearance(context))
            }
            var currentLanguage by remember {
                mutableStateOf(LanguagePreferences.getLanguage(context))
            }
            var customThemeConfig by remember {
                mutableStateOf(AppearancePreferences.getCustomConfig(context))
            }
            var liquidGlassSettings by remember {
                mutableStateOf(AppearancePreferences.getLiquidGlassSettings(context))
            }

            val appColors = remember(currentAppearance, customThemeConfig) {
                ThemePalette.forAppearance(currentAppearance, customThemeConfig)
            }

            CompositionLocalProvider(
                LocalAppColors provides appColors,
                LocalAppLanguage provides currentLanguage,
                LocalLiquidGlassSettings provides liquidGlassSettings
            ) {
                MaterialTheme(
                    colorScheme = darkColorScheme(
                        background = appColors.background,
                        surface = appColors.surface
                    )
                ) {
                    MinimalistOptimizerApp(
                        currentAppearance = currentAppearance,
                        onAppearanceChange = { newApp ->
                            currentAppearance = newApp
                            AppearancePreferences.saveAppearance(context, newApp)
                        },
                        currentLanguage = currentLanguage,
                        onLanguageChange = { newLang ->
                            currentLanguage = newLang
                            LanguagePreferences.saveLanguage(context, newLang)
                        },
                        customThemeConfig = customThemeConfig,
                        onCustomThemeConfigChange = { newCfg ->
                            customThemeConfig = newCfg
                            AppearancePreferences.saveCustomConfig(context, newCfg)
                        },
                        liquidGlassSettings = liquidGlassSettings,
                        onLiquidGlassSettingsChange = { newGlass ->
                            liquidGlassSettings = newGlass
                            AppearancePreferences.saveLiquidGlassSettings(context, newGlass)
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun MinimalistOptimizerApp(
    currentAppearance: AppAppearance,
    onAppearanceChange: (AppAppearance) -> Unit,
    currentLanguage: AppLanguage,
    onLanguageChange: (AppLanguage) -> Unit,
    customThemeConfig: CustomThemeConfig,
    onCustomThemeConfigChange: (CustomThemeConfig) -> Unit,
    liquidGlassSettings: LiquidGlassSettings = LiquidGlassSettings(),
    onLiquidGlassSettingsChange: (LiquidGlassSettings) -> Unit = {}
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val appColors = LocalAppColors.current
    val strings = AppStrings.forLanguage(currentLanguage)

    // Quản lý lịch sử nén
    var historyList by remember { mutableStateOf(emptyList<CompressedVideoRecord>()) }

    // Quản lý cập nhật GitHub Release
    val currentAppVersion = remember { UpdateManager.getAppVersion(context) }
    var availableUpdate by remember { mutableStateOf<AppUpdateInfo?>(null) }
    var showUpdateDialog by remember { mutableStateOf(false) }
    var isCheckingUpdate by remember { mutableStateOf(false) }

    // SharedPreferences lưu trữ cài đặt & trạng thái thông báo
    val prefs = remember { context.getSharedPreferences("app_prefs", Context.MODE_PRIVATE) }

    // Quản lý thông báo từ xa (Remote Notice / Kill-Switch từ GitHub)
    var remoteNotice by remember { mutableStateOf<RemoteNotice?>(null) }
    var isNoticeVisible by remember { mutableStateOf(true) }
    var emergencyUnlock by remember { mutableStateOf(false) }
    val isActionBlocked = (remoteNotice?.blockActions == true) && !emergencyUnlock

    // Quản lý điều hướng 3 Tab & các Modal Dialogs
    var currentTab by remember { mutableStateOf(AppMainTab.STUDIO) }
    var showAppearanceDialog by remember { mutableStateOf(false) }
    var showAdvancedThemeDialog by remember { mutableStateOf(false) }
    var showTikTokAuditDialog by remember { mutableStateOf(false) }
    var showDownloadDialog by remember { mutableStateOf(false) }
    var showSponsorDialog by remember { mutableStateOf(false) }

    var wallpaperBitmap by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(customThemeConfig.wallpaperPath) {
        val path = customThemeConfig.wallpaperPath
        wallpaperBitmap = if (path != null && File(path).exists()) {
            withContext(Dispatchers.IO) {
                try {
                    BitmapFactory.decodeFile(path)
                } catch (_: Exception) {
                    null
                }
            }
        } else null
    }

    LaunchedEffect(Unit) {
        // Tự động dọn dẹp các tệp tạm cũ & thumbnail mồ côi nhẹ nhàng (yt-dlp chỉ khởi tạo lazy khi mở trình tải để không gây giật lúc mở app)
        launch(Dispatchers.IO) {
            cleanLegacyTempFiles(context)
            val currentRecords = HistoryRepository.loadHistory(context)
            val activeThumbs = currentRecords.mapNotNull { it.thumbnailFileName }.toSet()
            HistoryRepository.cleanOrphanThumbnails(context, activeThumbs)
        }

        historyList = HistoryRepository.loadHistory(context)
        // Tự động kiểm tra bản cập nhật mới trên GitHub Release & hiển thị dialog ngay khi có
        launch {
            val update = UpdateManager.checkUpdate(context)
            if (update != null && update.hasUpdate) {
                availableUpdate = update
                showUpdateDialog = true
            }
        }
        // Kiểm tra thông báo từ xa từ file notice.json trên GitHub
        launch {
            val notice = NoticeManager.fetchNotice()
            remoteNotice = notice
            if (notice != null && !notice.blockActions) {
                val dismissedNoticeKey = prefs.getString("dismissed_notice_key", null)
                val currentNoticeKey = "${notice.title}__${notice.message}"
                if (dismissedNoticeKey == currentNoticeKey) {
                    isNoticeVisible = false
                }
            }
        }
    }

    // Trạng thái Live Log Dialog khi đang tối ưu
    var isCompressing by remember { mutableStateOf(false) }
    var currentCompressLogs by remember { mutableStateOf<List<String>>(emptyList()) }
    var currentDetailedLogs by remember { mutableStateOf<List<String>>(emptyList()) }
    var currentRawErrorSummary by remember { mutableStateOf<String?>(null) }
    var currentCompressStatus by remember {
        mutableStateOf(
            if (currentLanguage == AppLanguage.EN) "Preparing..." else "Chuẩn bị xử lý..."
        )
    }
    var currentSavedRecord by remember { mutableStateOf<CompressedVideoRecord?>(null) }
    var currentProcessingVideoMeta by remember { mutableStateOf<VideoMetadata?>(null) }
    var showLiveLogDialog by remember { mutableStateOf(false) }

    // Trạng thái Nén video & Cảnh báo video > 100 MB
    var showCompressDialog by remember { mutableStateOf(false) }
    var compressDialogInitialMeta by remember { mutableStateOf<VideoMetadata?>(null) }
    var compressDialogChained by remember { mutableStateOf(false) }
    var pendingLargeVideoMeta by remember { mutableStateOf<VideoMetadata?>(null) }

    // Trạng thái Dialog xem chi tiết Video & Log từ Lịch sử
    var selectedHistoryRecord by remember { mutableStateOf<CompressedVideoRecord?>(null) }

    // Animated background color for smooth theme transitions
    val animatedBg by animateColorAsState(
        targetValue = appColors.background,
        animationSpec = tween(250),
        label = "bgColor"
    )

    // Helper khởi chạy luồng Optimize (có thể nhận file tạm đã nén từ luồng >100MB)
    fun startOptimizeFlow(meta: VideoMetadata, overrideInputFile: File? = null) {
        scope.launch {
            showLiveLogDialog = true
            isCompressing = true
            currentCompressLogs = listOf(
                if (currentLanguage == AppLanguage.EN) "[START] Reading video..."
                else "[START] Đang đọc video..."
            )
            currentDetailedLogs = emptyList()
            currentRawErrorSummary = null
            currentCompressStatus =
                if (currentLanguage == AppLanguage.EN) "Reading video..." else "Đang đọc video..."
            currentSavedRecord = null
            currentProcessingVideoMeta = meta
            val newLogs = currentCompressLogs.toMutableList()

            val result = processAndOptimizeVideo(
                context = context,
                media = meta,
                historyIndex = historyList.size,
                language = currentLanguage,
                overrideInputFile = overrideInputFile,
                onLog = { logLine ->
                    newLogs.add(logLine)
                    currentCompressLogs = newLogs.toList()
                    when {
                        logLine.startsWith("[PROCESS]") -> currentCompressStatus =
                            if (currentLanguage == AppLanguage.EN) "Optimizing video..." else "Đang tối ưu video..."

                        logLine.startsWith("[SUCCESS]") -> currentCompressStatus =
                            if (currentLanguage == AppLanguage.EN) "Optimization complete!" else "Hoàn tất tối ưu video!"
                    }
                }
            )

            isCompressing = false
            currentSavedRecord = result.record
            currentDetailedLogs = result.detailedLogs
            currentRawErrorSummary = result.rawErrorSummary
            if (result.record != null) {
                historyList = HistoryRepository.loadHistory(context)
                if (SponsorPromptManager.onVideoOptimizeSuccess(context)) {
                    kotlinx.coroutines.delay(450L)
                    showSponsorDialog = true
                }
            }
        }
    }

    // Bộ chọn Video MP4 cho tác vụ "Tối ưu video"
    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val meta = extractVideoMetadata(context, uri)
                if (meta.sizeBytes >= VideoCompressor.LARGE_VIDEO_THRESHOLD_BYTES) {
                    pendingLargeVideoMeta = meta
                } else {
                    startOptimizeFlow(meta)
                }
            }
        }
    }

    val screenBackdrop = rememberLiquidBackdropState()
    val isLiquidTabEnabled = liquidGlassSettings.isEnabledFor(currentAppearance)
    val cardContainerColor = if (currentAppearance == AppAppearance.CUSTOM) {
        appColors.surface.copy(alpha = customThemeConfig.cardOpacity.coerceIn(0.45f, 0.96f))
    } else {
        appColors.surface
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Lớp chứa cả nền + nội dung các Tab để thanh Tab Kính Mờ ở đáy lấy mẫu làm mờ 120fps
        Box(
            modifier = Modifier
                .fillMaxSize()
                .captureLiquidBackdrop(screenBackdrop)
        ) {
            if (currentAppearance == AppAppearance.CUSTOM && wallpaperBitmap != null) {
                Image(
                    bitmap = wallpaperBitmap!!.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = customThemeConfig.wallpaperDim))
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(animatedBg)
                )
            }

            // Chuyển Tab trực tiếp hoặc crossfade siêu ngắn không giữ 2 cây giao diện nặng cùng lúc
            when (currentTab) {
                AppMainTab.STUDIO -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .statusBarsPadding()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 20.dp)
                            .padding(top = 16.dp, bottom = 104.dp)
                    ) {
                        // ================= TOP HEADER (CLEAN — NO GEAR ICON) =================
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 20.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = strings.appTitle,
                                    color = appColors.textPrimary,
                                    fontSize = 22.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = (-0.4).sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = strings.appSubtitle,
                                    color = appColors.textMuted,
                                    fontSize = 12.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(appColors.surfaceElevated)
                                    .border(1.dp, appColors.border, CircleShape)
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = "v$currentAppVersion",
                                    color = appColors.accentText,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }

                        // ================= HIGH-CONTRAST GITHUB UPDATE BANNER =================
                        val update = availableUpdate
                        val noticeSolidBg = if (currentAppearance == AppAppearance.CUSTOM) {
                            Color(0xFF0E1118).copy(alpha = 0.92f)
                        } else {
                            appColors.surfaceElevated
                        }

                        if (update != null && update.hasUpdate) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(noticeSolidBg)
                                    .border(
                                        1.dp,
                                        appColors.warning.copy(alpha = 0.50f),
                                        RoundedCornerShape(18.dp)
                                    )
                                    .clickable { showUpdateDialog = true }
                                    .padding(horizontal = 15.dp, vertical = 13.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        modifier = Modifier.weight(1f),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(38.dp)
                                                .clip(RoundedCornerShape(11.dp))
                                                .background(appColors.warning.copy(alpha = 0.18f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.SystemUpdate,
                                                contentDescription = null,
                                                tint = appColors.warning,
                                                modifier = Modifier.size(19.dp)
                                            )
                                        }
                                        Spacer(modifier = Modifier.width(12.dp))
                                        Column {
                                            Text(
                                                text = String.format(strings.newUpdateBannerTitle, update.tagName),
                                                color = appColors.textPrimary,
                                                fontSize = 13.5.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Spacer(modifier = Modifier.height(2.dp))
                                            Text(
                                                text = String.format(strings.newUpdateBannerSub, update.apkSizeMb),
                                                color = appColors.textSecondary,
                                                fontSize = 11.5.sp
                                            )
                                        }
                                    }
                                    Icon(
                                        imageVector = Icons.Default.CloudDownload,
                                        contentDescription = null,
                                        tint = appColors.warning,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(14.dp))
                        }

                        // ================= HIGH-CONTRAST REMOTE NOTICE CARD =================
                        val notice = remoteNotice
                        val isDuplicateUpdateNotice = (update != null && update.hasUpdate) &&
                                (notice?.level == "info" || notice?.level == "warning") &&
                                (notice.targetVersion != null ||
                                 notice.title.contains("bản mới", ignoreCase = true) ||
                                 notice.title.contains("cập nhật", ignoreCase = true) ||
                                 notice.title.contains("update", ignoreCase = true))

                        if (notice != null &&
                            isNoticeVisible &&
                            notice.shouldDisplayForVersion(currentAppVersion) &&
                            !isDuplicateUpdateNotice
                        ) {
                            val noticeColor = when (notice.level) {
                                "error", "danger" -> appColors.danger
                                "warning" -> appColors.warning
                                else -> appColors.accent
                            }

                            val displayTitle = notice.getTitleForLang(currentLanguage)
                            val displayMessage = notice.getMessageForLang(currentLanguage)
                            val displayActionText = notice.getActionTextForLang(currentLanguage)

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(noticeSolidBg)
                                    .border(
                                        1.dp,
                                        noticeColor.copy(alpha = 0.48f),
                                        RoundedCornerShape(18.dp)
                                    )
                                    .padding(15.dp)
                            ) {
                                Column {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(32.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(noticeColor.copy(alpha = 0.18f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = when (notice.level) {
                                                    "error", "danger" -> Icons.Default.Error
                                                    "warning" -> Icons.Default.Warning
                                                    else -> Icons.Default.Info
                                                },
                                                contentDescription = null,
                                                tint = noticeColor,
                                                modifier = Modifier.size(17.dp)
                                            )
                                        }
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Text(
                                            text = displayTitle,
                                            color = appColors.textPrimary,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.weight(1f)
                                        )

                                        if (!notice.blockActions || emergencyUnlock) {
                                            IconButton(
                                                onClick = {
                                                    isNoticeVisible = false
                                                    prefs.edit {
                                                        putString(
                                                            "dismissed_notice_key",
                                                            "${notice.title}__${notice.message}"
                                                        )
                                                    }
                                                },
                                                modifier = Modifier.size(26.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Close,
                                                    contentDescription = strings.close,
                                                    tint = appColors.textMuted,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                            }
                                        }
                                    }

                                    if (displayMessage.isNotBlank()) {
                                        Spacer(modifier = Modifier.height(8.dp))
                                        Text(
                                            text = displayMessage,
                                            color = appColors.textSecondary,
                                            fontSize = 12.5.sp,
                                            lineHeight = 18.sp
                                        )
                                    }

                                    if (!notice.actionUrl.isNullOrBlank()) {
                                        Spacer(modifier = Modifier.height(12.dp))
                                        Button(
                                            onClick = {
                                                openSafeNoticeUrl(context, notice.actionUrl, strings)
                                            },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(40.dp),
                                            shape = RoundedCornerShape(12.dp),
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = noticeColor,
                                                contentColor = if (noticeColor == appColors.warning) Color(0xFF09090B) else Color.White
                                            ),
                                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.OpenInBrowser,
                                                contentDescription = null,
                                                modifier = Modifier.size(15.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = displayActionText,
                                                fontSize = 12.5.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(14.dp))
                        }

                        // ================= HERO ACTION: OPTIMIZE VIDEO (PRIMARY CTA — CORNER RIM) =================
                        val heroInteraction = remember { MutableInteractionSource() }
                        val heroPressed by heroInteraction.collectIsPressedAsState()
                        val heroScale by animateFloatAsState(
                            targetValue = if (heroPressed) 0.982f else 1f,
                            animationSpec = spring(dampingRatio = 0.68f, stiffness = 520f),
                            label = "heroScale"
                        )

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .graphicsLayer {
                                    scaleX = heroScale
                                    scaleY = heroScale
                                }
                                .studioGlassCard(
                                    glassHighlightEnabled = isLiquidTabEnabled,
                                    shape = RoundedCornerShape(26.dp),
                                    containerColor = cardContainerColor,
                                    borderAccent = appColors.accent
                                )
                                .clickable(
                                    interactionSource = heroInteraction,
                                    indication = ripple()
                                ) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    if (availableUpdate?.hasUpdate == true && !emergencyUnlock) {
                                        showUpdateDialog = true
                                    } else if (isActionBlocked) {
                                        val blockedText = remoteNotice?.let { n ->
                                            val t = n.getTitleForLang(currentLanguage)
                                            val m = n.getMessageForLang(currentLanguage)
                                            if (m.isNotBlank()) "${strings.featureBlockedPrefix}: $t\n$m"
                                            else "${strings.featureBlockedPrefix}: $t"
                                        } ?: strings.featureBlockedPrefix
                                        Toast.makeText(context, blockedText, Toast.LENGTH_LONG).show()
                                    } else {
                                        videoPicker.launch("video/*")
                                    }
                                }
                                .padding(22.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = strings.optCardTitle,
                                        color = appColors.textPrimary,
                                        fontSize = 20.sp,
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = (-0.3).sp
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = strings.optCardSub,
                                        color = appColors.textSecondary,
                                        fontSize = 13.5.sp,
                                        lineHeight = 18.sp
                                    )
                                }
                                Spacer(modifier = Modifier.width(14.dp))
                                Box(
                                    modifier = Modifier
                                        .size(52.dp)
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(appColors.primaryCtaBg),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Add,
                                        contentDescription = strings.optCardTitle,
                                        tint = appColors.primaryCtaContent,
                                        modifier = Modifier.size(26.dp)
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        // ================= QUICK ACTION: UPLOAD TIKTOK STUDIO =================
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .studioGlassCard(
                                    glassHighlightEnabled = isLiquidTabEnabled,
                                    shape = RoundedCornerShape(18.dp),
                                    containerColor = cardContainerColor,
                                    borderAccent = appColors.success
                                )
                                .clickable { openTikTokStudioInBrowser(context, strings) }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(appColors.successSoft),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Upload,
                                    contentDescription = strings.uploadCardTitle,
                                    tint = appColors.success,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = strings.uploadCardTitle,
                                    color = appColors.textPrimary,
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = strings.uploadCardSub,
                                    color = appColors.textMuted,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                imageVector = Icons.Default.ChevronRight,
                                contentDescription = null,
                                tint = appColors.textMuted,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        Spacer(modifier = Modifier.height(26.dp))

                        // ================= RECENT PROJECTS (9:16 PORTRAIT CARDS) =================
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = strings.recentProjects,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = appColors.textPrimary,
                                letterSpacing = (-0.2).sp
                            )
                            if (historyList.isNotEmpty()) {
                                Text(
                                    text = "${historyList.size}",
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = appColors.textMuted
                                )
                            }
                        }

                        if (historyList.isEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .studioGlassCard(
                                        glassHighlightEnabled = isLiquidTabEnabled,
                                        shape = RoundedCornerShape(18.dp),
                                        containerColor = cardContainerColor,
                                        borderAccent = appColors.border
                                    )
                                    .padding(horizontal = 16.dp, vertical = 20.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Movie,
                                    contentDescription = null,
                                    tint = appColors.textMuted.copy(alpha = 0.55f),
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(
                                    text = strings.noVideosYet,
                                    color = appColors.textMuted,
                                    fontSize = 13.sp
                                )
                            }
                        } else {
                            LazyRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                items(historyList) { item ->
                                    AmoledHistoryVideoCard(
                                        record = item,
                                        onClick = { selectedHistoryRecord = item }
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(26.dp))

                        // ================= STUDIO PRO TIPS SHELF =================
                        Text(
                            text = strings.tipsSectionTitle,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = appColors.textPrimary,
                            letterSpacing = (-0.2).sp,
                            modifier = Modifier.padding(bottom = 12.dp)
                        )

                        LazyRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(strings.tips) { (tipTitle, tipBody) ->
                                Column(
                                    modifier = Modifier
                                        .width(236.dp)
                                        .studioGlassCard(
                                            glassHighlightEnabled = isLiquidTabEnabled,
                                            shape = RoundedCornerShape(16.dp),
                                            containerColor = cardContainerColor,
                                            borderAccent = appColors.accent
                                        )
                                        .padding(14.dp)
                                ) {
                                    Text(
                                        text = tipTitle,
                                        color = appColors.textPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(modifier = Modifier.height(5.dp))
                                    Text(
                                        text = tipBody,
                                        color = appColors.textMuted,
                                        fontSize = 11.5.sp,
                                        lineHeight = 16.sp,
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }

                AppMainTab.TOOLS -> {
                    ToolsTabScreen(
                        strings = strings,
                        glassHighlightEnabled = isLiquidTabEnabled,
                        cardContainerColor = cardContainerColor,
                        onOpenDownloader = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            if (availableUpdate?.hasUpdate == true && !emergencyUnlock) {
                                showUpdateDialog = true
                            } else if (isActionBlocked) {
                                Toast.makeText(context, strings.featureBlockedPrefix, Toast.LENGTH_LONG).show()
                            } else {
                                showDownloadDialog = true
                            }
                        },
                        onOpenCompressor = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            if (availableUpdate?.hasUpdate == true && !emergencyUnlock) {
                                showUpdateDialog = true
                            } else if (isActionBlocked) {
                                Toast.makeText(context, strings.featureBlockedPrefix, Toast.LENGTH_LONG).show()
                            } else {
                                compressDialogInitialMeta = null
                                compressDialogChained = false
                                showCompressDialog = true
                            }
                        },
                        onOpenInspector = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            showTikTokAuditDialog = true
                        }
                    )
                }

                AppMainTab.SETTINGS -> {
                    SettingsTabScreen(
                        currentAppVersion = currentAppVersion,
                        availableUpdate = availableUpdate,
                        isCheckingUpdate = isCheckingUpdate,
                        currentAppearance = currentAppearance,
                        currentLanguage = currentLanguage,
                        liquidGlassSettings = liquidGlassSettings,
                        onLiquidGlassSettingsChange = onLiquidGlassSettingsChange,
                        glassHighlightEnabled = isLiquidTabEnabled,
                        cardContainerColor = cardContainerColor,
                        emergencyUnlock = emergencyUnlock,
                        onEmergencyUnlockChange = { emergencyUnlock = it },
                        onAppearanceSelect = onAppearanceChange,
                        onLanguageChange = onLanguageChange,
                        onCheckUpdate = {
                            if (!isCheckingUpdate) {
                                isCheckingUpdate = true
                                scope.launch {
                                    val update = UpdateManager.checkUpdate(context)
                                    isCheckingUpdate = false
                                    if (update != null && update.hasUpdate) {
                                        availableUpdate = update
                                        showUpdateDialog = true
                                    } else {
                                        val msg = if (currentLanguage == AppLanguage.EN) {
                                            "Using the latest version (v$currentAppVersion)"
                                        } else {
                                            "Đang dùng phiên bản mới nhất (v$currentAppVersion)"
                                        }
                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        },
                        onOpenUpdateDialog = { showUpdateDialog = true },
                        onOpenAdvancedTheme = { showAdvancedThemeDialog = true }
                    )
                }
            }
        }

        // ================= FLOATING FROSTED GLASS 3-TAB BAR (CORNER RIM — NO EXTRA ROUND BUTTON!) =================
        LiquidBottomTabBar(
            currentTab = currentTab,
            onSelectTab = { currentTab = it },
            backdrop = screenBackdrop,
            liquidEnabled = isLiquidTabEnabled,
            blurStrength = liquidGlassSettings.blurStrength,
            hasUpdateBadge = availableUpdate?.hasUpdate == true,
            studioLabel = strings.tabStudio,
            toolsLabel = strings.tabTools,
            settingsLabel = strings.tabSettings,
            modifier = Modifier.align(Alignment.BottomCenter)
        )
    }

    // ================= MODAL TẢI VIDEO ĐA NỀN TẢNG (KHÔNG LOGO) =================
    if (showDownloadDialog) {
        VideoDownloadDialog(
            strings = strings,
            onDismiss = { showDownloadDialog = false },
            onOptimizeDownloadedUri = { savedUri ->
                showDownloadDialog = false
                currentTab = AppMainTab.STUDIO
                scope.launch {
                    val savedMeta = extractVideoMetadata(context, savedUri)
                    if (savedMeta.sizeBytes >= VideoCompressor.LARGE_VIDEO_THRESHOLD_BYTES) {
                        pendingLargeVideoMeta = savedMeta
                    } else {
                        startOptimizeFlow(savedMeta)
                    }
                }
            }
        )
    }

    // ================= MODAL TÙY BIẾN GIAO DIỆN NÂNG CAO =================
    if (showAdvancedThemeDialog) {
        AdvancedThemeCustomizerDialog(
            currentConfig = customThemeConfig,
            onSaveConfig = { newCfg ->
                onCustomThemeConfigChange(newCfg)
            },
            onSelectAppearance = onAppearanceChange,
            strings = strings,
            onDismiss = { showAdvancedThemeDialog = false }
        )
    }

    // ================= MODAL SOI LINK TIKTOK (BẢN TEST) =================
    if (showTikTokAuditDialog) {
        TikTokAuditDialog(
            onDismiss = { showTikTokAuditDialog = false }
        )
    }

    // ================= MODAL CHỌN GIAO DIỆN NHANH (APPEARANCE) =================
    if (showAppearanceDialog) {
        AppearanceSelectionDialog(
            currentAppearance = currentAppearance,
            strings = strings,
            onSelect = {
                onAppearanceChange(it)
                showAppearanceDialog = false
            },
            onDismiss = { showAppearanceDialog = false }
        )
    }

    // ================= MODAL CẢNH BÁO VIDEO > 100 MB =================
    pendingLargeVideoMeta?.let { largeMeta ->
        LargeVideoCompressPromptDialog(
            videoMeta = largeMeta,
            strings = strings,
            onContinueWithoutCompress = {
                pendingLargeVideoMeta = null
                startOptimizeFlow(largeMeta)
            },
            onSwitchToCompress = {
                pendingLargeVideoMeta = null
                compressDialogInitialMeta = largeMeta
                compressDialogChained = true
                showCompressDialog = true
            },
            onDismiss = {
                pendingLargeVideoMeta = null
            }
        )
    }

    // ================= MODAL NÉN VIDEO (3 CẤP ĐỘ) =================
    if (showCompressDialog) {
        VideoCompressDialog(
            initialVideoMeta = compressDialogInitialMeta,
            autoOptimizeAfterCompress = compressDialogChained,
            strings = strings,
            onDismiss = {
                showCompressDialog = false
                compressDialogInitialMeta = null
                compressDialogChained = false
            },
            onCompressedForOptimize = { origMeta, tempCompressedFile ->
                showCompressDialog = false
                compressDialogInitialMeta = null
                compressDialogChained = false
                startOptimizeFlow(origMeta, overrideInputFile = tempCompressedFile)
            },
            onOptimizeSavedUri = { savedUri ->
                showCompressDialog = false
                compressDialogInitialMeta = null
                compressDialogChained = false
                scope.launch {
                    val savedMeta = extractVideoMetadata(context, savedUri)
                    startOptimizeFlow(savedMeta)
                }
            }
        )
    }

    // ================= MODAL LIVE LOG KHI ĐANG NÉN =================
    if (showLiveLogDialog) {
        LiveLogDialog(
            isCompressing = isCompressing,
            statusText = currentCompressStatus,
            logs = currentCompressLogs,
            detailedLogs = currentDetailedLogs,
            rawErrorSummary = currentRawErrorSummary,
            savedRecord = currentSavedRecord,
            videoMeta = currentProcessingVideoMeta,
            strings = strings,
            onDismiss = { showLiveLogDialog = false },
            onOpenTikTokStudio = {
                showLiveLogDialog = false
                openTikTokStudioInBrowser(context, strings)
            }
        )
    }

    // ================= MODAL CHI TIẾT VIDEO TỪ LỊCH SỬ =================
    selectedHistoryRecord?.let { record ->
        HistoryDetailDialog(
            record = record,
            strings = strings,
            onDismiss = { selectedHistoryRecord = null },
            onOpenTikTokStudio = {
                selectedHistoryRecord = null
                openTikTokStudioInBrowser(context, strings)
            }
        )
    }

    // ================= MODAL CẬP NHẬT BẮT BUỘC GITHUB RELEASE =================
    val isForceUpdate = (availableUpdate?.hasUpdate == true) && !emergencyUnlock
    if ((showUpdateDialog || isForceUpdate) && availableUpdate != null) {
        AppUpdateDialog(
            updateInfo = availableUpdate!!,
            strings = strings,
            isForceUpdate = isForceUpdate,
            onDismiss = {
                if (!isForceUpdate) {
                    showUpdateDialog = false
                }
            }
        )
    }

    // ================= MODAL ỦNG HỘ TÁC GIẢ (GITHUB SPONSORS) =================
    if (showSponsorDialog) {
        SponsorPromptDialog(
            strings = strings,
            onDismiss = { showSponsorDialog = false },
            onSponsorClick = {
                SponsorPromptManager.markSponsorClicked(context)
                showSponsorDialog = false
                try {
                    val intent =
                        Intent(Intent.ACTION_VIEW, SponsorPromptManager.GITHUB_SPONSOR_URL.toUri())
                    context.startActivity(intent)
                } catch (_: Exception) {
                    Toast.makeText(context, strings.openBrowserError, Toast.LENGTH_SHORT).show()
                }
            }
        )
    }
}

// ================= THẺ VIDEO LỊCH SỬ (9:16 PORTRAIT) =================
@Composable
fun AmoledHistoryVideoCard(
    record: CompressedVideoRecord,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val appColors = LocalAppColors.current
    val thumbnailBitmap = remember(record.id) {
        HistoryRepository.loadThumbnail(context, record.thumbnailFileName)
    }

    Box(
        modifier = Modifier
            .width(92.dp)
            .height(132.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(appColors.surface)
            .clickable(onClick = onClick)
    ) {
        if (thumbnailBitmap != null) {
            Image(
                bitmap = thumbnailBitmap.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f)),
                            startY = 120f
                        )
                    )
            )
        } else {
            Icon(
                imageVector = Icons.Default.Movie,
                contentDescription = null,
                tint = appColors.textMuted.copy(alpha = 0.4f),
                modifier = Modifier
                    .size(28.dp)
                    .align(Alignment.Center)
            )
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(horizontal = 8.dp, vertical = 8.dp)
        ) {
            Text(
                text = record.displayName,
                color = Color.White,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${record.optimizedSizeMb} MB",
                color = Color.White.copy(alpha = 0.72f),
                fontSize = 9.5.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1
            )
        }
    }
}

// ================= TAB 2: BỘ CÔNG CỤ VIDEO (DOWNLOAD · COMPRESS · INSPECT) =================
@Composable
fun ToolsTabScreen(
    strings: AppStringsData,
    glassHighlightEnabled: Boolean,
    cardContainerColor: Color,
    onOpenDownloader: () -> Unit,
    onOpenCompressor: () -> Unit,
    onOpenInspector: () -> Unit
) {
    val appColors = LocalAppColors.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 16.dp, bottom = 104.dp)
    ) {
        Text(
            text = strings.toolsHeaderTitle,
            color = appColors.textPrimary,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.4).sp
        )
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = strings.toolsHeaderSubtitle,
            color = appColors.textMuted,
            fontSize = 12.5.sp,
            lineHeight = 18.sp
        )

        Spacer(modifier = Modifier.height(22.dp))

        // TOOL 1: TẢI VIDEO ĐA NỀN TẢNG (NO WATERMARK)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .studioGlassCard(
                    glassHighlightEnabled = glassHighlightEnabled,
                    shape = RoundedCornerShape(22.dp),
                    containerColor = cardContainerColor,
                    borderAccent = appColors.accent
                )
                .clickable(onClick = onOpenDownloader)
                .padding(18.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(15.dp))
                        .background(appColors.accentSoft),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.CloudDownload,
                        contentDescription = strings.downloadCardTitle,
                        tint = appColors.accent,
                        modifier = Modifier.size(24.dp)
                    )
                }
                Spacer(modifier = Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = strings.downloadCardTitle,
                            color = appColors.textPrimary,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = strings.downloadCardBadge,
                            color = appColors.accentText,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(appColors.accentSoft)
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = strings.downloadCardSub,
                        color = appColors.textSecondary,
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Icon(
                    imageVector = Icons.Default.ChevronRight,
                    contentDescription = null,
                    tint = appColors.textMuted,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // TOOL 2: NÉN VIDEO GIỮ NÉT (HIGH-PROFILE VBR)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .studioGlassCard(
                    glassHighlightEnabled = glassHighlightEnabled,
                    shape = RoundedCornerShape(22.dp),
                    containerColor = cardContainerColor,
                    borderAccent = appColors.success
                )
                .clickable(onClick = onOpenCompressor)
                .padding(18.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(15.dp))
                        .background(appColors.successSoft),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Compress,
                        contentDescription = strings.compressCardTitle,
                        tint = appColors.success,
                        modifier = Modifier.size(24.dp)
                    )
                }
                Spacer(modifier = Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = strings.compressCardTitle,
                            color = appColors.textPrimary,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = strings.compressCardBadge,
                            color = appColors.success,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(appColors.successSoft)
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = strings.compressCardSub,
                        color = appColors.textSecondary,
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Icon(
                    imageVector = Icons.Default.ChevronRight,
                    contentDescription = null,
                    tint = appColors.textMuted,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // TOOL 3: SOI LINK & CHẨN ĐOÁN TIKTOK
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .studioGlassCard(
                    glassHighlightEnabled = glassHighlightEnabled,
                    shape = RoundedCornerShape(22.dp),
                    containerColor = cardContainerColor,
                    borderAccent = appColors.warning
                )
                .clickable(onClick = onOpenInspector)
                .padding(18.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(15.dp))
                        .background(appColors.warningSoft),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = strings.inspectCardTitle,
                        tint = appColors.warning,
                        modifier = Modifier.size(24.dp)
                    )
                }
                Spacer(modifier = Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = strings.inspectCardTitle,
                            color = appColors.textPrimary,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = strings.inspectCardBadge,
                            color = appColors.warning,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(appColors.warningSoft)
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = strings.inspectCardSub,
                        color = appColors.textSecondary,
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Icon(
                    imageVector = Icons.Default.ChevronRight,
                    contentDescription = null,
                    tint = appColors.textMuted,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

// ================= TAB 3: CÀI ĐẶT (1. GITHUB -> 2. NGÔN NGỮ -> 3. GIAO DIỆN & KÍNH MỜ -> 4. PHIÊN BẢN) =================
@Composable
fun SettingsTabScreen(
    currentAppVersion: String,
    availableUpdate: AppUpdateInfo?,
    isCheckingUpdate: Boolean,
    currentAppearance: AppAppearance,
    currentLanguage: AppLanguage,
    liquidGlassSettings: LiquidGlassSettings,
    onLiquidGlassSettingsChange: (LiquidGlassSettings) -> Unit,
    glassHighlightEnabled: Boolean,
    cardContainerColor: Color,
    emergencyUnlock: Boolean,
    onEmergencyUnlockChange: (Boolean) -> Unit,
    onAppearanceSelect: (AppAppearance) -> Unit,
    onLanguageChange: (AppLanguage) -> Unit,
    onCheckUpdate: () -> Unit,
    onOpenUpdateDialog: () -> Unit,
    onOpenAdvancedTheme: () -> Unit
) {
    val context = LocalContext.current
    val appColors = LocalAppColors.current
    val haptic = LocalHapticFeedback.current
    val strings = AppStrings.forLanguage(currentLanguage)
    var versionTapCount by remember { mutableIntStateOf(0) }
    val githubRepoUrl = "https://github.com/j7x69/Recompress-Bypass"

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 16.dp, bottom = 108.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Header
        Column(modifier = Modifier.padding(bottom = 4.dp)) {
            Text(
                text = strings.settingsTitle,
                color = appColors.textPrimary,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.4).sp
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = strings.settingsSubtitle,
                color = appColors.textMuted,
                fontSize = 12.5.sp
            )
        }

        // CARD 1 (TRÊN CÙNG): GITHUB TÁC GIẢ & SPONSOR
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .studioGlassCard(
                    glassHighlightEnabled = glassHighlightEnabled,
                    shape = RoundedCornerShape(18.dp),
                    containerColor = cardContainerColor,
                    borderAccent = appColors.accent
                )
                .padding(16.dp)
        ) {
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Public,
                            contentDescription = null,
                            tint = appColors.accentText,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = strings.authorGithub,
                            color = appColors.textPrimary,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Text(
                        text = "@j7x69",
                        color = appColors.accent,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "github.com/j7x69/Recompress-Bypass",
                    color = appColors.textMuted,
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace
                )

                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            try {
                                val intent = Intent(Intent.ACTION_VIEW, githubRepoUrl.toUri())
                                context.startActivity(intent)
                            } catch (_: Exception) {
                                Toast.makeText(context, strings.openBrowserError, Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier.height(36.dp),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = appColors.textPrimary),
                        border = BorderStroke(1.dp, appColors.borderFocus),
                        contentPadding = PaddingValues(horizontal = 10.dp)
                    ) {
                        Icon(Icons.Default.OpenInBrowser, contentDescription = null, modifier = Modifier.size(13.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(strings.openGithub, fontSize = 11.sp, maxLines = 1)
                    }

                    OutlinedButton(
                        onClick = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText("GitHub Repo", githubRepoUrl))
                            Toast.makeText(context, strings.copiedToast, Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.height(36.dp),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = appColors.textSecondary),
                        border = BorderStroke(1.dp, appColors.borderSubtle),
                        contentPadding = PaddingValues(horizontal = 10.dp)
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(12.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(strings.copy, fontSize = 11.sp, maxLines = 1)
                    }

                    val sponsorPink = Color(0xFFEA4AAA)
                    Button(
                        onClick = {
                            SponsorPromptManager.markSponsorClicked(context)
                            try {
                                val intent = Intent(
                                    Intent.ACTION_VIEW,
                                    SponsorPromptManager.GITHUB_SPONSOR_URL.toUri()
                                )
                                context.startActivity(intent)
                            } catch (_: Exception) {
                                Toast.makeText(context, strings.openBrowserError, Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier.height(36.dp),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = sponsorPink.copy(alpha = 0.16f),
                            contentColor = sponsorPink
                        ),
                        border = BorderStroke(1.dp, sponsorPink.copy(alpha = 0.65f)),
                        contentPadding = PaddingValues(horizontal = 10.dp)
                    ) {
                        Icon(Icons.Default.Favorite, contentDescription = null, tint = sponsorPink, modifier = Modifier.size(12.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(strings.sponsorMeBtn, color = sponsorPink, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }
            }
        }

        // CARD 2 (THỨ 2): NGÔN NGỮ (LANGUAGE)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .studioGlassCard(
                    glassHighlightEnabled = glassHighlightEnabled,
                    shape = RoundedCornerShape(18.dp),
                    containerColor = cardContainerColor,
                    borderAccent = appColors.accent
                )
                .padding(16.dp)
        ) {
            Column {
                Text(
                    text = strings.languageTitle,
                    color = appColors.textPrimary,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = strings.languageDesc,
                    color = appColors.textMuted,
                    fontSize = 11.5.sp
                )
                Spacer(modifier = Modifier.height(10.dp))

                AppLanguage.entries.forEach { langItem ->
                    val isSelected = (currentLanguage == langItem)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (isSelected) appColors.accentSoft else Color.Transparent)
                            .clickable { onLanguageChange(langItem) }
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text(
                                text = langItem.nativeName,
                                color = if (isSelected) appColors.accentText else appColors.textPrimary,
                                fontSize = 13.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                            )
                            Text(
                                text = langItem.title,
                                color = appColors.textMuted,
                                fontSize = 11.sp
                            )
                        }
                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = null,
                                tint = appColors.accent,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                }
            }
        }

        // CARD 3 (THỨ 3): CHẾ ĐỘ GIAO DIỆN + GỘP CHỈNH ĐỘ MỜ KÍNH & VIỀN SÁNG GÓC
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .studioGlassCard(
                    glassHighlightEnabled = glassHighlightEnabled,
                    shape = RoundedCornerShape(18.dp),
                    containerColor = cardContainerColor,
                    borderAccent = appColors.accent
                )
                .padding(16.dp)
        ) {
            Column {
                Text(
                    text = strings.appearanceTitle,
                    color = appColors.textPrimary,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = strings.appearanceDesc,
                    color = appColors.textMuted,
                    fontSize = 11.5.sp
                )
                Spacer(modifier = Modifier.height(10.dp))

                AppAppearance.entries.forEach { appItem ->
                    val isSelected = (currentAppearance == appItem)
                    val title = when (appItem) {
                        AppAppearance.AMOLED -> strings.amoledTitle
                        AppAppearance.MIDNIGHT -> strings.midnightTitle
                        AppAppearance.CHARCOAL -> strings.charcoalTitle
                        AppAppearance.CYBERPUNK -> strings.cyberpunkTitle
                        AppAppearance.EMERALD -> strings.emeraldTitle
                        AppAppearance.CUSTOM -> strings.customWallpaperTitle
                    }
                    val desc = when (appItem) {
                        AppAppearance.AMOLED -> strings.amoledDesc
                        AppAppearance.MIDNIGHT -> strings.midnightDesc
                        AppAppearance.CHARCOAL -> strings.charcoalDesc
                        AppAppearance.CYBERPUNK -> strings.cyberpunkDesc
                        AppAppearance.EMERALD -> strings.emeraldDesc
                        AppAppearance.CUSTOM -> strings.customWallpaperDesc
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (isSelected) appColors.accentSoft else Color.Transparent)
                            .clickable {
                                onAppearanceSelect(appItem)
                                if (appItem == AppAppearance.CUSTOM) {
                                    onOpenAdvancedTheme()
                                }
                            }
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 8.dp)
                        ) {
                            Text(
                                text = title,
                                color = if (isSelected) appColors.accentText else appColors.textPrimary,
                                fontSize = 13.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                            )
                            Text(
                                text = desc,
                                color = appColors.textMuted,
                                fontSize = 11.sp
                            )
                        }
                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = null,
                                tint = appColors.accent,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                }

                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = onOpenAdvancedTheme,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(42.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = appColors.accentSoft),
                    border = BorderStroke(1.dp, appColors.accent.copy(alpha = 0.5f))
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Tune, contentDescription = null, tint = appColors.accent, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = strings.advancedThemeBtn,
                            color = appColors.accentText,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                // --- PHẦN GỘP KÍNH MỜ & CHỈNH NHANH ĐỘ MỜ NGAY TRONG THẺ GIAO DIỆN ---
                Spacer(modifier = Modifier.height(14.dp))
                HorizontalDivider(color = appColors.borderSubtle, thickness = 1.dp)
                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = strings.liquidGlassSectionTitle,
                    color = appColors.textPrimary,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold
                )

                Spacer(modifier = Modifier.height(8.dp))

                // Thanh trượt chỉnh nhanh Độ mờ mặt kính (0% -> 100%)
                val blurPct = (liquidGlassSettings.blurStrength * 100f).toInt().coerceIn(0, 100)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(appColors.surfaceElevated.copy(alpha = 0.72f))
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = strings.liquidGlassBlurLabel,
                            color = appColors.textPrimary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "$blurPct%",
                            color = appColors.accentText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    Slider(
                        value = liquidGlassSettings.blurStrength,
                        onValueChange = { newBlur ->
                            onLiquidGlassSettingsChange(
                                liquidGlassSettings.copy(blurStrength = newBlur.coerceIn(0f, 1f))
                            )
                        },
                        valueRange = 0f..1f,
                        colors = SliderDefaults.colors(
                            thumbColor = Color.White,
                            activeTrackColor = appColors.accent,
                            inactiveTrackColor = appColors.surfaceInput
                        )
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                // Toggle 1: Standard Themes
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(appColors.surfaceElevated.copy(alpha = 0.72f))
                        .clickable {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onLiquidGlassSettingsChange(
                                liquidGlassSettings.copy(
                                    enableOnStandardThemes = !liquidGlassSettings.enableOnStandardThemes
                                )
                            )
                        }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                        Text(
                            text = strings.liquidGlassStandardLabel,
                            color = appColors.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = strings.liquidGlassStandardDesc,
                            color = appColors.textMuted,
                            fontSize = 11.sp,
                            lineHeight = 15.sp
                        )
                    }
                    Switch(
                        checked = liquidGlassSettings.enableOnStandardThemes,
                        onCheckedChange = { checked ->
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onLiquidGlassSettingsChange(
                                liquidGlassSettings.copy(enableOnStandardThemes = checked)
                            )
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = appColors.accent,
                            uncheckedThumbColor = appColors.textMuted,
                            uncheckedTrackColor = appColors.surfaceInput
                        )
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                // Toggle 2: Custom Wallpaper Mode
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(appColors.surfaceElevated.copy(alpha = 0.72f))
                        .clickable {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onLiquidGlassSettingsChange(
                                liquidGlassSettings.copy(
                                    enableOnCustomTheme = !liquidGlassSettings.enableOnCustomTheme
                                )
                            )
                        }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                        Text(
                            text = strings.liquidGlassCustomLabel,
                            color = appColors.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = strings.liquidGlassCustomDesc,
                            color = appColors.textMuted,
                            fontSize = 11.sp,
                            lineHeight = 15.sp
                        )
                    }
                    Switch(
                        checked = liquidGlassSettings.enableOnCustomTheme,
                        onCheckedChange = { checked ->
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onLiquidGlassSettingsChange(
                                liquidGlassSettings.copy(enableOnCustomTheme = checked)
                            )
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = appColors.accent,
                            uncheckedThumbColor = appColors.textMuted,
                            uncheckedTrackColor = appColors.surfaceInput
                        )
                    )
                }
            }
        }

        // CARD 4 (CUỐI): PHIÊN BẢN ỨNG DỤNG & CẬP NHẬT (GIỮ 5-TAP EMERGENCY UNLOCK)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .studioGlassCard(
                    glassHighlightEnabled = glassHighlightEnabled,
                    shape = RoundedCornerShape(18.dp),
                    containerColor = cardContainerColor,
                    borderAccent = appColors.accent
                )
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(
                    modifier = Modifier.clickable {
                        versionTapCount++
                        if (versionTapCount >= 5 && !emergencyUnlock) {
                            onEmergencyUnlockChange(true)
                            val unlockMsg = if (currentLanguage == AppLanguage.EN) {
                                "🔓 Emergency maintenance mode unlocked!"
                            } else {
                                "🔓 Đã mở khóa bảo trì khẩn cấp!"
                            }
                            Toast.makeText(context, unlockMsg, Toast.LENGTH_SHORT).show()
                        }
                    }
                ) {
                    Text(
                        text = strings.appVersion,
                        color = appColors.textPrimary,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = String.format(strings.currentVersion, currentAppVersion),
                        color = appColors.textMuted,
                        fontSize = 12.sp
                    )
                }

                if (availableUpdate != null && availableUpdate.hasUpdate) {
                    Button(
                        onClick = onOpenUpdateDialog,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = appColors.warning),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        modifier = Modifier.height(34.dp)
                    ) {
                        Text(strings.newUpdateBadge, color = Color.Black, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                    }
                } else {
                    OutlinedButton(
                        onClick = onCheckUpdate,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = appColors.textPrimary),
                        border = BorderStroke(1.dp, appColors.borderFocus),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        modifier = Modifier.height(34.dp)
                    ) {
                        if (isCheckingUpdate) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(13.dp),
                                strokeWidth = 1.8.dp,
                                color = appColors.accent
                            )
                        } else {
                            Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(strings.checkUpdate, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

// ================= MODAL CHỌN NHANH APPEARANCE =================
@Composable
fun AppearanceSelectionDialog(
    currentAppearance: AppAppearance,
    strings: AppStringsData,
    onSelect: (AppAppearance) -> Unit,
    onDismiss: () -> Unit
) {
    val appColors = LocalAppColors.current

    Dialog(onDismissRequest = onDismiss) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(appColors.dialogSurface)
                .border(1.dp, appColors.border, RoundedCornerShape(20.dp))
                .padding(20.dp)
        ) {
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = strings.appearanceTitle,
                        color = appColors.textPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.size(26.dp)) {
                        Icon(Icons.Default.Close, contentDescription = strings.close, tint = appColors.textMuted)
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                AppAppearance.entries.forEach { item ->
                    val isSelected = (currentAppearance == item)
                    val title = when (item) {
                        AppAppearance.AMOLED -> strings.amoledTitle
                        AppAppearance.MIDNIGHT -> strings.midnightTitle
                        AppAppearance.CHARCOAL -> strings.charcoalTitle
                        AppAppearance.CYBERPUNK -> strings.cyberpunkTitle
                        AppAppearance.EMERALD -> strings.emeraldTitle
                        AppAppearance.CUSTOM -> strings.customWallpaperTitle
                    }
                    val desc = when (item) {
                        AppAppearance.AMOLED -> strings.amoledDesc
                        AppAppearance.MIDNIGHT -> strings.midnightDesc
                        AppAppearance.CHARCOAL -> strings.charcoalDesc
                        AppAppearance.CYBERPUNK -> strings.cyberpunkDesc
                        AppAppearance.EMERALD -> strings.emeraldDesc
                        AppAppearance.CUSTOM -> strings.customWallpaperDesc
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (isSelected) appColors.accentSoft else appColors.surfaceElevated)
                            .border(
                                1.dp,
                                if (isSelected) appColors.accent else appColors.borderSubtle,
                                RoundedCornerShape(12.dp)
                            )
                            .clickable { onSelect(item) }
                            .padding(14.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = title,
                                    color = if (isSelected) appColors.accentText else appColors.textPrimary,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = desc,
                                    color = appColors.textMuted,
                                    fontSize = 11.sp
                                )
                            }
                            if (isSelected) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = null,
                                    tint = appColors.accent,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                }
            }
        }
    }
}

// ================= MODAL TÙY BIẾN GIAO DIỆN NÂNG CAO (WALLPAPER & GLASS) =================
@Composable
fun AdvancedThemeCustomizerDialog(
    currentConfig: CustomThemeConfig,
    onSaveConfig: (CustomThemeConfig) -> Unit,
    onSelectAppearance: (AppAppearance) -> Unit,
    strings: AppStringsData,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val appColors = LocalAppColors.current

    var wallpaperPath by remember { mutableStateOf(currentConfig.wallpaperPath) }
    var wallpaperDim by remember { mutableFloatStateOf(currentConfig.wallpaperDim) }
    var cardOpacity by remember { mutableFloatStateOf(currentConfig.cardOpacity) }
    var selectedAccentHex by remember { mutableStateOf(currentConfig.accentHex) }

    var wallpaperBitmap by remember(wallpaperPath) {
        mutableStateOf<Bitmap?>(
            if (wallpaperPath != null && File(wallpaperPath!!).exists()) {
                try {
                    BitmapFactory.decodeFile(wallpaperPath)
                } catch (_: Exception) {
                    null
                }
            } else null
        )
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            val savedPath = AppearancePreferences.saveWallpaperFromUri(context, uri)
            if (savedPath != null) {
                wallpaperPath = savedPath
                try {
                    wallpaperBitmap = BitmapFactory.decodeFile(savedPath)
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        }
    }

    val presetColors = listOf(
        "#00E5FF", // Cyan
        "#00E676", // Mint Emerald
        "#FF007F", // Neon Pink
        "#B388FF", // Electric Violet
        "#FFD600", // Cyber Gold
        "#FF5252", // Sunset Crimson
        "#F5F5F7"  // Pure White
    )

    Dialog(onDismissRequest = onDismiss) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(appColors.dialogSurface)
                .border(1.dp, appColors.border, RoundedCornerShape(22.dp))
                .padding(18.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(appColors.accentSoft),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.Tune, contentDescription = null, tint = appColors.accent, modifier = Modifier.size(18.dp))
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = strings.advancedThemeTitle,
                                color = appColors.textPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = strings.advancedThemeDesc,
                                color = appColors.textMuted,
                                fontSize = 10.sp
                            )
                        }
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Default.Close, contentDescription = strings.close, tint = appColors.textMuted)
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Section 1: Wallpaper Image
                Text(
                    text = "1. ${strings.pickWallpaperBtn}",
                    color = appColors.textPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(6.dp))

                if (wallpaperBitmap != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(130.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .border(
                                1.dp,
                                appColors.accent.copy(alpha = 0.5f),
                                RoundedCornerShape(12.dp)
                            )
                    ) {
                        Image(
                            bitmap = wallpaperBitmap!!.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = wallpaperDim))
                        )
                        Row(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(8.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Button(
                                onClick = { photoPickerLauncher.launch("image/*") },
                                colors = ButtonDefaults.buttonColors(containerColor = Color.Black.copy(alpha = 0.75f)),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.height(30.dp),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text(strings.changeWallpaperBtn, color = Color.White, fontSize = 11.sp)
                            }
                            Button(
                                onClick = {
                                    AppearancePreferences.removeWallpaper(context)
                                    wallpaperPath = null
                                    wallpaperBitmap = null
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = appColors.danger.copy(alpha = 0.85f)),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.height(30.dp),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text(strings.removeWallpaperBtn, color = Color.White, fontSize = 11.sp)
                            }
                        }
                    }
                } else {
                    OutlinedButton(
                        onClick = { photoPickerLauncher.launch("image/*") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(68.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.outlinedButtonColors(containerColor = appColors.surfaceElevated),
                        border = BorderStroke(1.dp, appColors.borderSubtle)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Image, contentDescription = null, tint = appColors.accent, modifier = Modifier.size(22.dp))
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(strings.pickWallpaperBtn, color = appColors.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                Text(strings.noWallpaperSelected, color = appColors.textMuted, fontSize = 10.sp)
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Section 2: Wallpaper Dim Slider
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "2. ${strings.wallpaperDimLabel}",
                        color = appColors.textPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "${(wallpaperDim * 100).toInt()}%",
                        color = appColors.accentText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Slider(
                    value = wallpaperDim,
                    onValueChange = { wallpaperDim = it },
                    valueRange = 0.0f..0.85f,
                    colors = SliderDefaults.colors(
                        thumbColor = appColors.accent,
                        activeTrackColor = appColors.accent,
                        inactiveTrackColor = appColors.surfaceInput
                    )
                )

                Spacer(modifier = Modifier.height(6.dp))

                // Section 3: Card Glass Opacity Slider
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "3. ${strings.cardOpacityLabel}",
                        color = appColors.textPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "${(cardOpacity * 100).toInt()}% (Glass)",
                        color = appColors.accentText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Slider(
                    value = cardOpacity,
                    onValueChange = { cardOpacity = it },
                    valueRange = 0.15f..1.0f,
                    colors = SliderDefaults.colors(
                        thumbColor = appColors.accent,
                        activeTrackColor = appColors.accent,
                        inactiveTrackColor = appColors.surfaceInput
                    )
                )

                Spacer(modifier = Modifier.height(6.dp))

                // Section 4: Accent Color Presets
                Text(
                    text = "4. ${strings.accentColorLabel}",
                    color = appColors.textPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    presetColors.forEach { hex ->
                        val col = Color(hex.toColorInt())
                        val isChosen = selectedAccentHex.equals(hex, ignoreCase = true)
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(col)
                                .border(
                                    width = if (isChosen) 2.5.dp else 1.dp,
                                    color = if (isChosen) Color.White else Color.Transparent,
                                    shape = CircleShape
                                )
                                .clickable { selectedAccentHex = hex },
                            contentAlignment = Alignment.Center
                        ) {
                            if (isChosen) {
                                Icon(Icons.Default.Check, contentDescription = null, tint = if (hex == "#F5F5F7") Color.Black else Color.White, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                // Action Buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            AppearancePreferences.removeWallpaper(context)
                            val reset = CustomThemeConfig()
                            wallpaperPath = null
                            wallpaperBitmap = null
                            wallpaperDim = reset.wallpaperDim
                            cardOpacity = reset.cardOpacity
                            selectedAccentHex = reset.accentHex
                            onSaveConfig(reset)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(42.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = appColors.textPrimary),
                        border = BorderStroke(1.dp, appColors.border)
                    ) {
                        Text(strings.resetThemeBtn, fontSize = 11.5.sp)
                    }

                    Button(
                        onClick = {
                            val newConfig = CustomThemeConfig(
                                wallpaperPath = wallpaperPath,
                                wallpaperDim = wallpaperDim,
                                cardOpacity = cardOpacity,
                                accentHex = selectedAccentHex
                            )
                            onSaveConfig(newConfig)
                            onSelectAppearance(AppAppearance.CUSTOM)
                            onDismiss()
                        },
                        modifier = Modifier
                            .weight(1.3f)
                            .height(42.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = appColors.accentSoft),
                        border = BorderStroke(1.dp, appColors.accent)
                    ) {
                        Text(strings.applyThemeBtn, color = appColors.accentText, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

// ================= MODAL LIVE LOG KHI TỐI ƯU =================
@Composable
fun LiveLogDialog(
    isCompressing: Boolean,
    statusText: String,
    logs: List<String>,
    detailedLogs: List<String> = emptyList(),
    rawErrorSummary: String? = null,
    savedRecord: CompressedVideoRecord?,
    videoMeta: VideoMetadata?,
    strings: AppStringsData,
    onDismiss: () -> Unit,
    onOpenTikTokStudio: () -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val appColors = LocalAppColors.current

    var isSendingDiscord by remember { mutableStateOf(false) }
    var discordSentSuccess by remember { mutableStateOf(false) }

    val hasError = logs.any { it.startsWith("[ERROR]") }
    val isFailed = !isCompressing && (savedRecord == null || hasError)

    LaunchedEffect(logs.size) {
        if (logs.isNotEmpty()) {
            listState.animateScrollToItem(logs.size - 1)
        }
    }

    Dialog(
        onDismissRequest = { if (!isCompressing) onDismiss() },
        properties = DialogProperties(dismissOnBackPress = !isCompressing, dismissOnClickOutside = !isCompressing)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(appColors.dialogSurface)
                .border(
                    1.dp,
                    if (isFailed) appColors.danger.copy(alpha = 0.5f) else appColors.border,
                    RoundedCornerShape(22.dp)
                )
                .padding(18.dp)
        ) {
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        isFailed -> appColors.dangerSoft
                                        isCompressing -> appColors.accentSoft
                                        else -> appColors.success.copy(alpha = 0.15f)
                                    }
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = when {
                                    isFailed -> Icons.Default.Error
                                    isCompressing -> Icons.Default.Terminal
                                    else -> Icons.Default.Check
                                },
                                contentDescription = null,
                                tint = when {
                                    isFailed -> appColors.danger
                                    isCompressing -> appColors.accent
                                    else -> appColors.success
                                },
                                modifier = Modifier.size(15.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = when {
                                isCompressing -> strings.logCompressingTitle
                                isFailed -> strings.logFailedTitle
                                else -> strings.logSuccessTitle
                            },
                            color = appColors.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    if (!isCompressing) {
                        IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = strings.close,
                                tint = appColors.textMuted
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (isCompressing) {
                        CircularProgressIndicator(
                            color = appColors.accent,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                    }
                    Text(
                        text = if (isFailed) (logs.findLast { it.startsWith("[ERROR]") } ?: strings.logFailedTitle) else statusText,
                        color = when {
                            isCompressing -> appColors.accentText
                            isFailed -> appColors.danger
                            else -> appColors.success
                        },
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(230.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(appColors.surfaceInput)
                        .border(
                            1.dp,
                            if (isFailed) appColors.danger.copy(alpha = 0.35f) else appColors.borderSubtle,
                            RoundedCornerShape(14.dp)
                        )
                        .padding(10.dp)
                ) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(logs) { line ->
                            val color = when {
                                line.startsWith("[START]") -> appColors.accentText
                                line.startsWith("[PROCESS]") -> Color(0xFF4FC3F7)
                                line.startsWith("[ERROR]") -> appColors.danger
                                line.startsWith("[SUCCESS]") -> appColors.success
                                else -> appColors.textSecondary
                            }
                            Text(
                                text = line,
                                color = color,
                                fontSize = 10.5.sp,
                                fontFamily = FontFamily.Monospace,
                                lineHeight = 15.sp,
                                modifier = Modifier.padding(vertical = 1.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                if (!isCompressing) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = appColors.textPrimary),
                            border = BorderStroke(1.dp, appColors.border)
                        ) {
                            Text(strings.close, fontSize = 12.5.sp)
                        }

                        if (isFailed) {
                            // Nút gửi log lỗi trực tiếp lên Discord Webhook của tác giả
                            Button(
                                onClick = {
                                    if (!isSendingDiscord && !discordSentSuccess) {
                                        isSendingDiscord = true
                                        scope.launch {
                                            val lastErr = rawErrorSummary
                                                ?: logs.findLast { it.startsWith("[ERROR]") }
                                                ?: "Unknown Error"
                                            val logsToSend = detailedLogs.ifEmpty { logs }
                                            val sent = DiscordWebhookManager.sendErrorLog(
                                                context = context,
                                                videoName = videoMeta?.name ?: "Video_Unknown",
                                                videoSizeMb = videoMeta?.sizeMb ?: "N/A",
                                                resolution = videoMeta?.resolution ?: "N/A",
                                                durationSec = videoMeta?.durationSec ?: "N/A",
                                                errorSummary = lastErr,
                                                logs = logsToSend
                                            )
                                            isSendingDiscord = false
                                            discordSentSuccess = sent
                                            if (sent) {
                                                Toast.makeText(context, strings.logToastDiscordSuccess, Toast.LENGTH_SHORT).show()
                                            } else {
                                                Toast.makeText(context, strings.logToastDiscordFail, Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    }
                                },
                                modifier = Modifier
                                    .weight(1.3f)
                                    .fillMaxHeight(),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (discordSentSuccess) appColors.success.copy(alpha = 0.2f) else appColors.danger.copy(alpha = 0.15f)
                                ),
                                border = BorderStroke(1.dp, if (discordSentSuccess) appColors.success else appColors.danger)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (isSendingDiscord) {
                                        CircularProgressIndicator(
                                            color = appColors.danger,
                                            strokeWidth = 2.dp,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(strings.logSendingDiscord, color = appColors.danger, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                                    } else if (discordSentSuccess) {
                                        Icon(Icons.Default.Check, contentDescription = null, tint = appColors.success, modifier = Modifier.size(15.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(strings.logSentDiscord, color = appColors.success, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                                    } else {
                                        Icon(Icons.Default.CloudUpload, contentDescription = null, tint = appColors.danger, modifier = Modifier.size(15.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(strings.logSendDiscord, color = appColors.danger, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        } else {
                            Button(
                                onClick = onOpenTikTokStudio,
                                modifier = Modifier
                                    .weight(1.3f)
                                    .fillMaxHeight(),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = appColors.surfaceElevated),
                                border = BorderStroke(1.dp, appColors.borderFocus)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.Upload, contentDescription = null, tint = appColors.accent, modifier = Modifier.size(15.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(strings.logPostTikTok, color = appColors.textPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ================= BOTTOM SHEET CHI TIẾT VIDEO ĐÃ TỐI ƯU =================
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryDetailDialog(
    record: CompressedVideoRecord,
    strings: AppStringsData,
    onDismiss: () -> Unit,
    onOpenTikTokStudio: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val appColors = LocalAppColors.current
    var showFullLogs by remember { mutableStateOf(false) }
    var isSendingDiscord by remember { mutableStateOf(false) }
    var discordSentSuccess by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val thumbnailBitmap = remember(record.id) {
        HistoryRepository.loadThumbnail(context, record.thumbnailFileName)
    }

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
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 22.dp)
                .padding(bottom = 24.dp)
        ) {
            Column {
                Text(
                    text = strings.historyProjectPrefix.format(record.displayName),
                    color = appColors.textPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.3).sp
                )

                Spacer(modifier = Modifier.height(14.dp))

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
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.Black)
                            .clickable { playSpecificVideo(context, record) }
                    ) {
                        if (thumbnailBitmap != null) {
                            Image(
                                bitmap = thumbnailBitmap.asImageBitmap(),
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color.Black.copy(alpha = 0.25f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = strings.historyPlayVideo,
                                    tint = Color.White,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                        } else {
                            Icon(
                                imageVector = Icons.Default.Movie,
                                contentDescription = null,
                                tint = appColors.textMuted,
                                modifier = Modifier
                                    .size(28.dp)
                                    .align(Alignment.Center)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    Column {
                        Text(
                            text = record.originalName,
                            color = appColors.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = "${record.resolution}  •  ${record.durationSec}s",
                            color = appColors.accentText,
                            fontSize = 11.5.sp
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "${record.optimizedSizeMb} MB",
                            color = appColors.success,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = strings.historyStoragePath,
                    color = appColors.textMuted,
                    fontSize = 11.sp
                )
                Text(
                    text = record.outputPath,
                    color = appColors.textSecondary,
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { showFullLogs = !showFullLogs }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (showFullLogs) strings.close else "${strings.historyViewAllLogs} (${record.logs.size})",
                        color = appColors.accentText,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = if (showFullLogs) "▲" else "▼",
                        color = appColors.accentText,
                        fontSize = 11.sp
                    )
                }

                AnimatedVisibility(visible = showFullLogs) {
                    Column {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(150.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(appColors.surfaceInput)
                                .border(1.dp, appColors.borderSubtle, RoundedCornerShape(10.dp))
                                .padding(8.dp)
                        ) {
                            LazyColumn(modifier = Modifier.fillMaxSize()) {
                                items(record.logs) { line ->
                                    Text(
                                        text = line,
                                        color = appColors.textMuted,
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace,
                                        lineHeight = 14.sp
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        OutlinedButton(
                            onClick = {
                                if (!isSendingDiscord && !discordSentSuccess) {
                                    isSendingDiscord = true
                                    scope.launch {
                                        val logsToSend = record.detailedLogs.ifEmpty { record.logs }
                                        val sent = DiscordWebhookManager.sendErrorLog(
                                            context = context,
                                            videoName = record.originalName,
                                            videoSizeMb = record.originalSizeMb,
                                            resolution = record.resolution,
                                            durationSec = record.durationSec,
                                            errorSummary = logsToSend.findLast {
                                                it.startsWith("[ERROR_RAW]") || it.startsWith(
                                                    "[ERROR]"
                                                )
                                            }
                                                ?: "Project history report",
                                            logs = logsToSend
                                        )
                                        isSendingDiscord = false
                                        discordSentSuccess = sent
                                        if (sent) {
                                            Toast.makeText(context, strings.logToastDiscordSuccess, Toast.LENGTH_SHORT).show()
                                        } else {
                                            Toast.makeText(context, strings.logToastDiscordFail, Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(32.dp),
                            shape = RoundedCornerShape(8.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = if (discordSentSuccess) appColors.success else appColors.accentText
                            ),
                            border = BorderStroke(1.dp, if (discordSentSuccess) appColors.success else appColors.borderSubtle),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            if (isSendingDiscord) {
                                CircularProgressIndicator(color = appColors.accent, strokeWidth = 1.5.dp, modifier = Modifier.size(12.dp))
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(strings.logSendingDiscord, fontSize = 11.sp)
                            } else if (discordSentSuccess) {
                                Icon(Icons.Default.Check, contentDescription = null, tint = appColors.success, modifier = Modifier.size(13.dp))
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(strings.logSentDiscord, fontSize = 11.sp, color = appColors.success)
                            } else {
                                Icon(Icons.Default.CloudUpload, contentDescription = null, tint = appColors.accentText, modifier = Modifier.size(13.dp))
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(strings.logSendDiscord, fontSize = 11.sp)
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TextButton(
                        onClick = {
                            playSpecificVideo(context, record)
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
                        Icon(
                            Icons.Default.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            strings.historyPlayVideo,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    Button(
                        onClick = onOpenTikTokStudio,
                        modifier = Modifier
                            .weight(1.3f)
                            .fillMaxHeight(),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = appColors.primaryCtaBg,
                            contentColor = appColors.primaryCtaContent
                        )
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Default.Upload,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                strings.logPostTikTok,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }
}

// Mở TikTok Studio trực tiếp bằng trình duyệt ngoài trên điện thoại
fun openTikTokStudioInBrowser(context: Context, strings: AppStringsData) {
    val studioUrl = "https://www.tiktok.com/tiktokstudio/upload"
    try {
        val intent = Intent(Intent.ACTION_VIEW, studioUrl.toUri()).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    } catch (_: Exception) {
        Toast.makeText(context, strings.openBrowserError, Toast.LENGTH_SHORT).show()
    }
}

// Dọn dẹp các tệp tạm cũ từ các phiên trước
fun cleanLegacyTempFiles(context: Context) {
    try {
        context.cacheDir?.listFiles()?.forEach { file ->
            if (file.name.contains("webview", ignoreCase = true) ||
                file.name.contains("chromium", ignoreCase = true) ||
                file.name.endsWith(".tmp") ||
                file.name.startsWith("temp_")
            ) {
                file.deleteRecursively()
            }
        }
        val appWebviewDir = File(context.dataDir, "app_webview")
        if (appWebviewDir.exists() && appWebviewDir.isDirectory) {
            appWebviewDir.deleteRecursively()
        }
    } catch (_: Exception) {
    }
}

// Phát chính xác video của record (tránh phát nhầm video khác)
fun playSpecificVideo(context: Context, record: CompressedVideoRecord) {
    val lang = LanguagePreferences.getLanguage(context)
    val strings = AppStrings.forLanguage(lang)
    val targetUri = resolveVideoUri(context, record)
    if (targetUri != null) {
        val playIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(targetUri, "video/mp4")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            val chooser = Intent.createChooser(
                playIntent,
                String.format(strings.playVideoChooser, record.displayName)
            )
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(chooser)
        } catch (_: Exception) {
            try {
                context.startActivity(playIntent)
            } catch (_: Exception) {
                Toast.makeText(context, strings.noVideoPlayerFound, Toast.LENGTH_SHORT).show()
            }
        }
    } else {
        Toast.makeText(
            context,
            String.format(strings.videoFileNotFound, record.displayName),
            Toast.LENGTH_LONG
        ).show()
    }
}

// Truy tìm chính xác Uri của video từ contentUri, MediaStore hoặc FileProvider
fun resolveVideoUri(context: Context, record: CompressedVideoRecord): Uri? {
    val resolver = context.contentResolver

    // 1. Kiểm tra trực tiếp contentUri đã lưu sẵn trong record
    if (!record.contentUri.isNullOrBlank()) {
        try {
            val directUri = record.contentUri.toUri()
            resolver.openInputStream(directUri)?.use {
                return directUri
            }
        } catch (_: Exception) {}
    }

    val fileName = File(record.outputPath).name

    // 2. Tra cứu MediaStore bằng DISPLAY_NAME chính xác
    try {
        val projection = arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME)
        val selection = "${MediaStore.Video.Media.DISPLAY_NAME} = ?"
        val selectionArgs = arrayOf(fileName)
        resolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            "${MediaStore.Video.Media.DATE_ADDED} DESC"
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idIdx = cursor.getColumnIndex(MediaStore.Video.Media._ID)
                if (idIdx != -1) {
                    val mediaId = cursor.getLong(idIdx)
                    val uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, mediaId)
                    try {
                        resolver.openInputStream(uri)?.use {
                            return uri
                        }
                    } catch (_: Exception) {}
                }
            }
        }
    } catch (_: Exception) {}

    // 3. Tra cứu theo từ khóa tên gốc nếu tên file đã đổi
    try {
        val baseName = record.originalName.substringBeforeLast(".")
        val projection = arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME)
        val selection = "${MediaStore.Video.Media.DISPLAY_NAME} LIKE ?"
        val selectionArgs = arrayOf("%$baseName%")
        resolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            "${MediaStore.Video.Media.DATE_ADDED} DESC"
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idIdx = cursor.getColumnIndex(MediaStore.Video.Media._ID)
                if (idIdx != -1) {
                    val mediaId = cursor.getLong(idIdx)
                    val uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, mediaId)
                    try {
                        resolver.openInputStream(uri)?.use {
                            return uri
                        }
                    } catch (_: Exception) {}
                }
            }
        }
    } catch (_: Exception) {}

    // 4. Tra cứu File vật lý trong thư mục Movies/RecompressBypass
    try {
        val moviesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES)
        val targetFile = File(moviesDir, "RecompressBypass/$fileName")
        if (targetFile.exists() && targetFile.length() > 0) {
            return try {
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", targetFile)
            } catch (_: Exception) {
                Uri.fromFile(targetFile)
            }
        }
    } catch (_: Exception) {}

    return null
}

// Mở liên kết từ thông báo từ xa một cách an toàn (chặn scheme nguy hiểm & chỉ mở HTTPS thuộc whitelist)
fun openSafeNoticeUrl(context: Context, rawUrl: String, strings: AppStringsData) {
    val trimmed = rawUrl.trim()
    if (!SocialVideoDownloader.isSafePublicHttpsUrl(trimmed)) {
        Toast.makeText(context, strings.openBrowserError, Toast.LENGTH_SHORT).show()
        return
    }
    val host = try {
        java.net.URL(trimmed).host.lowercase(Locale.US)
    } catch (_: Exception) {
        ""
    }
    val allowed = host == "github.com" ||
            host.endsWith(".github.com") ||
            host == "tiktok.com" ||
            host.endsWith(".tiktok.com")
    if (!allowed) {
        Toast.makeText(context, strings.openBrowserError, Toast.LENGTH_SHORT).show()
        return
    }
    try {
        val intent = Intent(Intent.ACTION_VIEW, trimmed.toUri()).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    } catch (_: Exception) {
        Toast.makeText(context, strings.openBrowserError, Toast.LENGTH_SHORT).show()
    }
}

// Trích xuất metadata, bitrate thực, FPS & thumbnail
suspend fun extractVideoMetadata(context: Context, uri: Uri): VideoMetadata = withContext(Dispatchers.IO) {
    var name = "video.mp4"
    var sizeBytes = 0L
    try {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx != -1 && !cursor.isNull(nameIdx)) {
                    cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { name = it }
                }
                if (sizeIdx != -1 && !cursor.isNull(sizeIdx)) {
                    sizeBytes = cursor.getLong(sizeIdx)
                }
            }
        }
    } catch (_: Exception) {
    }
    if (sizeBytes <= 0L) {
        try {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                if (afd.length > 0L) sizeBytes = afd.length
            }
        } catch (_: Exception) {
        }
    }

    val retriever = MediaMetadataRetriever()
    var rawWidth = 1080
    var rawHeight = 1920
    var rotation = 0
    var durationMs = 0L
    var bitrateBps = 0
    var fps = 30.0
    var thumbnail: Bitmap? = null

    try {
        retriever.setDataSource(context, uri)
        rawWidth = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 1080
        rawHeight = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 1920
        rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        bitrateBps = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull() ?: 0

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && durationMs > 0L) {
            val frames = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toIntOrNull()
            if (frames != null && frames > 0) {
                val calc = (frames * 1000.0) / durationMs.toDouble()
                if (calc in 10.0..140.0) fps = calc
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && fps == 30.0) {
            val capRate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)?.toDoubleOrNull()
            if (capRate != null && capRate in 24.0..140.0) fps = capRate
        }

        thumbnail = retriever.getFrameAtTime(500_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
    } catch (_: Exception) {
    } finally {
        retriever.release()
    }

    val (dispW, dispH) = if (rotation == 90 || rotation == 270) rawHeight to rawWidth else rawWidth to rawHeight
    val sizeMb = String.format(Locale.US, "%.2f", sizeBytes / (1024.0 * 1024.0))
    val durationSec = String.format(Locale.US, "%.1f", durationMs / 1000.0)

    VideoMetadata(
        uri = uri,
        name = name,
        sizeBytes = sizeBytes,
        sizeMb = sizeMb,
        resolution = "${dispW}x${dispH}",
        durationSec = durationSec,
        thumbnail = thumbnail,
        bitrateBps = bitrateBps,
        fps = fps
    )
}

// Xử lý tối ưu video và lưu lịch sử (UI hiển thị log ngắn gọn đã che, nhưng lưu đầy đủ detailedLogs cho Discord)
suspend fun processAndOptimizeVideo(
    context: Context,
    media: VideoMetadata,
    historyIndex: Int,
    language: AppLanguage = LanguagePreferences.getLanguage(context),
    overrideInputFile: File? = null,
    onLog: (String) -> Unit
): OptimizeProcessResult = withContext(Dispatchers.IO) {
    val startTime = System.currentTimeMillis()
    val isEn = (language == AppLanguage.EN)
    val tempIn = overrideInputFile ?: File(context.cacheDir, "temp_input.mp4")
    val tempOut = File(context.cacheDir, "temp_optimized.mp4")
    if (overrideInputFile == null && tempIn.exists()) tempIn.delete()
    if (tempOut.exists()) tempOut.delete()

    val initialLog = if (isEn) "[START] Reading video..." else "[START] Đang đọc video..."
    val logsCollector = mutableListOf(initialLog)
    val detailedLogsCollector = mutableListOf(
        initialLog,
        "[META] name=${media.name}, origSize=${media.sizeMb}MB (${media.sizeBytes}B), res=${media.resolution}, dur=${media.durationSec}s, preCompressed=${overrideInputFile != null}, rustNative=${RustCoreBridge.isNativeAvailable}"
    )

    val mainHandler = Handler(Looper.getMainLooper())
    fun appendUiLog(msg: String) {
        logsCollector.add(msg)
        detailedLogsCollector.add(msg)
        mainHandler.post {
            onLog(msg)
        }
    }

    val resolver = context.contentResolver
    var pendingItemUri: Uri? = null

    try {
        val streamBufSize = 1024 * 1024
        if (overrideInputFile == null) {
            val inStream = resolver.openInputStream(media.uri)
                ?: throw IllegalStateException(if (isEn) "Cannot read selected video." else "Không thể đọc video đã chọn.")
            inStream.use { input ->
                FileOutputStream(tempIn, false).use { output ->
                    input.copyTo(output, bufferSize = streamBufSize)
                }
            }
            detailedLogsCollector.add("[IO] Copied source to tempIn (${tempIn.length()} bytes)")
        } else {
            detailedLogsCollector.add("[IO] Using pre-compressed temp file (${tempIn.length()} bytes)")
        }

        appendUiLog(if (isEn) "[PROCESS] Optimizing video..." else "[PROCESS] Đang tối ưu video...")

        Mp4BypassOptimizer.optimize(
            inputFile = tempIn,
            outputFile = tempOut,
            onLog = { rustLine ->
                // Giữ ẩn trên UI nhưng ghi đầy đủ vào detailedLogs để gửi Discord
                detailedLogsCollector.add("[RUST] $rustLine")
            }
        )

        // Xóa ngay bản sao đầu vào (hoặc file nén trung gian) để tiết kiệm dung lượng và chỉ giữ file optimize
        if (tempIn.exists()) tempIn.delete()

        val optimizedBytes = tempOut.length()
        if (optimizedBytes <= 0L) {
            throw IllegalStateException(if (isEn) "Optimized output is empty." else "Tệp đầu ra bị rỗng.")
        }
        detailedLogsCollector.add("[IO] Rust optimize finished: outBytes=$optimizedBytes")

        val cleanBaseName = media.name
            .removeSuffix(".mp4")
            .removeSuffix(".mov")
            .removeSuffix(".MP4")
            .removeSuffix(".MOV")
            .replace(
                Regex(
                    "_(haze|v3|v4|v4\\.5|v45|v4\\.6|v46|nova|opt|optimized).*$",
                    RegexOption.IGNORE_CASE
                ), ""
            )
            .ifBlank { "video" }
        val outFileName = "${cleanBaseName}_opt.mp4"

        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, outFileName)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/RecompressBypass")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
        }

        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        }
        val itemUri = resolver.insert(collection, values)
            ?: throw IllegalStateException(if (isEn) "Cannot save video to gallery." else "Không thể lưu video vào thư viện.")
        pendingItemUri = itemUri

        val outStream = resolver.openOutputStream(itemUri)
            ?: throw IllegalStateException(if (isEn) "Cannot write video to gallery." else "Không thể ghi video vào thư viện.")
        outStream.use { out ->
            tempOut.inputStream().use { inFile ->
                inFile.copyTo(out, bufferSize = streamBufSize)
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            resolver.update(itemUri, values, null, null)
        }
        pendingItemUri = null

        val elapsedMs = System.currentTimeMillis() - startTime
        appendUiLog(
            if (isEn) "[SUCCESS] Saved to gallery (${elapsedMs}ms)"
            else "[SUCCESS] Đã lưu vào thư viện (${elapsedMs}ms)"
        )
        detailedLogsCollector.add("[GALLERY] Saved output -> Movies/RecompressBypass/$outFileName (uri=$itemUri)")

        val id = System.currentTimeMillis().toString()
        val displayName = HistoryRepository.generateDisplayName(historyIndex)

        // Lưu ảnh thumbnail cho lịch sử
        val thumbFileName = media.thumbnail?.let { bmp ->
            HistoryRepository.saveThumbnail(context, id, bmp)
        }

        val record = CompressedVideoRecord(
            id = id,
            displayName = displayName,
            originalName = media.name,
            originalSizeMb = media.sizeMb,
            optimizedSizeMb = String.format(
                Locale.US,
                "%.2f",
                optimizedBytes / (1024.0 * 1024.0)
            ),
            resolution = media.resolution,
            durationSec = media.durationSec,
            timestamp = System.currentTimeMillis(),
            outputPath = "Movies/RecompressBypass/$outFileName",
            thumbnailFileName = thumbFileName,
            logs = logsCollector,
            contentUri = itemUri.toString(),
            detailedLogs = detailedLogsCollector
        )

        HistoryRepository.saveRecord(context, record)
        OptimizeProcessResult(
            record = record,
            detailedLogs = detailedLogsCollector,
            rawErrorSummary = null
        )
    } catch (e: Throwable) {
        pendingItemUri?.let { orphanUri ->
            try {
                resolver.delete(orphanUri, null, null)
            } catch (_: Exception) {
            }
        }
        val rawErr = "${e.javaClass.simpleName}: ${e.message ?: "Unknown error"}"
        detailedLogsCollector.add("[ERROR_RAW] $rawErr")
        e.stackTrace.take(8).forEach { frame ->
            detailedLogsCollector.add("  at $frame")
        }
        val cleanErr = if (isEn) {
            "Unable to optimize this video file."
        } else {
            "Không thể tối ưu file video này."
        }
        appendUiLog("[ERROR] $cleanErr")
        OptimizeProcessResult(
            record = null,
            detailedLogs = detailedLogsCollector,
            rawErrorSummary = rawErr
        )
    } finally {
        if (tempIn.exists()) tempIn.delete()
        if (tempOut.exists()) tempOut.delete()
    }
}

// ================= MODAL CẬP NHẬT PRO STUDIO (GITHUB RELEASE) =================
@Composable
fun AppUpdateDialog(
    updateInfo: AppUpdateInfo,
    strings: AppStringsData,
    isForceUpdate: Boolean = true,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val appColors = LocalAppColors.current
    val currentLanguage = LocalAppLanguage.current
    val currentVer = remember { UpdateManager.getAppVersion(context) }
    var isDownloading by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableIntStateOf(0) }
    var downloadError by remember { mutableStateOf<String?>(null) }

    val canDismiss = !isDownloading && !isForceUpdate

    Dialog(
        onDismissRequest = { if (canDismiss) onDismiss() },
        properties = DialogProperties(
            dismissOnBackPress = canDismiss,
            dismissOnClickOutside = canDismiss
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(26.dp))
                .background(appColors.dialogSurface)
                .border(1.dp, appColors.border, RoundedCornerShape(26.dp))
                .padding(22.dp)
        ) {
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(RoundedCornerShape(13.dp))
                                .background(appColors.accentSoft),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.SystemUpdate,
                                contentDescription = null,
                                tint = appColors.accent,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = strings.updateDialogTitle,
                                color = appColors.textPrimary,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = (-0.2).sp
                            )
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = "v$currentVer → ${updateInfo.tagName} · ${updateInfo.apkSizeMb}",
                                color = appColors.accentText,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }

                    if (canDismiss) {
                        IconButton(onClick = onDismiss, modifier = Modifier.size(30.dp)) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = strings.close,
                                tint = appColors.textMuted,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = strings.updateDialogSubtitle,
                    color = appColors.textSecondary,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp
                )

                Spacer(modifier = Modifier.height(14.dp))

                Text(
                    text = strings.updateReleaseNotes,
                    color = appColors.textMuted,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(6.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 72.dp, max = 180.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(appColors.surfaceInput)
                        .border(1.dp, appColors.borderSubtle, RoundedCornerShape(14.dp))
                        .verticalScroll(rememberScrollState())
                        .padding(12.dp)
                ) {
                    Text(
                        text = updateInfo.getLocalizedChangelog(currentLanguage),
                        color = appColors.textPrimary.copy(alpha = 0.9f),
                        fontSize = 12.sp,
                        lineHeight = 17.5.sp
                    )
                }

                if (isDownloading) {
                    Spacer(modifier = Modifier.height(16.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(appColors.dialogSurfaceElevated)
                            .padding(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = strings.updateDownloading,
                                color = appColors.textPrimary,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "$downloadProgress%",
                                color = appColors.accentText,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        LinearProgressIndicator(
                            progress = { downloadProgress / 100f },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(CircleShape),
                            color = appColors.accent,
                            trackColor = appColors.borderSubtle
                        )
                    }
                }

                if (downloadError != null) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = downloadError!!,
                        color = appColors.danger,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }

                if (!isDownloading) {
                    Spacer(modifier = Modifier.height(18.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (canDismiss) {
                            TextButton(
                                onClick = onDismiss,
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.textButtonColors(
                                    containerColor = appColors.dialogSurfaceElevated,
                                    contentColor = appColors.textSecondary
                                )
                            ) {
                                Text(strings.updateLater, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            }
                        } else {
                            TextButton(
                                onClick = {
                                    try {
                                        val intent = Intent(
                                            Intent.ACTION_VIEW,
                                            UpdateManager.GITHUB_RELEASES_URL.toUri()
                                        ).apply {
                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        }
                                        context.startActivity(intent)
                                    } catch (_: Exception) {
                                        Toast.makeText(
                                            context,
                                            strings.openBrowserError,
                                            Toast.LENGTH_SHORT
                                        ).show()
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
                                Text(strings.openGithub, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                            }
                        }

                        Button(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                isDownloading = true
                                downloadError = null
                                scope.launch {
                                    val file = UpdateManager.downloadApk(context, updateInfo.apkDownloadUrl) { p ->
                                        downloadProgress = p
                                    }
                                    isDownloading = false
                                    if (file != null && file.exists()) {
                                        UpdateManager.installApk(context, file)
                                        if (canDismiss) onDismiss()
                                    } else {
                                        downloadError = strings.updateError
                                    }
                                }
                            },
                            modifier = Modifier
                                .weight(1.35f)
                                .fillMaxHeight(),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = appColors.primaryCtaBg,
                                contentColor = appColors.primaryCtaContent
                            )
                        ) {
                            Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(strings.updateNow, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

// ================= MODAL ỦNG HỘ TÁC GIẢ (GITHUB SPONSORS) =================
@Composable
fun SponsorPromptDialog(
    strings: AppStringsData,
    onDismiss: () -> Unit,
    onSponsorClick: () -> Unit
) {
    val appColors = LocalAppColors.current
    val sponsorPink = Color(0xFFEA4AAA)

    Dialog(onDismissRequest = onDismiss) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(appColors.dialogSurface)
                .border(1.dp, sponsorPink.copy(alpha = 0.45f), RoundedCornerShape(22.dp))
                .padding(20.dp)
        ) {
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(sponsorPink.copy(alpha = 0.16f))
                                .border(1.dp, sponsorPink.copy(alpha = 0.5f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Favorite,
                                contentDescription = null,
                                tint = sponsorPink,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = strings.sponsorDialogTitle,
                                color = appColors.textPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = strings.sponsorDialogSubtitle,
                                color = sponsorPink,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }

                    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = strings.close,
                            tint = appColors.textMuted
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(appColors.surfaceInput)
                        .border(1.dp, appColors.borderSubtle, RoundedCornerShape(12.dp))
                        .padding(12.dp)
                ) {
                    Column {
                        Text(
                            text = strings.sponsorDialogBody,
                            color = appColors.textSecondary,
                            fontSize = 12.sp,
                            lineHeight = 17.sp
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "github.com/sponsors/j7x69",
                            color = sponsorPink,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(42.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = appColors.textSecondary),
                        border = BorderStroke(1.dp, appColors.border)
                    ) {
                        Text(strings.sponsorLaterBtn, fontSize = 12.5.sp)
                    }

                    Button(
                        onClick = onSponsorClick,
                        modifier = Modifier
                            .weight(1.3f)
                            .fillMaxHeight(),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = sponsorPink.copy(alpha = 0.2f),
                            contentColor = sponsorPink
                        ),
                        border = BorderStroke(1.dp, sponsorPink)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Favorite,
                            contentDescription = null,
                            tint = sponsorPink,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = strings.sponsorNowBtn,
                            color = sponsorPink,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}
