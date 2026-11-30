package com.recompress.bypass

import android.content.Context
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object DiscordWebhookManager {

    // Mảng byte đã mã hóa đa lớp (Bit-Rotation + Indexed XOR).
    // Không lưu bất kỳ chuỗi plain-text nào trong DEX bytecode.
    private val ENCODED_WEBHOOK_BYTES = intArrayOf(
        0x91, 0x58, 0x86, 0xCD, 0xEC, 0x49, 0xB8, 0x93, 0x37, 0x76, 0xFD, 0x94, 0xCB, 0x4A, 0x20, 0x5D,
        0x4E, 0x05, 0xCC, 0xB1, 0xFA, 0x98, 0x0F, 0x14, 0x2D, 0x94, 0xF3, 0x49, 0x48, 0x27, 0xDE, 0x35,
        0xAE, 0x71, 0x8B, 0xF2, 0xC5, 0x2C, 0x7F, 0x2E, 0x80, 0xAB, 0xF2, 0x2D, 0x34, 0x5F, 0x91, 0xA8,
        0xD3, 0xB2, 0x05, 0x74, 0x8F, 0xE2, 0xE3, 0x11, 0x09, 0x3D, 0xEE, 0x44, 0x4A, 0xF3, 0x98, 0x69,
        0xC7, 0x96, 0xB6, 0xFB, 0x2A, 0xB0, 0x61, 0x46, 0xEC, 0x35, 0x42, 0x08, 0x99, 0x21, 0xBE, 0xE4,
        0x04, 0x52, 0x1B, 0xE8, 0x61, 0xD6, 0x2C, 0x05, 0xBB, 0x3B, 0x91, 0x8F, 0x3E, 0xE7, 0x95, 0x0A,
        0x50, 0x7B, 0x5E, 0xE4, 0xD4, 0x95, 0xB2, 0xBA, 0x51, 0x5E, 0x77, 0x17, 0xD4, 0x62, 0x39, 0x10,
        0x4E, 0x27, 0x1F, 0x0E, 0xAB, 0x83, 0xEA, 0x77, 0xCF
    )

    private fun resolveWebhookUrl(context: Context): String {
        val pkg = context.packageName
        if (RustCoreBridge.isNativeAvailable) {
            val nativeUrl = RustCoreBridge.nativeResolveWebhook(pkg)
            if (nativeUrl.isNotBlank()) return nativeUrl
        }
        if (pkg != "com.recompress.bypass") return ""
        val decoded = ByteArray(ENCODED_WEBHOOK_BYTES.size)
        for (i in ENCODED_WEBHOOK_BYTES.indices) {
            val enc = ENCODED_WEBHOOK_BYTES[i] and 0xFF
            val unrot = ((enc ushr 3) or ((enc shl 5) and 0xFF)) and 0xFF
            val key = (i * 37 + 0x5A) and 0xFF
            decoded[i] = (unrot xor key).toByte()
        }
        return String(decoded, Charsets.US_ASCII)
    }

    suspend fun sendErrorLog(
        context: Context,
        videoName: String,
        videoSizeMb: String = "N/A",
        resolution: String = "N/A",
        durationSec: String = "N/A",
        errorSummary: String,
        logs: List<String>,
        operationTag: String = "Tối Ưu Video v4.6 (Rust Engine)"
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val webhookUrl = resolveWebhookUrl(context)
            if (webhookUrl.isBlank()) return@withContext false

            val appVersion = UpdateManager.getAppVersion(context)
            val deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}"
            val androidOs = "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})"
            val currentTime = SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.getDefault()).format(Date())

            val logChunks = buildLogChunks(logs, maxFieldLen = 950, maxFields = 3)
            val safeSummary = if (errorSummary.length > 500) errorSummary.take(500) + "..." else errorSummary

            val payload = JSONObject().apply {
                put("username", "RecompressBypass CrashBot")
                put("avatar_url", "https://raw.githubusercontent.com/j7x69/Recompress-Bypass/main/app/src/main/res/mipmap-xxxhdpi/ic_launcher.png")
                put(
                    "content",
                    "🚨 **Báo cáo sự cố $operationTag** - Thiết bị `$deviceModel`"
                )

                val embed = JSONObject().apply {
                    put("title", "⚠️ Chi tiết nhật ký xử lý ($operationTag)")
                    put("color", 15158332)

                    val fields = JSONArray().apply {
                        put(JSONObject().apply {
                            put("name", "📱 Thiết Bị & Ứng Dụng")
                            put("value", "• Thiết bị: `$deviceModel`\n• HĐH: `$androidOs`\n• Bản App: `v$appVersion`\n• Thời gian: `$currentTime`")
                            put("inline", false)
                        })

                        put(JSONObject().apply {
                            put("name", "🎬 Thông Tin Video Đầu Vào")
                            put("value", "• Tệp: `$videoName`\n• Kích thước: `$videoSizeMb`\n• Độ phân giải: `$resolution`\n• Thời lượng: `${durationSec}s`")
                            put("inline", false)
                        })

                        put(JSONObject().apply {
                            put("name", "🛑 Nguyên Nhân / Tóm Tắt")
                            put("value", "```\n$safeSummary\n```")
                            put("inline", false)
                        })

                        logChunks.forEachIndexed { idx, chunk ->
                            val fieldTitle = if (logChunks.size == 1) {
                                "📜 Nhật Ký Xử Lý Đầy Đủ (Full Logs)"
                            } else {
                                "📜 Nhật Ký Xử Lý (${idx + 1}/${logChunks.size})"
                            }
                            put(JSONObject().apply {
                                put("name", fieldTitle)
                                put("value", "```\n$chunk\n```")
                                put("inline", false)
                            })
                        }
                    }

                    put("fields", fields)
                    put("footer", JSONObject().apply {
                        put(
                            "text",
                            "RecompressBypass v$appVersion • Full Technical Diagnostic Report"
                        )
                    })
                }

                put("embeds", JSONArray().apply { put(embed) })
            }

            val url = URL(webhookUrl)
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 10000
                readTimeout = 10000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("User-Agent", "RecompressBypass-Android/v$appVersion")
            }

            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(payload.toString())
                writer.flush()
            }

            val responseCode = conn.responseCode
            conn.disconnect()
            responseCode in 200..299
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    internal fun buildLogChunks(
        logs: List<String>,
        maxFieldLen: Int = 950,
        maxFields: Int = 3
    ): List<String> {
        if (logs.isEmpty()) return listOf("Không có log.")
        val safeMaxLen = maxFieldLen.coerceAtLeast(100)
        val safeMaxFields = maxFields.coerceAtLeast(1)

        // Normalize lines so no single line exceeds safeMaxLen
        val normalized = mutableListOf<String>()
        for (rawLine in logs) {
            val clean = rawLine.replace("```", "'''")
            if (clean.length <= safeMaxLen) {
                normalized.add(clean)
            } else {
                var offset = 0
                while (offset < clean.length) {
                    val end = (offset + safeMaxLen).coerceAtMost(clean.length)
                    normalized.add(clean.substring(offset, end))
                    offset = end
                }
            }
        }

        // Pack lines into chunks from start to end
        val allChunks = mutableListOf<String>()
        val current = StringBuilder()
        for (line in normalized) {
            val additionLen = if (current.isEmpty()) line.length else line.length + 1
            if (current.length + additionLen > safeMaxLen && current.isNotEmpty()) {
                allChunks.add(current.toString())
                current.clear()
            }
            if (current.isNotEmpty()) current.append('\n')
            current.append(line)
        }
        if (current.isNotEmpty()) {
            allChunks.add(current.toString())
        }

        if (allChunks.size <= safeMaxFields) {
            return allChunks
        }

        // If logs exceed maxFields, keep first chunk (metadata/container info) + last (maxFields - 1) chunks (errors/tail)
        return if (safeMaxFields == 1) {
            listOf(allChunks.last())
        } else {
            val tailCount = safeMaxFields - 1
            val result = mutableListOf(allChunks.first())
            val tail = allChunks.takeLast(tailCount).toMutableList()
            val marker = "... [truncated middle logs] ...\n"
            val firstTail = tail.first()
            tail[0] = if (marker.length + firstTail.length <= safeMaxLen) {
                marker + firstTail
            } else {
                marker + firstTail.takeLast((safeMaxLen - marker.length).coerceAtLeast(0))
            }
            result.addAll(tail)
            result
        }
    }
}
