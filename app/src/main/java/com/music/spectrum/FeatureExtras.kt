package com.music.spectrum

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.ContentValues
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Rational
import android.view.PixelCopy
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 轻量附加能力工具（纯 Android SDK，零第三方依赖）：
 * - 高刷新率策略（效果全开时优选设备最高刷新率）
 * - PiP 迷你悬浮窗频谱
 * - 一键纯净截图保存至系统相册
 * - JSON 预设配置导入 / 导出
 */
object FeatureExtras {

    fun applyRefreshRate(activity: Activity, mode: PerformanceMode) {
        try {
            val window = activity.window ?: return
            val lp = window.attributes
            if (mode == PerformanceMode.FULL) {
                val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    activity.display
                } else {
                    @Suppress("DEPRECATION")
                    activity.windowManager.defaultDisplay
                }
                val current = display?.mode
                val best = display?.supportedModes
                    ?.filter { current == null || (it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight) }
                    ?.maxByOrNull { it.refreshRate }
                lp.preferredDisplayModeId = best?.modeId ?: 0
            } else {
                lp.preferredDisplayModeId = 0
            }
            window.attributes = lp
        } catch (_: Exception) {
        }
    }

    fun setQuickTileEnabled(context: android.content.Context, enabled: Boolean) {
        try {
            val cn = android.content.ComponentName(context, SpectrumTileService::class.java)
            val state = if (enabled) {
                android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            } else {
                android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            }
            context.packageManager.setComponentEnabledSetting(
                cn,
                state,
                android.content.pm.PackageManager.DONT_KILL_APP,
            )
        } catch (_: Exception) {
        }
    }

    fun enterPipMode(activity: Activity): Boolean {
        return try {
            // 比例跟随当前横屏屏幕，减少系统在小窗上下补黑；系统允许范围约 1:2.39 ~ 2.39:1
            val dm = activity.resources.displayMetrics
            var w = dm.widthPixels.toFloat().coerceAtLeast(1f)
            var h = dm.heightPixels.toFloat().coerceAtLeast(1f)
            if (w < h) { val t = w; w = h; h = t }
            val ratio = w / h
            val rational = when {
                ratio > 2.39f -> Rational(239, 100)
                ratio < 1f / 2.39f -> Rational(100, 239)
                else -> Rational(w.toInt(), h.toInt())
            }
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(rational)
                .build()
            activity.enterPictureInPictureMode(params)
        } catch (_: Exception) {
            false
        }
    }

    fun captureCleanScreenshot(activity: Activity, onDone: (Boolean, String) -> Unit) {
        val window = activity.window
        val decorView = window?.decorView
        if (window == null || decorView == null || decorView.width <= 0 || decorView.height <= 0) {
            onDone(false, "截图失败：画面尚未就绪")
            return
        }
        val bitmap = try {
            Bitmap.createBitmap(decorView.width, decorView.height, Bitmap.Config.ARGB_8888)
        } catch (e: Exception) {
            onDone(false, "截图失败：${e.message}")
            return
        }
        val handler = Handler(Looper.getMainLooper())
        try {
            PixelCopy.request(window, bitmap, { copyResult ->
                if (copyResult == PixelCopy.SUCCESS) {
                    Thread {
                        saveBitmapToGallery(activity, bitmap) { ok, msg ->
                            handler.post { onDone(ok, msg) }
                        }
                    }.start()
                } else {
                    bitmap.recycle()
                    onDone(false, "截图失败（code=$copyResult）")
                }
            }, handler)
        } catch (e: Exception) {
            bitmap.recycle()
            onDone(false, "截图异常：${e.message}")
        }
    }

    private fun saveBitmapToGallery(activity: Activity, bitmap: Bitmap, onDone: (Boolean, String) -> Unit) {
        val name = "Spectrum_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.png"
        val resolver = activity.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/MusicSpectrum")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = try {
            resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        } catch (_: Exception) {
            null
        }
        if (uri == null) {
            bitmap.recycle()
            onDone(false, "无法创建相册文件")
            return
        }
        try {
            resolver.openOutputStream(uri)?.use { out ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                    throw IllegalStateException("PNG 编码失败")
                }
            } ?: throw IllegalStateException("无法打开输出流")
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            onDone(true, "已保存纯净截图至相册")
        } catch (e: Exception) {
            try { resolver.delete(uri, null, null) } catch (_: Exception) {}
            onDone(false, "保存截图失败：${e.message}")
        } finally {
            bitmap.recycle()
        }
    }

    fun exportSettingsJson(s: SpectrumSettings): String {
        return JSONObject().apply {
            put("style", s.style.name)
            put("rgbTheme", s.rgbTheme.name)
            put("rgbFlowEnabled", s.rgbFlowEnabled)
            put("rgbFlowSpeed", s.rgbFlowSpeed.toDouble())
            put("customHueStart", s.customHueStart.toDouble())
            put("customHueSpan", s.customHueSpan.toDouble())
            put("showClock", s.showClock)
            put("clock24Hour", s.clock24Hour)
            put("clockFollowRgb", s.clockFollowRgb)
            put("showReflection", s.showReflection)
            put("reflectionStrength", s.reflectionStrength.toDouble())
            put("sensitivity", s.sensitivity.toDouble())
            put("autoGainEnabled", s.autoGainEnabled)
            put("smoothingSpeed", s.smoothingSpeed.toDouble())
            put("beatGlowEnabled", s.beatGlowEnabled)
            put("topGlowEnabled", s.topGlowEnabled)
            put("burnInProtection", s.burnInProtection)
            put("performanceMode", s.performanceMode.name)
            put("rhythmMode", s.rhythmMode.name)
            put("rhythmStrength", s.rhythmStrength.toDouble())
            put("stageLightMode", s.stageLightMode.name)
            put("stageLightStrength", s.stageLightStrength.toDouble())
            put("stageLightCustomLayers", s.stageLightCustomLayers)
            put("stageLensFlareEnabled", s.stageLensFlareEnabled)
            put("stageLensFlareStrength", s.stageLensFlareStrength.toDouble())
            put("stageSmokeJetEnabled", s.stageSmokeJetEnabled)
            put("stageSmokeJetStrength", s.stageSmokeJetStrength.toDouble())
            put("showBpm", s.showBpm)
            put("showTrackInfo", s.showTrackInfo)
            put("showColorSlots", s.showColorSlots)
            put("savedColorSlots", s.savedColorSlots)
            put("nightDimEnabled", s.nightDimEnabled)
            put("edgeAuraEnabled", s.edgeAuraEnabled)
            put("quickTileEnabled", s.quickTileEnabled)
            put("autoHideDelaySec", s.autoHideDelaySec)
            put("keepScreenOn", s.keepScreenOn)
        }.toString(2)
    }

    fun importSettingsJson(raw: String, fallback: SpectrumSettings): SpectrumSettings? {
        return try {
            val j = JSONObject(raw)
            val style = j.optString("style", fallback.style.name)
                .let { name -> SpectrumStyle.entries.firstOrNull { it.name == name } ?: fallback.style }
            val theme = j.optString("rgbTheme", fallback.rgbTheme.name)
                .let { name -> RgbTheme.entries.firstOrNull { it.name == name } ?: fallback.rgbTheme }
            val perf = j.optString("performanceMode", fallback.performanceMode.name)
                .let { name -> PerformanceMode.entries.firstOrNull { it.name == name } ?: fallback.performanceMode }
            val rhythm = j.optString("rhythmMode", fallback.rhythmMode.name)
                .let { name -> RhythmMode.entries.firstOrNull { it.name == name } ?: fallback.rhythmMode }
            val stageLight = j.optString("stageLightMode", fallback.stageLightMode.name)
                .let { name -> StageLightMode.entries.firstOrNull { it.name == name } ?: fallback.stageLightMode }
            fallback.copy(
                style = style,
                rgbTheme = theme,
                rgbFlowEnabled = j.optBoolean("rgbFlowEnabled", fallback.rgbFlowEnabled),
                rgbFlowSpeed = j.optDouble("rgbFlowSpeed", fallback.rgbFlowSpeed.toDouble()).toFloat().coerceIn(0.1f, 2.0f),
                customHueStart = j.optDouble("customHueStart", fallback.customHueStart.toDouble()).toFloat().coerceIn(0f, 360f),
                customHueSpan = j.optDouble("customHueSpan", fallback.customHueSpan.toDouble()).toFloat().coerceIn(0f, 360f),
                showClock = j.optBoolean("showClock", fallback.showClock),
                clock24Hour = j.optBoolean("clock24Hour", fallback.clock24Hour),
                clockFollowRgb = j.optBoolean("clockFollowRgb", fallback.clockFollowRgb),
                showReflection = j.optBoolean("showReflection", fallback.showReflection),
                reflectionStrength = j.optDouble("reflectionStrength", fallback.reflectionStrength.toDouble()).toFloat().coerceIn(0.1f, 1.0f),
                sensitivity = j.optDouble("sensitivity", fallback.sensitivity.toDouble()).toFloat().coerceIn(0.5f, 2.2f),
                autoGainEnabled = j.optBoolean("autoGainEnabled", fallback.autoGainEnabled),
                smoothingSpeed = j.optDouble("smoothingSpeed", fallback.smoothingSpeed.toDouble()).toFloat().coerceIn(0.2f, 0.9f),
                beatGlowEnabled = j.optBoolean("beatGlowEnabled", fallback.beatGlowEnabled),
                topGlowEnabled = j.optBoolean("topGlowEnabled", fallback.topGlowEnabled),
                burnInProtection = j.optBoolean("burnInProtection", fallback.burnInProtection),
                performanceMode = perf,
                powerSave30Fps = perf == PerformanceMode.POWER_SAVE,
                rhythmMode = rhythm,
                rhythmStrength = j.optDouble("rhythmStrength", fallback.rhythmStrength.toDouble()).toFloat().coerceIn(0.05f, 1.0f),
                stageLightMode = stageLight,
                stageLightStrength = j.optDouble("stageLightStrength", fallback.stageLightStrength.toDouble()).toFloat().coerceIn(0.15f, 1.0f),
                stageLightCustomLayers = j.optString("stageLightCustomLayers", fallback.stageLightCustomLayers),
                stageLensFlareEnabled = j.optBoolean("stageLensFlareEnabled", fallback.stageLensFlareEnabled),
                stageLensFlareStrength = j.optDouble("stageLensFlareStrength", fallback.stageLensFlareStrength.toDouble()).toFloat().coerceIn(0.15f, 1.0f),
                stageSmokeJetEnabled = j.optBoolean("stageSmokeJetEnabled", fallback.stageSmokeJetEnabled),
                stageSmokeJetStrength = j.optDouble("stageSmokeJetStrength", fallback.stageSmokeJetStrength.toDouble()).toFloat().coerceIn(0.15f, 1.0f),
                showBpm = j.optBoolean("showBpm", fallback.showBpm),
                showTrackInfo = j.optBoolean("showTrackInfo", fallback.showTrackInfo),
                showColorSlots = j.optBoolean("showColorSlots", fallback.showColorSlots),
                savedColorSlots = j.optString("savedColorSlots", fallback.savedColorSlots),
                nightDimEnabled = j.optBoolean("nightDimEnabled", fallback.nightDimEnabled),
                edgeAuraEnabled = j.optBoolean("edgeAuraEnabled", fallback.edgeAuraEnabled),
                quickTileEnabled = j.optBoolean("quickTileEnabled", fallback.quickTileEnabled),
                autoHideDelaySec = j.optInt("autoHideDelaySec", fallback.autoHideDelaySec).coerceIn(2, 10),
                keepScreenOn = j.optBoolean("keepScreenOn", fallback.keepScreenOn),
            )
        } catch (_: Exception) {
            null
        }
    }
}
