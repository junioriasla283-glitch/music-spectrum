package com.music.spectrum

import android.Manifest
import android.app.Activity
import android.net.Uri
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import android.widget.Toast
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import com.music.spectrum.library.LocalMusicSheet
import com.music.spectrum.library.MusicLibrary
import com.music.spectrum.library.MusicTrack
import com.music.spectrum.lyrics.LyricsPanel
import com.music.spectrum.lyrics.LyricsPasteDialog
import com.music.spectrum.lyrics.LyricsStore
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * 音乐频谱显示器主 Activity
 * 保持横屏沉浸式纯黑背景、可配置屏幕常亮，退出自动恢复窗口属性。
 */
class MainActivity : ComponentActivity() {
    private var inPipModeState by mutableStateOf(false)

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPipModeState = isInPictureInPictureMode
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // 锁定横屏（Android 16/17 大屏/可调整窗口策略下使用 try/catch 避免异常）
        try {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } catch (_: Exception) {
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        EdgeControlHelper.applyBrightness(this, 0.50f)
        hideSystemBars()
        setContent {
            MusicSpectrumApp(activity = this, isInPip = inPipModeState)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onDestroy() {
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        super.onDestroy()
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }
}

@Composable
private fun MusicSpectrumApp(activity: Activity, isInPip: Boolean = false) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val isTablet = LocalConfiguration.current.smallestScreenWidthDp >= 600

    val settingsRepo = remember { SettingsRepository(context.applicationContext) }
    var settings by remember { mutableStateOf(settingsRepo.load()) }
    var showSettingsPanel by remember { mutableStateOf(false) }

    // 新手引导：勾选“不再自动弹出”后写标记；设置里可随时手动再看
    val onboardingPrefs = remember {
        context.getSharedPreferences("onboarding", android.content.Context.MODE_PRIVATE)
    }
    var showGuide by remember {
        mutableStateOf(!onboardingPrefs.getBoolean("guide_done_v1", false))
    }

    // 隐私同意状态：未同意时不进行崩溃日志自动补传与启动静默更新检查。
    var consentStatus by remember { mutableStateOf(PrivacyConsent.status(context)) }

    val fatalError by com.music.spectrum.diagnostics.ErrorCenter.fatalError.collectAsState()
    var pendingCrashAt by remember {
        mutableStateOf(
            com.music.spectrum.diagnostics.CrashReporter.getPendingCrashAt(activity.application),
        )
    }
    var showCrashDialog by remember(pendingCrashAt) {
        mutableStateOf(
            pendingCrashAt?.let {
                com.music.spectrum.diagnostics.CrashReporter.shouldShowCrashDialog(activity.application, it)
            } == true,
        )
    }
    LaunchedEffect(pendingCrashAt, consentStatus) {
        val crashAt = pendingCrashAt ?: return@LaunchedEffect
        // 未同意隐私政策时不自动上传；待传崩溃标记保留，同意后 consentStatus 变化会重跑本效果。
        if (consentStatus != PrivacyConsent.STATUS_ACCEPTED) return@LaunchedEffect
        com.music.spectrum.diagnostics.LogUploader.uploadLogsAsync("crash") { success, _ ->
            // 只有上传成功才清除待传标记；没网/失败时保留，下次启动继续补传
            if (success) {
                com.music.spectrum.diagnostics.CrashReporter.clearPendingCrash(activity.application)
            }
        }
    }

    // 应用内更新：仅在同意隐私政策后静默查一次（有新版只在“设置-检查更新”上提示，不弹窗打断）
    LaunchedEffect(consentStatus) {
        if (consentStatus == PrivacyConsent.STATUS_ACCEPTED) {
            com.music.spectrum.update.AppUpdater.check(context, manual = false)
        }
    }
    com.music.spectrum.update.UpdateDialogHost()

    // 首次启动隐私门：未选择过时覆盖在最上层；“暂不同意”也可进入应用使用本地功能。
    var showStartConsent by remember {
        mutableStateOf(consentStatus == PrivacyConsent.STATUS_UNKNOWN)
    }
    var consentDoc by remember { mutableStateOf<InfoPage?>(null) }
    if (showStartConsent) {
        val doc = consentDoc
        if (doc == null) {
            PrivacyConsentDialog(
                onAccept = {
                    PrivacyConsent.accept(context)
                    com.music.spectrum.diagnostics.UpdateStats.reportIfNeeded(context)
                    consentStatus = PrivacyConsent.STATUS_ACCEPTED
                    showStartConsent = false
                },
                onDecline = {
                    PrivacyConsent.decline(context)
                    consentStatus = PrivacyConsent.STATUS_DECLINED
                    showStartConsent = false
                },
                onShowDoc = { consentDoc = it },
            )
        } else {
            InfoDialogHost(page = doc, onClose = { consentDoc = null })
        }
    }

    val audioController = remember { SpectrumAudioController(context.applicationContext) }
    val spectrumFrame by audioController.frameFlow.collectAsState()

    // 同步自定义 RGB 色相与渐变跨度到全局调色板
    LaunchedEffect(settings.customHueStart, settings.customHueSpan) {
        SpectrumColorPalette.customHueStart = settings.customHueStart
        SpectrumColorPalette.customHueSpan = settings.customHueSpan
    }

    // 同步敏感度与自动增益到音频引擎
    LaunchedEffect(settings.sensitivity, settings.autoGainEnabled) {
        audioController.sensitivity = settings.sensitivity
        audioController.autoGainEnabled = settings.autoGainEnabled
    }

    // 同步下拉快捷磁贴开关状态
    LaunchedEffect(settings.quickTileEnabled) {
        FeatureExtras.setQuickTileEnabled(context, settings.quickTileEnabled)
    }

    // 应用性能三档对应的屏幕刷新率策略（效果全开优选高刷）
    LaunchedEffect(settings.performanceMode) {
        FeatureExtras.applyRefreshRate(activity, settings.performanceMode)
    }

    // 保持屏幕常亮开关
    LaunchedEffect(settings.keepScreenOn) {
        if (settings.keepScreenOn) {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    fun updateSettings(next: SpectrumSettings) {
        SpectrumColorPalette.customHueStart = next.customHueStart
        SpectrumColorPalette.customHueSpan = next.customHueSpan
        settings = next
        settingsRepo.save(next)
    }

    var activeMode by remember {
        mutableStateOf(if (SystemAudioBridge.isRunning) AudioSourceMode.SYSTEM_AUDIO else AudioSourceMode.IDLE)
    }
    var isPaused by remember { mutableStateOf(false) }
    var uiVisible by remember { mutableStateOf(true) }
    var interactionNonce by remember { mutableLongStateOf(0L) }
    val uiScope = rememberCoroutineScope()
    var isHostResumed by remember { mutableStateOf(true) }
    var modeBadgeVisible by remember { mutableStateOf(false) }
    var modeBadgeText by remember { mutableStateOf("") }
    var modeBadgeDir by remember { mutableIntStateOf(1) } // 1=向左滑切下一个, -1=向右滑切上一个
    var modeBadgeNonce by remember { mutableLongStateOf(0L) }
    var pendingAction by remember { mutableIntStateOf(0) } // 1=MIC, 2=LOCAL, 3=SYSTEM_AUDIO
    var projectionRequestInFlight by remember { mutableStateOf(false) }
    var lastSystemAudioClickMs by remember { mutableLongStateOf(0L) }
    var lastTrackSwitchMs by remember { mutableLongStateOf(0L) }
    var lastActiveSignalMs by remember { mutableLongStateOf(SystemClock.uptimeMillis()) }
    var idleDimActive by remember { mutableStateOf(false) }
    var currentBpm by remember { mutableIntStateOf(0) }
    var sleepEndMs by remember { mutableLongStateOf(0L) }
    var sleepRemainingMin by remember { mutableIntStateOf(0) }
    var currentTrackText by remember { mutableStateOf("") }
    var nightDimActive by remember { mutableStateOf(false) }
    // 左右滑动切换频谱时的跟手位移与过渡动画
    val styleSlideOffset = remember { Animatable(0f) }
    var dragPreviewOffset by remember { mutableFloatStateOf(0f) }
    val styleTransitionAlpha = remember { Animatable(1f) }
    val styleTransitionScale = remember { Animatable(1f) }

    // 边缘手势 HUD 状态（亮度/音量）
    var hudVisible by remember { mutableStateOf(false) }
    var hudLabel by remember { mutableStateOf("亮度") }
    var hudProgress by remember { mutableFloatStateOf(0.5f) }
    var hudNonce by remember { mutableLongStateOf(0L) }

    // 时钟文本
    val timeFormatter = remember(settings.clock24Hour) {
        SimpleDateFormat(if (settings.clock24Hour) "HH:mm:ss" else "hh:mm:ss", Locale.getDefault())
    }
    var currentTimeText by remember { mutableStateOf(timeFormatter.format(Date())) }

    // 动画状态数组（复用，零每帧分配）
    val displayBands = remember { FloatArray(SpectrumConfig.BAND_COUNT) }
    val peakCaps = remember { FloatArray(SpectrumConfig.BAND_COUNT) }
    var animTimeSec by remember { mutableFloatStateOf(0f) }
    var lightTimeSec by remember { mutableFloatStateOf(0f) }
    var stageEnergy by remember { mutableFloatStateOf(0f) }
    var beatFlash by remember { mutableFloatStateOf(0f) }
    var rgbPhaseDeg by remember { mutableFloatStateOf(0f) }
    var bassPulse by remember { mutableFloatStateOf(0f) }
    var frameTick by remember { mutableLongStateOf(0L) }
    var driftOffset by remember { mutableStateOf(Offset.Zero) }
    var uiDriftOffset by remember { mutableStateOf(Offset.Zero) }

    val isPlaying = activeMode != AudioSourceMode.IDLE && !isPaused
    val latestSpectrumFrame by rememberUpdatedState(spectrumFrame)
    val latestIsPlaying by rememberUpdatedState(isPlaying)
    val latestActiveMode by rememberUpdatedState(activeMode)
    val latestUiVisible by rememberUpdatedState(uiVisible)
    val latestStyle by rememberUpdatedState(settings.style)
    var pendingSingleTapJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var lastTapMs by remember { mutableLongStateOf(0L) }
    var lastTapPos by remember { mutableStateOf(Offset.Zero) }
    val latestPerformanceMode by rememberUpdatedState(settings.performanceMode)
    val latestRhythmMode by rememberUpdatedState(settings.rhythmMode)
    val latestRhythmStrength by rememberUpdatedState(settings.rhythmStrength)
    val gesturesDisabled = showSettingsPanel || isInPip || settings.touchLockEnabled
    val latestSmoothing by rememberUpdatedState(settings.smoothingSpeed)
    val latestRgbFlow by rememberUpdatedState(settings.rgbFlowEnabled)
    val latestRgbSpeed by rememberUpdatedState(settings.rgbFlowSpeed)
    val latestBurnIn by rememberUpdatedState(settings.burnInProtection)
    val latestShowSettingsPanel by rememberUpdatedState(showSettingsPanel)

    // 取消淡隐：顶部/底部元素隐藏时先轻轻往上抬一下，再瞬间飞出/掉落至屏幕外侧；点击唤醒时从屏幕外侧飘回
    val topChromeOffsetDp = remember { Animatable(0f) }
    val bottomChromeOffsetDp = remember { Animatable(0f) }
    LaunchedEffect(uiVisible) {
        if (uiVisible) {
            launch {
                topChromeOffsetDp.animateTo(
                    targetValue = 0f,
                    animationSpec = spring(
                        dampingRatio = 0.72f,
                        stiffness = Spring.StiffnessLow,
                    ),
                )
            }
            launch {
                bottomChromeOffsetDp.animateTo(
                    targetValue = 0f,
                    animationSpec = spring(
                        dampingRatio = 0.74f,
                        stiffness = Spring.StiffnessLow,
                    ),
                )
            }
        } else {
            launch {
                topChromeOffsetDp.animateTo(
                    targetValue = -10f,
                    animationSpec = tween(durationMillis = 130, easing = FastOutSlowInEasing),
                )
                topChromeOffsetDp.animateTo(
                    targetValue = -120f,
                    animationSpec = tween(durationMillis = 200, easing = FastOutLinearInEasing),
                )
            }
            launch {
                bottomChromeOffsetDp.animateTo(
                    targetValue = -20f,
                    animationSpec = tween(durationMillis = 140, easing = FastOutSlowInEasing),
                )
                bottomChromeOffsetDp.animateTo(
                    targetValue = 155f,
                    animationSpec = tween(durationMillis = 220, easing = FastOutLinearInEasing),
                )
            }
        }
    }
    val screenDimAlpha by animateFloatAsState(
        targetValue = when {
            nightDimActive && settings.nightDimEnabled -> 0.42f
            idleDimActive && settings.burnInProtection -> 0.72f
            else -> 1f
        },
        animationSpec = tween(durationMillis = 1200),
        label = "OledIdleDim",
    )

    fun wakeUiAndResetTimer() {
        pendingSingleTapJob?.cancel()
        pendingSingleTapJob = null
        lastTapMs = 0L
        uiVisible = true
        idleDimActive = false
        lastActiveSignalMs = SystemClock.uptimeMillis()
        interactionNonce += 1L
    }

    fun showNotice(text: String, direction: Int = 0) {
        hudVisible = false
        modeBadgeText = text
        modeBadgeDir = direction
        modeBadgeVisible = true
        modeBadgeNonce += 1L
    }

    fun switchStyle(nextStyle: SpectrumStyle, direction: Int = 1) {
        updateSettings(settings.copy(style = nextStyle))
        showNotice(nextStyle.displayName, direction = direction)
        wakeUiAndResetTimer()
        uiScope.launch {
            styleTransitionAlpha.snapTo(0.28f)
            styleTransitionScale.snapTo(0.96f)
            styleSlideOffset.snapTo(direction * 76f)
            launch {
                styleSlideOffset.animateTo(
                    targetValue = 0f,
                    animationSpec = spring(
                        dampingRatio = 0.82f,
                        stiffness = Spring.StiffnessMediumLow,
                    ),
                )
            }
            launch {
                styleTransitionAlpha.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
                )
            }
            launch {
                styleTransitionScale.animateTo(
                    targetValue = 1f,
                    animationSpec = spring(
                        dampingRatio = 0.84f,
                        stiffness = Spring.StiffnessMediumLow,
                    ),
                )
            }
        }
    }

    fun showHud(label: String, value: Float) {
        modeBadgeVisible = false
        hudLabel = label
        hudProgress = value.coerceIn(0f, 1f)
        hudVisible = true
        hudNonce += 1L
    }

    // 全部 ActivityResultLauncher 必须先声明，再供下方局部函数调用（避免 Kotlin 前向引用错误）
    val audioPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {
                // 部分提供者不支持持久化授权，仍可当前会话正常播放
            }
            audioController.startLocalAudio(uri) { msg ->
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            }
            activeMode = AudioSourceMode.LOCAL_MUSIC
            isPaused = false
            wakeUiAndResetTimer()
        }
    }

    // ---------- 本地音乐库 ----------
    var showMusicSheet by remember { mutableStateOf(false) }
    var currentLibraryTrack by remember { mutableStateOf<MusicTrack?>(null) }
    var lyricLines by remember { mutableStateOf<List<LyricsStore.Line>>(emptyList()) }
    var lyricStatus by remember { mutableStateOf<String?>(null) }
    var showLyrics by remember { mutableStateOf(false) }
    var showLyricPaste by remember { mutableStateOf(false) }
    var lyricPositionMs by remember { mutableStateOf(0L) }
    // 系统音频模式：跟着外部播放器的进度走，供左右滑拖进度用
    var extPosMs by remember { mutableStateOf(0L) }
    var extDurMs by remember { mutableStateOf(0L) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { MusicLibrary.load(context) }
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            MusicLibrary.addFolder(context, uri)
            showNotice("正在扫描这个文件夹，稍等…")
        }
    }

    val multiMusicLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            uris.forEach { uri ->
                runCatching {
                    context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
            MusicLibrary.addFiles(context, uris)
            showNotice("正在读取 ${uris.size} 个文件…")
        }
    }

    val lrcPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        val track = currentLibraryTrack
        if (uri != null && track != null) {
            uiScope.launch {
                val text = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)
                            ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                    }.getOrNull()
                }
                if (text.isNullOrBlank()) {
                    showNotice("这个文件读不出内容")
                } else {
                    LyricsStore.save(context, track, text)
                    lyricLines = LyricsStore.parse(text)
                    lyricStatus = "已导入歌词"
                }
            }
        }
    }

    val audioLibraryPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            MusicLibrary.scanSystemLibrary(context)
        } else {
            showNotice("没有音频读取权限，只能扫你手动添加的文件夹")
        }
    }

    fun playLibraryTrack(track: MusicTrack, resumeFromMs: Long = -1L) {
        val startAt = when {
            resumeFromMs >= 0L -> resumeFromMs
            // 同一首歌之前被系统音频“挤掉”过，接着上次的位置放
            activeMode != AudioSourceMode.LOCAL_MUSIC &&
                audioController.suspendedLocalUri()?.toString() == track.uri ->
                audioController.suspendedLocalPositionMs()
            else -> 0L
        }
        currentLibraryTrack = track
        audioController.startLocalAudio(Uri.parse(track.uri), startAt) { msg ->
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
        }
        activeMode = AudioSourceMode.LOCAL_MUSIC
        isPaused = false
        wakeUiAndResetTimer()
        showMusicSheet = false
        lyricLines = emptyList()
        lyricStatus = "正在找歌词…"
        uiScope.launch {
            val result = withContext(Dispatchers.IO) {
                val cached = LyricsStore.loadCached(context, track)
                if (cached != null) {
                    cached to "本地缓存歌词"
                } else {
                    val side = LyricsStore.loadSidecar(context, track.lrcUri)
                    if (side != null) {
                        // 同目录 .lrc 顺手存一份进缓存，下次开这首歌直接有
                        runCatching {
                            track.lrcUri?.let { lrc ->
                                context.contentResolver.openInputStream(Uri.parse(lrc))
                                    ?.bufferedReader(Charsets.UTF_8)?.use { r ->
                                        LyricsStore.save(context, track, r.readText())
                                    }
                            }
                        }
                        side to "同目录 .lrc"
                    } else {
                        null to "暂无歌词，可点“联网配词”"
                    }
                }
            }
            lyricLines = result.first ?: emptyList()
            lyricStatus = result.second
        }
    }

    fun switchLocalTrack(next: Boolean) {
        val list = MusicLibrary.tracks
        if (list.isEmpty()) {
            showNotice("列表里还没有歌，先点「本地音乐」加歌")
            return
        }
        val curIndex = list.indexOfFirst { it.uri == currentLibraryTrack?.uri }
        if (curIndex < 0) {
            playLibraryTrack(list.first())
            showNotice("开始播放：${list.first().title}")
            return
        }
        if (list.size == 1) {
            showNotice("列表里只有这一首")
            return
        }
        val step = if (next) 1 else -1
        val target = ((curIndex + step) % list.size + list.size) % list.size
        val track = list[target]
        playLibraryTrack(track)
        showNotice(if (next) "下一首：${track.title}" else "上一首：${track.title}")
    }

    var launchSystemAudioConsentRef by remember { mutableStateOf<(() -> Unit)?>(null) }

    val exportPresetLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            val snapshot = settings
            uiScope.launch {
                val msg = withContext(Dispatchers.IO) {
                    try {
                        val payload = FeatureExtras.exportSettingsJson(snapshot).toByteArray(Charsets.UTF_8)
                        val stream = context.contentResolver.openOutputStream(uri)
                        if (stream != null) {
                            stream.use { out -> out.write(payload) }
                            "已导出预设配置"
                        } else {
                            "导出失败：无法写入目标文件"
                        }
                    } catch (e: Exception) {
                        "导出失败：${e.message}"
                    }
                }
                showNotice(msg)
            }
        }
    }

    val importPresetLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            val baseSettings = settings
            uiScope.launch {
                val result = withContext(Dispatchers.IO) {
                    try {
                        val raw = context.contentResolver.openInputStream(uri)
                            ?.bufferedReader(Charsets.UTF_8)
                            ?.use { it.readText() }
                        val imported = raw?.let { FeatureExtras.importSettingsJson(it, baseSettings) }
                        if (imported != null) imported to "已导入预设配置" else null to "预设文件格式无效"
                    } catch (e: Exception) {
                        null to "导入失败：${e.message}"
                    }
                }
                result.first?.let { updateSettings(it) }
                showNotice(result.second)
            }
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { _ ->
        // 通知权限拒绝不阻断系统音频授权，直接进入系统默认整个屏幕授权
        launchSystemAudioConsentRef?.invoke()
    }

    val mediaProjectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        projectionRequestInFlight = false
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            // 切到系统音频：本地歌先暂停挂起，进度留着，随时能接着放
            if (activeMode == AudioSourceMode.LOCAL_MUSIC) audioController.suspendLocal()
            audioController.startSystemAudio()
            activeMode = AudioSourceMode.SYSTEM_AUDIO
            isPaused = false
            wakeUiAndResetTimer()
            try {
                ContextCompat.startForegroundService(
                    context,
                    SystemAudioCaptureService.createStartIntent(context, result.resultCode, data),
                )
            } catch (e: Exception) {
                audioController.stopAll(stopSystemService = true)
                activeMode = AudioSourceMode.IDLE
                Toast.makeText(context, "启动系统音频服务失败：${e.message}", Toast.LENGTH_LONG).show()
            }
        } else {
            Toast.makeText(context, "已取消系统音频捕获授权", Toast.LENGTH_SHORT).show()
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        when (pendingAction) {
            1 -> {
                if (granted) {
                    audioController.startMicrophone { msg ->
                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                    }
                    activeMode = AudioSourceMode.MICROPHONE
                    isPaused = false
                    wakeUiAndResetTimer()
                } else {
                    Toast.makeText(context, "需要麦克风权限才能实时采集环境音频", Toast.LENGTH_SHORT).show()
                }
            }
            2 -> {
                if (!granted) {
                    Toast.makeText(context, "未授予录音权限，部分机型本地音乐频谱可能无法显示", Toast.LENGTH_SHORT).show()
                }
                showMusicSheet = true
            }
            3 -> {
                if (granted) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        val hasNotif = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
                        if (!hasNotif) {
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            launchSystemAudioConsentRef?.invoke()
                        }
                    } else {
                        launchSystemAudioConsentRef?.invoke()
                    }
                } else {
                    Toast.makeText(context, "需要录音权限才能启用系统音频捕获", Toast.LENGTH_SHORT).show()
                }
            }
        }
        pendingAction = 0
    }

    fun launchSystemAudioConsent() {
        if (projectionRequestInFlight) return
        val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        if (mgr == null) {
            showNotice("当前设备不支持系统音频捕获")
            return
        }
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // Android 14+ 默认选择整个屏幕，尽量一步完成授权
            mgr.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            mgr.createScreenCaptureIntent()
        }
        projectionRequestInFlight = true
        try {
            mediaProjectionLauncher.launch(intent)
        } catch (e: Exception) {
            projectionRequestInFlight = false
            showNotice("无法打开系统音频授权：${e.message}")
        }
    }
    launchSystemAudioConsentRef = { launchSystemAudioConsent() }

    fun requestSystemAudio() {
        wakeUiAndResetTimer()
        val now = SystemClock.uptimeMillis()
        if (now - lastSystemAudioClickMs < 700L) return
        lastSystemAudioClickMs = now
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            showNotice("系统音频捕获需要 Android 10+")
            return
        }
        // 会话仍存活直接复用，不重复弹窗
        if (SystemAudioBridge.isRunning) {
            if (activeMode == AudioSourceMode.LOCAL_MUSIC) audioController.suspendLocal()
            audioController.startSystemAudio()
            activeMode = AudioSourceMode.SYSTEM_AUDIO
            isPaused = false
            showNotice("已复用系统音频会话")
            return
        }
        val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (!hasMic) {
            pendingAction = 3
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val hasNotif = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            if (!hasNotif) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        launchSystemAudioConsent()
    }

    fun requestMicrophone() {
        wakeUiAndResetTimer()
        val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (hasMic) {
            audioController.startMicrophone { msg -> Toast.makeText(context, msg, Toast.LENGTH_LONG).show() }
            activeMode = AudioSourceMode.MICROPHONE
            isPaused = false
        } else {
            pendingAction = 1
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    fun requestLocalMusic() {
        wakeUiAndResetTimer()
        val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (!hasMic) {
            pendingAction = 2
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        } else {
            showMusicSheet = true
        }
    }

    // 本地音乐列表：扫描结果 + 精确搜索 + 顶部常驻“添加新的音乐”
    LocalMusicSheet(
        visible = showMusicSheet,
        playingUri = currentLibraryTrack?.uri,
        onPickFolder = { folderPickerLauncher.launch(null) },
        onPickFiles = { multiMusicLauncher.launch(arrayOf("audio/*")) },
        onScanLibrary = {
            if (MusicLibrary.hasAudioPermission(context)) {
                MusicLibrary.scanSystemLibrary(context)
            } else {
                audioLibraryPermissionLauncher.launch(MusicLibrary.audioPermissionName())
            }
        },
        onPlay = { playLibraryTrack(it) },
        onRemove = { track ->
            MusicLibrary.removeTrack(context, track.uri)
            showNotice("已从列表移除：${track.title}（手机里的文件没删）")
        },
        onDismiss = { showMusicSheet = false },
        onRestoreFiltered = { item -> MusicLibrary.restore(context, item) },
        onRestoreAllFiltered = { MusicLibrary.restoreAll(context) },
        onRelaxFilterRescan = {
            MusicLibrary.setMinDurationSec(context, 60)
            if (MusicLibrary.hasAudioPermission(context)) {
                MusicLibrary.scanSystemLibrary(context)
            } else {
                audioLibraryPermissionLauncher.launch(MusicLibrary.audioPermissionName())
            }
            showNotice("已放宽到 60 秒，正在重扫")
        },
    )

    LyricsPasteDialog(
        visible = showLyricPaste,
        onConfirm = { text ->
            val track = currentLibraryTrack
            if (track != null && text.isNotBlank()) {
                LyricsStore.save(context, track, text)
                lyricLines = LyricsStore.parse(text)
                lyricStatus = "已粘贴歌词"
            }
            showLyricPaste = false
        },
        onDismiss = { showLyricPaste = false },
    )

    // 系统音频进度快照（每秒一次，够拖动时算基准）
    LaunchedEffect(activeMode) {
        while (activeMode == AudioSourceMode.SYSTEM_AUDIO) {
            val info = withContext(Dispatchers.IO) { ExternalMediaController.getPlayback(context) }
            if (info != null) {
                extPosMs = info.positionMs
                extDurMs = info.durationMs
            }
            delay(1000)
        }
    }

    // 歌词跟随播放进度（只在歌词层打开时轮询，省电）
    LaunchedEffect(showLyrics, currentLibraryTrack) {
        while (showLyrics && currentLibraryTrack != null) {
            lyricPositionMs = audioController.localPositionMs()
            delay(200)
        }
    }

    // 绑定系统音频桥接与生命周期
    DisposableEffect(lifecycleOwner, audioController) {
        SystemAudioBridge.onStateChanged = { running ->
            if (!running && activeMode == AudioSourceMode.SYSTEM_AUDIO) {
                activeMode = AudioSourceMode.IDLE
                isPaused = false
                wakeUiAndResetTimer()
            }
        }
        SystemAudioBridge.onProjectionStopped = {
            if (activeMode == AudioSourceMode.SYSTEM_AUDIO) {
                activeMode = AudioSourceMode.IDLE
                isPaused = false
                wakeUiAndResetTimer()
            }
            Toast.makeText(context, "系统音频授权已停止，请重新点击「系统音频」授权", Toast.LENGTH_LONG).show()
        }
        SystemAudioBridge.onSilentAudioDetected = {
            showNotice("当前无可用系统音频")
        }
        SystemAudioBridge.onError = { msg ->
            if (activeMode == AudioSourceMode.SYSTEM_AUDIO) {
                activeMode = AudioSourceMode.IDLE
                isPaused = false
                wakeUiAndResetTimer()
            }
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
        }

        // 若重启 Activity 时系统音频前台服务仍存活，立即挂接复用
        if (SystemAudioBridge.isRunning) {
            audioController.startSystemAudio()
            activeMode = AudioSourceMode.SYSTEM_AUDIO
            isPaused = false
        }

        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    isHostResumed = false
                    audioController.onHostPause()
                }
                Lifecycle.Event.ON_RESUME -> {
                    isHostResumed = true
                    lastActiveSignalMs = SystemClock.uptimeMillis()
                    idleDimActive = false
                    audioController.onHostResume()
                    // 跨天回到前台补查一次：每天第一次打开（或第二天回到前台）提醒有新版本
                    if (PrivacyConsent.status(context) == PrivacyConsent.STATUS_ACCEPTED) {
                        com.music.spectrum.update.AppUpdater.checkIfNewDay(context)
                        // 重大版本挂后台久了自己再提醒一次（隔 6 小时）
                        com.music.spectrum.update.AppUpdater.remindMajorOnResume(context)
                    }
                    if (SystemAudioBridge.isRunning && activeMode != AudioSourceMode.LOCAL_MUSIC && activeMode != AudioSourceMode.MICROPHONE) {
                        if (activeMode != AudioSourceMode.SYSTEM_AUDIO) {
                            audioController.startSystemAudio()
                            activeMode = AudioSourceMode.SYSTEM_AUDIO
                        }
                        isPaused = false
                    }
                }
                else -> Unit
            }
        }
        val backCallback = object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (showSettingsPanel) {
                    showSettingsPanel = false
                    wakeUiAndResetTimer()
                } else if (SystemAudioBridge.isRunning && activeMode == AudioSourceMode.SYSTEM_AUDIO) {
                    // 系统音频运行中按返回键仅退到后台，避免销毁任务导致需要重新授权
                    activity.moveTaskToBack(true)
                } else {
                    isEnabled = false
                    (activity as? ComponentActivity)?.onBackPressedDispatcher?.onBackPressed()
                }
            }
        }
        (activity as? ComponentActivity)?.onBackPressedDispatcher?.addCallback(lifecycleOwner, backCallback)
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            backCallback.remove()
            lifecycleOwner.lifecycle.removeObserver(observer)
            SystemAudioBridge.onStateChanged = null
            SystemAudioBridge.onProjectionStopped = null
            SystemAudioBridge.onSilentAudioDetected = null
            SystemAudioBridge.onError = null
            // 不销毁仍在运行的系统音频前台服务，以便再次打开时免弹窗复用
            audioController.release(stopSystemService = false)
        }
    }

    // 单一协程统一管理 UI 自动隐藏
    LaunchedEffect(isPlaying, showSettingsPanel, settings.autoHideDelaySec, interactionNonce) {
        if (showSettingsPanel) {
            uiVisible = true
            return@LaunchedEffect
        }
        if (isPlaying) {
            delay(settings.autoHideDelaySec * 1000L)
            uiVisible = false
        } else {
            uiVisible = true
        }
    }

    // 模式切换提示短暂显示
    LaunchedEffect(modeBadgeNonce) {
        if (modeBadgeNonce > 0L) {
            // 短提示 1.2 秒；长提示按字数延长，最多 4.5 秒，保证读完
            val extra = ((modeBadgeText.length - 12).coerceAtLeast(0) * 90L).coerceAtMost(3300L)
            delay(1200L + extra)
            modeBadgeVisible = false
        }
    }

    // 亮度/音量 HUD 指示器自动淡出
    LaunchedEffect(hudNonce) {
        if (hudNonce > 0L) {
            delay(1100L)
            hudVisible = false
        }
    }

    // 睡眠定时倒计时
    LaunchedEffect(sleepEndMs) {
        if (sleepEndMs <= 0L) {
            sleepRemainingMin = 0
            return@LaunchedEffect
        }
        while (isActive) {
            val leftMs = sleepEndMs - SystemClock.uptimeMillis()
            if (leftMs <= 0L) {
                sleepEndMs = 0L
                sleepRemainingMin = 0
                if (activeMode == AudioSourceMode.SYSTEM_AUDIO) {
                    ExternalMediaController.togglePlayPause(context)
                } else if (activeMode != AudioSourceMode.IDLE && !isPaused) {
                    isPaused = audioController.togglePause()
                }
                showNotice("睡眠定时已到")
                activity.moveTaskToBack(true)
                break
            }
            sleepRemainingMin = ((leftMs + 59_999L) / 60_000L).toInt()
            delay(15_000L)
        }
    }

    // 轮询外部音乐歌名与歌手（仅在开启开关且有权限且处于前台时低频读取）
    LaunchedEffect(isHostResumed, settings.showTrackInfo, activeMode) {
        if (!isHostResumed || !settings.showTrackInfo) {
            currentTrackText = ""
            return@LaunchedEffect
        }
        while (isActive) {
            val info = withContext(Dispatchers.IO) {
                ExternalMediaController.getCurrentTrackInfo(context)
            }
            currentTrackText = if (info != null) {
                val (t, a) = info
                when {
                    t.isNotEmpty() && a.isNotEmpty() -> "$t · $a"
                    t.isNotEmpty() -> t
                    else -> a
                }
            } else {
                ""
            }
            delay(1800L)
        }
    }

    // 时钟对齐整秒刷新（减少无效唤醒，后台暂停刷新）
    LaunchedEffect(timeFormatter, isHostResumed) {
        if (!isHostResumed) return@LaunchedEffect
        while (isActive) {
            currentTimeText = timeFormatter.format(Date())
            val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
            nightDimActive = hour in 0..6
            val msToNextSecond = (1000L - (System.currentTimeMillis() % 1000L)).coerceIn(80L, 1000L)
            delay(msToNextSecond)
        }
    }

    // 进入画中画小窗时，系统会先按 onPause 把宿主标记为暂停；但小窗仍然可见，
    // 频谱必须继续跳动、音频继续采集。这里在 PiP 生效后把运行状态拉回前台。
    LaunchedEffect(isInPip) {
        if (isInPip) {
            isHostResumed = true
            lastActiveSignalMs = SystemClock.uptimeMillis()
            idleDimActive = false
            runCatching { audioController.onHostResume() }
        }
    }

    // 帧同步主动画循环（withFrameNanos）：
    // - 后台/息屏暂停重绘，省电零空转
    // - 省电模式 30fps / 静音或暂停自动降帧（省电 6fps、标准 12fps），有声音立即恢复
    // - 双频超慢速 OLED 防烧屏漂移（约 90~120s 周期，±6px/±4.5px），UI 层位移按 0.25px 阈值节流更新
    LaunchedEffect(isHostResumed) {
        if (!isHostResumed) return@LaunchedEffect
        var lastFrameNs = 0L
        var lastRenderNs = 0L
        var silentSinceMs = 0L
        var lastBeatMs = 0L
        var prevBass = 0f
        var smoothBpm = 0f
        var lastWasDeepIdle = false

        while (isActive) {
            if (lastWasDeepIdle && latestSpectrumFrame.isSilent) {
                val perfNow = latestPerformanceMode
                delay(if (perfNow == PerformanceMode.POWER_SAVE) 40L else 20L)
            }
            withFrameNanos { nowNs ->
                if (lastFrameNs == 0L) {
                    lastFrameNs = nowNs
                    lastRenderNs = nowNs
                }
                val targetBands = latestSpectrumFrame.bands
                var maxEnergy = latestSpectrumFrame.bassEnergy
                for (i in 0 until SpectrumConfig.BAND_COUNT) {
                    val v = if (i < targetBands.size) targetBands[i] else 0f
                    if (v > maxEnergy) maxEnergy = v
                    if (displayBands[i] > maxEnergy) maxEnergy = displayBands[i]
                }

                val nowMs = SystemClock.uptimeMillis()
                val isSignalActive = latestIsPlaying && maxEnergy > 0.015f
                if (isSignalActive) {
                    silentSinceMs = 0L
                    lastActiveSignalMs = nowMs
                    if (idleDimActive) idleDimActive = false
                } else {
                    if (silentSinceMs == 0L) silentSinceMs = nowMs
                    if (latestBurnIn && !idleDimActive && nowMs - lastActiveSignalMs > 90_000L) {
                        idleDimActive = true
                    }
                }

                val isDeepIdle = !isSignalActive && (silentSinceMs > 0L && nowMs - silentSinceMs > 1200L)
                val wakingFromIdle = isSignalActive && lastWasDeepIdle
                lastWasDeepIdle = isDeepIdle
                val perf = latestPerformanceMode
                val settingsOpen = latestShowSettingsPanel
                val minIntervalNs = when {
                    perf == PerformanceMode.POWER_SAVE && isDeepIdle -> 1_000_000_000L // 省电静音/暂停：近似停绘(1fps)
                    settingsOpen && perf == PerformanceMode.FULL -> 16_000_000L        // 设置打开(全开)：局部毛玻璃限 60fps 防发热
                    settingsOpen -> 33_000_000L                                        // 设置打开(标准/省电)：局部毛玻璃限 30fps 省电丝滑
                    perf == PerformanceMode.POWER_SAVE -> 33_000_000L                  // 省电活跃：~30fps
                    perf == PerformanceMode.FULL && isDeepIdle -> 50_000_000L          // 全开静音：~20fps
                    perf == PerformanceMode.FULL -> 7_500_000L                         // 全开活跃：支持 90/120Hz 高刷
                    isDeepIdle -> 83_000_000L                                          // 标准静音：~12fps
                    else -> 15_000_000L                                                // 标准活跃：~60fps
                }
                if (!wakingFromIdle && nowNs - lastRenderNs < minIntervalNs) return@withFrameNanos

                val dt = ((nowNs - lastFrameNs) / 1_000_000_000f).coerceIn(0.004f, 0.08f)
                lastFrameNs = nowNs
                lastRenderNs = nowNs

                animTimeSec += dt
                // “动，全动，停，世界静止”统一生命感包络
                val targetStageEnergy = if (isSignalActive) 1f else 0f
                stageEnergy = if (targetStageEnergy > stageEnergy) {
                    (stageEnergy + dt * 2.2f).coerceAtMost(1f)
                } else {
                    (stageEnergy - dt * 0.42f).coerceAtLeast(0f)
                }
                if (stageEnergy > 0.01f) {
                    lightTimeSec += dt * stageEnergy * (0.85f + bassPulse * 1.45f)
                }
                if (latestRgbFlow && !isDeepIdle) {
                    rgbPhaseDeg = (rgbPhaseDeg + dt * 42f * latestRgbSpeed) % 360f
                }

                // 双频慢速 OLED 防烧屏漂移（无抖动、降低固定像素驻留）
                val nextDrift = if (latestBurnIn) {
                    Offset(
                        x = sin(animTimeSec * 0.068f) * 4.2f + sin(animTimeSec * 0.023f) * 1.8f,
                        y = cos(animTimeSec * 0.053f) * 3.1f + cos(animTimeSec * 0.019f) * 1.4f,
                    )
                } else {
                    Offset.Zero
                }
                driftOffset = nextDrift
                if (abs(nextDrift.x - uiDriftOffset.x) >= 0.25f || abs(nextDrift.y - uiDriftOffset.y) >= 0.25f) {
                    uiDriftOffset = nextDrift
                }

                // 低音瞬态检测（“动次打次”卡点冲击核心）
                val targetBass = latestSpectrumFrame.bassEnergy
                val bassDelta = (targetBass - prevBass).coerceAtLeast(0f)
                if (isSignalActive && bassDelta > 0.10f && targetBass > 0.25f) {
                    beatFlash = (0.62f + bassDelta * 1.4f).coerceIn(0.62f, 1f)
                } else {
                    beatFlash = max(0f, beatFlash - dt * 4.2f)
                }
                val kickBoost = if (isSignalActive && bassDelta > 0.08f) {
                    (bassDelta * 0.72f).coerceIn(0f, 0.34f)
                } else 0f

                val smoothing = latestSmoothing
                // 本地播放自己有独立的一套 Attack / Release：取帧已经和播放头对齐，
                // 这里再快一档，军鼓、镲片、切分音才会"立刻就起"而不是慢慢爬坡。
                val isLocalNow = latestActiveMode == AudioSourceMode.LOCAL_MUSIC
                // 按 dt 做指数归一化：60Hz / 90Hz / 120Hz 下起落手感完全一致丝滑
                val attackRate = if (isLocalNow) 46f + smoothing * 30f else 18f + smoothing * 34f
                val attack = (1f - kotlin.math.exp(-dt * attackRate)).coerceIn(0.55f, 0.97f)
                val fallRate = if (isLocalNow) 9.5f + smoothing * 11f else 6.5f + smoothing * 10.5f
                val decay = kotlin.math.exp(-dt * fallRate).coerceIn(0.42f, 0.94f)
                // 单帧涨幅超过该值视为鼓点/拨弦瞬态，近乎吸附冲顶
                val snapRise = if (isLocalNow) 0.10f else 0.14f
                val capDrop = dt * (0.34f + smoothing * 0.32f)

                for (i in 0 until SpectrumConfig.BAND_COUNT) {
                    val baseTarget = if (i < targetBands.size) targetBands[i] else 0f
                    val target = if (kickBoost > 0f && i < 26) {
                        (baseTarget + kickBoost * (1f - i / 26f)).coerceIn(0f, 1f)
                    } else {
                        baseTarget
                    }
                    val cur = displayBands[i]
                    val rise = target - cur
                    displayBands[i] = when {
                        target > cur && rise >= snapRise -> cur + rise * 0.92f
                        target > cur -> cur + rise * attack
                        else -> max(0f, cur * decay + target * (1f - decay))
                    }
                    if (displayBands[i] >= peakCaps[i]) {
                        peakCaps[i] = displayBands[i]
                    } else {
                        peakCaps[i] = max(0f, peakCaps[i] - capDrop)
                    }
                }
                val risingBeat = targetBass > 0.34f && prevBass <= 0.34f && (nowMs - lastBeatMs) in 290L..1200L
                if (risingBeat) {
                    val instBpm = 60_000f / (nowMs - lastBeatMs).toFloat()
                    smoothBpm = if (smoothBpm == 0f) instBpm else smoothBpm * 0.78f + instBpm * 0.22f
                    val rounded = smoothBpm.toInt().coerceIn(50, 210)
                    if (rounded != currentBpm) currentBpm = rounded
                    lastBeatMs = nowMs
                } else if (targetBass > 0.34f && prevBass <= 0.34f) {
                    lastBeatMs = nowMs
                } else if (isDeepIdle && currentBpm != 0 && (nowMs - lastBeatMs) > 4000L) {
                    currentBpm = 0
                    smoothBpm = 0f
                }
                prevBass = targetBass

                bassPulse = if (targetBass > bassPulse) {
                    bassPulse * 0.18f + targetBass * 0.82f
                } else {
                    max(0f, bassPulse - dt * 1.8f)
                }

                frameTick += 1L
            }
        }
    }

    val barInteraction = remember { MutableInteractionSource() }
    val renderer = remember(settings.style) { SpectrumRenderers.create(settings.style) }

    val clockColor = if (settings.clockFollowRgb && settings.rgbFlowEnabled) {
        SpectrumColorPalette.sampleColor(settings.rgbTheme, 0.78f, 0.9f, rgbPhaseDeg, 0.95f)
    } else {
        Color.White.copy(alpha = 0.96f)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            // 非消费式全局触摸监听：任意触摸唤醒 UI 并重置计时器
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                        if (!gesturesDisabled) {
                            val down = event.changes.firstOrNull { it.pressed && !it.previousPressed }
                            if (down != null) {
                                val edgeX = size.width * 0.14f
                                val inEdge = down.position.x < edgeX || down.position.x > size.width - edgeX
                                val inTopSys = down.position.y < size.height * 0.14f
                                if (!inEdge && !inTopSys) {
                                    // 仅重置自动隐藏计时器，不干扰后续子按钮点击或背景手势
                                    if (uiVisible) {
                                        lastActiveSignalMs = SystemClock.uptimeMillis()
                                        idleDimActive = false
                                        interactionNonce += 1L
                                    }
                                }
                            }
                        }
                    }
                }
            }

    ) {
        // 舞台灯光氛围层：沿用上一版柔光自适应模糊，配合本版白芯配色与景深对比度
        if (!isInPip && (settings.stageLightMode != StageLightMode.OFF || settings.stageSmokeJetEnabled)) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            val blurDp = when {
                                settings.stageLightMode == StageLightMode.FIREFLY ||
                                    settings.stageLightMode == StageLightMode.LASER ||
                                    settings.stageLightMode == StageLightMode.COMBO_CLUB ||
                                    (settings.stageLightMode == StageLightMode.CUSTOM &&
                                        (settings.stageLightCustomLayers.contains("LASER") ||
                                            settings.stageLightCustomLayers.contains("FIREFLY"))) -> 6.dp
                                else -> 16.dp
                            }
                            Modifier.blur(blurDp)
                        } else {
                            Modifier
                        },
                    ),
            ) {
                @Suppress("UNUSED_EXPRESSION")
                frameTick
                StageLightOverlay.draw(
                    scope = this,
                    settings = settings,
                    phaseDeg = rgbPhaseDeg,
                    timeSec = lightTimeSec,
                    bassPulse = bassPulse,
                    dimAlpha = screenDimAlpha,
                    stageEnergy = stageEnergy,
                    beatFlash = beatFlash,
                )
            }
        }

                // 频谱画布层（GPU 合成层承载滑动切换动效与空闲暗化保护，避免布局重算）
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val rStrength = latestRhythmStrength
                    val rScale = when (latestRhythmMode) {
                        RhythmMode.OFF -> 1f
                        RhythmMode.BREATH -> 1f + sin(animTimeSec * 1.6f) * 0.025f * rStrength + bassPulse * 0.025f * rStrength
                        RhythmMode.BEAT_PULSE -> 1f + bassPulse * 0.07f * rStrength
                        RhythmMode.BOUNCE -> 1f + bassPulse * 0.045f * rStrength
                    }
                    val rShiftY = when (latestRhythmMode) {
                        RhythmMode.BOUNCE -> -bassPulse * 14f * rStrength
                        else -> 0f
                    }
                    translationX = styleSlideOffset.value + dragPreviewOffset
                    translationY = rShiftY
                    scaleX = styleTransitionScale.value * rScale
                    scaleY = styleTransitionScale.value * rScale
                    alpha = styleTransitionAlpha.value * screenDimAlpha
                },
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                @Suppress("UNUSED_EXPRESSION")
                frameTick
                val ctx = SpectrumRenderContext(
                    bands = displayBands,
                    peakCaps = peakCaps,
                    settings = settings,
                    phaseDeg = rgbPhaseDeg,
                    timeSec = animTimeSec,
                    bassPulse = bassPulse,
                    driftOffset = driftOffset,
                    baselineAlpha = if (uiVisible) 0.58f else 0.34f,
                )
                // 小窗是窄横条：把按全屏比例绘制的频谱纵向放大填满，减少上下黑边；
                // 只在 PiP 下加这层矩阵，正常全屏完全不变。
                val pipCanvas = drawContext.canvas
                pipCanvas.save()
                if (isInPip) {
                    val pivotY = size.height * 0.52f
                    pipCanvas.translate(0f, size.height * 0.015f)
                    pipCanvas.translate(size.width / 2f, pivotY)
                    pipCanvas.scale(1f, 1.24f)
                    pipCanvas.translate(-size.width / 2f, -pivotY)
                }
                renderer.draw(this, ctx)
                pipCanvas.restore()
            }
        }

        // 节拍边缘氛围光（独立开关，低音重拍时左右极边缘柔光呼吸）
        if (!isInPip && settings.edgeAuraEnabled && bassPulse > 0.08f) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val auraAlpha = (bassPulse * 0.28f * screenDimAlpha).coerceIn(0f, 0.28f)
                val edgeW = size.width * 0.14f
                val leftColor = SpectrumColorPalette.sampleColor(settings.rgbTheme, 0.10f, 0.85f, rgbPhaseDeg, alpha = auraAlpha)
                val rightColor = SpectrumColorPalette.sampleColor(settings.rgbTheme, 0.90f, 0.85f, rgbPhaseDeg, alpha = auraAlpha)
                drawRect(
                    brush = androidx.compose.ui.graphics.Brush.horizontalGradient(
                        colors = listOf(leftColor, Color.Transparent),
                        startX = 0f,
                        endX = edgeW,
                    ),
                    topLeft = Offset.Zero,
                    size = androidx.compose.ui.geometry.Size(edgeW, size.height),
                )
                drawRect(
                    brush = androidx.compose.ui.graphics.Brush.horizontalGradient(
                        colors = listOf(Color.Transparent, rightColor),
                        startX = size.width - edgeW,
                        endX = size.width,
                    ),
                    topLeft = Offset(size.width - edgeW, 0f),
                    size = androidx.compose.ui.geometry.Size(edgeW, size.height),
                )
            }
        }

        // 中间背景手势层（位于 Canvas 之上、所有按钮与左右边缘热区之下）：
        // - 点击底部控制栏/设置按钮绝不会触发“单击隐藏”或“双击暂停”
        // - 左右各 16% 与顶部 14% / 底部 12% 分别留给亮度/音量与系统下拉通知栏/上滑桌面
        // - 所有滑动阈值按 dp 密度换算，防止高分屏轻碰误触
        if (!gesturesDisabled) Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(gesturesDisabled) {
                    val touchSlop = viewConfiguration.touchSlop
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = true)
                        val sidePad = 44.dp.toPx()
                        val topSysPad = size.height * 0.14f
                        val bottomSysPad = size.height * 0.12f
                        if (down.position.x < sidePad ||
                            down.position.x > size.width - sidePad ||
                            down.position.y < topSysPad ||
                            down.position.y > size.height - bottomSysPad
                        ) {
                            return@awaitEachGesture
                        }

                        val startMs = SystemClock.uptimeMillis()
                        val startPos = down.position
                        var totalDx = 0f
                        var totalDy = 0f
                        var lockAxis = 0 // 0=点击/长按, 1=水平(切效果/拖进度), 2=垂直(切歌)
                        var seekBaseFrac = 0f
                        var lastSeekHudText = ""
                        var extBasePos = 0L
                        var extBaseDur = 0L
                        var extSeekTarget = -1L
                        var extHudText = ""
                        var longPressTriggered = false
                        val pointerId = down.id

                        val longPressJob = uiScope.launch {
                            delay(500L)
                            if (lockAxis == 0) {
                                longPressTriggered = true
                                pendingSingleTapJob?.cancel()
                                pendingSingleTapJob = null
                                lastTapMs = 0L
                                showSettingsPanel = true
                            }
                        }

                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                                if (!change.pressed) {
                                    longPressJob.cancel()
                                    if (longPressTriggered) break

                                    val elapsedMs = (SystemClock.uptimeMillis() - startMs).coerceAtLeast(1L)
                                    val isFastFlick = elapsedMs <= 220L
                                    when (lockAxis) {
                                        1 -> {
                                            // 本地音乐 / 系统音频：左右横滑 = 拖动当前这首歌的播放进度；效果只能在底栏点
                                            if (latestActiveMode == AudioSourceMode.SYSTEM_AUDIO) {
                                                dragPreviewOffset = 0f
                                                val target = extSeekTarget
                                                if (target >= 0L) {
                                                    hudVisible = false
                                                    val dur = extBaseDur
                                                    val label = if (dur > 0L) {
                                                        MusicLibrary.formatDuration(target) + " / " + MusicLibrary.formatDuration(dur)
                                                    } else {
                                                        MusicLibrary.formatDuration(target)
                                                    }
                                                    ExternalMediaController.seekToDetailed(context, target) { ok, reason ->
                                                        uiScope.launch {
                                                            if (ok) showNotice("进度 $label") else showNotice(reason)
                                                        }
                                                    }
                                                } else {
                                                    hudVisible = false
                                                }
                                            } else if (latestActiveMode == AudioSourceMode.LOCAL_MUSIC) {
                                                val dur = audioController.localDurationMs()
                                                val seekSlop = 24.dp.toPx()
                                                dragPreviewOffset = 0f
                                                if (dur <= 0L) {
                                                    showNotice("这首歌还没读到时长，暂时拖不了进度；等它播起来或换一首再试")
                                                } else if (abs(totalDx) >= seekSlop) {
                                                    val frac = (seekBaseFrac + totalDx / (size.width * 0.75f))
                                                        .coerceIn(0f, 1f)
                                                    val target = (dur * frac).toLong()
                                                    audioController.seekLocalTo(target)
                                                    showNotice(
                                                        "进度 " + MusicLibrary.formatDuration(target) +
                                                            " / " + MusicLibrary.formatDuration(dur),
                                                    )
                                                }
                                                hudVisible = false
                                            } else {
                                                // 系统音频 / 麦克风 / 空闲：左右横滑照旧切频谱效果
                                                val hThreshold = if (isFastFlick) 44.dp.toPx() else 64.dp.toPx()
                                                val lastPreview = dragPreviewOffset
                                                dragPreviewOffset = 0f
                                                when {
                                                    totalDx < -hThreshold -> switchStyle(latestStyle.next(), direction = 1)
                                                    totalDx > hThreshold -> switchStyle(latestStyle.previous(), direction = -1)
                                                    else -> uiScope.launch {
                                                        styleSlideOffset.snapTo(lastPreview)
                                                        styleSlideOffset.animateTo(
                                                            targetValue = 0f,
                                                            animationSpec = spring(
                                                                dampingRatio = 0.8f,
                                                                stiffness = Spring.StiffnessMedium,
                                                            ),
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                        2 -> {
                                            // 上下滑切歌：只服务于“当前正在用的这个音源”，互不串台
                                            val vThreshold = if (isFastFlick) 56.dp.toPx() else 84.dp.toPx()
                                            val now = SystemClock.uptimeMillis()
                                            if (now - lastTrackSwitchMs >= 550L) {
                                                when (latestActiveMode) {
                                                    AudioSourceMode.LOCAL_MUSIC -> {
                                                        if (totalDy < -vThreshold) {
                                                            lastTrackSwitchMs = now
                                                            switchLocalTrack(true)
                                                        } else if (totalDy > vThreshold) {
                                                            lastTrackSwitchMs = now
                                                            switchLocalTrack(false)
                                                        }
                                                    }
                                                    AudioSourceMode.SYSTEM_AUDIO -> {
                                                        if (totalDy < -vThreshold) {
                                                            lastTrackSwitchMs = now
                                                            ExternalMediaController.skipToNext(context)
                                                            showNotice("下一首")
                                                        } else if (totalDy > vThreshold) {
                                                            lastTrackSwitchMs = now
                                                            ExternalMediaController.skipToPrevious(context)
                                                            showNotice("上一首")
                                                        }
                                                    }
                                                    // 麦克风 / 空闲：没有歌可切，什么都不做
                                                    else -> Unit
                                                }
                                            }
                                        }
                                        else -> {
                                            val now = SystemClock.uptimeMillis()
                                            val deltaMs = now - lastTapMs
                                            val dx = startPos.x - lastTapPos.x
                                            val dy = startPos.y - lastTapPos.y
                                            val doubleSlop = 42.dp.toPx()
                                            if (lastTapMs > 0L && deltaMs <= 360L && (dx * dx + dy * dy) <= doubleSlop * doubleSlop) {
                                                pendingSingleTapJob?.cancel()
                                                pendingSingleTapJob = null
                                                lastTapMs = 0L
                                                when (latestActiveMode) {
                                                    AudioSourceMode.SYSTEM_AUDIO, AudioSourceMode.IDLE -> {
                                                        ExternalMediaController.togglePlayPause(context)
                                                        showNotice("播放 / 暂停")
                                                    }
                                                    else -> {
                                                        isPaused = audioController.togglePause()
                                                        showNotice(if (isPaused) "已暂停" else "继续播放")
                                                    }
                                                }
                                            } else {
                                                lastTapMs = now
                                                lastTapPos = startPos
                                                pendingSingleTapJob?.cancel()
                                                pendingSingleTapJob = uiScope.launch {
                                                    delay(260L)
                                                    if (latestUiVisible && latestIsPlaying) {
                                                        uiVisible = false
                                                    } else {
                                                        wakeUiAndResetTimer()
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    break
                                }

                                // 边缘亮度/音量已接管，直接退出，避免同一手势双重响应
                                if (lockAxis == 0 && change.isConsumed) break

                                val delta = change.position - change.previousPosition
                                totalDx += delta.x
                                totalDy += delta.y

                                if (lockAxis == 0) {
                                    val ax = abs(totalDx)
                                    val ay = abs(totalDy)
                                    val far = 48.dp.toPx()
                                    if (ax > touchSlop || ay > touchSlop) {
                                        longPressJob.cancel()
                                        lockAxis = when {
                                            ax >= ay * 1.25f -> 1
                                            ay >= ax * 1.4f -> 2
                                            // 方向不够明确（斜着划）：等走远点再按主轴定，避免小抖动误判
                                            ax > far && ay > far -> if (ax >= ay) 1 else 2
                                            else -> 0
                                        }
                                        if (lockAxis == 1 && latestActiveMode == AudioSourceMode.LOCAL_MUSIC) {
                                            val d = audioController.localDurationMs()
                                            seekBaseFrac = if (d > 0L) {
                                                (audioController.localPositionMs().toFloat() / d).coerceIn(0f, 1f)
                                            } else 0f
                                        }
                                        if (lockAxis == 1 && latestActiveMode == AudioSourceMode.SYSTEM_AUDIO) {
                                            extBasePos = extPosMs
                                            extBaseDur = extDurMs
                                            extSeekTarget = -1L
                                        }
                                    }
                                }

                                if (lockAxis == 1) {
                                    change.consume()
                                    if (latestActiveMode == AudioSourceMode.LOCAL_MUSIC) {
                                        val dur = audioController.localDurationMs()
                                        if (dur > 0L) {
                                            val frac = (seekBaseFrac + totalDx / (size.width * 0.75f)).coerceIn(0f, 1f)
                                            val shown = MusicLibrary.formatDuration((dur * frac).toLong())
                                            if (shown != lastSeekHudText) {
                                                lastSeekHudText = shown
                                                showHud("$shown / ${MusicLibrary.formatDuration(dur)}", frac)
                                            }
                                        }
                                    } else if (latestActiveMode == AudioSourceMode.SYSTEM_AUDIO) {
                                        // 外部播放器：有总时长就按比例算，没有就按“满屏约 90 秒”估算
                                        val dur = extBaseDur
                                        val spanMs = if (dur > 0L) dur.toFloat() else 90_000f
                                        val deltaMs = (totalDx / (size.width * 0.75f) * spanMs).toLong()
                                        val raw = extBasePos + deltaMs
                                        val target = if (dur > 0L) raw.coerceIn(0L, dur) else raw.coerceAtLeast(0L)
                                        extSeekTarget = target
                                        val text = if (dur > 0L) {
                                            MusicLibrary.formatDuration(target) + " / " + MusicLibrary.formatDuration(dur)
                                        } else {
                                            (if (deltaMs >= 0) "快进 " else "倒退 ") + (kotlin.math.abs(deltaMs) / 1000) + " 秒"
                                        }
                                        if (text != extHudText) {
                                            extHudText = text
                                            showHud(text, if (dur > 0L) (target.toFloat() / dur) else 0.5f)
                                        }
                                    } else {
                                        dragPreviewOffset = (totalDx * 0.24f).coerceIn(-56f, 56f)
                                    }
                                } else if (lockAxis == 2) {
                                    change.consume()
                                }
                            }
                        } finally {
                            longPressJob.cancel()
                            dragPreviewOffset = 0f
                        }
                    }
                },
        )

        // 左侧边缘手势热区：明显「上下」滑才调亮度；横向意图成立就立刻放手，让给中间横滑切效果
        if (!gesturesDisabled) Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth(0.13f)
                .fillMaxHeight()
                .padding(bottom = 68.dp)
                .pointerInput(Unit) {
                    val gate = 16.dp.toPx()
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        // 顶部让位：从右上/左上角往下划是系统拉通知栏的动作，这块不接管，原样交给系统
                        val topSysGuard = maxOf(56.dp.toPx(), size.height * 0.16f)
                        if (down.position.y < topSysGuard) return@awaitEachGesture
                        val id = down.id
                        var dx = 0f
                        var dy = 0f
                        var engaged = false
                        var value = 0f
                        var lastY = down.position.y
                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull { it.id == id } ?: break
                            if (!ch.pressed) break
                            dx += ch.position.x - ch.previousPosition.x
                            dy += ch.position.y - ch.previousPosition.y
                            if (!engaged) {
                                // 横向先成立：放弃接管，交给横滑
                                if (abs(dx) > gate && abs(dx) * 1.15f >= abs(dy)) break
                                if (abs(dy) > gate && abs(dy) >= abs(dx) * 1.7f) {
                                    engaged = true
                                    value = EdgeControlHelper.getCurrentBrightness(activity)
                                    lastY = ch.position.y
                                }
                            }
                            if (engaged) {
                                ch.consume()
                                val step = lastY - ch.position.y
                                lastY = ch.position.y
                                value = EdgeControlHelper.applyBrightness(
                                    activity,
                                    value + step / (size.height.coerceAtLeast(1) * 0.85f),
                                )
                                showHud("亮度", value)
                            }
                        }
                    }
                },
        )

        // 右侧边缘手势热区：明显「上下」滑才调媒体音量；横向意图成立就让给中间横滑
        if (!gesturesDisabled) Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .fillMaxWidth(0.13f)
                .fillMaxHeight()
                .padding(bottom = 68.dp)
                .pointerInput(Unit) {
                    val gate = 16.dp.toPx()
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        // 顶部让位：从右上/左上角往下划是系统拉通知栏的动作，这块不接管，原样交给系统
                        val topSysGuard = maxOf(56.dp.toPx(), size.height * 0.16f)
                        if (down.position.y < topSysGuard) return@awaitEachGesture
                        val id = down.id
                        var dx = 0f
                        var dy = 0f
                        var engaged = false
                        var value = 0f
                        var lastY = down.position.y
                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull { it.id == id } ?: break
                            if (!ch.pressed) break
                            dx += ch.position.x - ch.previousPosition.x
                            dy += ch.position.y - ch.previousPosition.y
                            if (!engaged) {
                                if (abs(dx) > gate && abs(dx) * 1.15f >= abs(dy)) break
                                if (abs(dy) > gate && abs(dy) >= abs(dx) * 1.7f) {
                                    engaged = true
                                    value = EdgeControlHelper.getMediaVolumeRatio(context)
                                    lastY = ch.position.y
                                }
                            }
                            if (engaged) {
                                ch.consume()
                                val step = lastY - ch.position.y
                                lastY = ch.position.y
                                value = (value + step / (size.height.coerceAtLeast(1) * 0.85f)).coerceIn(0f, 1f)
                                val applied = EdgeControlHelper.applyMediaVolumeRatio(context, value)
                                showHud("音量", applied)
                            }
                        }
                    }
                },
        )

        // 顶部标题（避让刘海屏、带 OLED 防烧屏微移 & 上抬飞出屏幕外侧，PiP/设置下隐藏）
        if (!isInPip && !showSettingsPanel && topChromeOffsetDp.value > -118f) Text(
            text = "音乐频谱显示器",
            color = Color(0xE6FFFFFF),
            fontSize = if (isTablet) 26.sp else 20.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = 2.sp,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .symmetricCutoutPadding()
                .padding(top = if (isTablet) 14.dp else 12.dp)
                .graphicsLayer {
                    translationX = uiDriftOffset.x
                    translationY = uiDriftOffset.y + topChromeOffsetDp.value * density
                },
        )

        // 右上角数字时钟（上移与「设置」按钮水平对齐，可跟随 RGB 流光、防烧屏微移、飞出/飘回）
        if (!isInPip && !showSettingsPanel && settings.showClock && topChromeOffsetDp.value > -118f) {
            Text(
                text = currentTimeText,
                color = clockColor,
                fontSize = if (isTablet) 38.sp else 30.sp,
                fontWeight = FontWeight.Normal,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .symmetricCutoutPadding()
                    .padding(top = if (isTablet) 12.dp else 14.dp, end = if (isTablet) 24.dp else 20.dp)
                    .graphicsLayer {
                        translationX = uiDriftOffset.x
                        translationY = uiDriftOffset.y + topChromeOffsetDp.value * density
                    },
            )
        }

        // 左上角设置入口（与右上角时钟水平对齐，半透明低调玻璃样式，PiP 下隐藏）
        if (!isInPip && !showSettingsPanel && topChromeOffsetDp.value > -118f) {
            Text(
                text = "设置",
                color = Color(0xDDFFFFFF),
                fontSize = if (isTablet) 15.sp else 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .symmetricCutoutPadding()
                    .padding(top = if (isTablet) 12.dp else 14.dp, start = if (isTablet) 24.dp else 20.dp)
                    .graphicsLayer {
                        translationX = uiDriftOffset.x * 0.7f
                        translationY = uiDriftOffset.y * 0.7f + topChromeOffsetDp.value * density
                    }
                    .clip(RoundedCornerShape(14.dp))
                    // 与底部控制栏同一套亚克力：底色 101A24、B8ECFF 细亮边
                    .background(Color(0x42101A24))
                    .border(0.9.dp, Color(0x52B8ECFF), RoundedCornerShape(14.dp))
                    .clickable(enabled = uiVisible) {
                        wakeUiAndResetTimer()
                        showSettingsPanel = true
                    }
                    .padding(horizontal = if (isTablet) 15.dp else 12.dp, vertical = if (isTablet) 7.dp else 5.dp),
            )
        }

        // 低调半透明通知/模式切换提示胶囊（切换效果时带方向感微滑入/滑出）
        AnimatedVisibility(
            visible = modeBadgeVisible && !showSettingsPanel,
            enter = fadeIn(animationSpec = tween(180)) + slideInHorizontally(
                animationSpec = tween(220, easing = FastOutSlowInEasing),
                initialOffsetX = { fullWidth -> modeBadgeDir * (fullWidth / 3) },
            ),
            exit = fadeOut(animationSpec = tween(160)) + slideOutHorizontally(
                animationSpec = tween(180),
                targetOffsetX = { fullWidth -> -modeBadgeDir * (fullWidth / 4) },
            ),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .symmetricCutoutPadding()
                .padding(top = if (isTablet) 58.dp else 50.dp),
        ) {
            Text(
                text = modeBadgeText.ifEmpty { settings.style.displayName },
                color = Color(0xE6C8F6FF),
                fontSize = if (isTablet) 14.sp else 13.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                lineHeight = if (isTablet) 20.sp else 18.sp,
                modifier = Modifier
                    .widthIn(max = LocalConfiguration.current.screenWidthDp.dp * 0.86f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0x66101822))
                    .border(0.8.dp, Color(0x389BE8FF), RoundedCornerShape(16.dp))
                    .padding(horizontal = 14.dp, vertical = 6.dp),
            )
        }

        // 亮度 / 音量平滑 HUD 浮层
        GestureHudOverlay(
            visible = hudVisible,
            label = hudLabel,
            progress = hudProgress,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 98.dp),
        )

        // 极简歌名与歌手浮层（PiP 下隐藏，防烧屏微移，随底部栏上弹后掉落/飘回）
        if (!isInPip && !showSettingsPanel && settings.showTrackInfo && currentTrackText.isNotEmpty() && bottomChromeOffsetDp.value < 152f) {
            Text(
                text = currentTrackText,
                color = Color(0xC8E8FAFF),
                fontSize = if (isTablet) 14.sp else 12.sp,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .symmetricCutoutPadding()
                    .padding(horizontal = 48.dp)
                    .padding(bottom = if (isTablet) 96.dp else 86.dp)
                    .graphicsLayer {
                        alpha = screenDimAlpha * 0.92f
                        translationX = uiDriftOffset.x * 0.5f
                        translationY = uiDriftOffset.y * 0.5f + bottomChromeOffsetDp.value * density
                    },
            )
        }

        // 实时 BPM 与防误触解锁胶囊（PiP 下隐藏，随底部栏上弹后掉落/飘回）
        if (!isInPip && !showSettingsPanel && settings.showBpm && currentBpm > 0 && bottomChromeOffsetDp.value < 152f) {
            Text(
                text = "$currentBpm BPM",
                color = Color(0xCC9BE8FF),
                fontSize = if (isTablet) 13.sp else 11.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .symmetricCutoutPadding()
                    .padding(bottom = if (isTablet) 76.dp else 68.dp)
                    .graphicsLayer {
                        alpha = 0.88f
                        translationY = bottomChromeOffsetDp.value * density
                    },
            )
        }

        if (!isInPip && !showSettingsPanel && settings.touchLockEnabled) {
            Text(
                text = "已锁定手势 · 点此解锁",
                color = Color(0xE6C8F6FF),
                fontSize = 12.sp,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .symmetricCutoutPadding()
                    .padding(top = if (isTablet) 56.dp else 48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0x66101822))
                    .border(0.8.dp, Color(0x389BE8FF), RoundedCornerShape(14.dp))
                    .clickable {
                        updateSettings(settings.copy(touchLockEnabled = false))
                        showNotice("已解锁手势")
                        wakeUiAndResetTimer()
                    }
                    .padding(horizontal = 12.dp, vertical = 5.dp),
            )
        }

        // 底部半透明控制栏（取消淡隐：隐藏时先上弹一下再瞬间掉落至屏幕外侧，唤醒时飘回）
        if (!isInPip && !showSettingsPanel && bottomChromeOffsetDp.value < 152f) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .symmetricCutoutPadding()
                    .padding(bottom = 16.dp)
                    .graphicsLayer {
                        translationX = uiDriftOffset.x * 0.5f
                        translationY = uiDriftOffset.y * 0.5f + bottomChromeOffsetDp.value * density
                    }
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color(0x42101A24))
                    .border(0.9.dp, Color(0x52B8ECFF), RoundedCornerShape(24.dp))
                    .clickable(
                        enabled = uiVisible,
                        interactionSource = barInteraction,
                        indication = null,
                    ) { wakeUiAndResetTimer() }
                    .padding(horizontal = if (isTablet) 14.dp else 10.dp, vertical = if (isTablet) 9.dp else 7.dp),
            ) {
                Text(
                    text = "‹",
                    color = Color(0xDDFFFFFF),
                    fontSize = if (isTablet) 24.sp else 20.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(enabled = uiVisible) {
                            if (activeMode == AudioSourceMode.LOCAL_MUSIC) {
                                switchLocalTrack(false)
                            } else {
                                ExternalMediaController.skipToPrevious(context)
                                showNotice("上一首")
                            }
                            wakeUiAndResetTimer()
                        }
                        .padding(horizontal = if (isTablet) 10.dp else 8.dp, vertical = 2.dp),
                )
                ControlChip("本地音乐", activeMode == AudioSourceMode.LOCAL_MUSIC, enabled = uiVisible, isTablet = isTablet) {
                    requestLocalMusic()
                }
                ControlChip("歌词", showLyrics, enabled = uiVisible && currentLibraryTrack != null, isTablet = isTablet) {
                    showLyrics = !showLyrics
                    wakeUiAndResetTimer()
                }
                ControlChip("麦克风", activeMode == AudioSourceMode.MICROPHONE, enabled = uiVisible, isTablet = isTablet) {
                    requestMicrophone()
                }
                ControlChip("系统音频", activeMode == AudioSourceMode.SYSTEM_AUDIO, enabled = uiVisible, isTablet = isTablet) {
                    requestSystemAudio()
                }
                ControlChip("配色：${settings.rgbTheme.displayName}", true, enabled = uiVisible, isTablet = isTablet, outline = true) {
                    val nextTheme = settings.rgbTheme.next()
                    updateSettings(settings.copy(rgbTheme = nextTheme))
                    showNotice("配色：${nextTheme.displayName}")
                    wakeUiAndResetTimer()
                }
                ControlChip("效果：${settings.style.displayName}", true, enabled = uiVisible, isTablet = isTablet, outline = true) {
                    switchStyle(settings.style.next())
                }
                Text(
                    text = "›",
                    color = Color(0xDDFFFFFF),
                    fontSize = if (isTablet) 24.sp else 20.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(enabled = uiVisible) {
                            if (activeMode == AudioSourceMode.LOCAL_MUSIC) {
                                switchLocalTrack(true)
                            } else {
                                ExternalMediaController.skipToNext(context)
                                showNotice("下一首")
                            }
                            wakeUiAndResetTimer()
                        }
                        .padding(horizontal = if (isTablet) 10.dp else 8.dp, vertical = 2.dp),
                )
            }
        }

        // 严重错误：大白话标题 + 可滚动技术详情，可直接导出日志
        fatalError?.let { err ->
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { com.music.spectrum.diagnostics.ErrorCenter.dismiss() },
                containerColor = Color(0xEE101C26),
                title = { Text(err.title, color = Color.White, fontSize = 16.sp) },
                text = {
                    androidx.compose.foundation.layout.Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                    ) {
                        Text(
                            text = "详细信息已记录，并会在网络可用时自动上报。也可以立即导出日志发给开发者。",
                            color = Color(0xCCFFFFFF),
                            fontSize = 12.sp,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = err.detail,
                            color = Color(0x99FFFFFF),
                            fontSize = 10.sp,
                        )
                    }
                },
                confirmButton = {
                    androidx.compose.material3.TextButton(onClick = {
                        com.music.spectrum.diagnostics.ErrorCenter.dismiss()
                    }) { Text("知道了", color = Color(0xFF42F0FF)) }
                },
                dismissButton = {
                    androidx.compose.material3.TextButton(onClick = {
                        com.music.spectrum.diagnostics.DiagnosticShare.shareLog(context)
                    }) { Text("导出日志", color = Color(0xFF42F0FF)) }
                },
            )
        }

        // 上次异常退出提示：联网后自动补传，未联网时保留待传标记
        pendingCrashAt?.takeIf { showCrashDialog }?.let { crashAt ->
            val dismissCrashDialog = {
                com.music.spectrum.diagnostics.CrashReporter.markCrashDialogShown(
                    activity.application,
                    crashAt,
                )
                showCrashDialog = false
            }
            androidx.compose.material3.AlertDialog(
                onDismissRequest = dismissCrashDialog,
                containerColor = Color(0xEE101C26),
                title = { Text("上次运行异常退出", color = Color.White, fontSize = 16.sp) },
                text = {
                    Text(
                        text = "崩溃记录已保存，联网后会自动上报。若问题反复出现，可导出日志发给开发者。",
                        color = Color(0xCCFFFFFF),
                        fontSize = 12.sp,
                    )
                },
                confirmButton = {
                    androidx.compose.material3.TextButton(onClick = dismissCrashDialog) {
                        Text("知道了", color = Color(0xFF42F0FF))
                    }
                },
                dismissButton = {
                    androidx.compose.material3.TextButton(onClick = {
                        com.music.spectrum.diagnostics.DiagnosticShare.shareLog(context)
                    }) { Text("导出日志", color = Color(0xFF42F0FF)) }
                },
            )
        }

        // 设置抽屉面板
        SettingsOverlayPanel(
            visible = showSettingsPanel,
            settings = settings,
            sleepRemainingMin = sleepRemainingMin,
            onUpdate = { next ->
                updateSettings(next)
                wakeUiAndResetTimer()
            },
            onSetSleepMinutes = { minutes ->
                if (minutes <= 0) {
                    sleepEndMs = 0L
                    sleepRemainingMin = 0
                    showNotice("已取消睡眠定时")
                } else {
                    sleepEndMs = SystemClock.uptimeMillis() + minutes * 60_000L
                    sleepRemainingMin = minutes
                    showNotice("已定时 $minutes 分钟")
                }
            },
            onEnterPip = {
                showSettingsPanel = false
                if (!FeatureExtras.enterPipMode(activity)) {
                    showNotice("当前设备不支持画中画小窗")
                }
            },
            onCaptureScreenshot = {
                showSettingsPanel = false
                uiVisible = false
                uiScope.launch {
                    delay(180L)
                    FeatureExtras.captureCleanScreenshot(activity) { _, msg ->
                        uiVisible = true
                        showNotice(msg)
                        wakeUiAndResetTimer()
                    }
                }
            },
            onExportPreset = {
                exportPresetLauncher.launch("music_spectrum_preset.json")
            },
            onImportPreset = {
                importPresetLauncher.launch(arrayOf("application/json", "*/*"))
            },
            onResetDefaults = {
                updateSettings(SpectrumSettings())
                showNotice("已恢复默认设置")
                wakeUiAndResetTimer()
            },
            onDismiss = {
                showSettingsPanel = false
                wakeUiAndResetTimer()
            },
            onShowGuide = {
                showSettingsPanel = false
                showGuide = true
            },
            backdropContent = {
                // 仅供设置抽屉内部裁剪并模糊的实时背景镜像（主画面本身保持锐利清晰）
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black),
                ) {
                    if (!isInPip && (settings.stageLightMode != StageLightMode.OFF || settings.stageSmokeJetEnabled)) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            @Suppress("UNUSED_EXPRESSION")
                            frameTick
                            StageLightOverlay.draw(
                                scope = this,
                                settings = settings,
                                phaseDeg = rgbPhaseDeg,
                                timeSec = lightTimeSec,
                                bassPulse = bassPulse,
                                dimAlpha = screenDimAlpha,
                                stageEnergy = stageEnergy,
                                beatFlash = beatFlash,
                            )
                        }
                    }
                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val rStrength = latestRhythmStrength
                                val rScale = when (latestRhythmMode) {
                                    RhythmMode.OFF -> 1f
                                    RhythmMode.BREATH -> 1f + sin(animTimeSec * 1.6f) * 0.025f * rStrength + bassPulse * 0.025f * rStrength
                                    RhythmMode.BEAT_PULSE -> 1f + bassPulse * 0.07f * rStrength
                                    RhythmMode.BOUNCE -> 1f + bassPulse * 0.045f * rStrength
                                }
                                val rShiftY = when (latestRhythmMode) {
                                    RhythmMode.BOUNCE -> -bassPulse * 14f * rStrength
                                    else -> 0f
                                }
                                translationX = styleSlideOffset.value + dragPreviewOffset
                                translationY = rShiftY
                                scaleX = styleTransitionScale.value * rScale
                                scaleY = styleTransitionScale.value * rScale
                                alpha = styleTransitionAlpha.value * screenDimAlpha
                            },
                    ) {
                        @Suppress("UNUSED_EXPRESSION")
                        frameTick
                        val ctx = SpectrumRenderContext(
                            bands = displayBands,
                            peakCaps = peakCaps,
                            settings = settings,
                            phaseDeg = rgbPhaseDeg,
                            timeSec = animTimeSec,
                            bassPulse = bassPulse,
                            driftOffset = driftOffset,
                            baselineAlpha = if (uiVisible) 0.58f else 0.34f,
                        )
                        renderer.draw(this, ctx)
                    }
                }
            },
        )

        if (showLyrics && !isInPip && !showSettingsPanel) {
            LyricsPanel(
                visible = true,
                trackTitle = currentLibraryTrack?.title ?: currentTrackText,
                lines = lyricLines,
                positionMs = lyricPositionMs,
                statusText = lyricStatus,
                onFetchOnline = {
                    val track = currentLibraryTrack
                    if (track == null) {
                        showNotice("先用本地音乐播一首歌，再来配歌词")
                    } else {
                        lyricStatus = "正在联网找歌词…"
                        LyricsStore.fetchOnline(context, track) { found, msg ->
                            if (found != null) lyricLines = found
                            lyricStatus = msg
                        }
                    }
                },
                onImportFile = { lrcPickerLauncher.launch(arrayOf("text/*", "application/octet-stream")) },
                onPaste = { showLyricPaste = true },
                onClose = { showLyrics = false },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth(if (isTablet) 0.72f else 0.9f)
                    .padding(bottom = if (isTablet) 84.dp else 72.dp),
            )
        }

        if (showGuide) {
            OnboardingGuide { dontShowAgain ->
                if (dontShowAgain) {
                    onboardingPrefs.edit().putBoolean("guide_done_v1", true).apply()
                }
                showGuide = false
            }
        }
    }
}

@Composable
private fun ControlChip(
    label: String,
    active: Boolean,
    enabled: Boolean,
    isTablet: Boolean = false,
    outline: Boolean = false,
    onClick: () -> Unit,
) {
    // 选中：压暗一档的青色实心块 + 深色字，够醒目但不刺眼；
    // 配色/效果这类“点一下换一下”的按钮走描边样式，不跟“当前页面”抢高亮
    val bgColor = when {
        active && outline -> Color(0x14FFFFFF)
        active -> Color(0xC92EC9E4)
        else -> Color(0x1DFFFFFF)
    }
    val borderColor = when {
        active && outline -> Color(0x8042F0FF)
        active -> Color(0x66E8FEFF)
        else -> Color(0x4DFFFFFF)
    }
    val textColor = when {
        active && outline -> Color(0xF2FFFFFF)
        active -> Color(0xFF06232C)
        else -> Color(0xD9FFFFFF)
    }

    Text(
        text = label,
        color = textColor,
        fontSize = if (isTablet) 14.sp else 12.sp,
        fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
        modifier = Modifier
            .clip(RoundedCornerShape(18.dp))
            .background(bgColor)
            .border(0.85.dp, borderColor, RoundedCornerShape(18.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = if (isTablet) 14.dp else 11.dp, vertical = if (isTablet) 8.dp else 6.dp),
    )
}

/**
 * 刘海/挖孔安全区（对称版）。
 * 原来用 displayCutoutPadding()：设备左侧挖孔时只缩左边，竖直居中的标题、底栏、歌名会被推偏，
 * 屏幕上看着就是"没居中"。这里左右取较大的一侧对称缩进，中间内容仍然落在屏幕正中，
 * 左右留白也一致；上下仍按原本的刘海高度避让。
 */
@Composable
private fun Modifier.symmetricCutoutPadding(): Modifier {
    val layoutDirection = LocalLayoutDirection.current
    val insets = WindowInsets.displayCutout.asPaddingValues()
    val left = insets.calculateLeftPadding(layoutDirection)
    val right = insets.calculateRightPadding(layoutDirection)
    val horizontal = if (left > right) left else right
    return this.padding(
        start = horizontal,
        end = horizontal,
        top = insets.calculateTopPadding(),
        bottom = insets.calculateBottomPadding(),
    )
}
