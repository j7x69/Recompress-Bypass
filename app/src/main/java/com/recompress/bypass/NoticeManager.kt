package com.recompress.bypass

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class RemoteNotice(
    val active: Boolean,
    val level: String, // "info", "warning", "error"
    val title: String,
    val message: String,
    val blockActions: Boolean = false,
    val actionText: String? = null,
    val actionUrl: String? = null,
    val targetVersion: String? = null,
    val titleEn: String? = null,
    val messageEn: String? = null,
    val actionTextEn: String? = null,
    val titleVi: String? = null,
    val messageVi: String? = null,
    val actionTextVi: String? = null
) {
    fun getExplicitTitle(lang: AppLanguage): String? {
        return when (lang) {
            AppLanguage.EN -> titleEn?.ifBlank { null }
            AppLanguage.VI -> titleVi?.ifBlank { null } ?: title.ifBlank { null }
        }
    }

    fun getExplicitMessage(lang: AppLanguage): String? {
        return when (lang) {
            AppLanguage.EN -> messageEn?.ifBlank { null }
            AppLanguage.VI -> messageVi?.ifBlank { null } ?: message.ifBlank { null }
        }
    }

    fun getTitleForLang(lang: AppLanguage): String {
        return getExplicitTitle(lang) ?: title
    }

    fun getMessageForLang(lang: AppLanguage): String {
        return getExplicitMessage(lang) ?: message
    }

    fun getActionTextForLang(lang: AppLanguage): String {
        val specific = when (lang) {
            AppLanguage.EN -> actionTextEn?.ifBlank { null }
            AppLanguage.VI -> actionTextVi?.ifBlank { null }
        }
        if (!specific.isNullOrBlank()) return specific
        if (!actionText.isNullOrBlank()) return actionText
        return when (lang) {
            AppLanguage.EN -> "View Details"
            AppLanguage.VI -> "Xem chi tiết"
        }
    }

    /**
     * Kiểm tra xem thông báo từ xa có cần hiển thị cho phiên bản ứng dụng hiện tại hay không:
     * - Nếu `blockActions == true` (khóa bảo trì khẩn cấp): luôn hiển thị.
     * - Nếu là thông báo mời cập nhật phiên bản (qua `targetVersion` hoặc tiêu đề `Update vX.Y.Z` / `Cập nhật vX.Y.Z`),
     *   tự động ẩn nếu người dùng đã cài đặt phiên bản >= phiên bản trong thông báo!
     */
    fun shouldDisplayForVersion(currentAppVersion: String): Boolean {
        if (!active) return false
        if (blockActions) return true

        val detectedTarget = targetVersion?.takeIf { it.isNotBlank() }
            ?: extractUpdateTargetFromTitle(title)
            ?: titleEn?.let { extractUpdateTargetFromTitle(it) }

        if (detectedTarget != null) {
            // Chỉ hiển thị thông báo cập nhật nếu bản target thực sự mới hơn bản đang chạy
            return UpdateManager.isNewer(currentAppVersion, detectedTarget)
        }
        return true
    }

    companion object {
        private val UPDATE_TITLE_VERSION_REGEX =
            Regex("""(?:update|cập\s*nhật|bản\s*mới)\s+v?(\d+\.\d+(?:\.\d+)*)""", RegexOption.IGNORE_CASE)

        internal fun extractUpdateTargetFromTitle(rawTitle: String): String? {
            return UPDATE_TITLE_VERSION_REGEX.find(rawTitle)?.groupValues?.getOrNull(1)
        }
    }
}

/**
 * Lấy trực tiếp nội dung từ notice.json gốc mà không qua bất kỳ API hay bộ dịch tự động nào (0ms latency).
 */
object NoticeTranslator {
    fun resolveSync(
        notice: RemoteNotice,
        targetLang: AppLanguage
    ): Pair<String, String> {
        return Pair(notice.getTitleForLang(targetLang), notice.getMessageForLang(targetLang))
    }

    fun resolveNoticeContent(
        notice: RemoteNotice,
        targetLang: AppLanguage
    ): Pair<String, String> = resolveSync(notice, targetLang)
}

object NoticeManager {

    private val NOTICE_URLS = listOf(
        "https://raw.githubusercontent.com/j7x69/JxStudio/main/notice.json",
        "https://raw.githubusercontent.com/j7x69/Recompress-Bypass/main/notice.json"
    )

    private fun fetchRawJsonWithRedirects(initialUrl: String): String? {
        var currentUrl = initialUrl
        var redirects = 0
        while (redirects <= 4) {
            var conn: HttpURLConnection? = null
            try {
                val url = URL(currentUrl)
                conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 6000
                    readTimeout = 6000
                    instanceFollowRedirects = false
                    setRequestProperty("User-Agent", "JxStudio-Android")
                    setRequestProperty("Cache-Control", "no-cache")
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

    suspend fun fetchNotice(): RemoteNotice? = withContext(Dispatchers.IO) {
        try {
            val ts = System.currentTimeMillis()
            var jsonStr: String? = null
            for (baseUrl in NOTICE_URLS) {
                val fetched = fetchRawJsonWithRedirects("$baseUrl?t=$ts")
                if (!fetched.isNullOrBlank()) {
                    jsonStr = fetched
                    break
                }
            }
            if (jsonStr.isNullOrBlank()) {
                return@withContext null
            }

            val root = JSONObject(jsonStr)

            val active = root.optBoolean("active", false)
            val level = root.optString("level", "info").lowercase()
            val title = root.optString("title", "Thông báo từ tác giả")
            val message = root.optString("message", "")
            val blockActions = root.optBoolean("block_actions", false)
            val actionText = root.optString("action_text", "").ifBlank { null }
            val actionUrl = root.optString("action_url", "").ifBlank { null }
            val targetVersion = root.optString("target_version", "").ifBlank { null }

            val titleEn = root.optString("title_en", "").ifBlank { null }
            val messageEn = root.optString("message_en", "").ifBlank { null }
            val actionTextEn = root.optString("action_text_en", "").ifBlank { null }

            val titleVi = root.optString("title_vi", "").ifBlank { null } ?: title.ifBlank { null }
            val messageVi = root.optString("message_vi", "").ifBlank { null } ?: message.ifBlank { null }
            val actionTextVi = root.optString("action_text_vi", "").ifBlank { null } ?: actionText

            RemoteNotice(
                active = active,
                level = level,
                title = title,
                message = message,
                blockActions = blockActions,
                actionText = actionText,
                actionUrl = actionUrl,
                targetVersion = targetVersion,
                titleEn = titleEn,
                messageEn = messageEn,
                actionTextEn = actionTextEn,
                titleVi = titleVi,
                messageVi = messageVi,
                actionTextVi = actionTextVi
            )
        } catch (_: Exception) {
            null
        }
    }
}
