package com.recompress.bypass

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoCompressorAndLogTest {

    @Test
    fun compressionProfile_4kHighBitrate_scalesBitrateAndResolutionProperly() {
        val srcBitrate = 50_000_000 // 50 Mbps 4K 30fps
        val light = VideoCompressor.computeCompressionProfile(srcBitrate, 2160, 3840, CompressionLevel.LIGHT, 30.0)
        val medium = VideoCompressor.computeCompressionProfile(srcBitrate, 2160, 3840, CompressionLevel.MEDIUM, 30.0)
        val high = VideoCompressor.computeCompressionProfile(srcBitrate, 2160, 3840, CompressionLevel.HIGH, 30.0)

        assertEquals(20_000_000, light.targetBitrateBps)
        assertEquals(1440, light.targetShortSidePx)

        assertEquals(12_000_000, medium.targetBitrateBps)
        assertEquals(1080, medium.targetShortSidePx)

        assertEquals(5_500_000, high.targetBitrateBps)
        assertEquals(720, high.targetShortSidePx)

        // 60fps 4K boosts ceiling for smooth high-motion retention
        val light60 = VideoCompressor.computeCompressionProfile(srcBitrate, 2160, 3840, CompressionLevel.LIGHT, 60.0)
        val medium60 = VideoCompressor.computeCompressionProfile(srcBitrate, 2160, 3840, CompressionLevel.MEDIUM, 60.0)
        assertEquals(24_000_000, light60.targetBitrateBps)
        assertEquals(15_000_000, medium60.targetBitrateBps)
    }

    @Test
    fun compressionProfile_1080pMediumBitrate_keeps1080pForLightAndMedium_downscalesForHigh() {
        val srcBitrate = 16_000_000 // 16 Mbps
        val light = VideoCompressor.computeCompressionProfile(srcBitrate, 1080, 1920, CompressionLevel.LIGHT)
        val medium = VideoCompressor.computeCompressionProfile(srcBitrate, 1080, 1920, CompressionLevel.MEDIUM)
        val high = VideoCompressor.computeCompressionProfile(srcBitrate, 1080, 1920, CompressionLevel.HIGH)

        assertNull(light.targetShortSidePx)
        assertNull(medium.targetShortSidePx)
        assertEquals(720, high.targetShortSidePx)

        assertTrue(light.targetBitrateBps > medium.targetBitrateBps)
        assertTrue(medium.targetBitrateBps > high.targetBitrateBps)
    }

    @Test
    fun compressionProfile_lowSourceBitrate_neverInflatesAboveSourceAndStaysStrictlyOrdered() {
        val lowSrc = 2_000_000 // 2 Mbps
        val light = VideoCompressor.computeCompressionProfile(lowSrc, 720, 1280, CompressionLevel.LIGHT)
        val medium = VideoCompressor.computeCompressionProfile(lowSrc, 720, 1280, CompressionLevel.MEDIUM)
        val high = VideoCompressor.computeCompressionProfile(lowSrc, 720, 1280, CompressionLevel.HIGH)

        assertTrue(light.targetBitrateBps < lowSrc)
        assertTrue(light.targetBitrateBps > medium.targetBitrateBps)
        assertTrue(medium.targetBitrateBps > high.targetBitrateBps)
        assertNull(high.targetShortSidePx)
    }

    @Test
    fun estimateCompressedSize_screenshotCase_288mbShortVideo_noPercentageCapCollision() {
        // Exact screenshot reproduction: 288.71 MB, 1080x1920, 13.3s (~173 Mbps source)
        val sizeBytes = (288.71 * 1024.0 * 1024.0).toLong()
        val durationSec = 13.3

        val light = VideoCompressor.estimateCompressedSize(sizeBytes, "1080x1920", durationSec, CompressionLevel.LIGHT)!!
        val medium = VideoCompressor.estimateCompressedSize(sizeBytes, "1080x1920", durationSec, CompressionLevel.MEDIUM)!!
        val high = VideoCompressor.estimateCompressedSize(sizeBytes, "1080x1920", durationSec, CompressionLevel.HIGH)!!

        assertTrue(light.estimatedBytes > medium.estimatedBytes)
        assertTrue(medium.estimatedBytes > high.estimatedBytes)
        // Medium and High must NOT collide at -95% anymore
        assertTrue("Expected High savedPercent (${high.savedPercent}) > Medium (${medium.savedPercent})", high.savedPercent > medium.savedPercent)
        assertTrue("Expected Medium savedPercent (${medium.savedPercent}) > Light (${light.savedPercent})", medium.savedPercent > light.savedPercent)
    }

    @Test
    fun socialVideoDownloader_urlExtraction_ssrfGuard_and_ytdlpOptions() {
        val messyShare = "7.15 Xem video cực nét này nhé! https://www.tiktok.com/@creator/video/741234567890?is_from_webapp=1."
        assertEquals(
            "https://www.tiktok.com/@creator/video/741234567890?is_from_webapp=1",
            SocialVideoDownloader.extractFirstUrl(messyShare)
        )

        assertTrue(SocialVideoDownloader.isSafePublicHttpsUrl("https://www.instagram.com/reel/C9abc/"))
        assertTrue(SocialVideoDownloader.isSafePublicHttpsUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertFalse(SocialVideoDownloader.isSafePublicHttpsUrl("http://insecure.example.com/video.mp4"))
        assertFalse(SocialVideoDownloader.isSafePublicHttpsUrl("https://127.0.0.1/secret.mp4"))
        assertFalse(SocialVideoDownloader.isSafePublicHttpsUrl("https://192.168.0.5/local.mp4"))
        assertFalse(SocialVideoDownloader.isSafePublicHttpsUrl("https://169.254.169.254/latest/meta-data"))
        assertFalse(SocialVideoDownloader.isSafePublicHttpsUrl("https://tiktok.com@evil.com/payload.mp4"))

        val tokens = SocialVideoDownloader.tokenizeCommandArgs("""--geo-bypass --proxy "socks5://127.0.0.1:1080" -r 5M""")
        assertEquals(listOf("--geo-bypass", "--proxy", "socks5://127.0.0.1:1080", "-r", "5M"), tokens)

        val dummyInfo = com.yausername.youtubedl_android.mapper.VideoInfo()
        val builtOptions = SocialVideoDownloader.buildResolutionOptionsFromFormats(dummyInfo, preferH264 = true)
        assertNotNull(builtOptions)
        assertTrue(builtOptions.any { it.kind == YtDlpFormatKind.AUTO_BEST })
        assertTrue(builtOptions.any { it.kind == YtDlpFormatKind.AUDIO_ONLY && it.outputExt == "mp3" })
    }

    @Test
    fun socialVideoDownloader_quickAutoPresets_audioFormatsBitratesAndVideoQualityCaps() {
        // Audio unconverted OPUS @ 192K preserves original stream (audioExtractFormat == null)
        val opus192 = SocialVideoDownloader.buildQuickAutoPreset(
            isAudioOnly = true,
            preferredAudioFormat = PreferredAudioFormat.OPUS,
            audioQualityCap = AudioQualityCap.KBPS_192,
            audioConvertFormat = AudioConvertFormat.UNCONVERTED
        )
        assertEquals(YtDlpFormatKind.AUDIO_ONLY, opus192.kind)
        assertNull(opus192.audioExtractFormat)
        assertEquals("192K", opus192.audioQualityArg)
        assertTrue(opus192.formatSelector.contains("opus"))
        assertTrue(opus192.formatSelector.contains("abr<=192"))

        // Audio converted to MP3 @ 128K
        val mp3_128 = SocialVideoDownloader.buildQuickAutoPreset(
            isAudioOnly = true,
            preferredAudioFormat = PreferredAudioFormat.M4A,
            audioQualityCap = AudioQualityCap.KBPS_128,
            audioConvertFormat = AudioConvertFormat.MP3
        )
        assertEquals("mp3", mp3_128.audioExtractFormat)
        assertEquals("mp3", mp3_128.outputExt)
        assertEquals("128K", mp3_128.audioQualityArg)

        // Video quality cap 1080p with M4A preferred audio
        val vid1080 = SocialVideoDownloader.buildQuickAutoPreset(
            isAudioOnly = false,
            videoQualityCap = VideoQualityCap.P1080,
            preferredAudioFormat = PreferredAudioFormat.M4A
        )
        assertTrue(vid1080.formatSelector.contains("height<=1120"))
        assertTrue(vid1080.formatSelector.contains("ba[ext=m4a]"))

        // Video lowest quality
        val vidLowest = SocialVideoDownloader.buildQuickAutoPreset(
            isAudioOnly = false,
            videoQualityCap = VideoQualityCap.LOWEST
        )
        assertEquals("wv*+wa/w", vidLowest.formatSelector)

        // Real-world share texts from Facebook / TikTok / YouTube
        val fbShare = "Xem video này trên Facebook https://www.facebook.com/share/r/1A2B3C4D5E/!"
        assertEquals("https://www.facebook.com/share/r/1A2B3C4D5E/", SocialVideoDownloader.extractFirstUrl(fbShare))
        val ytShare = "Amazing edit https://youtu.be/dQw4w9WgXcQ?si=abc123"
        assertEquals("https://youtu.be/dQw4w9WgXcQ?si=abc123", SocialVideoDownloader.extractFirstUrl(ytShare))
    }

    @Test
    fun remoteNotice_versionSuppression_hidesStaleUpdateBannerWhenAlreadyUpToDate() {
        val v125Notice = RemoteNotice(
            active = true,
            level = "warning",
            title = "Cập nhật v1.2.5 — Giao diện mới",
            message = "Vui lòng cập nhật lên v1.2.5",
            targetVersion = "1.2.5"
        )
        assertTrue(v125Notice.shouldDisplayForVersion("1.2.1"))
        assertFalse(v125Notice.shouldDisplayForVersion("1.2.5"))
        assertFalse(v125Notice.shouldDisplayForVersion("1.3.0"))

        // Title-based inference when target_version field is omitted in notice.json
        val titleOnlyNotice = RemoteNotice(
            active = true,
            level = "info",
            title = "Update v1.3.0 — Liquid Glass UI",
            message = "New release"
        )
        assertTrue(titleOnlyNotice.shouldDisplayForVersion("1.2.5"))
        assertFalse(titleOnlyNotice.shouldDisplayForVersion("1.3.0"))

        // Kill-switch notice MUST always display regardless of version
        val killSwitch = v125Notice.copy(blockActions = true)
        assertTrue(killSwitch.shouldDisplayForVersion("1.3.0"))
    }

    @Test
    fun discordLogChunks_preservesAllLinesAcrossMultipleFields() {
        val logs = (1..40).map { i -> "[RUST] step=$i processing box moov/trak/mdia/minf/stbl payload_bytes=${i * 1024}" }
        val chunks = DiscordWebhookManager.buildLogChunks(logs, maxFieldLen = 950, maxFields = 3)

        assertTrue(chunks.size in 2..3)
        chunks.forEach { chunk ->
            assertTrue("Chunk length ${chunk.length} exceeded 950", chunk.length <= 950)
        }
        assertTrue(chunks.first().contains("step=1 "))
        assertTrue(chunks.last().contains("step=40 "))
    }

    @Test
    fun discordLogChunks_sanitizesTripleBackticksAndHandlesHugeLogs() {
        val logs = (1..120).map { i -> "[RUST] line=$i ```code``` detail_payload_0123456789_abcdef" }
        val chunks = DiscordWebhookManager.buildLogChunks(logs, maxFieldLen = 400, maxFields = 3)

        assertEquals(3, chunks.size)
        chunks.forEach { chunk ->
            assertTrue("Chunk length ${chunk.length} exceeded 400", chunk.length <= 400)
            assertTrue(!chunk.contains("```"))
        }
        assertTrue(chunks.first().contains("line=1 "))
        assertTrue(chunks.last().contains("line=120 "))
    }

    @Test
    fun ytdlpPluginManager_detectsPosixSymlinkEntriesInZipCentralDirectory() {
        val tempZip = java.io.File.createTempFile("test_symlink_pkg", ".zip")
        try {
            // Tạo file ZIP thủ công chứa 1 file thường (mode 0100644) và 1 Unix Symlink (mode 0120777 = 0xA1FF)
            val regularName = "usr/lib/libfoo.so.1.0".toByteArray(Charsets.UTF_8)
            val regularData = "ELF_BINARY".toByteArray(Charsets.UTF_8)
            val linkName = "usr/lib/libfoo.so".toByteArray(Charsets.UTF_8)
            val linkTarget = "libfoo.so.1.0".toByteArray(Charsets.UTF_8)

            val bos = java.io.ByteArrayOutputStream()
            fun writeLe16(v: Int) {
                bos.write(v and 0xFF)
                bos.write((v ushr 8) and 0xFF)
            }
            fun writeLe32(v: Int) {
                bos.write(v and 0xFF)
                bos.write((v ushr 8) and 0xFF)
                bos.write((v ushr 16) and 0xFF)
                bos.write((v ushr 24) and 0xFF)
            }

            // Local Header 1 (regular)
            val off1 = bos.size()
            writeLe32(0x04034b50); writeLe16(20); writeLe16(0); writeLe16(0); writeLe16(0); writeLe16(0)
            writeLe32(0); writeLe32(regularData.size); writeLe32(regularData.size)
            writeLe16(regularName.size); writeLe16(0)
            bos.write(regularName); bos.write(regularData)

            // Local Header 2 (symlink)
            val off2 = bos.size()
            writeLe32(0x04034b50); writeLe16(20); writeLe16(0); writeLe16(0); writeLe16(0); writeLe16(0)
            writeLe32(0); writeLe32(linkTarget.size); writeLe32(linkTarget.size)
            writeLe16(linkName.size); writeLe16(0)
            bos.write(linkName); bos.write(linkTarget)

            val cdStart = bos.size()
            // CD Entry 1 (mode 0100644 = 0x81A4)
            writeLe32(0x02014b50); writeLe16(0x031E); writeLe16(20); writeLe16(0); writeLe16(0); writeLe16(0); writeLe16(0)
            writeLe32(0); writeLe32(regularData.size); writeLe32(regularData.size)
            writeLe16(regularName.size); writeLe16(0); writeLe16(0); writeLe16(0); writeLe16(0)
            writeLe32(0x81A4 shl 16); writeLe32(off1)
            bos.write(regularName)

            // CD Entry 2 (mode 0120777 = 0xA1FF -> Unix Symlink)
            writeLe32(0x02014b50); writeLe16(0x031E); writeLe16(20); writeLe16(0); writeLe16(0); writeLe16(0); writeLe16(0)
            writeLe32(0); writeLe32(linkTarget.size); writeLe32(linkTarget.size)
            writeLe16(linkName.size); writeLe16(0); writeLe16(0); writeLe16(0); writeLe16(0)
            writeLe32(0xA1FF shl 16); writeLe32(off2)
            bos.write(linkName)

            val cdSize = bos.size() - cdStart
            // EOCD
            writeLe32(0x06054b50); writeLe16(0); writeLe16(0); writeLe16(2); writeLe16(2)
            writeLe32(cdSize); writeLe32(cdStart); writeLe16(0)

            tempZip.writeBytes(bos.toByteArray())

            val symlinks = YtDlpPluginManager.collectUnixSymlinkEntryNames(tempZip)
            assertEquals(setOf("usr/lib/libfoo.so"), symlinks)

            // Kiểm tra luôn bộ đọc lát cắt Central Directory (Remote ZIP HTTP Range Slicer)
            val allBytes = tempZip.readBytes()
            val slice = YtDlpPluginManager.parseZipCentralDirectorySlice(
                tailBytes = allBytes,
                tailStartOffsetInArchive = 0L,
                totalArchiveLen = allBytes.size.toLong(),
                entryName = "usr/lib/libfoo.so.1.0"
            )
            assertNotNull(slice)
            assertEquals(off1.toLong(), slice!!.localHeaderOffset)
            assertEquals(regularData.size.toLong(), slice.compressedSize)
            assertEquals(0, slice.compressionMethod)
        } finally {
            tempZip.delete()
        }
    }
}
