package com.music.spectrum.diagnostics

import android.app.Application
import android.provider.Settings
import com.music.spectrum.BuildConfig
import com.music.spectrum.PrivacyConsent
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * 日志自动上报：直接用 HTTPS PUT 到腾讯云 COS，不引入额外 SDK。
 *
 * 安全前提：BuildConfig 里这把密钥只能对独立日志桶的 logs/ 前缀执行 PutObject，
 * 即使 APK 被反编译，也无法读取/删除日志，更碰不到天气素材桶。
 */
object LogUploader {

    private const val PREFS = "music_diagnostics"
    private const val KEY_DEVICE_ID = "device_id"
    private const val ERROR_COOLDOWN_MS = 5L * 60L * 1000L

    private val executor = Executors.newSingleThreadExecutor()
    private val timeFormat = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)

    @Volatile
    private var app: Application? = null

    fun init(application: Application) {
        app = application
    }

    /** 同类错误冷却上报，避免着色器/采集在短时间内反复失败时刷出大量对象。 */
    fun uploadErrorAsync(fingerprint: String, reason: String) {
        val context = app ?: return
        // 错误自动上报属于非用户主动联网，未同意隐私政策时直接跳过（也不写冷却时间）。
        if (!PrivacyConsent.isAccepted(context)) return
        val now = System.currentTimeMillis()
        val prefs = context.getSharedPreferences(PREFS, 0)
        val key = "upload_cooldown_$fingerprint"
        val last = prefs.getLong(key, 0L)
        if (now - last < ERROR_COOLDOWN_MS) return
        prefs.edit().putLong(key, now).apply()
        uploadLogsAsync(reason)
    }

    fun uploadLogsAsync(
        reason: String,
        userInitiated: Boolean = false,
        onResult: ((success: Boolean, message: String) -> Unit)? = null,
    ) {
        val context = app
        if (context == null) {
            onResult?.invoke(false, "日志服务未初始化")
            return
        }
        // 崩溃补传等自动上报必须先同意隐私政策；用户在设置里手动上传（userInitiated=true）
        // 属于当次明确操作，不受此限制。未同意时保留待传标记，同意后下次启动/状态变化再补传。
        if (!userInitiated && !PrivacyConsent.isAccepted(context)) {
            onResult?.invoke(false, "未同意隐私政策，已跳过自动上报")
            return
        }
        executor.execute {
            val result = runCatching { uploadOnce(context, reason) }
                .getOrElse { false to (it.message ?: it.javaClass.simpleName) }
            onResult?.let { cb ->
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    cb(result.first, result.second)
                }
            }
        }
    }

    private fun uploadOnce(context: Application, rawReason: String): Pair<Boolean, String> {
        val secretId = BuildConfig.LOG_COS_SECRET_ID
        val secretKey = BuildConfig.LOG_COS_SECRET_KEY
        val bucket = BuildConfig.LOG_COS_BUCKET
        val region = BuildConfig.LOG_COS_REGION

        if (secretId.isBlank() || secretKey.isBlank() || bucket.isBlank() || region.isBlank()) {
            return false to "未配置日志上报密钥"
        }

        val content = AppLog.combinedText()
        if (content.isBlank()) return false to "暂无日志"

        val reason = rawReason.filter { it.isLetterOrDigit() || it == '_' || it == '-' }
            .ifBlank { "error" }
        val deviceId = deviceId(context)
        val timestamp = timeFormat.format(Date())
        val objectKey = "logs/$deviceId/$timestamp-$reason.log"
        val host = "$bucket.cos.$region.myqcloud.com"
        val url = "https://$host/${encodePath(objectKey)}"
        val payload = content.toByteArray(Charsets.UTF_8)

        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "PUT"
            connectTimeout = 10_000
            readTimeout = 15_000
            doOutput = true
            setRequestProperty("Host", host)
            setRequestProperty("Content-Type", "text/plain; charset=utf-8")
            setRequestProperty("Content-Length", payload.size.toString())
            setRequestProperty("Authorization", cosAuthorization(secretId, secretKey, host, objectKey))
        }

        try {
            connection.outputStream.use { it.write(payload) }
            val code = connection.responseCode
            return if (code in 200..299) {
                AppLog.i("LogUploader", "日志已上报：$objectKey")
                true to objectKey
            } else {
                val err = connection.errorStream?.bufferedReader()?.readText()?.take(800)
                AppLog.w("LogUploader", "上报失败 HTTP $code: $err")
                false to "HTTP $code ${err.orEmpty().take(200)}"
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun deviceId(context: Application): String {
        val prefs = context.getSharedPreferences(PREFS, 0)
        prefs.getString(KEY_DEVICE_ID, null)?.let { return it }
        val androidId = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        }.getOrNull()
        val id = if (!androidId.isNullOrBlank()) {
            androidId.take(16)
        } else {
            UUID.randomUUID().toString().replace("-", "").take(16)
        }
        prefs.edit().putString(KEY_DEVICE_ID, id).apply()
        return id
    }

    private fun encodePath(key: String): String =
        key.split("/").joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }

    /**
     * 腾讯云 COS XML API 的 SHA1 签名（单次 PUT，10 分钟有效）。
     */
    private fun cosAuthorization(
        secretId: String,
        secretKey: String,
        host: String,
        objectKey: String,
    ): String {
        val start = System.currentTimeMillis() / 1000
        val end = start + 600
        val keyTime = "$start;$end"

        val signKey = hmacSha1Hex(secretKey.toByteArray(Charsets.UTF_8), keyTime)
        val canonicalUri = "/" + encodePath(objectKey)
        val httpString = "put\n$canonicalUri\n\nhost=$host\n"
        val stringToSign = "sha1\n$keyTime\n${sha1Hex(httpString.toByteArray(Charsets.UTF_8))}\n"
        val signature = hmacSha1Hex(signKey.toByteArray(Charsets.UTF_8), stringToSign)

        return "q-sign-algorithm=sha1" +
            "&q-ak=$secretId" +
            "&q-sign-time=$keyTime" +
            "&q-key-time=$keyTime" +
            "&q-header-list=host" +
            "&q-url-param-list=" +
            "&q-signature=$signature"
    }

    private fun hmacSha1Hex(key: ByteArray, data: String): String {
        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(key, "HmacSHA1"))
        return mac.doFinal(data.toByteArray(Charsets.UTF_8)).toHexHex()
    }

    private fun sha1Hex(data: ByteArray): String {
        val digest = java.security.MessageDigest.getInstance("SHA-1")
        return digest.digest(data).toHexHex()
    }

    private fun ByteArray.toHexHex(): String =
        joinToString("") { "%02x".format(it) }
}
