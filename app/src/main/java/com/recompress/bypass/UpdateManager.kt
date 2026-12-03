package com.recompress.bypass

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

data class AppUpdateInfo(
    val tagName: String,
    val releaseName: String,
    val changelog: String,
    val apkDownloadUrl: String,
    val apkSizeMb: String,
    val hasUpdate: Boolean,
    val releasePageUrl: String = UpdateManager.GITHUB_RELEASES_URL
) {
    fun getLocalizedChangelog(lang: AppLanguage): String {
        val raw = changelog.trim()
        if (raw.isEmpty() || raw == "Không có ghi chú phát hành.") {
            return if (lang == AppLanguage.EN) "No release notes available." else "Không có ghi chú phát hành."
        }
        return raw
    }
}

object UpdateManager {

    private const val PRIMARY_REPO_SLUG = "j7x69/JxStudio"
    private const val LEGACY_REPO_SLUG = "j7x69/Recompress-Bypass"
    private val REPO_SLUGS = listOf(PRIMARY_REPO_SLUG, LEGACY_REPO_SLUG)

    const val GITHUB_REPO_URL = "https://github.com/$PRIMARY_REPO_SLUG"
    const val GITHUB_RELEASES_URL = "https://github.com/$PRIMARY_REPO_SLUG/releases"

    fun getAppVersion(context: Context): String {
        return try {
            val packageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    android.content.pm.PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0)
            }
            packageInfo.versionName ?: "1.3.6"
        } catch (_: Exception) {
            "1.3.6"
        }
    }

    suspend fun checkUpdate(context: Context): AppUpdateInfo? = checkUpdate(getAppVersion(context))

    private fun fetchReleasesJson(initialUrl: String): String? {
        var currentUrl = initialUrl
        var redirects = 0
        while (redirects <= 4) {
            var conn: HttpURLConnection? = null
            try {
                val url = URL(currentUrl)
                conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 10000
                    readTimeout = 10000
                    instanceFollowRedirects = false
                    setRequestProperty("Accept", "application/vnd.github.v3+json")
                    setRequestProperty("User-Agent", "JxStudio-Android")
                }
                val code = conn.responseCode
                if (code in 300..399) {
                    val location = conn.getHeaderField("Location")
                    conn.disconnect()
                    if (location.isNullOrBlank()) return null
                    currentUrl = if (location.startsWith("http", ignoreCase = true)) {
                        location
                    } else {
                        URL(url, location).toString()
                    }
                    redirects++
                    continue
                }
                if (code != HttpURLConnection.HTTP_OK) {
                    conn.disconnect()
                    return null
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()
                return body
            } catch (_: Exception) {
                conn?.disconnect()
                return null
            }
        }
        return null
    }

    internal data class ApkAssetCandidate(
        val name: String,
        val downloadUrl: String,
        val sizeBytes: Long
    )

    /**
     * Chọn file .apk tối ưu nhất từ danh sách assets của GitHub Release.
     * - Không phụ thuộc tiền tố tên app (hỗ trợ cả JxStudio-*.apk lẫn RecompressBypass-*.apk).
     * - Ưu tiên bản release trước, sau đó bất kỳ bản non-debug nào, cuối cùng fallback file .apk đầu tiên.
     */
    internal fun selectBestApkAssetFromCandidates(candidates: List<ApkAssetCandidate>): Pair<String, Long>? {
        var releaseCandidate: Pair<String, Long>? = null
        var nonDebugCandidate: Pair<String, Long>? = null
        var firstApkCandidate: Pair<String, Long>? = null

        for (asset in candidates) {
            val isApk = asset.name.endsWith(".apk", ignoreCase = true) ||
                asset.downloadUrl.endsWith(".apk", ignoreCase = true)
            if (!isApk || asset.downloadUrl.isBlank()) continue

            val pair = Pair(asset.downloadUrl, asset.sizeBytes)
            val lowerName = asset.name.lowercase(Locale.US)

            if (firstApkCandidate == null) firstApkCandidate = pair
            if (nonDebugCandidate == null && !lowerName.contains("debug")) {
                nonDebugCandidate = pair
            }
            if (releaseCandidate == null && lowerName.contains("release") && !lowerName.contains("debug")) {
                releaseCandidate = pair
            }
        }

        return releaseCandidate ?: nonDebugCandidate ?: firstApkCandidate
    }

    internal fun selectBestApkAsset(assets: JSONArray): Pair<String, Long>? {
        val candidates = ArrayList<ApkAssetCandidate>(assets.length())
        for (i in 0 until assets.length()) {
            val asset = assets.getJSONObject(i)
            candidates.add(
                ApkAssetCandidate(
                    name = asset.optString("name", ""),
                    downloadUrl = asset.optString("browser_download_url", ""),
                    sizeBytes = asset.optLong("size", 0L)
                )
            )
        }
        return selectBestApkAssetFromCandidates(candidates)
    }

    suspend fun checkUpdate(currentVersion: String): AppUpdateInfo? = withContext(Dispatchers.IO) {
        try {
            // Thử repo mới (j7x69/JxStudio) trước, tự fallback sang repo cũ (j7x69/Recompress-Bypass)
            // để hoạt động liền mạch trước, trong và sau khi đổi tên repo trên GitHub.
            var releases: JSONArray? = null
            for (slug in REPO_SLUGS) {
                val jsonStr = fetchReleasesJson("https://api.github.com/repos/$slug/releases")
                if (!jsonStr.isNullOrBlank()) {
                    val parsed = JSONArray(jsonStr)
                    if (parsed.length() > 0) {
                        releases = parsed
                        break
                    }
                }
            }
            if (releases == null) return@withContext null

            var selectedRelease: JSONObject? = null
            var apkUrl: String? = null
            var apkSizeBytes = 0L

            for (r in 0 until releases.length()) {
                val rel = releases.getJSONObject(r)
                val assets = rel.optJSONArray("assets") ?: continue
                val bestAsset = selectBestApkAsset(assets)
                if (bestAsset != null) {
                    selectedRelease = rel
                    apkUrl = bestAsset.first
                    apkSizeBytes = bestAsset.second
                    break
                }
            }

            if (selectedRelease == null || apkUrl.isNullOrBlank()) {
                return@withContext null
            }

            val tagName = selectedRelease.optString("tag_name", "").trim()
            val releaseName = selectedRelease.optString("name", tagName).ifBlank { tagName }
            val changelog = selectedRelease.optString("body", "Không có ghi chú phát hành.")
            val releasePageUrl = selectedRelease.optString("html_url", "").ifBlank { GITHUB_RELEASES_URL }
            val apkSizeMb = String.format(Locale.US, "%.2f MB", apkSizeBytes / (1024.0 * 1024.0))
            val hasUpdate = isNewer(currentVersion, tagName)

            AppUpdateInfo(
                tagName = tagName,
                releaseName = releaseName,
                changelog = changelog,
                apkDownloadUrl = apkUrl,
                apkSizeMb = apkSizeMb,
                hasUpdate = hasUpdate,
                releasePageUrl = releasePageUrl
            )
        } catch (_: Exception) {
            null
        }
    }

    fun cleanVersion(v: String): List<Int> {
        var cleaned = v.trim().replace(Regex("^[vV][._\\-]?"), "").trim()
        // Bỏ hậu tố như -debug, -release, -beta nếu có
        cleaned = cleaned.replace(Regex("[-_](debug|release|beta|alpha).*$", RegexOption.IGNORE_CASE), "")
        // Chuẩn hóa phiên bản phụ dạng "1.0.71" -> "1.0.7.1", "1.0.81" -> "1.0.8.1" (tránh bị hiểu là patch 81 > 8)
        if (cleaned.matches(Regex("""\d+\.\d+\.[0-9]{2,}"""))) {
            cleaned = cleaned.replace(Regex("""(\d+\.\d+\.\d)(\d+)"""), "$1.$2")
        }
        return cleaned.split(Regex("[.\\-_]")).mapNotNull { it.toIntOrNull() }
    }

    fun isNewer(current: String, remote: String): Boolean {
        val cParts = cleanVersion(current)
        val rParts = cleanVersion(remote)
        if (cParts.isEmpty() || rParts.isEmpty()) return false

        val maxLen = maxOf(cParts.size, rParts.size)
        for (i in 0 until maxLen) {
            val cVal = if (i < cParts.size) cParts[i] else 0
            val rVal = if (i < rParts.size) rParts[i] else 0
            if (rVal > cVal) return true
            if (rVal < cVal) return false
        }
        return false
    }

    /**
     * Xác thực URL tải APK có thuộc GitHub chính chủ của tác giả hoặc CDN lưu trữ chính thức của GitHub không.
     * Ưu tiên kiểm tra ở tầng Native Rust (`librecompress_core.so`).
     */
    fun isValidDownloadUrl(urlStr: String): Boolean {
        if (RustCoreBridge.isNativeAvailable) {
            return RustCoreBridge.nativeIsValidDownloadUrl(urlStr)
        }
        return try {
            val trimmed = urlStr.trim()
            if (trimmed.contains("@") || trimmed.contains("..")) return false
            val url = URL(trimmed)
            if (!url.userInfo.isNullOrEmpty()) return false
            val protocol = url.protocol?.lowercase() ?: ""
            val host = url.host?.lowercase() ?: ""
            val path = url.path ?: ""
            if (protocol != "https") return false

            val lowerPath = path.lowercase(Locale.US)
            (host == "github.com" && (
                lowerPath.startsWith("/j7x69/jxstudio/releases/download/") ||
                lowerPath.startsWith("/j7x69/recompress-bypass/releases/download/")
            )) ||
                host.endsWith(".githubusercontent.com") ||
                host == "githubusercontent.com"
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Xác thực tính toàn vẹn và chữ ký bảo mật của file APK trước khi cài đặt.
     * Ngăn chặn hoàn toàn việc cài APK giả mạo hoặc bị can thiệp.
     */
    fun verifyApkIntegrity(context: Context, apkFile: File): Boolean {
        if (!apkFile.exists() || apkFile.length() <= 0) return false

        return try {
            val pm = context.packageManager
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                @Suppress("DEPRECATION")
                PackageManager.GET_SIGNATURES
            }

            val archiveInfo = pm.getPackageArchiveInfo(apkFile.absolutePath, flags) ?: return false

            // 1. Phải trùng khớp đúng applicationId của dự án
            if (archiveInfo.packageName != context.packageName) {
                apkFile.delete()
                return false
            }

            // 2. Phải có cùng chữ ký số (Certificate / Keystore) với ứng dụng đang chạy
            val currentInfo = pm.getPackageInfo(context.packageName, flags)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val currentSigning = currentInfo.signingInfo
                val archiveSigning = archiveInfo.signingInfo

                if (currentSigning != null && archiveSigning != null) {
                    val currentSigners = currentSigning.apkContentsSigners.map { it.toByteArray().contentHashCode() }
                    val archiveSigners = archiveSigning.apkContentsSigners.map { it.toByteArray().contentHashCode() }

                    val matches = currentSigners.isNotEmpty() && currentSigners.all { archiveSigners.contains(it) }
                    if (!matches) {
                        apkFile.delete()
                        return false
                    }
                } else {
                    // Fallback tương thích trên một số bản ROM Android
                    @Suppress("DEPRECATION")
                    val currentSigs = currentInfo.signatures?.map { it.toCharsString() }
                    @Suppress("DEPRECATION")
                    val archiveSigs = archiveInfo.signatures?.map { it.toCharsString() }

                    if (currentSigs != null && archiveSigs != null) {
                        val matches = currentSigs.isNotEmpty() && currentSigs.all { archiveSigs.contains(it) }
                        if (!matches) {
                            apkFile.delete()
                            return false
                        }
                    }
                }
            } else {
                @Suppress("DEPRECATION")
                val currentSigs = currentInfo.signatures?.map { it.toCharsString() } ?: return false
                @Suppress("DEPRECATION")
                val archiveSigs = archiveInfo.signatures?.map { it.toCharsString() } ?: return false

                val matches = currentSigs.isNotEmpty() && currentSigs.all { archiveSigs.contains(it) }
                if (!matches) {
                    apkFile.delete()
                    return false
                }
            }

            true
        } catch (_: Exception) {
            apkFile.delete()
            false
        }
    }

    suspend fun downloadApk(
        context: Context,
        downloadUrl: String,
        onProgress: (Int) -> Unit
    ): File? = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        try {
            var currentUrl = downloadUrl
            var redirectCount = 0
            val maxRedirects = 5

            // Vòng lặp giải quyết HTTP 301/302/303/307 redirects (GitHub redirect sang release-assets.githubusercontent.com)
            while (true) {
                if (!isValidDownloadUrl(currentUrl)) {
                    return@withContext null
                }

                val url = URL(currentUrl)
                conn = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 30000
                    instanceFollowRedirects = false // Tự điều hướng thủ công để vượt qua cross-domain redirect của Android
                    setRequestProperty("User-Agent", "JxStudio-Android")
                }

                val responseCode = conn.responseCode
                if (responseCode in 300..399) {
                    val location = conn.getHeaderField("Location")
                    conn.disconnect()
                    conn = null
                    if (location.isNullOrBlank() || ++redirectCount > maxRedirects) {
                        return@withContext null
                    }
                    currentUrl = if (location.startsWith("http", ignoreCase = true)) {
                        location
                    } else {
                        URL(url, location).toString()
                    }
                    continue
                }

                if (responseCode != HttpURLConnection.HTTP_OK) {
                    conn.disconnect()
                    return@withContext null
                }

                break
            }

            val currentConn = conn ?: return@withContext null
            val totalBytes = currentConn.contentLength.toLong()
            val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
            val apkFile = File(updatesDir, "JxStudio_Update.apk")
            if (apkFile.exists()) apkFile.delete()

            currentConn.inputStream.use { input ->
                FileOutputStream(apkFile).use { output ->
                    val buffer = ByteArray(32 * 1024)
                    var read: Int
                    var downloaded = 0L
                    while (input.read(buffer).also { read = it } != -1) {
                        output.write(buffer, 0, read)
                        downloaded += read
                        if (totalBytes > 0) {
                            val progress = ((downloaded * 100) / totalBytes).toInt().coerceIn(0, 100)
                            withContext(Dispatchers.Main) {
                                onProgress(progress)
                            }
                        }
                    }
                }
            }
            currentConn.disconnect()

            // Kiểm tra bảo mật & chữ ký số trước khi chấp nhận file
            if (!verifyApkIntegrity(context, apkFile)) {
                return@withContext null
            }

            apkFile
        } catch (_: Exception) {
            conn?.disconnect()
            null
        }
    }

    fun installApk(context: Context, apkFile: File) {
        // Kiểm tra an toàn trước khi mở trình cài đặt
        if (!verifyApkIntegrity(context, apkFile)) {
            return
        }

        val uri = FileProvider.getUriForFile(
            context,
            "com.recompress.bypass.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
