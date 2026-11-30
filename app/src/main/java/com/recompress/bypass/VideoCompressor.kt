package com.recompress.bypass

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.AudioEncoderSettings
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.min

enum class CompressionLevel(
    val id: String,
    val bitrateFactor: Float,
    val maxBitrateBps: Int,
    val highFpsMaxBitrateBps: Int,
    val minBitrateBps: Int,
    val maxSourceCapRatio: Float,
    val maxShortSidePx: Int
) {
    LIGHT(
        id = "light",
        bitrateFactor = 0.75f,
        maxBitrateBps = 20_000_000,
        highFpsMaxBitrateBps = 24_000_000,
        minBitrateBps = 5_000_000,
        maxSourceCapRatio = 0.88f,
        maxShortSidePx = 1440
    ),
    MEDIUM(
        id = "medium",
        bitrateFactor = 0.52f,
        maxBitrateBps = 12_000_000,
        highFpsMaxBitrateBps = 15_000_000,
        minBitrateBps = 3_000_000,
        maxSourceCapRatio = 0.65f,
        maxShortSidePx = 1080
    ),
    HIGH(
        id = "high",
        bitrateFactor = 0.32f,
        maxBitrateBps = 5_500_000,
        highFpsMaxBitrateBps = 6_800_000,
        minBitrateBps = 1_500_000,
        maxSourceCapRatio = 0.42f,
        maxShortSidePx = 720
    )
}

data class CompressionProfile(
    val targetBitrateBps: Int,
    val targetAudioBitrateBps: Int,
    val targetShortSidePx: Int?
)

data class CompressionEstimate(
    val estimatedBytes: Long,
    val estimatedMb: String,
    val savedPercent: Int
)

data class CompressionOutcome(
    val outputFile: File,
    val outputSizeBytes: Long,
    val outputSizeMb: String,
    val savedPercent: Int,
    val elapsedMs: Long,
    val galleryUri: Uri? = null,
    val galleryPath: String? = null,
    val detailedLogs: List<String> = emptyList()
)

object VideoCompressor {

    const val LARGE_VIDEO_THRESHOLD_BYTES: Long = 100L * 1024L * 1024L
    const val STUDIO_AUDIO_BITRATE_BPS: Int = 192_000

    internal fun computeCompressionProfile(
        sourceBitrateBps: Int,
        sourceWidth: Int,
        sourceHeight: Int,
        level: CompressionLevel,
        sourceFps: Double = 30.0
    ): CompressionProfile {
        val isHighFps = sourceFps >= 48.0
        val fallbackBitrate = when (level) {
            CompressionLevel.LIGHT -> if (isHighFps) 20_000_000 else 16_000_000
            CompressionLevel.MEDIUM -> if (isHighFps) 12_000_000 else 9_500_000
            CompressionLevel.HIGH -> if (isHighFps) 5_500_000 else 4_200_000
        }

        val effectiveSource = if (sourceBitrateBps > 0) sourceBitrateBps else fallbackBitrate
        val ceiling = if (isHighFps) level.highFpsMaxBitrateBps else level.maxBitrateBps

        // Nếu độ phân giải gốc nhỏ (<= 720p), điều chỉnh trần hợp lý để không phí băng thông vô ích
        val shortSide = min(sourceWidth, sourceHeight)
        val resAdjustedCeiling = if (shortSide in 1..720) {
            when (level) {
                CompressionLevel.LIGHT -> min(ceiling, if (isHighFps) 12_000_000 else 9_500_000)
                CompressionLevel.MEDIUM -> min(ceiling, if (isHighFps) 8_000_000 else 6_500_000)
                CompressionLevel.HIGH -> min(ceiling, if (isHighFps) 4_500_000 else 3_600_000)
            }
        } else {
            ceiling
        }

        val scaled = (effectiveSource.toLong() * level.bitrateFactor).toLong()
            .coerceIn(level.minBitrateBps.toLong(), resAdjustedCeiling.toLong())
            .toInt()

        // Không bao giờ bơm bitrate cao hơn video gốc & đảm bảo thứ tự LIGHT > MEDIUM > HIGH ngay cả với video bitrate thấp
        val targetBitrate = if (sourceBitrateBps > 0) {
            val strictCap = (sourceBitrateBps.toLong() * level.maxSourceCapRatio).toInt()
                .coerceAtLeast(450_000)
            min(scaled, strictCap)
        } else {
            scaled
        }

        val targetShortSide = if (shortSide > level.maxShortSidePx && level.maxShortSidePx > 0) {
            level.maxShortSidePx
        } else {
            null
        }

        val audioBps = when (level) {
            CompressionLevel.LIGHT, CompressionLevel.MEDIUM -> STUDIO_AUDIO_BITRATE_BPS
            CompressionLevel.HIGH -> 160_000
        }

        return CompressionProfile(
            targetBitrateBps = targetBitrate,
            targetAudioBitrateBps = audioBps,
            targetShortSidePx = targetShortSide
        )
    }

    /**
     * Ước tính chính xác dung lượng đầu ra (MB) và % giảm dựa trên:
     * - Bitrate gốc thực tế (nếu đã probe được) hoặc suy ra từ fileSize/duration
     * - Hệ số bù thực tế của bộ mã hóa phần cứng MediaCodec VBR + IDR keyframe đầu luồng (1.14x cho clip ngắn <18s -> 1.05x cho clip dài)
     * - Không kẹp trần ở 95% gây trùng số giữa Medium và High.
     */
    fun estimateCompressedSize(
        sourceSizeBytes: Long,
        resolution: String,
        durationSec: Double,
        level: CompressionLevel,
        probedVideoBitrateBps: Int = 0,
        probedFps: Double = 30.0
    ): CompressionEstimate? {
        if (sourceSizeBytes <= 0L || durationSec <= 0.1) return null

        val dims = resolution.lowercase(Locale.US).split("x")
        val width = dims.getOrNull(0)?.trim()?.toIntOrNull() ?: 1080
        val height = dims.getOrNull(1)?.trim()?.toIntOrNull() ?: 1920

        val totalContainerBps = ((sourceSizeBytes * 8.0) / durationSec)
            .coerceIn(300_000.0, 800_000_000.0)
            .toInt()

        val effectiveSourceVideoBps = if (probedVideoBitrateBps > 200_000) {
            probedVideoBitrateBps
        } else {
            (totalContainerBps - STUDIO_AUDIO_BITRATE_BPS)
                .coerceAtLeast((totalContainerBps * 0.86).toInt())
        }

        val profile = computeCompressionProfile(
            sourceBitrateBps = effectiveSourceVideoBps,
            sourceWidth = width,
            sourceHeight = height,
            level = level,
            sourceFps = probedFps
        )

        // Hệ số bù thực tế cho phần cứng Android MediaCodec VBR:
        // Clip ngắn (<18s) có tỷ trọng IDR keyframe đầu tiên + VBR ramp-up cao hơn (~14-16% trên bitrate danh định).
        val vbrHardwareFactor = when {
            durationSec <= 15.0 -> 1.15
            durationSec <= 30.0 -> 1.10
            durationSec <= 60.0 -> 1.07
            else -> 1.05
        }

        val effectiveVideoBytes = (profile.targetBitrateBps.toDouble() / 8.0) * durationSec * vbrHardwareFactor
        val effectiveAudioBytes = (profile.targetAudioBitrateBps.toDouble() / 8.0) * durationSec
        val mp4BoxOverheadBytes = 48_000.0 + (durationSec * 1_200.0)

        val rawEstBytes = (effectiveVideoBytes + effectiveAudioBytes + mp4BoxOverheadBytes).toLong()
        val maxReasonableBytes = (sourceSizeBytes * 0.94).toLong().coerceAtLeast(64_000L)
        val estBytes = rawEstBytes.coerceIn(64_000L, maxReasonableBytes)

        val mbVal = estBytes / (1024.0 * 1024.0)
        val estMb = if (mbVal < 1.0) {
            String.format(Locale.US, "%.2f", mbVal)
        } else {
            String.format(Locale.US, "%.1f", mbVal)
        }

        val rawPct = (((sourceSizeBytes - estBytes) * 100.0) / sourceSizeBytes.toDouble()).toInt()
        val savedPct = rawPct.coerceIn(1, 99)

        return CompressionEstimate(
            estimatedBytes = estBytes,
            estimatedMb = estMb,
            savedPercent = savedPct
        )
    }

    @OptIn(UnstableApi::class)
    suspend fun compressToFile(
        context: Context,
        inputUri: Uri,
        originalSizeBytes: Long,
        outputFile: File,
        level: CompressionLevel,
        onProgress: (Int) -> Unit
    ): CompressionOutcome {
        val startTime = System.currentTimeMillis()
        val detailedLogs = mutableListOf<String>()

        var sourceBitrate = 0
        var sourceWidth = 0
        var sourceHeight = 0
        var sourceRotation = 0
        var durationMs = 0L
        var sourceFps = 30.0
        var isHdrSource = false

        withContext(Dispatchers.IO) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, inputUri)
                sourceBitrate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull() ?: 0
                sourceWidth = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                sourceHeight = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                sourceRotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && durationMs > 0L) {
                    val frames = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toIntOrNull()
                    if (frames != null && frames > 0) {
                        val calc = (frames * 1000.0) / durationMs.toDouble()
                        if (calc in 10.0..140.0) sourceFps = calc
                    }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val capRate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)?.toDoubleOrNull()
                    if (capRate != null && capRate in 24.0..140.0 && sourceFps == 30.0) {
                        sourceFps = capRate
                    }
                    val colorTransfer = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_COLOR_TRANSFER)?.toIntOrNull()
                    // 6 = ST2084 (PQ / HDR10 / Dolby Vision), 7 = HLG
                    if (colorTransfer == 6 || colorTransfer == 7) {
                        isHdrSource = true
                    }
                }
            } catch (e: Exception) {
                detailedLogs.add("[WARN] Metadata probe failed: ${e.message}")
            } finally {
                try {
                    retriever.release()
                } catch (_: Exception) {
                }
            }
            if (outputFile.exists()) outputFile.delete()
        }

        // Fallback tính bitrate gốc từ kích thước tệp nếu header không ghi METADATA_KEY_BITRATE
        if (sourceBitrate <= 0 && originalSizeBytes > 0L && durationMs > 100L) {
            val totalBps = ((originalSizeBytes * 8000.0) / durationMs.toDouble()).toInt()
            sourceBitrate = (totalBps - STUDIO_AUDIO_BITRATE_BPS).coerceAtLeast(500_000)
        }

        val (displayWidth, displayHeight) = if (sourceRotation == 90 || sourceRotation == 270) {
            sourceHeight to sourceWidth
        } else {
            sourceWidth to sourceHeight
        }
        val profile = computeCompressionProfile(
            sourceBitrateBps = sourceBitrate,
            sourceWidth = displayWidth,
            sourceHeight = displayHeight,
            level = level,
            sourceFps = sourceFps
        )
        detailedLogs.add(
            "[COMPRESS_START] level=${level.id}, srcSize=$originalSizeBytes, srcRes=${displayWidth}x${displayHeight} (rot=$sourceRotation), srcBitrate=$sourceBitrate, fps=${String.format(Locale.US, "%.1f", sourceFps)}, hdr=$isHdrSource, durMs=$durationMs"
        )
        detailedLogs.add(
            "[COMPRESS_PROFILE] codec=H264_High_VBR, targetVideoBitrate=${profile.targetBitrateBps}bps, targetAudioBitrate=${profile.targetAudioBitrateBps}bps, targetShortSide=${profile.targetShortSidePx ?: "original"}"
        )

        val mainHandler = Handler(Looper.getMainLooper())

        try {
            suspendCancellableCoroutine<ExportResult> { cont ->
                mainHandler.post {
                    if (!cont.isActive) return@post

                    // Ưu tiên H.264 High Profile (CABAC + 8x8 DCT) + VBR + GOP 2.0s để giữ độ sắc nét chi tiết tối đa trên mỗi bit
                    val videoEncoderSettings = VideoEncoderSettings.Builder()
                        .setBitrate(profile.targetBitrateBps)
                        .setBitrateMode(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
                        .setEncodingProfileLevel(
                            MediaCodecInfo.CodecProfileLevel.AVCProfileHigh,
                            Format.NO_VALUE
                        )
                        .setiFrameIntervalSeconds(2.0f)
                        .build()

                    val audioEncoderSettings = AudioEncoderSettings.Builder()
                        .setBitrate(profile.targetAudioBitrateBps)
                        .setProfile(MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                        .build()

                    val encoderFactory = DefaultEncoderFactory.Builder(context)
                        .setRequestedVideoEncoderSettings(videoEncoderSettings)
                        .setRequestedAudioEncoderSettings(audioEncoderSettings)
                        .setEnableFallback(true)
                        .build()

                    val progressHolder = ProgressHolder()
                    var transformerRef: Transformer? = null

                    val progressRunnable = object : Runnable {
                        override fun run() {
                            val t = transformerRef ?: return
                            if (!cont.isActive) return
                            val state = t.getProgress(progressHolder)
                            if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                                onProgress(progressHolder.progress.coerceIn(0, 99))
                            }
                            mainHandler.postDelayed(this, 200L)
                        }
                    }

                    val listener = object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            mainHandler.removeCallbacks(progressRunnable)
                            detailedLogs.add(
                                "[COMPRESS_OK] outSize=${exportResult.fileSizeBytes}, avgVideoBitrate=${exportResult.averageVideoBitrate}, avgAudioBitrate=${exportResult.averageAudioBitrate}, frames=${exportResult.videoFrameCount}"
                            )
                            onProgress(100)
                            if (cont.isActive) cont.resume(exportResult)
                        }

                        override fun onError(
                            composition: Composition,
                            exportResult: ExportResult,
                            exportException: ExportException
                        ) {
                            mainHandler.removeCallbacks(progressRunnable)
                            detailedLogs.add(
                                "[COMPRESS_ERR] code=${exportException.errorCodeName}, msg=${exportException.message}"
                            )
                            if (cont.isActive) cont.resumeWithException(exportException)
                        }
                    }

                    val transformer = Transformer.Builder(context)
                        .setVideoMimeType(MimeTypes.VIDEO_H264)
                        .setAudioMimeType(MimeTypes.AUDIO_AAC)
                        .setEncoderFactory(encoderFactory)
                        .addListener(listener)
                        .build()
                    transformerRef = transformer

                    val videoEffects = mutableListOf<Effect>()
                    profile.targetShortSidePx?.let { shortSide ->
                        val targetHeight = if (displayWidth in 1 until displayHeight) {
                            // Portrait video: scale height proportionally so width matches shortSide
                            val scaledH = (displayHeight.toLong() * shortSide / displayWidth).toInt()
                            ((scaledH + 1) / 2) * 2
                        } else {
                            // Landscape or square video: height is the short side
                            shortSide
                        }
                        if (targetHeight > 0) {
                            videoEffects.add(Presentation.createForHeight(targetHeight))
                        }
                    }

                    val editedMediaItem = EditedMediaItem.Builder(MediaItem.fromUri(inputUri))
                        .setEffects(Effects(emptyList(), videoEffects))
                        .build()

                    val compositionBuilder = Composition.Builder(
                        EditedMediaItemSequence(editedMediaItem)
                    )
                    if (isHdrSource) {
                        compositionBuilder.setHdrMode(
                            Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL
                        )
                    }
                    val composition = compositionBuilder.build()

                    cont.invokeOnCancellation {
                        mainHandler.post {
                            mainHandler.removeCallbacks(progressRunnable)
                            try {
                                transformer.cancel()
                            } catch (_: Exception) {
                            }
                            if (outputFile.exists()) outputFile.delete()
                        }
                    }

                    try {
                        transformer.start(composition, outputFile.absolutePath)
                        mainHandler.postDelayed(progressRunnable, 200L)
                    } catch (e: Throwable) {
                        mainHandler.removeCallbacks(progressRunnable)
                        if (cont.isActive) cont.resumeWithException(e)
                    }
                }
            }
        } catch (ce: CancellationException) {
            if (outputFile.exists()) outputFile.delete()
            throw ce
        }

        val outBytes = outputFile.length()
        if (outBytes <= 0L) {
            throw IllegalStateException("Compressed output file is empty.")
        }

        val elapsedMs = System.currentTimeMillis() - startTime
        val outMb = String.format(Locale.US, "%.2f", outBytes / (1024.0 * 1024.0))
        val savedPct = if (originalSizeBytes > 0L) {
            (((originalSizeBytes - outBytes) * 100L) / originalSizeBytes).toInt().coerceIn(-99, 99)
        } else {
            0
        }
        detailedLogs.add("[COMPRESS_DONE] outBytes=$outBytes ($outMb MB), saved=$savedPct%, elapsed=${elapsedMs}ms")

        return CompressionOutcome(
            outputFile = outputFile,
            outputSizeBytes = outBytes,
            outputSizeMb = outMb,
            savedPercent = savedPct,
            elapsedMs = elapsedMs,
            detailedLogs = detailedLogs
        )
    }

    /**
     * Save a standalone compressed video to Movies/RecompressBypass in Gallery.
     * Note: Standalone compressed videos are intentionally NOT added to Recent Projects history.
     */
    suspend fun saveCompressedToGallery(
        context: Context,
        tempCompressedFile: File,
        originalName: String,
        level: CompressionLevel
    ): Pair<Uri, String> = withContext(Dispatchers.IO) {
        val cleanBaseName = originalName
            .removeSuffix(".mp4")
            .removeSuffix(".mov")
            .removeSuffix(".MP4")
            .removeSuffix(".MOV")
            .replace(Regex("_compressed_(light|medium|high).*$", RegexOption.IGNORE_CASE), "")
            .ifBlank { "video" }
        val outFileName = "${cleanBaseName}_compressed_${level.id}.mp4"

        val resolver = context.contentResolver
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
            ?: throw IllegalStateException("Cannot create gallery entry for compressed video.")

        try {
            val outStream = resolver.openOutputStream(itemUri)
                ?: throw IllegalStateException("Cannot open gallery output stream.")
            outStream.use { out ->
                tempCompressedFile.inputStream().use { input ->
                    input.copyTo(out, bufferSize = 1024 * 1024)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                resolver.update(itemUri, values, null, null)
            }
            Pair(itemUri, "Movies/RecompressBypass/$outFileName")
        } catch (e: Throwable) {
            try {
                resolver.delete(itemUri, null, null)
            } catch (_: Exception) {
            }
            throw e
        }
    }
}
