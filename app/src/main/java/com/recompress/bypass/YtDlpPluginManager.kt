package com.recompress.bypass

import android.content.Context
import android.os.Build
import android.system.Os
import androidx.core.content.edit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.zip.ZipFile

/**
 * Trình quản lý Plugin `yt-dlp + Python + FFmpeg + Aria2c` tải theo nhu cầu (On-Demand Plugin Delivery):
 * - Giúp APK cài đặt chính gộp cả 64-bit (`arm64-v8a`) lẫn 32-bit (`armeabi-v7a`) nhưng vẫn siêu nhẹ (~14 MB)!
 * - Các binary thực thi gốc (`libpython.so`, `libffmpeg.so`, `libaria2c.so`, `libqjs.so`) nằm sẵn trong `nativeLibraryDir`
 *   của APK nên tuân thủ 100% chính sách SELinux W^X trên Android 10 → Android 16+.
 * - Khi người dùng lần đầu bấm cài Plugin trong mục Tải Video, trình tải thông minh sử dụng HTTP Byte-Range
 *   lên kho lưu trữ chính thức Maven Central (`repo1.maven.org`) để chỉ kéo đúng 3 gói thư viện thuộc hệ chip của máy
 *   (~51 MB cho 64-bit hoặc ~45 MB cho 32-bit) mà KHÔNG phải tải cả cục AAR 220 MB, sau đó giải nén kèm Symlink POSIX
 *   trực tiếp vào `no_backup/youtubedl-android/packages/`.
 */
object YtDlpPluginManager {

    private const val PLUGIN_VERSION = "0.18.1"
    private const val MAVEN_BASE =
        "https://repo1.maven.org/maven2/io/github/junkfood02/youtubedl-android"

    private const val BASE_DIR_NAME = "youtubedl-android"
    private const val PACKAGES_DIR_NAME = "packages"
    private const val YOUTUBEDL_PREFS_NAME = "youtubedl-android"
    private const val MARKER_PREF_KEY = "ondemand_plugin_installed_ver"

    private data class RemoteModuleSpec(
        val id: String,
        val displayName: String,
        val aarUrl: String,
        val zipEntrySuffix: String,
        val targetDirName: String,
        val sharedPrefVersionKey: String
    )

    private val MODULES = listOf(
        RemoteModuleSpec(
            id = "python",
            displayName = "Python 3.11 Runtime",
            aarUrl = "$MAVEN_BASE/library/$PLUGIN_VERSION/library-$PLUGIN_VERSION.aar",
            zipEntrySuffix = "libpython.zip.so",
            targetDirName = "python",
            sharedPrefVersionKey = "pythonLibVersion"
        ),
        RemoteModuleSpec(
            id = "aria2c",
            displayName = "Aria2c 16x Turbo",
            aarUrl = "$MAVEN_BASE/aria2c/$PLUGIN_VERSION/aria2c-$PLUGIN_VERSION.aar",
            zipEntrySuffix = "libaria2c.zip.so",
            targetDirName = "aria2c",
            sharedPrefVersionKey = "aria2cLibVersion"
        ),
        RemoteModuleSpec(
            id = "ffmpeg",
            displayName = "FFmpeg 4K & Audio Muxer",
            aarUrl = "$MAVEN_BASE/ffmpeg/$PLUGIN_VERSION/ffmpeg-$PLUGIN_VERSION.aar",
            zipEntrySuffix = "libffmpeg.zip.so",
            targetDirName = "ffmpeg",
            sharedPrefVersionKey = "ffmpegLibVersion"
        )
    )

    /**
     * Trả về kiến trúc ABI chuẩn của tiến trình đang chạy (`arm64-v8a` hoặc `armeabi-v7a`).
     */
    fun detectDeviceAbi(context: Context): String {
        val nativeDirPath = context.applicationInfo.nativeLibraryDir.lowercase(Locale.US)
        if (nativeDirPath.contains("arm64")) return "arm64-v8a"
        if (nativeDirPath.contains("arm")) return "armeabi-v7a"

        for (abi in Build.SUPPORTED_ABIS) {
            when (abi) {
                "arm64-v8a", "armeabi-v7a", "x86_64", "x86" -> return abi
            }
        }
        return "arm64-v8a"
    }

    /**
     * Ước tính dung lượng tải về của gói Plugin theo đúng chip điện thoại (MB).
     */
    fun estimatedDownloadSizeMb(context: Context): Int {
        return when (detectDeviceAbi(context)) {
            "armeabi-v7a" -> 45
            else -> 51
        }
    }

    /**
     * Kiểm tra gói Plugin `yt-dlp + Python + FFmpeg + Aria2c` đã được tải & giải nén đầy đủ trên máy chưa.
     */
    fun isPluginInstalled(context: Context): Boolean {
        val appCtx = context.applicationContext
        val baseDir = File(appCtx.noBackupFilesDir, BASE_DIR_NAME)
        val packagesDir = File(baseDir, PACKAGES_DIR_NAME)

        val pythonCert = File(packagesDir, "python/usr/etc/tls/cert.pem")
        val ffmpegUsr = File(packagesDir, "ffmpeg/usr/lib")
        val aria2cUsr = File(packagesDir, "aria2c/usr/lib")

        val sp = appCtx.getSharedPreferences(YOUTUBEDL_PREFS_NAME, Context.MODE_PRIVATE)
        val installedTag = sp.getString(MARKER_PREF_KEY, null)
        val expectedTag = "${PLUGIN_VERSION}_${detectDeviceAbi(appCtx)}"

        return installedTag == expectedTag &&
                pythonCert.exists() &&
                ffmpegUsr.exists() &&
                aria2cUsr.exists()
    }

    /**
     * Tính tổng dung lượng trên bộ nhớ trong mà gói Plugin đang chiếm (MB), để người dùng xem hoặc gỡ bất cứ lúc nào.
     */
    suspend fun getInstalledDiskSizeMb(context: Context): String = withContext(Dispatchers.IO) {
        val baseDir = File(context.applicationContext.noBackupFilesDir, BASE_DIR_NAME)
        if (!baseDir.exists()) return@withContext "0 MB"
        val bytes = computeDirBytes(baseDir)
        String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    }

    /**
     * Gỡ bỏ hoàn toàn dữ liệu Plugin đã tải để giải phóng bộ nhớ máy nếu người dùng muốn.
     */
    suspend fun uninstallPlugin(context: Context): Unit = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val baseDir = File(appCtx.noBackupFilesDir, BASE_DIR_NAME)
        baseDir.deleteRecursively()
        appCtx.getSharedPreferences(YOUTUBEDL_PREFS_NAME, Context.MODE_PRIVATE).edit {
            putString(MARKER_PREF_KEY, "")
            putString("pythonLibVersion", "")
            putString("ffmpegLibVersion", "")
            putString("aria2cLibVersion", "")
        }
    }

    /**
     * Tải & cài đặt gói Plugin theo nhu cầu bằng kỹ thuật Remote ZIP Central-Directory Slicing (HTTP Range):
     * Chỉ kéo đúng entry `jni/<abi>/lib*.zip.so` bên trong AAR trên Maven Central, tốc độ cực nhanh!
     */
    suspend fun downloadAndInstallPlugin(
        context: Context,
        onProgress: (percent: Int, stageLabel: String) -> Unit
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val abi = detectDeviceAbi(appCtx)
        val baseDir = File(appCtx.noBackupFilesDir, BASE_DIR_NAME).apply { mkdirs() }
        val packagesDir = File(baseDir, PACKAGES_DIR_NAME).apply { mkdirs() }
        val tempDownloadDir = File(appCtx.cacheDir, "ytdlp_plugin_dl").apply { mkdirs() }

        try {
            onProgress(1, "Checking $abi packages...")

            data class ResolvedSlice(
                val spec: RemoteModuleSpec,
                val sliceInfo: ZipEntrySlice
            )

            // Bước 1: Đọc bảng mục lục cuối file AAR (chỉ tốn ~16 KB/request) để biết toạ độ byte chính xác của đúng chip máy
            val slices = MODULES.mapIndexed { idx, spec ->
                val targetEntryPath = "jni/$abi/${spec.zipEntrySuffix}"
                onProgress(2 + idx * 2, "Locating ${spec.displayName} ($abi)...")
                val slice = locateZipEntryViaHttpRange(spec.aarUrl, targetEntryPath)
                    ?: throw IOException("Could not locate $targetEntryPath on Maven Central.")
                ResolvedSlice(spec, slice)
            }

            val totalDownloadBytes = slices.sumOf { it.sliceInfo.compressedSize }.coerceAtLeast(1L)
            var downloadedSoFar = 0L

            // Bước 2: Tải tuần tự từng gói `.zip.so` bằng HTTP Range & giải nén POSIX symlink ngay
            for ((index, item) in slices.withIndex()) {
                val spec = item.spec
                val slice = item.sliceInfo
                val tempZipSo = File(tempDownloadDir, "${spec.id}_${abi}.zip.so")
                if (tempZipSo.exists()) tempZipSo.delete()

                downloadSliceToFile(
                    urlStr = spec.aarUrl,
                    slice = slice,
                    destFile = tempZipSo
                ) { sliceReadBytes ->
                    val globalRead = downloadedSoFar + sliceReadBytes
                    // Dành 8%..88% cho quá trình tải mạng, 88%..100% cho giải nén
                    val pct = (8 + ((globalRead * 80L) / totalDownloadBytes).toInt()).coerceIn(8, 88)
                    val curMb = String.format(Locale.US, "%.1f", globalRead / (1024.0 * 1024.0))
                    val totMb = String.format(Locale.US, "%.1f", totalDownloadBytes / (1024.0 * 1024.0))
                    onProgress(pct, "${spec.displayName} ($curMb / $totMb MB)")
                }
                downloadedSoFar += slice.compressedSize

                val unpackPct = 89 + (index * 3)
                onProgress(unpackPct, "Installing ${spec.displayName}...")

                val targetDir = File(packagesDir, spec.targetDirName)
                if (targetDir.exists()) targetDir.deleteRecursively()
                targetDir.mkdirs()

                // Giải nén an toàn kèm đầy đủ Unix Symlink POSIX (ví dụ libpython3.11.so -> libpython3.11.so.1.0)
                extractZipPreservingUnixSymlinks(tempZipSo, targetDir)
                tempZipSo.delete()

                // Vì file `.zip.so` không nằm trong `nativeLibraryDir` (size = 0L khi YoutubeDL.init kiểm tra),
                // ta ghi sẵn version = "0" vào SharedPreferences `"youtubedl-android"` để `YoutubeDL.init()`,
                // `FFmpeg.init()` và `Aria2c.init()` nhận diện thư mục đã cài đặt hợp lệ ngay lập tức!
                appCtx.getSharedPreferences(YOUTUBEDL_PREFS_NAME, Context.MODE_PRIVATE).edit {
                    putString(spec.sharedPrefVersionKey, "0")
                }
            }

            appCtx.getSharedPreferences(YOUTUBEDL_PREFS_NAME, Context.MODE_PRIVATE).edit {
                putString(MARKER_PREF_KEY, "${PLUGIN_VERSION}_${abi}")
            }
            onProgress(100, "Plugin ready!")
            Result.success(Unit)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Throwable) {
            Result.failure(e)
        } finally {
            tempDownloadDir.deleteRecursively()
        }
    }

    internal data class ZipEntrySlice(
        val localHeaderOffset: Long,
        val compressedSize: Long,
        val compressionMethod: Int
    )

    /**
     * Đọc 64KB cuối cùng của file `.aar` qua HTTP `Range` để phân tích ZIP Central Directory,
     * tìm chính xác vị trí byte của `jni/<abi>/lib*.zip.so` mà không cần tải toàn bộ AAR!
     */
    private fun locateZipEntryViaHttpRange(urlStr: String, entryName: String): ZipEntrySlice? {
        val totalLen = fetchContentLength(urlStr)
        if (totalLen <= 22L) return null

        val tailSize = minOf(totalLen, 65_557L).toInt()
        val tailStart = totalLen - tailSize
        val tailBytes = fetchByteRange(urlStr, tailStart, totalLen - 1L) ?: return null

        return parseZipCentralDirectorySlice(
            tailBytes = tailBytes,
            tailStartOffsetInArchive = tailStart,
            totalArchiveLen = totalLen,
            entryName = entryName
        ) { start, end ->
            fetchByteRange(urlStr, start, end)
        }
    }

    internal fun parseZipCentralDirectorySlice(
        tailBytes: ByteArray,
        tailStartOffsetInArchive: Long,
        totalArchiveLen: Long,
        entryName: String,
        fallbackRangeFetcher: ((Long, Long) -> ByteArray?)? = null
    ): ZipEntrySlice? {
        var eocdPos = -1
        for (i in tailBytes.size - 22 downTo 0) {
            if (tailBytes[i] == 0x50.toByte() &&
                tailBytes[i + 1] == 0x4b.toByte() &&
                tailBytes[i + 2] == 0x05.toByte() &&
                tailBytes[i + 3] == 0x06.toByte()
            ) {
                eocdPos = i
                break
            }
        }
        if (eocdPos < 0) return null

        val eocdBuf = ByteBuffer.wrap(tailBytes, eocdPos, 22).order(ByteOrder.LITTLE_ENDIAN)
        val cdSize = eocdBuf.getInt(eocdPos + 12).toLong() and 0xFFFFFFFFL
        val cdOffset = eocdBuf.getInt(eocdPos + 16).toLong() and 0xFFFFFFFFL

        val cdBytes = if (cdOffset >= tailStartOffsetInArchive && (cdOffset + cdSize) <= totalArchiveLen) {
            val relStart = (cdOffset - tailStartOffsetInArchive).toInt()
            tailBytes.copyOfRange(relStart, relStart + cdSize.toInt())
        } else {
            fallbackRangeFetcher?.invoke(cdOffset, cdOffset + cdSize - 1L) ?: return null
        }

        val cdBuf = ByteBuffer.wrap(cdBytes).order(ByteOrder.LITTLE_ENDIAN)
        var ptr = 0
        while (ptr + 46 <= cdBytes.size) {
            val sig = cdBuf.getInt(ptr)
            if (sig != 0x02014b50) break

            val method = cdBuf.getShort(ptr + 10).toInt() and 0xFFFF
            val compSize = cdBuf.getInt(ptr + 20).toLong() and 0xFFFFFFFFL
            val nameLen = cdBuf.getShort(ptr + 28).toInt() and 0xFFFF
            val extraLen = cdBuf.getShort(ptr + 30).toInt() and 0xFFFF
            val commentLen = cdBuf.getShort(ptr + 32).toInt() and 0xFFFF
            val localHdrOffset = cdBuf.getInt(ptr + 42).toLong() and 0xFFFFFFFFL

            if (ptr + 46 + nameLen > cdBytes.size) break
            val currentName = String(cdBytes, ptr + 46, nameLen, Charsets.UTF_8)
            if (currentName == entryName) {
                return ZipEntrySlice(
                    localHeaderOffset = localHdrOffset,
                    compressedSize = compSize,
                    compressionMethod = method
                )
            }
            ptr += 46 + nameLen + extraLen + commentLen
        }
        return null
    }

    /**
     * Tải đúng vùng dữ liệu của entry từ Local File Header và giải nén (nếu Deflate) hoặc copy thẳng (nếu Stored).
     */
    private fun downloadSliceToFile(
        urlStr: String,
        slice: ZipEntrySlice,
        destFile: File,
        onBytesRead: (Long) -> Unit
    ) {
        // Đọc trước 30 byte Local File Header để biết độ dài tên + extra chính xác
        val lfhBytes = fetchByteRange(urlStr, slice.localHeaderOffset, slice.localHeaderOffset + 29L)
            ?: throw IOException("Failed to read ZIP local header.")
        val lfhBuf = ByteBuffer.wrap(lfhBytes).order(ByteOrder.LITTLE_ENDIAN)
        if (lfhBuf.getInt(0) != 0x04034b50) {
            throw IOException("Invalid ZIP local header signature.")
        }
        val nameLen = lfhBuf.getShort(26).toInt() and 0xFFFF
        val extraLen = lfhBuf.getShort(28).toInt() and 0xFFFF

        val dataStart = slice.localHeaderOffset + 30L + nameLen + extraLen
        val dataEnd = dataStart + slice.compressedSize - 1L

        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15000
            readTimeout = 45000
            setRequestProperty("Range", "bytes=$dataStart-$dataEnd")
            setRequestProperty("User-Agent", "RecompressBypass-Android/$PLUGIN_VERSION")
        }

        try {
            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_PARTIAL && code != HttpURLConnection.HTTP_OK) {
                throw IOException("Server returned HTTP $code during plugin download.")
            }

            conn.inputStream.use { rawIn ->
                val countingIn = object : java.io.FilterInputStream(rawIn) {
                    var totalRead = 0L
                    var lastReport = 0L
                    override fun read(b: ByteArray, off: Int, len: Int): Int {
                        val n = super.read(b, off, len)
                        if (n > 0) {
                            totalRead += n
                            if (totalRead - lastReport >= 131_072L || totalRead >= slice.compressedSize) {
                                lastReport = totalRead
                                onBytesRead(totalRead)
                            }
                        }
                        return n
                    }
                }

                val effectiveIn = if (slice.compressionMethod == 8) {
                    java.util.zip.InflaterInputStream(countingIn, java.util.zip.Inflater(true), 64 * 1024)
                } else {
                    countingIn
                }

                FileOutputStream(destFile).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val r = effectiveIn.read(buf)
                        if (r == -1) break
                        out.write(buf, 0, r)
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun fetchContentLength(urlStr: String): Long {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "HEAD"
            connectTimeout = 12000
            readTimeout = 12000
            setRequestProperty("User-Agent", "RecompressBypass-Android/$PLUGIN_VERSION")
        }
        return try {
            if (conn.responseCode !in 200..299) -1L else conn.contentLengthLong
        } finally {
            conn.disconnect()
        }
    }

    private fun fetchByteRange(urlStr: String, startInclusive: Long, endInclusive: Long): ByteArray? {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12000
            readTimeout = 20000
            setRequestProperty("Range", "bytes=$startInclusive-$endInclusive")
            setRequestProperty("User-Agent", "RecompressBypass-Android/$PLUGIN_VERSION")
        }
        return try {
            if (conn.responseCode != HttpURLConnection.HTTP_PARTIAL && conn.responseCode != HttpURLConnection.HTTP_OK) {
                null
            } else {
                conn.inputStream.use { it.readBytes() }
            }
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Giải nén file `.zip.so` chuẩn POSIX:
     * Đọc bảng Central Directory của file ZIP cục bộ để nhận diện chính xác cờ Unix Symlink (`mode & 0170000 == 0120000`)
     * và gọi `Os.symlink(...)`, đồng thời chống lỗ hổng ZipSlip tuyệt đối.
     */
    private fun extractZipPreservingUnixSymlinks(zipFileOnDisk: File, targetDirectory: File) {
        val symlinkNames = collectUnixSymlinkEntryNames(zipFileOnDisk)
        val canonicalTargetRoot = targetDirectory.canonicalPath + File.separator

        ZipFile(zipFileOnDisk).use { zf ->
            val entries = zf.entries()
            val pendingSymlinks = mutableListOf<Pair<String, File>>()

            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                val dest = File(targetDirectory, entry.name)
                if (!dest.canonicalPath.startsWith(canonicalTargetRoot)) {
                    throw SecurityException("Blocked ZipSlip entry: ${entry.name}")
                }

                if (entry.isDirectory) {
                    dest.mkdirs()
                } else if (symlinkNames.contains(entry.name)) {
                    dest.parentFile?.mkdirs()
                    val linkTarget = zf.getInputStream(entry).use { it.readBytes().toString(Charsets.UTF_8).trim() }
                    pendingSymlinks.add(linkTarget to dest)
                } else {
                    dest.parentFile?.mkdirs()
                    zf.getInputStream(entry).use { input ->
                        FileOutputStream(dest).use { output ->
                            input.copyTo(output, 32 * 1024)
                        }
                    }
                    if (entry.name.contains("/bin/")) {
                        dest.setExecutable(true, false)
                    }
                }
            }

            // Tạo toàn bộ symlink sau khi các file gốc đã được giải nén đầy đủ
            for ((targetPath, linkFile) in pendingSymlinks) {
                if (linkFile.exists()) linkFile.delete()
                Os.symlink(targetPath, linkFile.absolutePath)
            }
        }
    }

    internal fun collectUnixSymlinkEntryNames(file: File): Set<String> {
        val result = HashSet<String>()
        val len = file.length()
        if (len <= 22L) return result

        java.io.RandomAccessFile(file, "r").use { raf ->
            val tailLen = minOf(len, 65_557L).toInt()
            val tailBuf = ByteArray(tailLen)
            raf.seek(len - tailLen)
            raf.readFully(tailBuf)

            var eocd = -1
            for (i in tailBuf.size - 22 downTo 0) {
                if (tailBuf[i] == 0x50.toByte() &&
                    tailBuf[i + 1] == 0x4b.toByte() &&
                    tailBuf[i + 2] == 0x05.toByte() &&
                    tailBuf[i + 3] == 0x06.toByte()
                ) {
                    eocd = i
                    break
                }
            }
            if (eocd < 0) return result

            val bb = ByteBuffer.wrap(tailBuf, eocd, 22).order(ByteOrder.LITTLE_ENDIAN)
            val cdSize = bb.getInt(eocd + 12).toLong() and 0xFFFFFFFFL
            val cdOffset = bb.getInt(eocd + 16).toLong() and 0xFFFFFFFFL
            if (cdSize <= 0L || cdSize > 16 * 1024 * 1024L || cdOffset + cdSize > len) return result

            val cdBytes = ByteArray(cdSize.toInt())
            raf.seek(cdOffset)
            raf.readFully(cdBytes)

            val cd = ByteBuffer.wrap(cdBytes).order(ByteOrder.LITTLE_ENDIAN)
            var p = 0
            while (p + 46 <= cdBytes.size) {
                if (cd.getInt(p) != 0x02014b50) break
                val nameLen = cd.getShort(p + 28).toInt() and 0xFFFF
                val extraLen = cd.getShort(p + 30).toInt() and 0xFFFF
                val commentLen = cd.getShort(p + 32).toInt() and 0xFFFF
                val extAttr = cd.getInt(p + 38)
                val unixMode = (extAttr ushr 16) and 0xFFFF
                // S_IFMT = 0170000 (0xF000), S_IFLNK = 0120000 (0xA000)
                if ((unixMode and 0xF000) == 0xA000 && p + 46 + nameLen <= cdBytes.size) {
                    val name = String(cdBytes, p + 46, nameLen, Charsets.UTF_8)
                    result.add(name)
                }
                p += 46 + nameLen + extraLen + commentLen
            }
        }
        return result
    }

    private fun computeDirBytes(file: File): Long {
        if (!file.exists()) return 0L
        if (file.isFile) return file.length()
        val children = file.listFiles() ?: return 0L
        var sum = 0L
        for (c in children) {
            // Tránh đi vòng lặp đệ quy nếu gặp symlink
            val isSymlink = try {
                c.canonicalPath != c.absolutePath && c.isDirectory
            } catch (_: Exception) {
                false
            }
            if (!isSymlink) {
                sum += computeDirBytes(c)
            }
        }
        return sum
    }
}
