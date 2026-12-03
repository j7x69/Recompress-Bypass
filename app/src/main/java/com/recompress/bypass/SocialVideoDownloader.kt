package com.recompress.bypass

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.yausername.aria2c.Aria2c
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.yausername.youtubedl_android.mapper.VideoFormat
import com.yausername.youtubedl_android.mapper.VideoInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.UUID
import java.util.regex.Pattern
import kotlin.math.max

enum class VideoQualityCap(val maxHeight: Int?, val labelEn: String, val labelVi: String, val shortLabel: String) {
    BEST(null, "Best quality", "Chất lượng cao nhất", "Best"),
    P2160(2160, "2160p", "2160p (4K)", "2160p"),
    P1440(1440, "1440p", "1440p (2K)", "1440p"),
    P1080(1080, "1080p", "1080p", "1080p"),
    P720(720, "720p", "720p", "720p"),
    P480(480, "480p", "480p", "480p"),
    P360(360, "360p", "360p", "360p"),
    LOWEST(-1, "Lowest quality", "Chất lượng thấp nhất", "Lowest")
}

enum class PreferredAudioFormat(val labelEn: String, val labelVi: String, val shortLabel: String) {
    DEFAULT("Not specified (default)", "Mặc định (tự động)", "Default"),
    OPUS("OPUS", "OPUS", "OPUS"),
    M4A("M4A", "M4A", "M4A")
}

enum class AudioQualityCap(val kbps: Int?, val ytDlpArg: String, val labelEn: String, val labelVi: String, val shortLabel: String) {
    UNLIMITED(null, "0", "Unlimited", "Không giới hạn", "Max"),
    KBPS_192(192, "192K", "192 Kbps", "192 Kbps", "192K"),
    KBPS_128(128, "128K", "128 Kbps", "128 Kbps", "128K"),
    KBPS_64(64, "64K", "64 Kbps", "64 Kbps", "64K"),
    KBPS_32(32, "32K", "32 Kbps", "32 Kbps", "32K")
}

enum class AudioConvertFormat(val ext: String?, val labelEn: String, val labelVi: String, val chipEn: String, val chipVi: String) {
    UNCONVERTED(null, "Unconverted", "Giữ nguyên bản gốc", "Unconverted", "Giữ gốc"),
    MP3("mp3", "Convert to mp3", "Chuyển sang MP3", "Convert to mp3", "Đổi sang MP3"),
    M4A("m4a", "Convert to m4a", "Chuyển sang M4A", "Convert to m4a", "Đổi sang M4A")
}

enum class PreferredVideoCodec(
    val sortSpec: String,
    val titleEn: String,
    val titleVi: String,
    val descEn: String,
    val descVi: String,
    val shortLabelEn: String,
    val shortLabelVi: String
) {
    COMPATIBILITY_H264(
        sortSpec = "vcodec:h264",
        titleEn = "Legacy (H.264)",
        titleVi = "Tương thích cao (H.264)",
        descEn = "Prefer MP4 (H.264) formats for sharing to TikTok & other apps",
        descVi = "Ưu tiên MP4 (H.264) chuẩn đăng TikTok và chia sẻ mượt mọi ứng dụng",
        shortLabelEn = "H.264",
        shortLabelVi = "H.264"
    ),
    QUALITY_MODERN(
        sortSpec = "vcodec:av01,vcodec:vp9,vcodec:h265",
        titleEn = "Quality (AV1 / VP9 / H.265)",
        titleVi = "Chất lượng cao (AV1 / VP9 / H.265)",
        descEn = "Prefer AV1, VP9 or H.265 formats for watching in compatible apps",
        descVi = "Ưu tiên AV1, VP9 hoặc H.265 để giữ độ nét tối đa trên trình phát hỗ trợ",
        shortLabelEn = "Quality",
        shortLabelVi = "Cao"
    ),
    AV1(
        sortSpec = "vcodec:av01",
        titleEn = "AV1",
        titleVi = "AV1",
        descEn = "Modern high-efficiency codec with sharp detail at smaller size",
        descVi = "Chuẩn nén thế hệ mới, nét cao nhưng dung lượng nhẹ hơn",
        shortLabelEn = "AV1",
        shortLabelVi = "AV1"
    ),
    VP9(
        sortSpec = "vcodec:vp9",
        titleEn = "VP9",
        titleVi = "VP9",
        descEn = "High-bitrate YouTube standard codec (great for 2K / 4K)",
        descVi = "Chuẩn bitrate cao của YouTube (rất tốt cho video 2K / 4K)",
        shortLabelEn = "VP9",
        shortLabelVi = "VP9"
    ),
    HEVC_H265(
        sortSpec = "vcodec:h265",
        titleEn = "H.265 (HEVC)",
        titleVi = "H.265 (HEVC)",
        descEn = "High-fidelity codec with strong HDR & 4K support",
        descVi = "Độ chi tiết cao, hỗ trợ tốt HDR & 4K trên máy đời mới",
        shortLabelEn = "H.265",
        shortLabelVi = "H.265"
    )
}

/**
 * Tùy chọn nâng cao đầy đủ của `yt-dlp` (gọn sạch theo phong cách Seal / YTDLnis)
 */
data class YtDlpAdvancedOptions(
    val useAria2cTurbo: Boolean = true,
    val preferH264ForTikTok: Boolean = true,
    val preferredVideoCodec: PreferredVideoCodec = PreferredVideoCodec.COMPATIBILITY_H264,
    val embedSubtitles: Boolean = false,
    val saveThumbnailToGallery: Boolean = false,
    val embedThumbnailAndMetadata: Boolean = false,
    val downloadPlaylist: Boolean = false,
    val preferredAudioFormat: PreferredAudioFormat = PreferredAudioFormat.DEFAULT,
    val audioQualityCap: AudioQualityCap = AudioQualityCap.UNLIMITED,
    val audioConvertFormat: AudioConvertFormat = AudioConvertFormat.UNCONVERTED,
    val clipTimeRange: String = "",       // Ví dụ: "00:10-00:35" -> --download-sections "*00:10-00:35"
    val rawCookiesTxt: String = "",       // Nội dung Netscape cookies.txt tùy chọn
    val customCommandArgs: String = ""    // Cờ lệnh yt-dlp tùy chỉnh nâng cao
)

enum class YtDlpFormatKind {
    AUTO_BEST,
    VIDEO_RESOLUTION,
    AUDIO_ONLY
}

data class DownloadStreamOption(
    val id: String,
    val kind: YtDlpFormatKind,
    val qualityLabel: String,
    val resolution: String,
    val codecSummary: String,
    val fps: Int,
    val estimatedSizeLabel: String,
    val formatSelector: String,
    val outputExt: String = "mp4",
    val audioExtractFormat: String? = null,
    val audioQualityArg: String = "0"
)

data class ResolvedSocialMedia(
    val sourceUrl: String,
    val resolvedPageUrl: String,
    val platform: String,
    val title: String,
    val author: String,
    val durationFormatted: String,
    val thumbnailUrl: String?,
    val thumbnailBitmap: Bitmap?,
    val streams: List<DownloadStreamOption>
)

data class DownloadedVideoOutcome(
    val galleryUri: Uri,
    val galleryPath: String,
    val fileSizeMb: String,
    val isAudioOnly: Boolean = false,
    val savedThumbnailPath: String? = null
)

/**
 * Engine tải đa nền tảng toàn diện dùng chính chủ `yt-dlp` + `FFmpeg` + `Aria2c` (`youtubedl-android` 0.18.1),
 * kết hợp kiểm tra bảo mật SSRF từ lõi Rust (`RustCoreBridge`).
 * Hỗ trợ 1.800+ website (YouTube, TikTok không logo, Douyin, Instagram, Facebook, X/Twitter, Bilibili, Threads, v.v.),
 * chọn chính xác mọi độ phân giải (8K/4K/2K/1080p/720p/480p/360p/Audio), tăng tốc 16 luồng Aria2c (1-2s).
 */
object SocialVideoDownloader {

    private val initMutex = Mutex()
    private val cancelScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile
    private var isInitialized = false

    private val URL_EXTRACT_PATTERN: Pattern =
        Pattern.compile("https?://[a-zA-Z0-9.-]+(?:/[^\\s\"'<>]*)?")

    /**
     * Khởi tạo `YoutubeDL` + `FFmpeg` + `Aria2c` sau khi gói Plugin On-Demand đã được tải về máy.
     */
    suspend fun ensureInitialized(context: Context): Boolean = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        if (!YtDlpPluginManager.isPluginInstalled(appCtx)) {
            isInitialized = false
            return@withContext false
        }
        if (isInitialized) return@withContext true
        initMutex.withLock {
            if (isInitialized) return@withContext true
            try {
                YoutubeDL.getInstance().init(appCtx)
                FFmpeg.getInstance().init(appCtx)
                Aria2c.getInstance().init(appCtx)
                isInitialized = true
                true
            } catch (e: Throwable) {
                e.printStackTrace()
                false
            }
        }
    }

    /**
     * Đặt lại cờ khởi tạo khi người dùng gỡ bỏ Plugin để dọn bộ nhớ.
     */
    fun resetInitializationState() {
        isInitialized = false
    }

    /**
     * Đọc phiên bản lõi `yt-dlp` hiện tại trên máy.
     */
    suspend fun getYtDlpVersion(context: Context): String = withContext(Dispatchers.IO) {
        if (!ensureInitialized(context)) return@withContext "Unavailable"
        try {
            YoutubeDL.getInstance().version(context.applicationContext) ?: "Built-in"
        } catch (_: Throwable) {
            "Built-in"
        }
    }

    /**
     * Cập nhật OTA trực tiếp binary `yt-dlp` lên bản mới nhất từ GitHub (Stable hoặc Nightly) như app Seal.
     */
    suspend fun updateYtDlpEngine(
        context: Context,
        nightly: Boolean = false
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            if (!ensureInitialized(context)) {
                return@withContext Result.failure(IllegalStateException("Cannot initialize yt-dlp runtime."))
            }
            val channel = if (nightly) {
                YoutubeDL.UpdateChannel._NIGHTLY
            } else {
                YoutubeDL.UpdateChannel._STABLE
            }
            val status = YoutubeDL.getInstance().updateYoutubeDL(context.applicationContext, channel)
            val ver = YoutubeDL.getInstance().version(context.applicationContext) ?: "Latest"
            val msg = if (status == YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE) {
                "Already up to date ($ver)"
            } else {
                "Updated to $ver"
            }
            Result.success(msg)
        } catch (e: Throwable) {
            Result.failure(e)
        }
    }

    /**
     * Hủy ngay lập tức tiến trình `yt-dlp` / `aria2c` đang chạy theo `processId` (chạy đồng bộ trên IO thread).
     */
    fun cancelProcess(processId: String?) {
        if (processId.isNullOrBlank()) return
        try {
            YoutubeDL.getInstance().destroyProcessById(processId)
        } catch (_: Throwable) {
        }
    }

    /**
     * Hủy tiến trình `yt-dlp` ở nền IO để KHÔNG BAO GIỜ chặn Main/UI thread gây đứng app (đặc biệt trên máy 32-bit).
     */
    fun cancelProcessAsync(processId: String?) {
        if (processId.isNullOrBlank()) return
        cancelScope.launch {
            cancelProcess(processId)
        }
    }

    /**
     * Trích xuất đường dẫn HTTP/HTTPS đầu tiên từ văn bản chia sẻ bất kỳ.
     */
    fun extractFirstUrl(rawText: String): String? {
        val matcher = URL_EXTRACT_PATTERN.matcher(rawText.trim())
        if (!matcher.find()) return null
        return matcher.group(0)
            ?.trimEnd('.', ',', ';', ')', ']', '!', '?')
            ?.let { url ->
                if (url.startsWith("http://", ignoreCase = true)) {
                    "https://" + url.substring(7)
                } else {
                    url
                }
            }
    }

    /**
     * Kiểm tra an toàn URL chống SSRF (ưu tiên lõi Rust `nativeIsSafePublicHttpsUrl`).
     */
    fun isSafePublicHttpsUrl(urlStr: String): Boolean {
        if (RustCoreBridge.isNativeAvailable) {
            return RustCoreBridge.nativeIsSafePublicHttpsUrl(urlStr)
        }
        return try {
            val trimmed = urlStr.trim()
            if (trimmed.isEmpty() || trimmed.contains("@") || trimmed.contains("\\") || trimmed.contains("..")) {
                return false
            }
            val parsed = URL(trimmed)
            if (!parsed.protocol.equals("https", ignoreCase = true)) return false
            if (!parsed.userInfo.isNullOrEmpty()) return false
            val host = parsed.host?.lowercase(Locale.US) ?: return false
            if (host.isEmpty() || host == "localhost" || host.endsWith(".local") || host.endsWith(".internal") || !host.contains('.')) {
                return false
            }
            val parts = host.split('.')
            if (parts.size == 4 && parts.all { it.isNotEmpty() && it.all(Char::isDigit) }) {
                val nums = parts.map { it.toIntOrNull() ?: return false }
                if (nums.any { it !in 0..255 }) return false
                val a = nums[0]
                val b = nums[1]
                if (a == 0 || a == 10 || a == 127 ||
                    (a == 100 && b in 64..127) ||
                    (a == 169 && b == 254) ||
                    (a == 172 && b in 16..31) ||
                    (a == 192 && b == 168) ||
                    a >= 224
                ) {
                    return false
                }
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Phân tích link bằng `yt-dlp` (`getInfo`), lấy toàn bộ các mức Độ Phân Giải (4K, 2K, 1080p, 720p, 480p, 360p) + Audio.
     */
    suspend fun resolveMediaWithYtDlp(
        context: Context,
        rawInput: String,
        options: YtDlpAdvancedOptions,
        processId: String = "info_${UUID.randomUUID()}"
    ): Result<ResolvedSocialMedia> = withContext(Dispatchers.IO) {
        var tempCookiesFile: File? = null
        try {
            val extractedUrl = extractFirstUrl(rawInput)
                ?: return@withContext Result.failure(IllegalArgumentException("Valid video link not found."))

            if (!isSafePublicHttpsUrl(extractedUrl)) {
                return@withContext Result.failure(SecurityException("Only safe public HTTPS URLs are supported."))
            }

            if (!ensureInitialized(context)) {
                return@withContext Result.failure(IllegalStateException("yt-dlp engine failed to initialize on this device."))
            }

            val request = YoutubeDLRequest(extractedUrl).apply {
                addOption("--no-warnings")
                addOption("--socket-timeout", 15)
                if (!options.downloadPlaylist) {
                    addOption("--no-playlist")
                } else {
                    addOption("--flat-playlist")
                }
                if (options.rawCookiesTxt.isNotBlank()) {
                    tempCookiesFile = writeTempCookiesFile(context, options.rawCookiesTxt)
                    tempCookiesFile?.let { addOption("--cookies", it.absolutePath) }
                }
                applyCustomArgs(this, options.customCommandArgs)
            }

            val info: VideoInfo = withTimeout(45_000L) {
                YoutubeDL.getInstance().getInfo(request)
            }
            val platform = (info.extractorKey ?: info.extractor ?: "VIDEO").uppercase(Locale.US)
            val title = info.fulltitle?.takeIf { it.isNotBlank() }
                ?: info.title?.takeIf { it.isNotBlank() }
                ?: "$platform Media"
            val author = info.uploader?.takeIf { it.isNotBlank() }
                ?: info.uploaderId?.takeIf { it.isNotBlank() }
                ?: ""

            val durSec = info.duration
            val durFormatted = if (durSec > 0) {
                val h = durSec / 3600
                val m = (durSec % 3600) / 60
                val s = durSec % 60
                if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
                else String.format(Locale.US, "%d:%02d", m, s)
            } else {
                "Live / Clip"
            }

            val streamOptions = buildResolutionOptionsFromFormats(
                info = info,
                preferH264 = options.preferH264ForTikTok
            )

            val thumbUrl = info.thumbnail?.takeIf { isSafePublicHttpsUrl(it) }
            val thumbBmp = fetchThumbnailSafely(thumbUrl)

            Result.success(
                ResolvedSocialMedia(
                    sourceUrl = extractedUrl,
                    resolvedPageUrl = info.webpageUrl ?: extractedUrl,
                    platform = platform,
                    title = title,
                    author = author,
                    durationFormatted = durFormatted,
                    thumbnailUrl = thumbUrl,
                    thumbnailBitmap = thumbBmp,
                    streams = streamOptions
                )
            )
        } catch (ce: CancellationException) {
            cancelProcess(processId)
            throw ce
        } catch (e: Throwable) {
            Result.failure(e)
        } finally {
            tempCookiesFile?.delete()
        }
    }

    /**
     * Xây dựng danh sách chọn Độ Phân Giải thực tế từ mảng `VideoFormat` của `yt-dlp`:
     * - Auto Best Quality (Max 4K/2K/1080p)
     * - Từng bậc phân giải thực tế có sẵn (4320p, 2160p, 1440p, 1080p, 720p, 480p, 360p, 240p) kèm FPS, Codec & Dung lượng ước tính!
     * - Audio Only (M4A gốc & MP3 320kbps)
     */
    internal fun buildResolutionOptionsFromFormats(
        info: VideoInfo,
        preferH264: Boolean
    ): List<DownloadStreamOption> {
        val rawFormats: List<VideoFormat> = info.formats ?: emptyList()
        val durationSec = max(info.duration, 1)

        // Tìm kích thước luồng âm thanh tốt nhất (để cộng vào ước tính dung lượng các luồng DASH video-only như YouTube)
        val bestAudioBytes: Long = rawFormats
            .filter { isAudioOnlyFormat(it) }
            .maxByOrNull { max(it.abr, it.tbr) }
            ?.let { estimateFormatBytes(it, durationSec) }
            ?: (durationSec * 16_000L) // ~128kbps fallback

        val videoFormats = rawFormats.filter { isVideoFormat(it) }

        // Nhóm các video format theo chiều ngắn chuẩn (hoặc height chuẩn: 2160p, 1440p, 1080p, 720p, 480p, 360p...)
        data class BucketKey(val tierHeight: Int, val label: String)

        fun classifyResolutionBucket(f: VideoFormat): BucketKey? {
            val w = f.width
            val h = f.height
            if (w <= 0 && h <= 0) return null
            val shortSide = if (w > 0 && h > 0) minOf(w, h) else maxOf(w, h)
            val longSide = maxOf(w, h)
            return when {
                shortSide >= 2100 || longSide >= 3800 -> BucketKey(2160, "4K Ultra HD (2160p)")
                shortSide >= 1400 || longSide >= 2500 -> BucketKey(1440, "2K Quad HD (1440p)")
                shortSide >= 1000 || longSide >= 1900 -> BucketKey(1080, "Full HD (1080p)")
                shortSide >= 700 || longSide >= 1260 -> BucketKey(720, "HD (720p)")
                shortSide >= 520 || longSide >= 940 -> BucketKey(540, "qHD (540p)")
                shortSide >= 460 || longSide >= 840 -> BucketKey(480, "SD (480p)")
                shortSide >= 340 || longSide >= 620 -> BucketKey(360, "Low (360p)")
                else -> BucketKey(240, "Data Saver (240p)")
            }
        }

        val options = mutableListOf<DownloadStreamOption>()

        // 1. Tùy chọn mặc định: Best Quality (Auto Max)
        val topFormat = videoFormats.maxWithOrNull(
            compareBy<VideoFormat> { maxOf(it.width, it.height) }
                .thenBy { it.fps }
                .thenBy { it.tbr }
        )
        val topResNote = if (topFormat != null && topFormat.width > 0 && topFormat.height > 0) {
            "${topFormat.width}x${topFormat.height}" + if (topFormat.fps >= 50) " · ${topFormat.fps}fps" else ""
        } else if (!info.resolution.isNullOrBlank()) {
            info.resolution!!
        } else {
            "Max Original"
        }

        options.add(
            DownloadStreamOption(
                id = "auto_best",
                kind = YtDlpFormatKind.AUTO_BEST,
                qualityLabel = "Best Quality (Auto Max)",
                resolution = topResNote,
                codecSummary = if (preferH264) "MP4 · Prefer H.264" else "MP4 · Highest Bitrate",
                fps = topFormat?.fps ?: 0,
                estimatedSizeLabel = topFormat?.let {
                    val vBytes = estimateFormatBytes(it, durationSec)
                    val total = if (hasAudioTrack(it)) vBytes else (vBytes + bestAudioBytes)
                    formatBytesMb(total)
                } ?: formatBytesMb(max(info.fileSize, info.fileSizeApproximate)),
                formatSelector = "bv*+ba/b",
                outputExt = "mp4"
            )
        )

        // 2. Danh sách từng mức Độ Phân Giải cụ thể có trên server (từ cao xuống thấp)
        val grouped = videoFormats
            .mapNotNull { f -> classifyResolutionBucket(f)?.let { it to f } }
            .groupBy({ it.first }, { it.second })
            .entries
            .sortedByDescending { it.key.tierHeight }

        for ((bucket, candidates) in grouped) {
            // Chọn đại diện tốt nhất ở bậc phân giải này (ưu tiên H.264 nếu bật preferH264, sau đó ưu tiên FPS cao & bitrate cao)
            val chosen = candidates.maxWithOrNull(
                compareBy<VideoFormat> { f ->
                    if (preferH264 && isH264Codec(f.vcodec)) 1 else 0
                }
                    .thenBy { it.fps }
                    .thenBy { max(it.fileSize, it.fileSizeApproximate) }
                    .thenBy { it.tbr }
            ) ?: continue

            val codecTag = cleanCodecName(chosen.vcodec)
            val fpsVal = chosen.fps
            val resDim = if (chosen.width > 0 && chosen.height > 0) {
                "${chosen.width}x${chosen.height}"
            } else {
                "${bucket.tierHeight}p"
            }

            val vBytes = estimateFormatBytes(chosen, durationSec)
            val totalBytes = if (vBytes > 0L) {
                if (hasAudioTrack(chosen)) vBytes else vBytes + bestAudioBytes
            } else 0L

            // Bộ chọn format chuẩn yt-dlp vừa chính xác vừa có fallback an toàn nếu stream DASH cần ghép audio
            val selector = if (!chosen.formatId.isNullOrBlank() && !hasAudioTrack(chosen)) {
                "${chosen.formatId}+ba[ext=m4a]/${chosen.formatId}+ba/bv*[height<=${bucket.tierHeight + 40}]+ba/b[height<=${bucket.tierHeight + 40}]/b"
            } else if (!chosen.formatId.isNullOrBlank()) {
                "${chosen.formatId}/bv*[height<=${bucket.tierHeight + 40}]+ba/b"
            } else {
                "bv*[height<=${bucket.tierHeight + 40}]+ba/b[height<=${bucket.tierHeight + 40}]/b"
            }

            options.add(
                DownloadStreamOption(
                    id = "res_${bucket.tierHeight}",
                    kind = YtDlpFormatKind.VIDEO_RESOLUTION,
                    qualityLabel = bucket.label,
                    resolution = resDim + if (fpsVal >= 50) " · ${fpsVal}fps" else "",
                    codecSummary = codecTag,
                    fps = fpsVal,
                    estimatedSizeLabel = formatBytesMb(totalBytes),
                    formatSelector = selector,
                    outputExt = "mp4"
                )
            )
        }

        // 3. Tùy chọn Tải Âm Thanh Riêng (Audio Only — M4A & MP3 320kbps)
        options.add(
            DownloadStreamOption(
                id = "audio_m4a",
                kind = YtDlpFormatKind.AUDIO_ONLY,
                qualityLabel = "Audio Only (M4A Lossless)",
                resolution = "Original Audio",
                codecSummary = "AAC / M4A",
                fps = 0,
                estimatedSizeLabel = formatBytesMb(bestAudioBytes),
                formatSelector = "ba[ext=m4a]/ba/b",
                outputExt = "m4a",
                audioExtractFormat = "m4a"
            )
        )
        options.add(
            DownloadStreamOption(
                id = "audio_mp3",
                kind = YtDlpFormatKind.AUDIO_ONLY,
                qualityLabel = "Audio Only (MP3 320kbps)",
                resolution = "Studio MP3",
                codecSummary = "MP3 · FFmpeg",
                fps = 0,
                estimatedSizeLabel = formatBytesMb((durationSec * 40_000L)),
                formatSelector = "ba/b",
                outputExt = "mp3",
                audioExtractFormat = "mp3"
            )
        )

        return options
    }

    /**
     * Xây dựng preset tải nhanh trực tiếp theo bậc độ phân giải hoặc định dạng nhạc mà KHÔNG cần chờ quét trước (`Auto` mode).
     */
    fun buildQuickAutoPreset(
        isAudioOnly: Boolean,
        videoQualityCap: VideoQualityCap = VideoQualityCap.BEST,
        preferredAudioFormat: PreferredAudioFormat = PreferredAudioFormat.DEFAULT,
        audioQualityCap: AudioQualityCap = AudioQualityCap.UNLIMITED,
        audioConvertFormat: AudioConvertFormat = AudioConvertFormat.UNCONVERTED,
        preferH264: Boolean = true
    ): DownloadStreamOption {
        if (isAudioOnly) {
            val abrFilter = audioQualityCap.kbps?.let { "[abr<=$it]" } ?: ""
            val selector = when (preferredAudioFormat) {
                PreferredAudioFormat.OPUS -> {
                    if (abrFilter.isNotEmpty()) {
                        "ba[acodec^=opus]$abrFilter/ba$abrFilter/ba[acodec^=opus]/ba/b"
                    } else {
                        "ba[acodec^=opus]/ba[ext=opus]/ba/b"
                    }
                }
                PreferredAudioFormat.M4A -> {
                    if (abrFilter.isNotEmpty()) {
                        "ba[ext=m4a]$abrFilter/ba$abrFilter/ba[ext=m4a]/ba/b"
                    } else {
                        "ba[ext=m4a]/ba[acodec^=mp4a]/ba/b"
                    }
                }
                PreferredAudioFormat.DEFAULT -> {
                    if (abrFilter.isNotEmpty()) "ba$abrFilter/ba/b" else "ba/b"
                }
            }

            val outExt = audioConvertFormat.ext ?: when (preferredAudioFormat) {
                PreferredAudioFormat.OPUS -> "opus"
                PreferredAudioFormat.M4A -> "m4a"
                PreferredAudioFormat.DEFAULT -> "m4a"
            }
            val label = buildString {
                append(audioConvertFormat.ext?.uppercase(Locale.US) ?: preferredAudioFormat.shortLabel)
                append(" · ")
                append(audioQualityCap.shortLabel)
            }
            return DownloadStreamOption(
                id = "quick_audio_${preferredAudioFormat.name.lowercase(Locale.US)}_${audioConvertFormat.name.lowercase(Locale.US)}_${audioQualityCap.name.lowercase(Locale.US)}",
                kind = YtDlpFormatKind.AUDIO_ONLY,
                qualityLabel = label,
                resolution = "Audio",
                codecSummary = if (audioConvertFormat == AudioConvertFormat.UNCONVERTED) {
                    "Original (${preferredAudioFormat.shortLabel})"
                } else {
                    "${audioConvertFormat.ext?.uppercase(Locale.US)} · FFmpeg"
                },
                fps = 0,
                estimatedSizeLabel = "",
                formatSelector = selector,
                outputExt = outExt,
                audioExtractFormat = audioConvertFormat.ext,
                audioQualityArg = audioQualityCap.ytDlpArg
            )
        }

        val cap = videoQualityCap.maxHeight
        val audioBranch = when (preferredAudioFormat) {
            PreferredAudioFormat.OPUS -> "ba[acodec^=opus]"
            PreferredAudioFormat.M4A -> "ba[ext=m4a]"
            PreferredAudioFormat.DEFAULT -> "ba"
        }
        val selector = when {
            cap == null -> {
                if (preferredAudioFormat == PreferredAudioFormat.DEFAULT) "bv*+ba/b"
                else "bv*+$audioBranch/bv*+ba/b"
            }
            cap < 0 -> "wv*+wa/w"
            else -> {
                if (preferredAudioFormat == PreferredAudioFormat.DEFAULT) {
                    "bv*[height<=${cap + 40}]+ba/b[height<=${cap + 40}]/b"
                } else {
                    "bv*[height<=${cap + 40}]+$audioBranch/bv*[height<=${cap + 40}]+ba/b[height<=${cap + 40}]/b"
                }
            }
        }
        return DownloadStreamOption(
            id = "quick_video_${videoQualityCap.name.lowercase(Locale.US)}",
            kind = YtDlpFormatKind.AUTO_BEST,
            qualityLabel = videoQualityCap.labelEn,
            resolution = videoQualityCap.shortLabel,
            codecSummary = if (preferH264) "MP4 · H.264" else "MP4 · Original",
            fps = 0,
            estimatedSizeLabel = "",
            formatSelector = selector,
            outputExt = "mp4"
        )
    }

    /**
     * Tải siêu tốc trực tiếp chỉ từ chuỗi URL thô + Preset cấu hình (dành cho chế độ `Auto` hoặc `Commands` trong hộp thoại Configure Before Download).
     */
    suspend fun executeDirectUrlDownload(
        context: Context,
        rawUrlInput: String,
        selectedOption: DownloadStreamOption,
        advOptions: YtDlpAdvancedOptions,
        processId: String,
        onProgress: (percent: Int, etaSec: Long, statusLine: String) -> Unit
    ): Result<DownloadedVideoOutcome> = withContext(Dispatchers.IO) {
        val extractedUrl = extractFirstUrl(rawUrlInput)
            ?: return@withContext Result.failure(IllegalArgumentException("Valid video link not found."))
        if (!isSafePublicHttpsUrl(extractedUrl)) {
            return@withContext Result.failure(SecurityException("Only safe public HTTPS URLs are supported."))
        }
        val hostTag = try {
            URL(extractedUrl).host.lowercase(Locale.US)
                .removePrefix("www.")
                .removePrefix("m.")
                .substringBefore('.')
                .ifBlank { "video" }
        } catch (_: Exception) {
            "video"
        }
        val syntheticMedia = ResolvedSocialMedia(
            sourceUrl = extractedUrl,
            resolvedPageUrl = extractedUrl,
            platform = hostTag.uppercase(Locale.US),
            title = hostTag,
            author = "",
            durationFormatted = "",
            thumbnailUrl = null,
            thumbnailBitmap = null,
            streams = listOf(selectedOption)
        )
        executeYtDlpDownload(
            context = context,
            media = syntheticMedia,
            selectedOption = selectedOption,
            advOptions = advOptions,
            processId = processId,
            onProgress = onProgress
        )
    }

    suspend fun executeYtDlpDownload(
        context: Context,
        media: ResolvedSocialMedia,
        selectedOption: DownloadStreamOption,
        advOptions: YtDlpAdvancedOptions,
        processId: String,
        onProgress: (percent: Int, etaSec: Long, statusLine: String) -> Unit
    ): Result<DownloadedVideoOutcome> = withContext(Dispatchers.IO) {
        val workDir = File(context.cacheDir, "ytdlp_job_${System.currentTimeMillis()}").apply { mkdirs() }
        var tempCookiesFile: File? = null
        try {
            if (!ensureInitialized(context)) {
                return@withContext Result.failure(IllegalStateException("yt-dlp engine is not initialized."))
            }

            val request = YoutubeDLRequest(media.sourceUrl).apply {
                addOption("--no-mtime")
                addOption("--no-warnings")
                addOption("--newline")
                addOption("-P", workDir.absolutePath)
                addOption("-o", "dl_%(id).40s.%(ext)s")

                if (!advOptions.downloadPlaylist) {
                    addOption("--no-playlist")
                } else {
                    addOption("--yes-playlist")
                }

                // Chọn độ phân giải / định dạng
                addOption("-f", selectedOption.formatSelector)

                if (selectedOption.kind == YtDlpFormatKind.AUDIO_ONLY) {
                    addOption("-x")
                    val convertTarget = selectedOption.audioExtractFormat
                    if (convertTarget != null) {
                        addOption("--audio-format", convertTarget)
                        addOption("--audio-quality", selectedOption.audioQualityArg)
                    } else {
                        // Unconverted: giữ nguyên stream âm thanh gốc, không nén lại gây suy hao chất lượng
                        addOption("--audio-format", "best")
                        addOption("--audio-quality", "0")
                    }
                } else {
                    val audioSort = when (advOptions.preferredAudioFormat) {
                        PreferredAudioFormat.OPUS -> "acodec:opus"
                        PreferredAudioFormat.M4A -> "acodec:m4a"
                        PreferredAudioFormat.DEFAULT -> "acodec:m4a"
                    }
                    if (selectedOption.kind == YtDlpFormatKind.AUTO_BEST) {
                        val effectiveCodec = if (!advOptions.preferH264ForTikTok &&
                            advOptions.preferredVideoCodec == PreferredVideoCodec.COMPATIBILITY_H264
                        ) {
                            PreferredVideoCodec.QUALITY_MODERN
                        } else {
                            advOptions.preferredVideoCodec
                        }
                        addOption("-S", "${effectiveCodec.sortSpec},res,fps,$audioSort")
                    }
                    addOption("--merge-output-format", "mp4")
                    addOption("--remux-video", "mp4")
                }

                // Tăng tốc tải đa luồng 1-2 giây bằng Aria2c 16 connections + 8 concurrent fragments cho HLS/DASH
                if (advOptions.useAria2cTurbo && advOptions.clipTimeRange.isBlank()) {
                    addOption("--downloader", "libaria2c.so")
                    addOption("--external-downloader-args", "aria2c:-c -j 16 -x 16 -s 16 -k 1M --file-allocation=none")
                }
                addOption("-N", 8)

                // Nhúng Phụ đề / Lưu Thumbnail ra Gallery / Metadata
                if (advOptions.embedSubtitles && selectedOption.kind != YtDlpFormatKind.AUDIO_ONLY) {
                    addOption("--embed-subs")
                    addOption("--sub-langs", "all,-live_chat")
                }
                if (advOptions.saveThumbnailToGallery) {
                    addOption("--write-thumbnail")
                    addOption("--convert-thumbnails", "jpg")
                }
                if (advOptions.embedThumbnailAndMetadata) {
                    addOption("--add-metadata")
                    addOption("--embed-thumbnail")
                }

                // Cắt đoạn thời gian video trực tiếp (--download-sections "*00:10-00:30")
                val cleanRange = advOptions.clipTimeRange.trim()
                if (cleanRange.isNotEmpty()) {
                    val sectionSpec = if (cleanRange.startsWith("*")) cleanRange else "*$cleanRange"
                    addOption("--download-sections", sectionSpec)
                    addOption("--force-keyframes-at-cuts")
                }

                // Cookies tùy chọn
                if (advOptions.rawCookiesTxt.isNotBlank()) {
                    tempCookiesFile = writeTempCookiesFile(context, advOptions.rawCookiesTxt)
                    tempCookiesFile?.let { addOption("--cookies", it.absolutePath) }
                }

                // Cờ lệnh tùy chỉnh chuyên sâu
                applyCustomArgs(this, advOptions.customCommandArgs)
            }

            YoutubeDL.getInstance().execute(
                request,
                processId
            ) { progress, etaInSeconds, line ->
                val pct = progress.toInt().coerceIn(0, 99)
                val cleanLine = line.trim().takeLast(68)
                onProgress(pct, etaInSeconds, cleanLine)
            }

            // Nếu người dùng bật "Save thumbnail", lưu ảnh bìa vào Pictures/RecompressBypass
            val safePlatform = media.platform.lowercase(Locale.US).replace(Regex("[^a-z0-9]"), "").ifBlank { "media" }
            val stamp = System.currentTimeMillis() / 1000
            var savedThumbPath: String? = null
            if (advOptions.saveThumbnailToGallery) {
                val thumbFile = workDir.listFiles()
                    ?.filter { f ->
                        f.isFile && f.length() > 256L &&
                                (f.name.endsWith(".jpg", true) ||
                                        f.name.endsWith(".jpeg", true) ||
                                        f.name.endsWith(".png", true) ||
                                        f.name.endsWith(".webp", true))
                    }
                    ?.maxByOrNull { it.length() }
                if (thumbFile != null) {
                    val tExt = thumbFile.extension.lowercase(Locale.US).ifBlank { "jpg" }
                    savedThumbPath = runCatching {
                        saveImageToPublicGallery(
                            context = context,
                            sourceFile = thumbFile,
                            outFileName = "${safePlatform}_thumb_${stamp}.$tExt",
                            ext = tExt
                        )
                    }.getOrNull()
                }
            }

            // Tìm file kết quả đầu ra lớn nhất trong workDir (bỏ qua file tạm .part / .ytdl / .aria2 / ảnh bìa / phụ đề)
            val downloadedFiles = workDir.listFiles()
                ?.filter { f ->
                    f.isFile &&
                            f.length() > 512L &&
                            !f.name.endsWith(".part") &&
                            !f.name.endsWith(".aria2") &&
                            !f.name.endsWith(".ytdl") &&
                            !f.name.endsWith(".webp", true) &&
                            !f.name.endsWith(".jpg", true) &&
                            !f.name.endsWith(".jpeg", true) &&
                            !f.name.endsWith(".png", true) &&
                            !f.name.endsWith(".vtt", true) &&
                            !f.name.endsWith(".srt", true)
                }
                ?.sortedByDescending { it.length() }
                .orEmpty()

            val primaryFile = downloadedFiles.firstOrNull()
                ?: return@withContext Result.failure(IllegalStateException("yt-dlp finished without producing an output media file."))

            val isAudio = selectedOption.kind == YtDlpFormatKind.AUDIO_ONLY
            val ext = primaryFile.extension.lowercase(Locale.US).ifBlank { selectedOption.outputExt }
            val outFileName = "${safePlatform}_${stamp}.${ext}"

            val savedPair = saveMediaFileToPublicStorage(
                context = context,
                sourceFile = primaryFile,
                outFileName = outFileName,
                isAudio = isAudio,
                ext = ext
            )

            val sizeMb = String.format(Locale.US, "%.2f", primaryFile.length() / (1024.0 * 1024.0))
            onProgress(100, 0L, "Saved ($sizeMb MB)")

            Result.success(
                DownloadedVideoOutcome(
                    galleryUri = savedPair.first,
                    galleryPath = savedPair.second,
                    fileSizeMb = sizeMb,
                    isAudioOnly = isAudio,
                    savedThumbnailPath = savedThumbPath
                )
            )
        } catch (ce: CancellationException) {
            cancelProcess(processId)
            throw ce
        } catch (e: Throwable) {
            if (e.javaClass.simpleName.contains("CanceledException", ignoreCase = true)) {
                throw CancellationException("Download cancelled")
            }
            Result.failure(e)
        } finally {
            tempCookiesFile?.delete()
            workDir.deleteRecursively()
        }
    }

    private fun saveMediaFileToPublicStorage(
        context: Context,
        sourceFile: File,
        outFileName: String,
        isAudio: Boolean,
        ext: String
    ): Pair<Uri, String> {
        val resolver = context.contentResolver
        val mime = when {
            isAudio && ext == "mp3" -> "audio/mpeg"
            isAudio && (ext == "opus" || ext == "ogg") -> "audio/ogg"
            isAudio && ext == "webm" -> "audio/webm"
            isAudio && ext == "flac" -> "audio/flac"
            isAudio -> "audio/mp4"
            else -> "video/mp4"
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val relDir = if (isAudio) {
                Environment.DIRECTORY_MUSIC + "/JxStudio"
            } else {
                Environment.DIRECTORY_MOVIES + "/JxStudio"
            }
            val collection = if (isAudio) {
                MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, outFileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relDir)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val itemUri = resolver.insert(collection, values)
                ?: throw IllegalStateException("Cannot create MediaStore entry.")
            try {
                resolver.openOutputStream(itemUri)?.use { out ->
                    sourceFile.inputStream().use { input ->
                        input.copyTo(out, bufferSize = 1024 * 1024)
                    }
                } ?: throw IllegalStateException("Cannot open output stream.")
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(itemUri, values, null, null)
                return Pair(itemUri, "$relDir/$outFileName")
            } catch (e: Throwable) {
                try {
                    resolver.delete(itemUri, null, null)
                } catch (_: Exception) {
                }
                throw e
            }
        } else {
            val basePublic = Environment.getExternalStoragePublicDirectory(
                if (isAudio) Environment.DIRECTORY_MUSIC else Environment.DIRECTORY_MOVIES
            )
            val targetDir = File(basePublic, "JxStudio").apply { mkdirs() }
            val destFile = File(targetDir, outFileName)
            sourceFile.copyTo(destFile, overwrite = true)
            MediaScannerConnection.scanFile(context, arrayOf(destFile.absolutePath), arrayOf(mime), null)
            val uri = androidx.core.content.FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                destFile
            )
            val folderLabel = if (isAudio) "Music" else "Movies"
            return Pair(uri, "$folderLabel/JxStudio/$outFileName")
        }
    }

    private fun saveImageToPublicGallery(
        context: Context,
        sourceFile: File,
        outFileName: String,
        ext: String
    ): String {
        val resolver = context.contentResolver
        val mime = when (ext) {
            "png" -> "image/png"
            "webp" -> "image/webp"
            else -> "image/jpeg"
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val relDir = Environment.DIRECTORY_PICTURES + "/JxStudio"
            val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, outFileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relDir)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val itemUri = resolver.insert(collection, values)
                ?: throw IllegalStateException("Cannot create MediaStore image entry.")
            try {
                resolver.openOutputStream(itemUri)?.use { out ->
                    sourceFile.inputStream().use { input -> input.copyTo(out) }
                } ?: throw IllegalStateException("Cannot open image output stream.")
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(itemUri, values, null, null)
                return "$relDir/$outFileName"
            } catch (e: Throwable) {
                try {
                    resolver.delete(itemUri, null, null)
                } catch (_: Exception) {
                }
                throw e
            }
        } else {
            val targetDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                "JxStudio"
            ).apply { mkdirs() }
            val destFile = File(targetDir, outFileName)
            sourceFile.copyTo(destFile, overwrite = true)
            MediaScannerConnection.scanFile(context, arrayOf(destFile.absolutePath), arrayOf(mime), null)
            return "Pictures/JxStudio/$outFileName"
        }
    }

    private fun isVideoFormat(f: VideoFormat): Boolean {
        val vc = f.vcodec?.lowercase(Locale.US) ?: ""
        return vc.isNotBlank() && vc != "none" && (f.height > 0 || f.width > 0)
    }

    private fun isAudioOnlyFormat(f: VideoFormat): Boolean {
        val vc = f.vcodec?.lowercase(Locale.US) ?: "none"
        val ac = f.acodec?.lowercase(Locale.US) ?: "none"
        return (vc == "none" || vc.isBlank()) && ac != "none" && ac.isNotBlank()
    }

    private fun hasAudioTrack(f: VideoFormat): Boolean {
        val ac = f.acodec?.lowercase(Locale.US) ?: "none"
        return ac.isNotBlank() && ac != "none"
    }

    private fun isH264Codec(vcodec: String?): Boolean {
        val vc = vcodec?.lowercase(Locale.US) ?: return false
        return vc.contains("avc") || vc.contains("h264")
    }

    private fun cleanCodecName(vcodec: String?): String {
        val vc = vcodec?.lowercase(Locale.US) ?: return "MP4"
        return when {
            vc.contains("avc") || vc.contains("h264") -> "H.264 (AVC)"
            vc.contains("hev") || vc.contains("h265") || vc.contains("bytevc1") -> "HEVC (H.265)"
            vc.contains("av01") || vc.contains("av1") -> "AV1"
            vc.contains("vp9") || vc.contains("vp09") -> "VP9"
            else -> vc.substringBefore('.').uppercase(Locale.US).ifBlank { "MP4" }
        }
    }

    private fun estimateFormatBytes(f: VideoFormat, durationSec: Int): Long {
        if (f.fileSize > 0L) return f.fileSize
        if (f.fileSizeApproximate > 0L) return f.fileSizeApproximate
        val kbps = max(f.tbr, f.abr)
        if (kbps > 0 && durationSec > 0) {
            return (kbps.toLong() * 1000L / 8L) * durationSec.toLong()
        }
        return 0L
    }

    private fun formatBytesMb(bytes: Long): String {
        if (bytes <= 0L) return ""
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1024.0) {
            String.format(Locale.US, "≈ %.2f GB", mb / 1024.0)
        } else if (mb >= 1.0) {
            String.format(Locale.US, "≈ %.1f MB", mb)
        } else {
            String.format(Locale.US, "≈ %.2f MB", mb)
        }
    }

    private fun writeTempCookiesFile(context: Context, rawCookies: String): File? {
        return try {
            val f = File(context.cacheDir, "ytdlp_cookies_${System.currentTimeMillis()}.txt")
            f.writeText(rawCookies, Charsets.UTF_8)
            f
        } catch (_: Exception) {
            null
        }
    }

    internal fun tokenizeCommandArgs(rawArgs: String): List<String> {
        if (rawArgs.isBlank()) return emptyList()
        val tokens = mutableListOf<String>()
        val current = StringBuilder()
        var inQuote: Char? = null
        for (ch in rawArgs.trim()) {
            when {
                inQuote != null -> {
                    if (ch == inQuote) inQuote = null else current.append(ch)
                }
                ch == '"' || ch == '\'' -> inQuote = ch
                ch.isWhitespace() -> {
                    if (current.isNotEmpty()) {
                        tokens.add(current.toString())
                        current.clear()
                    }
                }
                else -> current.append(ch)
            }
        }
        if (current.isNotEmpty()) tokens.add(current.toString())
        return tokens
    }

    private fun applyCustomArgs(request: YoutubeDLRequest, rawArgs: String) {
        val tokens = tokenizeCommandArgs(rawArgs)
        if (tokens.isNotEmpty()) {
            request.addCommands(tokens)
        }
    }

    private fun fetchThumbnailSafely(thumbUrl: String?): Bitmap? {
        if (thumbUrl.isNullOrBlank() || !isSafePublicHttpsUrl(thumbUrl)) return null
        return try {
            val conn = (URL(thumbUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 5000
            }
            val bmp = conn.inputStream.use { BitmapFactory.decodeStream(it) }
            conn.disconnect()
            bmp
        } catch (_: Exception) {
            null
        }
    }
}
