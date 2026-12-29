package com.music.spectrum.diagnostics

import android.content.Context
import com.music.spectrum.BuildConfig
import com.music.spectrum.PrivacyConsent
import com.music.spectrum.SettingsRepository
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread

/**
 * 更新安装统计（匿名、最小化）。
 *
 * 只在「新版本第一次启动」时上报一条事件，内容仅包含：事件名、版本号、版本名、上一版本号、上报时间。
 * 不含设备标识、账号、机型、系统版本、安装路径，也不含任何音频、文件名或日志正文。
 *
 * 开关在「设置 · 系统 · 更新使用统计」，默认开启；关掉后不再上报，本机已记录的上报版本保留不动。
 * 未同意隐私政策时不报。
 */
object UpdateStats {
    private const val PREFS = "update_stats_prefs"
    private const val KEY_REPORTED_CODE = "reported_version_code"
    private const val OBJECT_PREFIX = "logs/_stats/music-spectrum"   // 只写密钥的可写范围在 logs/ 下
    private const val CONTENT_TYPE = "application/json; charset=utf-8"

    /** 开关从设置里现读，用于「刚点完同意」这类需要立刻补报的场景。 */
    fun reportIfNeeded(context: Context) {
        val enabled = runCatching { SettingsRepository(context).load().updateStatsEnabled }
            .getOrDefault(true)
        reportIfNeeded(context, enabled)
    }

    /**
     * 版本号比上次上报的大（且开关打开、已同意隐私政策）才上报，避免每次启动重复计数。
     */
    fun reportIfNeeded(context: Context, enabled: Boolean) {
        if (!enabled) return
        if (!PrivacyConsent.isAccepted(context)) return
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val code = BuildConfig.VERSION_CODE
        if (prefs.getInt(KEY_REPORTED_CODE, 0) >= code) return
        val previous = prefs.getInt(KEY_REPORTED_CODE, 0)
        thread(name = "update-stats") {
            val ok = runCatching { putEvent(code, previous) }.getOrElse { e ->
                AppLog.w("UpdateStats", "统计上报异常：${e.message}")
                false
            }
            if (ok) {
                prefs.edit().putInt(KEY_REPORTED_CODE, code).apply()
                AppLog.i("UpdateStats", "已上报安装统计 versionCode=$code（上一版 $previous）")
            }
        }
    }

    private fun putEvent(versionCode: Int, previousCode: Int): Boolean {
        val secretId = BuildConfig.LOG_COS_SECRET_ID
        val secretKey = BuildConfig.LOG_COS_SECRET_KEY
        val bucket = BuildConfig.LOG_COS_BUCKET
        val region = BuildConfig.LOG_COS_REGION
        if (secretId.isBlank() || secretKey.isBlank() || bucket.isBlank() || region.isBlank()) {
            // 没注入上报密钥（比如别人自己编译的版本）就安静跳过，不影响使用
            return false
        }

        val time = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("Asia/Shanghai") }
            .format(Date())
        val versionName = BuildConfig.VERSION_NAME.replace("\"", "")
        val payload = (
            "{\"event\":\"installed\"" +
                ",\"versionCode\":$versionCode" +
                ",\"versionName\":\"$versionName\"" +
                ",\"previousVersionCode\":$previousCode" +
                ",\"at\":\"$time\"}"
            ).toByteArray(Charsets.UTF_8)

        val objectKey = "$OBJECT_PREFIX/$versionCode-${System.currentTimeMillis()}-" +
            UUID.randomUUID().toString().replace("-", "").take(8) + ".json"
        val host = "$bucket.cos.$region.myqcloud.com"
        val url = "https://$host/${encodePath(objectKey)}"

        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "PUT"
            connectTimeout = 10_000
            readTimeout = 15_000
            doOutput = true
            setRequestProperty("Host", host)
            setRequestProperty("Content-Type", CONTENT_TYPE)
            setRequestProperty("Content-Length", payload.size.toString())
            setRequestProperty("Authorization", cosAuthorization(secretId, secretKey, host, objectKey))
        }
        return try {
            connection.outputStream.use { it.write(payload) }
            val code = connection.responseCode
            if (code in 200..299) {
                true
            } else {
                val err = connection.errorStream?.bufferedReader()?.readText()?.take(400)
                AppLog.w("UpdateStats", "上报失败 HTTP $code: $err")
                false
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun encodePath(key: String): String =
        key.split("/").joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }

    /** 腾讯云 COS XML API 的 SHA1 签名（单次 PUT，10 分钟有效），与日志上报同一套算法。 */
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

    private fun sha1Hex(data: ByteArray): String {
        val digest = java.security.MessageDigest.getInstance("SHA-1").digest(data)
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun hmacSha1Hex(key: ByteArray, data: String): String {
        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(key, "HmacSHA1"))
        return mac.doFinal(data.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }
}
