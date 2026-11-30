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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.UUID
import java.util.regex.Pattern
import kotlin.math.max

/**
 * Tùy chọn nâng cao đầy đủ của `yt-dlp` (tương đương Seal / YTDLnis)
 */
data class YtDlpAdvancedOptions(
    val useAria2cTurbo: Boolean = true,
    val preferH264ForTikTok: Boolean = true,
    val embedSubtitles: Boolean = false,
    val embedThumbnailAndMetadata: Boolean = false,
    val downloadPlaylist: Boolean = false,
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
    val audioExtractFormat: String? = null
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
    val isAudioOnly: Boolean = false
)

/**
 * Engine tải đa nền tảng toàn diện dùng chính chủ `yt-dlp` + `FFmpeg` + `Aria2c` (`youtubedl-android` 0.18.1),
 * kết hợp kiểm tra bảo mật SSRF từ lõi Rust (`RustCoreBridge`).
 * Hỗ trợ 1.800+ website (YouTube, TikTok không logo, Douyin, Instagram, Facebook, X/Twitter, Bilibili, Threads, v.v.),
 * chọn chính xác mọi độ phân giải (8K/4K/2K/1080p/720p/480p/360p/Audio), tăng tốc 16 luồng Aria2c (1-2s).
 */
object SocialVideoDownloader {

    private val initMutex = Mutex()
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
     * Hủy ngay lập tức tiến trình `yt-dlp` / `aria2c` đang chạy theo `processId`.
     */
    fun cancelProcess(processId: String?) {
        if (processId.isNullOrBlank()) return
        try {
            YoutubeDL.getInstance().destroyProcessById(processId)
        } catch (_: Throwable) {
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

            val info: VideoInfo = YoutubeDL.getInstance().getInfo(request)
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
     * Thực thi tải siêu tốc bằng `yt-dlp` + `Aria2c` (16 luồng) + `FFmpeg` (ghép MP4 / trích xuất nhạc / cắt đoạn)
     * và xuất trực tiếp vào thư viện Thiết bị (`Movies/RecompressBypass` hoặc `Music/RecompressBypass`).
     */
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
                    addOption("--audio-format", selectedOption.audioExtractFormat ?: "mp3")
                    addOption("--audio-quality", "0")
                } else {
                    if (advOptions.preferH264ForTikTok && selectedOption.kind == YtDlpFormatKind.AUTO_BEST) {
                        addOption("-S", "vcodec:h264,res,fps,acodec:m4a")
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

                // Nhúng Phụ đề / Ảnh bìa / Metadata nếu bật
                if (advOptions.embedSubtitles && selectedOption.kind != YtDlpFormatKind.AUDIO_ONLY) {
                    addOption("--embed-subs")
                    addOption("--sub-langs", "all,-live_chat")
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

            // Tìm file kết quả đầu ra lớn nhất trong workDir (bỏ qua file tạm .part / .ytdl / .aria2)
            val downloadedFiles = workDir.listFiles()
                ?.filter { f ->
                    f.isFile &&
                            f.length() > 512L &&
                            !f.name.endsWith(".part") &&
                            !f.name.endsWith(".aria2") &&
                            !f.name.endsWith(".ytdl") &&
                            !f.name.endsWith(".webp") &&
                            !f.name.endsWith(".jpg") &&
                            !f.name.endsWith(".png") &&
                            !f.name.endsWith(".vtt") &&
                            !f.name.endsWith(".srt")
                }
                ?.sortedByDescending { it.length() }
                .orEmpty()

            val primaryFile = downloadedFiles.firstOrNull()
                ?: return@withContext Result.failure(IllegalStateException("yt-dlp finished without producing an output media file."))

            val isAudio = selectedOption.kind == YtDlpFormatKind.AUDIO_ONLY
            val ext = primaryFile.extension.lowercase(Locale.US).ifBlank { selectedOption.outputExt }
            val safePlatform = media.platform.lowercase(Locale.US).replace(Regex("[^a-z0-9]"), "").ifBlank { "media" }
            val outFileName = "${safePlatform}_${System.currentTimeMillis() / 1000}.${ext}"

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
                    isAudioOnly = isAudio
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
            isAudio -> "audio/mp4"
            else -> "video/mp4"
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val relDir = if (isAudio) {
                Environment.DIRECTORY_MUSIC + "/RecompressBypass"
            } else {
                Environment.DIRECTORY_MOVIES + "/RecompressBypass"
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
            val targetDir = File(basePublic, "RecompressBypass").apply { mkdirs() }
            val destFile = File(targetDir, outFileName)
            sourceFile.copyTo(destFile, overwrite = true)
            MediaScannerConnection.scanFile(context, arrayOf(destFile.absolutePath), arrayOf(mime), null)
            val uri = androidx.core.content.FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                destFile
            )
            val folderLabel = if (isAudio) "Music" else "Movies"
            return Pair(uri, "$folderLabel/RecompressBypass/$outFileName")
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
