package com.music.spectrum

import android.content.Context
import androidx.compose.ui.graphics.Color
import kotlin.math.abs

/**
 * 频谱视觉模式枚举（共 9 种）
 * 策略分发入口：新增模式只需添加枚举项并在 SpectrumRenderers 中注册渲染器。
 */
enum class SpectrumStyle(val displayName: String) {
    CLASSIC_PEAKS("经典多峰"),
    RGB_FLOW_PEAKS("星雨流光"),
    SYMMETRIC_MIRROR("对称镜像"),
    BARS_EQ("圆角柱状"),
    WINAMP_LED("经典LED阶梯"),
    PILL_CAPSULES("胶囊音符律动"),
    DOT_MATRIX("点阵矩阵"),
    NEON_WINGS("霓虹光翼"),
    FIRE_WALL("融合火墙");

    fun next(): SpectrumStyle = entries[(ordinal + 1) % entries.size]
    fun previous(): SpectrumStyle = entries[(ordinal - 1 + entries.size) % entries.size]
}

/**
 * RGB 配色主题预设（颜色随频段位置、高度与时间连续过渡）
 */
enum class RgbTheme(val displayName: String) {
    RAINBOW("彩虹流光"),
    NEON_CYBER("霓虹赛博"),
    AURORA("极光幻彩"),
    OCEAN_CYAN("海洋青蓝"),
    SUNSET_FIRE("炽焰日落"),
    CUSTOM("自定义");

    fun next(): RgbTheme = entries[(ordinal + 1) % entries.size]
}

/**
 * 系统色彩浓度/风格三档（全局作用于全部频谱、时钟与灯光）
 */
enum class ColorTone(val displayName: String) {
    STANDARD("标准"),
    VIVID("鲜艳"),
    SOFT("柔和");
}

/**
 * 音频输入源模式
 */
/**
 * 性能与省电三档（独立于色彩主题）：
 * - FULL：效果全开，优选高刷新率
 * - BALANCED：标准（默认），平衡流畅与功耗
 * - POWER_SAVE：省电限帧，静音/暂停/后台/息屏停绘，有声音恢复
 */
enum class PerformanceMode(val displayName: String) {
    FULL("效果全开"),
    BALANCED("标准"),
    POWER_SAVE("省电");
}

/**
 * 频谱整体律动模式（轻量 GPU 层缩放/位移，不影响原有频谱绘制）
 */
enum class RhythmMode(val displayName: String) {
    OFF("关闭"),
    BREATH("呼吸"),
    BEAT_PULSE("节拍脉冲"),
    BOUNCE("弹性");
}

/**
 * 舞台灯光氛围模式（纯 GPU 渐变/线条/光晕，默认关闭保持纯净黑底）
 */
enum class StageLightMode(val displayName: String) {
    OFF("关闭"),
    SPOTLIGHT("追光束"),
    LASER("激光"),
    FOG_WASH("雾光"),
    BOKEH("散景"),
    AURORA_CLOUD("极光流云"),
    FIREFLY("星尘流萤"),
    LIQUID_WAVE("液态波纹"),
    SMOKE_JET("气柱喷雾"),
    COMBO_LIVE("演唱会"),
    COMBO_CLUB("夜店电音"),
    COMBO_DREAM("梦幻星空"),
    CUSTOM("自定义");
}

/**
 * 一键场景搭配预设（点击即可组合频谱模式 + RGB 配色 + 律动 + 视觉/性能开关）
 */
data class ScenePreset(
    val id: String,
    val name: String,
    val subtitle: String,
    val style: SpectrumStyle,
    val rgbTheme: RgbTheme,
    val rhythmMode: RhythmMode,
    val rhythmStrength: Float,
    val rgbFlowEnabled: Boolean = true,
    val rgbFlowSpeed: Float = 0.65f,
    val showReflection: Boolean = true,
    val reflectionStrength: Float = 0.72f,
    val beatGlowEnabled: Boolean = true,
    val topGlowEnabled: Boolean = true,
    val edgeAuraEnabled: Boolean = false,
    val nightDimEnabled: Boolean = false,
) {
    fun applyTo(base: SpectrumSettings): SpectrumSettings = base.copy(
        style = style,
        rgbTheme = rgbTheme,
        rhythmMode = rhythmMode,
        rhythmStrength = rhythmStrength,
        rgbFlowEnabled = rgbFlowEnabled,
        rgbFlowSpeed = rgbFlowSpeed,
        showReflection = showReflection,
        reflectionStrength = reflectionStrength,
        beatGlowEnabled = beatGlowEnabled,
        topGlowEnabled = topGlowEnabled,
        edgeAuraEnabled = edgeAuraEnabled,
        nightDimEnabled = nightDimEnabled,
        // 性能与帧率只由用户在「性能与帧率」里主动切换，任何一键场景都不许改它
    )

    fun matches(s: SpectrumSettings): Boolean =
        s.style == style &&
            s.rgbTheme == rgbTheme &&
            s.rhythmMode == rhythmMode &&
            s.edgeAuraEnabled == edgeAuraEnabled &&
            s.topGlowEnabled == topGlowEnabled &&
            s.nightDimEnabled == nightDimEnabled
}

object ScenePresets {
    val ALL: List<ScenePreset> = listOf(
        ScenePreset(
            id = "edm_live",
            name = "电音现场",
            subtitle = "霓虹点阵 · 霓虹赛博 · 节拍脉冲 · 边缘氛围光",
            style = SpectrumStyle.WINAMP_LED,
            rgbTheme = RgbTheme.NEON_CYBER,
            rhythmMode = RhythmMode.BEAT_PULSE,
            rhythmStrength = 0.65f,
            rgbFlowSpeed = 0.90f,
            showReflection = true,
            reflectionStrength = 0.78f,
            beatGlowEnabled = true,
            topGlowEnabled = true,
            edgeAuraEnabled = true,
            nightDimEnabled = false,
        ),
        ScenePreset(
            id = "cyber_drive",
            name = "赛博夜驾",
            subtitle = "星雨流光 · 霓虹赛博 · 节拍脉冲 · 边缘氛围光",
            style = SpectrumStyle.RGB_FLOW_PEAKS,
            rgbTheme = RgbTheme.NEON_CYBER,
            rhythmMode = RhythmMode.BEAT_PULSE,
            rhythmStrength = 0.45f,
            rgbFlowSpeed = 1.10f,
            showReflection = true,
            reflectionStrength = 0.75f,
            beatGlowEnabled = true,
            topGlowEnabled = true,
            edgeAuraEnabled = true,
            nightDimEnabled = false,
        ),
        ScenePreset(
            id = "galaxy_drift",
            name = "星河漫游",
            subtitle = "点阵矩阵 · 极光幻彩 · 呼吸律动 · 柔和流光",
            style = SpectrumStyle.DOT_MATRIX,
            rgbTheme = RgbTheme.AURORA,
            rhythmMode = RhythmMode.BREATH,
            rhythmStrength = 0.35f,
            rgbFlowSpeed = 0.50f,
            showReflection = true,
            reflectionStrength = 0.70f,
            beatGlowEnabled = true,
            topGlowEnabled = true,
            edgeAuraEnabled = false,
            nightDimEnabled = false,
        ),
        ScenePreset(
            id = "bedside_sleep",
            name = "床头助眠",
            subtitle = "胶囊律动 · 海洋青蓝 · 轻柔呼吸 · 夜间压暗",
            style = SpectrumStyle.PILL_CAPSULES,
            rgbTheme = RgbTheme.OCEAN_CYAN,
            rhythmMode = RhythmMode.BREATH,
            rhythmStrength = 0.20f,
            rgbFlowSpeed = 0.35f,
            showReflection = true,
            reflectionStrength = 0.50f,
            beatGlowEnabled = false,
            topGlowEnabled = false,
            edgeAuraEnabled = false,
            nightDimEnabled = true,
        ),
        ScenePreset(
            id = "classic_rainbow",
            name = "经典彩虹",
            subtitle = "星雨流光 · 彩虹流光 · 呼吸律动 · 经典均衡",
            style = SpectrumStyle.RGB_FLOW_PEAKS,
            rgbTheme = RgbTheme.RAINBOW,
            rhythmMode = RhythmMode.BREATH,
            rhythmStrength = 0.35f,
            rgbFlowSpeed = 0.65f,
            showReflection = true,
            reflectionStrength = 0.72f,
            beatGlowEnabled = true,
            topGlowEnabled = true,
            edgeAuraEnabled = false,
            nightDimEnabled = false,
        ),
    )
}

enum class AudioSourceMode {
    IDLE,
    LOCAL_MUSIC,
    MICROPHONE,
    SYSTEM_AUDIO,
}

/**
 * 持久化设置数据类
 * 全部参数均有合理的默认值与安全边界，避免极端值导致画面异常。
 */
data class SpectrumSettings(
    val style: SpectrumStyle = SpectrumStyle.BARS_EQ,
    val rgbTheme: RgbTheme = RgbTheme.RAINBOW,
    val rgbFlowEnabled: Boolean = true,
    val rgbFlowSpeed: Float = 0.65f,           // 0.1f ~ 2.0f（越大流光越快）
    val customHueStart: Float = 190f,          // 0f ~ 360f 自定义起始色相
    val customHueSpan: Float = 120f,           // 0f ~ 360f 自定义渐变跨度（0=纯单色）
    val showClock: Boolean = true,
    val clock24Hour: Boolean = true,
    val clockFollowRgb: Boolean = false,
    val showReflection: Boolean = true,
    val reflectionStrength: Float = 0.72f,     // 0.1f ~ 1.0f
    val sensitivity: Float = 1.15f,            // 0.5f ~ 2.2f（增益倍率）
    val autoGainEnabled: Boolean = true,
    val smoothingSpeed: Float = 0.58f,         // 0.2f ~ 0.9f（越小越丝滑，越大响应越快）
    val beatGlowEnabled: Boolean = false,
    val topGlowEnabled: Boolean = true,
    val burnInProtection: Boolean = true,
    val powerSave30Fps: Boolean = false,
    val performanceMode: PerformanceMode = PerformanceMode.FULL,
    val rhythmMode: RhythmMode = RhythmMode.BREATH,
    val rhythmStrength: Float = 1.0f,          // 0.05f ~ 1.0f（默认拉满）
    val stageLightMode: StageLightMode = StageLightMode.OFF,
    val stageLightStrength: Float = 0.65f,     // 0.15f ~ 1.0f
    val stageLightCustomLayers: String = "FOG_WASH,SPOTLIGHT",
    val stageLensFlareEnabled: Boolean = true,
    val stageLensFlareStrength: Float = 0.65f,
    val stageSmokeJetEnabled: Boolean = true,
    val stageSmokeJetStrength: Float = 0.5f,
    val showBpm: Boolean = true,
    val showTrackInfo: Boolean = true,
    val showColorSlots: Boolean = true,
    val savedColorSlots: String = "0,110;280,100;185,60",
    val nightDimEnabled: Boolean = false,
    val edgeAuraEnabled: Boolean = false,
    val quickTileEnabled: Boolean = true,
    val touchLockEnabled: Boolean = false,
    val autoHideDelaySec: Int = 3,             // 2 ~ 10 秒
    val keepScreenOn: Boolean = true,
    val colorTone: ColorTone = ColorTone.STANDARD,
    val updateStatsEnabled: Boolean = true,   // 更新安装统计（匿名，仅版本号+时间）
)

/**
 * 轻量级 SharedPreferences 设置仓库（无额外依赖，兼容 Android 7~15）
 */
class SettingsRepository(context: Context) {
    private val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun load(): SpectrumSettings {
        // 一次性把老存档拉齐到新出厂默认；只执行一次，之后用户自己的改动不再被覆盖
        if (!prefs.getBoolean(KEY_SEED_NEW_DEFAULTS, false)) {
            prefs.edit()
                .putString(KEY_STYLE, SpectrumStyle.BARS_EQ.name)
                .putBoolean(KEY_BEAT_GLOW, false)
                .putFloat(KEY_RHYTHM_STRENGTH, 1.0f)
                .putString(KEY_COLOR_TONE, ColorTone.STANDARD.name)
                .putBoolean(KEY_STAGE_SMOKE_JET_ENABLED, true)
                .putFloat(KEY_STAGE_SMOKE_JET_STRENGTH, 0.5f)
                .putString(KEY_PERFORMANCE_MODE, PerformanceMode.FULL.name)
                .putBoolean(KEY_POWER_SAVE, false)
                .putBoolean(KEY_SEED_NEW_DEFAULTS, true)
                .apply()
        }
        val styleName = prefs.getString(KEY_STYLE, SpectrumStyle.BARS_EQ.name)
        val themeName = prefs.getString(KEY_THEME, RgbTheme.RAINBOW.name)
        val legacyPowerSave = prefs.getBoolean(KEY_POWER_SAVE, false)
        val perfName = prefs.getString(
            KEY_PERFORMANCE_MODE,
            if (legacyPowerSave) PerformanceMode.POWER_SAVE.name else PerformanceMode.FULL.name,
        )
        val rhythmName = prefs.getString(KEY_RHYTHM_MODE, RhythmMode.BREATH.name)
        val stageLightName = prefs.getString(KEY_STAGE_LIGHT_MODE, StageLightMode.OFF.name)
        val colorToneName = prefs.getString(KEY_COLOR_TONE, ColorTone.STANDARD.name)
        val loadedTone = ColorTone.entries.firstOrNull { it.name == colorToneName } ?: ColorTone.STANDARD
        SpectrumColorPalette.colorTone = loadedTone
        // 已下架/无法识别的样式：回退默认，并把旧存档值覆盖掉，避免残留
        val resolvedStyle = SpectrumStyle.entries.firstOrNull { it.name == styleName }
            ?: SpectrumStyle.BARS_EQ
        if (resolvedStyle.name != styleName) {
            prefs.edit().putString(KEY_STYLE, resolvedStyle.name).apply()
        }
        return SpectrumSettings(
            style = resolvedStyle,
            rgbTheme = RgbTheme.entries.firstOrNull { it.name == themeName } ?: RgbTheme.RAINBOW,
            rgbFlowEnabled = prefs.getBoolean(KEY_RGB_FLOW, true),
            rgbFlowSpeed = prefs.getFloat(KEY_RGB_SPEED, 0.65f).coerceIn(0.1f, 2.0f),
            customHueStart = prefs.getFloat(KEY_CUSTOM_HUE_START, 190f).coerceIn(0f, 360f),
            customHueSpan = prefs.getFloat(KEY_CUSTOM_HUE_SPAN, 120f).coerceIn(0f, 360f),
            showClock = prefs.getBoolean(KEY_SHOW_CLOCK, true),
            clock24Hour = prefs.getBoolean(KEY_CLOCK_24H, true),
            clockFollowRgb = prefs.getBoolean(KEY_CLOCK_RGB_V2, false),
            showReflection = prefs.getBoolean(KEY_SHOW_REFLECTION, true),
            reflectionStrength = prefs.getFloat(KEY_REFLECTION_STRENGTH, 0.72f).coerceIn(0.1f, 1.0f),
            sensitivity = prefs.getFloat(KEY_SENSITIVITY, 1.15f).coerceIn(0.5f, 2.2f),
            autoGainEnabled = prefs.getBoolean(KEY_AUTO_GAIN, true),
            smoothingSpeed = prefs.getFloat(KEY_SMOOTHING, 0.58f).coerceIn(0.2f, 0.9f),
            beatGlowEnabled = prefs.getBoolean(KEY_BEAT_GLOW, false),
            topGlowEnabled = prefs.getBoolean(KEY_TOP_GLOW, true),
            burnInProtection = prefs.getBoolean(KEY_BURN_IN, true),
            powerSave30Fps = legacyPowerSave || perfName == PerformanceMode.POWER_SAVE.name,
            performanceMode = PerformanceMode.entries.firstOrNull { it.name == perfName } ?: PerformanceMode.FULL,
            rhythmMode = RhythmMode.entries.firstOrNull { it.name == rhythmName } ?: RhythmMode.BREATH,
            rhythmStrength = prefs.getFloat(KEY_RHYTHM_STRENGTH, 1.0f).coerceIn(0.05f, 1.0f),
            stageLightMode = StageLightMode.entries.firstOrNull { it.name == stageLightName } ?: StageLightMode.OFF,
            stageLightStrength = prefs.getFloat(KEY_STAGE_LIGHT_STRENGTH, 0.65f).coerceIn(0.15f, 1.0f),
            stageLightCustomLayers = prefs.getString(KEY_STAGE_LIGHT_CUSTOM_LAYERS, "FOG_WASH,SPOTLIGHT") ?: "FOG_WASH,SPOTLIGHT",
            stageLensFlareEnabled = prefs.getBoolean(KEY_STAGE_LENS_FLARE_ENABLED, true),
            stageLensFlareStrength = prefs.getFloat(KEY_STAGE_LENS_FLARE_STRENGTH, 0.65f).coerceIn(0.15f, 1.0f),
            stageSmokeJetEnabled = prefs.getBoolean(KEY_STAGE_SMOKE_JET_ENABLED, true),
            stageSmokeJetStrength = prefs.getFloat(KEY_STAGE_SMOKE_JET_STRENGTH, 0.5f).coerceIn(0.15f, 1.0f),
            showBpm = prefs.getBoolean(KEY_SHOW_BPM, true),
            showTrackInfo = prefs.getBoolean(KEY_SHOW_TRACK_INFO, true),
            showColorSlots = prefs.getBoolean(KEY_SHOW_COLOR_SLOTS, true),
            savedColorSlots = prefs.getString(KEY_SAVED_COLOR_SLOTS, "0,110;280,100;185,60") ?: "0,110;280,100;185,60",
            nightDimEnabled = prefs.getBoolean(KEY_NIGHT_DIM, false),
            edgeAuraEnabled = prefs.getBoolean(KEY_EDGE_AURA, false),
            quickTileEnabled = prefs.getBoolean(KEY_QUICK_TILE, true),
            touchLockEnabled = prefs.getBoolean(KEY_TOUCH_LOCK, false),
            autoHideDelaySec = prefs.getInt(KEY_AUTO_HIDE_SEC, 3).coerceIn(2, 10),
            keepScreenOn = prefs.getBoolean(KEY_KEEP_SCREEN_ON, true),
            colorTone = loadedTone,
            updateStatsEnabled = prefs.getBoolean(KEY_UPDATE_STATS, true),
        )
    }

    fun save(settings: SpectrumSettings) {
        SpectrumColorPalette.colorTone = settings.colorTone
        prefs.edit()
            .putString(KEY_STYLE, settings.style.name)
            .putString(KEY_THEME, settings.rgbTheme.name)
            .putBoolean(KEY_RGB_FLOW, settings.rgbFlowEnabled)
            .putFloat(KEY_RGB_SPEED, settings.rgbFlowSpeed)
            .putFloat(KEY_CUSTOM_HUE_START, settings.customHueStart)
            .putFloat(KEY_CUSTOM_HUE_SPAN, settings.customHueSpan)
            .putBoolean(KEY_SHOW_CLOCK, settings.showClock)
            .putBoolean(KEY_CLOCK_24H, settings.clock24Hour)
            .putBoolean(KEY_CLOCK_RGB_V2, settings.clockFollowRgb)
            .putBoolean(KEY_SHOW_REFLECTION, settings.showReflection)
            .putFloat(KEY_REFLECTION_STRENGTH, settings.reflectionStrength)
            .putFloat(KEY_SENSITIVITY, settings.sensitivity)
            .putBoolean(KEY_AUTO_GAIN, settings.autoGainEnabled)
            .putFloat(KEY_SMOOTHING, settings.smoothingSpeed)
            .putBoolean(KEY_BEAT_GLOW, settings.beatGlowEnabled)
            .putBoolean(KEY_TOP_GLOW, settings.topGlowEnabled)
            .putBoolean(KEY_BURN_IN, settings.burnInProtection)
            .putBoolean(KEY_POWER_SAVE, settings.performanceMode == PerformanceMode.POWER_SAVE)
            .putString(KEY_PERFORMANCE_MODE, settings.performanceMode.name)
            .putString(KEY_RHYTHM_MODE, settings.rhythmMode.name)
            .putFloat(KEY_RHYTHM_STRENGTH, settings.rhythmStrength)
            .putString(KEY_STAGE_LIGHT_MODE, settings.stageLightMode.name)
            .putFloat(KEY_STAGE_LIGHT_STRENGTH, settings.stageLightStrength)
            .putString(KEY_STAGE_LIGHT_CUSTOM_LAYERS, settings.stageLightCustomLayers)
            .putBoolean(KEY_STAGE_LENS_FLARE_ENABLED, settings.stageLensFlareEnabled)
            .putFloat(KEY_STAGE_LENS_FLARE_STRENGTH, settings.stageLensFlareStrength)
            .putBoolean(KEY_STAGE_SMOKE_JET_ENABLED, settings.stageSmokeJetEnabled)
            .putFloat(KEY_STAGE_SMOKE_JET_STRENGTH, settings.stageSmokeJetStrength)
            .putBoolean(KEY_SHOW_BPM, settings.showBpm)
            .putBoolean(KEY_SHOW_TRACK_INFO, settings.showTrackInfo)
            .putBoolean(KEY_SHOW_COLOR_SLOTS, settings.showColorSlots)
            .putString(KEY_SAVED_COLOR_SLOTS, settings.savedColorSlots)
            .putBoolean(KEY_NIGHT_DIM, settings.nightDimEnabled)
            .putBoolean(KEY_EDGE_AURA, settings.edgeAuraEnabled)
            .putBoolean(KEY_QUICK_TILE, settings.quickTileEnabled)
            .putBoolean(KEY_TOUCH_LOCK, settings.touchLockEnabled)
            .putInt(KEY_AUTO_HIDE_SEC, settings.autoHideDelaySec)
            .putBoolean(KEY_KEEP_SCREEN_ON, settings.keepScreenOn)
            .putBoolean(KEY_UPDATE_STATS, settings.updateStatsEnabled)
            .putString(KEY_COLOR_TONE, settings.colorTone.name)
            .apply()
    }

    companion object {
        private const val PREF_NAME = "music_spectrum_settings"
        private const val KEY_STYLE = "style"
        private const val KEY_THEME = "rgb_theme"
        private const val KEY_UPDATE_STATS = "update_stats_enabled"
        private const val KEY_RGB_FLOW = "rgb_flow_enabled"
        private const val KEY_RGB_SPEED = "rgb_flow_speed"
        private const val KEY_CUSTOM_HUE_START = "custom_hue_start"
        private const val KEY_CUSTOM_HUE_SPAN = "custom_hue_span"
        private const val KEY_SHOW_CLOCK = "show_clock"
        private const val KEY_CLOCK_24H = "clock_24h"
        private const val KEY_CLOCK_RGB_V2 = "clock_follow_rgb_v2"
        private const val KEY_SEED_NEW_DEFAULTS = "seed_defaults_v3"
        private const val KEY_SHOW_REFLECTION = "show_reflection"
        private const val KEY_REFLECTION_STRENGTH = "reflection_strength"
        private const val KEY_SENSITIVITY = "sensitivity"
        private const val KEY_AUTO_GAIN = "auto_gain"
        private const val KEY_SMOOTHING = "smoothing_speed"
        private const val KEY_BEAT_GLOW = "beat_glow"
        private const val KEY_TOP_GLOW = "top_glow_enabled"
        private const val KEY_BURN_IN = "burn_in_protection"
        private const val KEY_POWER_SAVE = "power_save_30fps"
        private const val KEY_PERFORMANCE_MODE = "performance_mode"
        private const val KEY_RHYTHM_MODE = "rhythm_mode"
        private const val KEY_RHYTHM_STRENGTH = "rhythm_strength"
        private const val KEY_STAGE_LIGHT_MODE = "stage_light_mode"
        private const val KEY_STAGE_LIGHT_STRENGTH = "stage_light_strength"
        private const val KEY_STAGE_LIGHT_CUSTOM_LAYERS = "stage_light_custom_layers"
        private const val KEY_STAGE_LENS_FLARE_ENABLED = "stage_lens_flare_enabled"
        private const val KEY_STAGE_LENS_FLARE_STRENGTH = "stage_lens_flare_strength"
        private const val KEY_STAGE_SMOKE_JET_ENABLED = "stage_smoke_jet_enabled"
        private const val KEY_STAGE_SMOKE_JET_STRENGTH = "stage_smoke_jet_strength"
        private const val KEY_SHOW_BPM = "show_bpm"
        private const val KEY_SHOW_TRACK_INFO = "show_track_info"
        private const val KEY_SHOW_COLOR_SLOTS = "show_color_slots"
        private const val KEY_SAVED_COLOR_SLOTS = "saved_color_slots"
        private const val KEY_NIGHT_DIM = "night_dim_enabled"
        private const val KEY_EDGE_AURA = "edge_aura_enabled"
        private const val KEY_QUICK_TILE = "quick_tile_enabled"
        private const val KEY_TOUCH_LOCK = "touch_lock_enabled"
        private const val KEY_AUTO_HIDE_SEC = "auto_hide_delay_sec"
        private const val KEY_KEEP_SCREEN_ON = "keep_screen_on"
        private const val KEY_COLOR_TONE = "color_tone"
    }
}

/**
 * HSV / 主题流光取色工具：零对象分配的色相计算，支持时间流光与各频段自然过渡
 */
object SpectrumColorPalette {
    @Volatile var customHueStart: Float = 190f
    @Volatile var customHueSpan: Float = 120f
    @Volatile var colorTone: ColorTone = ColorTone.STANDARD


    /**
     * 快速 HSV 转 Color（hue: 0~360, sat: 0~1, value: 0~1）
     */
    fun hsvColor(hue: Float, sat: Float, value: Float, alpha: Float = 1f): Color {
        val h = ((hue % 360f) + 360f) % 360f
        val c = value * sat
        val x = c * (1f - abs((h / 60f) % 2f - 1f))
        val m = value - c
        val (r, g, b) = when {
            h < 60f -> Triple(c, x, 0f)
            h < 120f -> Triple(x, c, 0f)
            h < 180f -> Triple(0f, c, x)
            h < 240f -> Triple(0f, x, c)
            h < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        return Color(
            red = (r + m).coerceIn(0f, 1f),
            green = (g + m).coerceIn(0f, 1f),
            blue = (b + m).coerceIn(0f, 1f),
            alpha = alpha.coerceIn(0f, 1f),
        )
    }

    /**
     * 根据主题、频段归一化位置 xNorm(0~1)、能量 heightNorm(0~1) 与流光相位 phase(度) 返回颜色
     */
    fun sampleColor(
        theme: RgbTheme,
        xNorm: Float,
        heightNorm: Float,
        phaseDeg: Float,
        alpha: Float = 1f,
    ): Color {
        val hue = when (theme) {
            RgbTheme.RAINBOW -> (190f + xNorm * 220f + phaseDeg) % 360f
            RgbTheme.NEON_CYBER -> {
                // 洋红(305) ↔ 蓝紫(255) ↔ 电光青(185) 平滑往返
                val wave = ((xNorm * 1.15f + phaseDeg / 360f) % 1f)
                val t = if (wave < 0.5f) wave * 2f else (1f - wave) * 2f
                185f + t * 135f
            }
            RgbTheme.AURORA -> {
                // 翠绿(145) ↔ 青蓝(195) ↔ 紫罗兰(275)
                val wave = ((xNorm * 0.9f + phaseDeg / 360f) % 1f)
                val t = if (wave < 0.5f) wave * 2f else (1f - wave) * 2f
                142f + t * 132f
            }
            RgbTheme.OCEAN_CYAN -> {
                val wave = ((xNorm * 0.7f + phaseDeg / 360f) % 1f)
                val t = if (wave < 0.5f) wave * 2f else (1f - wave) * 2f
                168f + t * 62f
            }
            RgbTheme.SUNSET_FIRE -> {
                val wave = ((xNorm * 0.85f + phaseDeg / 360f) % 1f)
                val t = if (wave < 0.5f) wave * 2f else (1f - wave) * 2f
                345f + t * 55f
            }
            RgbTheme.CUSTOM -> {
                val span = customHueSpan.coerceIn(0f, 360f)
                if (span < 1f) {
                    customHueStart % 360f
                } else {
                    val wave = ((xNorm * 1.0f + phaseDeg / 360f) % 1f)
                    val t = if (wave < 0.5f) wave * 2f else (1f - wave) * 2f
                    (customHueStart + t * span) % 360f
                }
            }
        }
        val baseSat = (0.94f - heightNorm * 0.14f).coerceIn(0.68f, 0.98f)
        val baseVal = (0.78f + heightNorm * 0.22f).coerceIn(0.75f, 1.0f)
        val (sat, value) = when (colorTone) {
            ColorTone.STANDARD -> baseSat to baseVal
            ColorTone.VIVID -> (baseSat * 1.18f).coerceIn(0f, 1.0f) to (baseVal * 1.08f).coerceIn(0f, 1.0f)
            ColorTone.SOFT -> (baseSat * 0.54f).coerceIn(0.22f, 0.72f) to (baseVal * 0.86f).coerceIn(0.55f, 0.92f)
        }
        return hsvColor(hue, sat, value, alpha)
    }

    /**
     * 经典多峰彩虹固定纵向渐变（还原原图：底青蓝→翠绿→柠檬黄→亮橙→尖红）
     */
    fun classicPeakColor(heightNorm: Float, alpha: Float = 1f): Color {
        val raw = when {
            heightNorm < 0.24f -> lerpColor(Color(0xFF00D4FF), Color(0xFF00F0AA), heightNorm / 0.24f, alpha)
            heightNorm < 0.48f -> lerpColor(Color(0xFF00F0AA), Color(0xFF9BFF1A), (heightNorm - 0.24f) / 0.24f, alpha)
            heightNorm < 0.72f -> lerpColor(Color(0xFF9BFF1A), Color(0xFFFFD600), (heightNorm - 0.48f) / 0.24f, alpha)
            heightNorm < 0.88f -> lerpColor(Color(0xFFFFD600), Color(0xFFFF6D00), (heightNorm - 0.72f) / 0.16f, alpha)
            else -> lerpColor(Color(0xFFFF6D00), Color(0xFFFF1E27), (heightNorm - 0.88f) / 0.12f, alpha)
        }
        return when (colorTone) {
            ColorTone.STANDARD -> raw
            ColorTone.VIVID -> {
                val maxC = maxOf(raw.red, raw.green, raw.blue)
                Color(
                    red = (raw.red + (raw.red - maxC * 0.35f) * 0.18f).coerceIn(0f, 1f),
                    green = (raw.green + (raw.green - maxC * 0.35f) * 0.18f).coerceIn(0f, 1f),
                    blue = (raw.blue + (raw.blue - maxC * 0.35f) * 0.18f).coerceIn(0f, 1f),
                    alpha = raw.alpha,
                )
            }
            ColorTone.SOFT -> {
                val luma = (raw.red + raw.green + raw.blue) / 3f
                Color(
                    red = ((raw.red * 0.56f + luma * 0.44f) * 0.88f).coerceIn(0f, 1f),
                    green = ((raw.green * 0.56f + luma * 0.44f) * 0.88f).coerceIn(0f, 1f),
                    blue = ((raw.blue * 0.56f + luma * 0.44f) * 0.88f).coerceIn(0f, 1f),
                    alpha = raw.alpha,
                )
            }
        }
    }

    private fun lerpColor(a: Color, b: Color, t: Float, alpha: Float): Color {
        val k = t.coerceIn(0f, 1f)
        return Color(
            red = a.red + (b.red - a.red) * k,
            green = a.green + (b.green - a.green) * k,
            blue = a.blue + (b.blue - a.blue) * k,
            alpha = alpha.coerceIn(0f, 1f),
        )
    }
}
