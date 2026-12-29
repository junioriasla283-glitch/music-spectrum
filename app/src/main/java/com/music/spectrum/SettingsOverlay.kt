package com.music.spectrum

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

// 局部毛玻璃设置抽屉配色：背景保持清晰，仅菜单面板自身呈高透磨砂玻璃质感
private val ScrimBg = Color(0x14000000)       // 极轻暗罩（8% 黑），不压暗/不模糊主画面
// 与主界面底部控制栏保持同一套亚克力语汇：底色 0x101A24 + 白色叠层 + B8ECFF 细亮边
private val PanelBgTop = Color(0x5A101A24)    // 面板顶部（与底部栏同色，略提不透明度保可读）
private val PanelBgBottom = Color(0x48101A24) // 面板底部
private val CardBg = Color(0x1FFFFFFF)        // 内部卡片：白色 12% 叠加（同底部栏按钮）
private val TabBarBg = Color(0x2A101A24)      // 顶部分类栏底槽
private val AccentCyan = Color(0xFF42F0FF)
private val DangerSoft = Color(0xFFFF8A80)
private val SubtleBorder = Color(0x3DB8ECFF)
private val SubtleDivider = Color(0x26B8ECFF)

private enum class SettingsTab(val label: String) {
    EFFECTS("效果"),
    DISPLAY("显示"),
    PERFORMANCE("性能"),
    AUDIO("声音"),
    SYSTEM("系统"),
}

/**
 * 精简版局部毛玻璃设置抽屉（3 大直观分类 + 高级项按需折叠）：
 * 1. 效果：多种纯 2D 频谱模式 + 配色主题 + 一键场景 + 常用光效开关（舞台灯光/自定义色相默认折叠）
 * 2. 显示：极简时钟与曲名 + 护屏与性能档位 + 音频 AGC/灵敏度与律动（精细动效默认折叠）
 * 3. 系统：外部音乐控制授权 + 睡眠定时 + 快捷操作/防误触 + 恢复默认
 *
 * 毛玻璃模糊仅裁剪应用在设置抽屉自身圆角矩形区域内（API 31+），外部主画面保持锐利清晰。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsOverlayPanel(
    visible: Boolean,
    settings: SpectrumSettings,
    sleepRemainingMin: Int = 0,
    onUpdate: (SpectrumSettings) -> Unit,
    onSetSleepMinutes: (Int) -> Unit = {},
    onEnterPip: () -> Unit = {},
    onCaptureScreenshot: () -> Unit = {},
    onExportPreset: () -> Unit = {},
    onImportPreset: () -> Unit = {},
    onResetDefaults: () -> Unit = {},
    onShowGuide: () -> Unit = {},
    onDismiss: () -> Unit,
    backdropContent: @Composable () -> Unit = {},
) {
    val context = LocalContext.current
    val listState = rememberLazyListState()
    var selectedTab by remember { mutableStateOf(SettingsTab.EFFECTS) }
    var hasMediaAccess by remember { mutableStateOf(false) }
    var drawerPosInRoot by remember { mutableStateOf(Offset.Zero) }
    var showAdvancedEffects by remember { mutableStateOf(false) }
    var showAdvancedColor by remember { mutableStateOf(false) }
    var showAdvancedDisplay by remember { mutableStateOf(false) }
    var showResetDialog by remember { mutableStateOf(false) }
    var infoPage by remember { mutableStateOf<InfoPage?>(null) }
    var consentStatus by remember { mutableStateOf(PrivacyConsent.status(context)) }
    var showConsentDialog by remember { mutableStateOf(false) }
    var showRevokeConsent by remember { mutableStateOf(false) }

    LaunchedEffect(visible) {
        if (visible) {
            hasMediaAccess = ExternalMediaController.hasNotificationAccess(context)
        }
    }
    LaunchedEffect(selectedTab) {
        listState.scrollToItem(0)
    }

    val scrimInteraction = remember { MutableInteractionSource() }
    val panelInteraction = remember { MutableInteractionSource() }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(animationSpec = tween(durationMillis = 120)),
        exit = fadeOut(animationSpec = tween(durationMillis = 100)),
        modifier = Modifier.fillMaxSize(),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(ScrimBg)
                .clickable(
                    interactionSource = scrimInteraction,
                    indication = null,
                    onClick = onDismiss,
                ),
        ) {
            val rootWidth = maxWidth
            val rootHeight = maxHeight
            val isTablet = maxWidth >= 600.dp
            val drawerWidth = if (isTablet) {
                (maxWidth * 0.44f).coerceIn(390.dp, 500.dp)
            } else {
                (maxWidth - 28.dp).coerceIn(300.dp, 384.dp)
            }
            val drawerShape = RoundedCornerShape(22.dp)

            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .displayCutoutPadding()
                    .width(drawerWidth)
                    .padding(
                        horizontal = if (isTablet) 16.dp else 12.dp,
                        vertical = if (isTablet) 16.dp else 12.dp,
                    )
                    .onGloballyPositioned { coords ->
                        val nextPos = coords.positionInRoot()
                        if (kotlin.math.abs(nextPos.x - drawerPosInRoot.x) > 0.5f ||
                            kotlin.math.abs(nextPos.y - drawerPosInRoot.y) > 0.5f
                        ) {
                            drawerPosInRoot = nextPos
                        }
                    }
                    .clip(drawerShape)
                    .clickable(
                        interactionSource = panelInteraction,
                        indication = null,
                        enabled = true,
                    ) { /* 阻止点击面板穿透到遮罩关闭，禁用按压变暗 */ },
            ) {
                // 局部毛玻璃背景层：仅在设置抽屉圆角范围内对背后实时画面做高斯模糊（API 31+）
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    Box(
                        modifier = Modifier
                            .wrapContentSize(align = Alignment.TopStart, unbounded = true)
                            .requiredSize(rootWidth, rootHeight)
                            .graphicsLayer {
                                translationX = -drawerPosInRoot.x
                                translationY = -drawerPosInRoot.y
                            }
                            .blur(
                                radius = 22.dp,
                                edgeTreatment = BlurredEdgeTreatment.Rectangle,
                            ),
                    ) {
                        backdropContent()
                    }
                }

                // 磨砂玻璃染色层 + 细亮青边框 + 设置内容
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(PanelBgTop, PanelBgBottom),
                            ),
                        )
                        .border(
                            width = 0.9.dp,
                            color = Color(0x52B8ECFF),
                            shape = drawerShape,
                        )
                        .padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 10.dp),
                ) {
                    // 顶部标题栏
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "设置",
                            color = Color.White,
                            fontSize = if (isTablet) 17.sp else 16.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "完成",
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0x30FFFFFF))
                                .border(0.9.dp, Color(0x99CCF6FF), RoundedCornerShape(10.dp))
                                .clickable(onClick = onDismiss)
                                .padding(horizontal = 13.dp, vertical = 5.dp),
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // 顶部分类栏（5 大分类等宽：效果 / 显示 / 性能 / 声音 / 系统）
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(TabBarBg)
                            .border(0.7.dp, SubtleDivider, RoundedCornerShape(14.dp))
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        SettingsTab.entries.forEach { tab ->
                            val isActive = selectedTab == tab
                            Text(
                                text = tab.label,
                                color = if (isActive) Color.White else Color(0xB8DDF6FF),
                                fontSize = if (isTablet) 13.sp else 12.sp,
                                fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(11.dp))
                                    .background(if (isActive) Color(0x30FFFFFF) else Color.Transparent)
                                    .border(
                                        width = if (isActive) 0.9.dp else 0.dp,
                                        color = if (isActive) Color(0x99CCF6FF) else Color.Transparent,
                                        shape = RoundedCornerShape(11.dp),
                                    )
                                    .clickable { selectedTab = tab }
                                    .padding(vertical = 7.dp),
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentPadding = PaddingValues(top = 2.dp, bottom = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
when (selectedTab) {
                            SettingsTab.EFFECTS -> {
                                item(key = "effects_styles") {
                                    SettingCard {
                                        SectionLabel("频谱样式")
                                                                                OptionGrid(
                                            items = SpectrumStyle.entries,
                                            columns = 3,
                                            selected = { it == settings.style },
                                            label = { it.displayName },
                                            onSelect = { onUpdate(settings.copy(style = it)) },
                                        )
                                    }
                                }

                                item(key = "effects_color") {
                                    SettingCard {
                                        SectionLabel("配色")
                                        SettingSwitchRow(
                                            label = "色彩流动",
                                            checked = settings.rgbFlowEnabled,
                                            onCheckedChange = { onUpdate(settings.copy(rgbFlowEnabled = it)) },
                                        )
                                                                                OptionGrid(
                                            items = RgbTheme.entries,
                                            columns = 3,
                                            selected = { it == settings.rgbTheme },
                                            label = { it.displayName },
                                            onSelect = { onUpdate(settings.copy(rgbTheme = it)) },
                                        )
                                        HorizontalDivider(color = SubtleDivider, thickness = 0.6.dp)
                                        Text(
                                            text = "色彩风格",
                                            color = Color(0xB8DDF6FF),
                                            fontSize = 11.sp,
                                        )
                                                                                OptionGrid(
                                            items = ColorTone.entries,
                                            columns = 3,
                                            selected = { it == settings.colorTone },
                                            label = { it.displayName },
                                            onSelect = { tone -> SpectrumColorPalette.colorTone = tone; onUpdate(settings.copy(colorTone = tone)) },
                                        )
                                    }
                                }

                                item(key = "effects_custom_color") {
                                    ExpandableCard(
                                        title = "自定义颜色与收藏色槽",
                                        expanded = showAdvancedColor,
                                        onToggle = { showAdvancedColor = !showAdvancedColor },
                                    ) {
                                        CustomRgbColorPicker(
                                            hueStart = settings.customHueStart,
                                            hueSpan = settings.customHueSpan,
                                            isCustomActive = settings.rgbTheme == RgbTheme.CUSTOM,
                                            onSelectHue = { hue ->
                                                SpectrumColorPalette.customHueStart = hue
                                                onUpdate(settings.copy(rgbTheme = RgbTheme.CUSTOM, customHueStart = hue))
                                            },
                                            onSelectSpan = { span ->
                                                SpectrumColorPalette.customHueSpan = span
                                                onUpdate(settings.copy(rgbTheme = RgbTheme.CUSTOM, customHueSpan = span))
                                            },
                                        )
                                        if (settings.showColorSlots) {
                                            ColorPresetSlotsRow(
                                                slotsRaw = settings.savedColorSlots,
                                                onApply = { hue, span ->
                                                    SpectrumColorPalette.customHueStart = hue
                                                    SpectrumColorPalette.customHueSpan = span
                                                    onUpdate(
                                                        settings.copy(
                                                            rgbTheme = RgbTheme.CUSTOM,
                                                            customHueStart = hue,
                                                            customHueSpan = span,
                                                        ),
                                                    )
                                                },
                                                onSave = { updatedRaw ->
                                                    onUpdate(settings.copy(savedColorSlots = updatedRaw))
                                                },
                                            )
                                        }
                                        SettingSwitchRow("显示收藏色槽", settings.showColorSlots) {
                                            onUpdate(settings.copy(showColorSlots = it))
                                        }
                                    }
                                }

                                item(key = "effects_scene") {
                                    val activePreset = ScenePresets.ALL.firstOrNull { it.matches(settings) }
                                    SettingCard {
                                        SectionLabel("一键场景")
                                                                                OptionGrid(
                                            items = ScenePresets.ALL,
                                            columns = 3,
                                            selected = { it.id == activePreset?.id },
                                            label = { it.name },
                                            onSelect = { onUpdate(it.applyTo(settings)) },
                                        )
                                    }
                                }

                                item(key = "effects_glow") {
                                    SettingCard {
                                        SectionLabel("光效")
                                        SettingSwitchRow("底部频谱倒影", settings.showReflection) {
                                            onUpdate(settings.copy(showReflection = it))
                                        }
                                        if (settings.showReflection) {
                                            SettingSliderRow(
                                                label = "倒影强度",
                                                value = settings.reflectionStrength,
                                                range = 0.1f..1.0f,
                                                formatValue = { "${(it * 100).roundToInt()}%" },
                                                onValueCommit = { onUpdate(settings.copy(reflectionStrength = it)) },
                                            )
                                        }
                                        SettingSwitchRow("低音节拍辉光", settings.beatGlowEnabled) {
                                            onUpdate(settings.copy(beatGlowEnabled = it))
                                        }
                                        SettingSwitchRow("频谱顶部高光", settings.topGlowEnabled) {
                                            onUpdate(settings.copy(topGlowEnabled = it))
                                        }
                                        SettingSwitchRow("节拍边缘氛围光", settings.edgeAuraEnabled) {
                                            onUpdate(settings.copy(edgeAuraEnabled = it))
                                        }
                                    }
                                }

                                item(key = "effects_stage") {
                                    ExpandableCard(
                                        title = "舞台灯光、爆闪与喷雾",
                                        expanded = showAdvancedEffects,
                                        onToggle = { showAdvancedEffects = !showAdvancedEffects },
                                    ) {
                                        Text(
                                            text = "舞台灯光",
                                            color = AccentCyan,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        Spacer(Modifier.height(7.dp))
                                        // 固定 3 列等宽网格：11 个效果 + 关闭正好 12 格。
                                        // 不再有“自定义”按钮——直接点图标就是叠加：点亮的越多，就是自定义；
                                        // 只剩一层就是那个单档；最后关掉就回到关闭。
                                        val layerModes = setOf(
                                            StageLightMode.SPOTLIGHT,
                                            StageLightMode.LASER,
                                            StageLightMode.FOG_WASH,
                                            StageLightMode.BOKEH,
                                            StageLightMode.AURORA_CLOUD,
                                            StageLightMode.FIREFLY,
                                            StageLightMode.LIQUID_WAVE,
                                            StageLightMode.SMOKE_JET,
                                        )
                                        val comboModes = setOf(
                                            StageLightMode.COMBO_LIVE,
                                            StageLightMode.COMBO_CLUB,
                                            StageLightMode.COMBO_DREAM,
                                        )
                                        val activeModes: Set<StageLightMode> = when (settings.stageLightMode) {
                                            StageLightMode.OFF -> emptySet()
                                            StageLightMode.CUSTOM -> settings.stageLightCustomLayers
                                                .split(",")
                                                .mapNotNull { name ->
                                                    StageLightMode.entries.firstOrNull { it.name == name.trim() }
                                                }
                                                .filter { it in layerModes }
                                                .toSet()
                                            else -> setOf(settings.stageLightMode)
                                        }
                                        StageModeGrid(
                                            active = activeModes,
                                            onSelect = { mode ->
                                                when {
                                                    mode == StageLightMode.OFF ->
                                                        onUpdate(settings.copy(stageLightMode = StageLightMode.OFF))
                                                    // 三个整档预设：点一下整档切过去，不参与叠加
                                                    mode in comboModes ->
                                                        onUpdate(settings.copy(stageLightMode = mode))
                                                    else -> {
                                                        // 当前是整档预设时，第一次点效果就是替换掉它
                                                        val base = if (activeModes.any { it in comboModes }) {
                                                            emptySet()
                                                        } else {
                                                            activeModes
                                                        }
                                                        val next = if (mode in base) base - mode else base + mode
                                                        when {
                                                            next.isEmpty() ->
                                                                onUpdate(settings.copy(stageLightMode = StageLightMode.OFF))
                                                            next.size == 1 ->
                                                                onUpdate(settings.copy(stageLightMode = next.first()))
                                                            else ->
                                                                onUpdate(
                                                                    settings.copy(
                                                                        stageLightMode = StageLightMode.CUSTOM,
                                                                        stageLightCustomLayers = next.joinToString(",") { it.name },
                                                                    ),
                                                                )
                                                        }
                                                    }
                                                }
                                            },
                                        )
                                        val layered = activeModes.size > 1
                                        if (layered) {
                                            Spacer(Modifier.height(6.dp))
                                            Text(
                                                text = "已叠加 ${activeModes.size} 层：点已亮的图标可取消，点新的继续加",
                                                color = Color(0xB8DDF6FF),
                                                fontSize = 11.sp,
                                                lineHeight = 16.sp,
                                            )
                                        }
                                        if (settings.stageLightMode != StageLightMode.OFF) {
                                            SettingSliderRow(
                                                label = "灯光强度",
                                                value = settings.stageLightStrength,
                                                range = 0.15f..1.0f,
                                                formatValue = { "${(it * 100).roundToInt()}%" },
                                                onValueCommit = { onUpdate(settings.copy(stageLightStrength = it)) },
                                            )
                                        }
                                        SettingSwitchRow("怼眼爆闪眩光", settings.stageLensFlareEnabled) {
                                            onUpdate(settings.copy(stageLensFlareEnabled = it))
                                        }
                                        if (settings.stageLensFlareEnabled) {
                                            SettingSliderRow(
                                                label = "爆闪强度",
                                                value = settings.stageLensFlareStrength,
                                                range = 0.15f..1.0f,
                                                formatValue = { "${(it * 100).roundToInt()}%" },
                                                onValueCommit = { onUpdate(settings.copy(stageLensFlareStrength = it)) },
                                            )
                                        }
                                        SettingSwitchRow("底部气柱喷雾", settings.stageSmokeJetEnabled) {
                                            onUpdate(settings.copy(stageSmokeJetEnabled = it))
                                        }
                                        if (settings.stageSmokeJetEnabled) {
                                            SettingSliderRow(
                                                label = "喷雾强度",
                                                value = settings.stageSmokeJetStrength,
                                                range = 0.15f..1.0f,
                                                formatValue = { "${(it * 100).roundToInt()}%" },
                                                onValueCommit = { onUpdate(settings.copy(stageSmokeJetStrength = it)) },
                                            )
                                        }
                                    }
                                }

                                item(key = "effects_motion") {
                                    ExpandableCard(
                                        title = "律动与速度微调",
                                        expanded = showAdvancedDisplay,
                                        onToggle = { showAdvancedDisplay = !showAdvancedDisplay },
                                    ) {
                                        Text(
                                            text = "节拍律动",
                                            color = AccentCyan,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            RhythmMode.entries.forEach { mode ->
                                                SelectPill(
                                                    text = mode.displayName,
                                                    selected = settings.rhythmMode == mode,
                                                    onClick = { onUpdate(settings.copy(rhythmMode = mode)) },
                                                )
                                            }
                                        }
                                        if (settings.rhythmMode != RhythmMode.OFF) {
                                            SettingSliderRow(
                                                label = "律动强度",
                                                value = settings.rhythmStrength,
                                                range = 0.05f..1.0f,
                                                formatValue = { "${(it * 100).roundToInt()}%" },
                                                onValueCommit = { onUpdate(settings.copy(rhythmStrength = it)) },
                                            )
                                        }
                                        SettingSliderRow(
                                            label = "平滑 / 衰减速度",
                                            value = settings.smoothingSpeed,
                                            range = 0.2f..0.9f,
                                            formatValue = { "${(it * 100).roundToInt()}%" },
                                            onValueCommit = { onUpdate(settings.copy(smoothingSpeed = it)) },
                                        )
                                        SettingSliderRow(
                                            label = "流动速度",
                                            value = settings.rgbFlowSpeed,
                                            range = 0.1f..2.0f,
                                            formatValue = { String.format("%.1fx", it) },
                                            onValueCommit = { onUpdate(settings.copy(rgbFlowSpeed = it)) },
                                        )
                                    }
                                }
                            }

                            SettingsTab.DISPLAY -> {
                                item(key = "display_info") {
                                    SettingCard {
                                        SectionLabel("时钟与曲名")
                                        SettingSwitchRow("显示右上角时钟", settings.showClock) {
                                            onUpdate(settings.copy(showClock = it))
                                        }
                                        SettingSwitchRow("24 小时制", settings.clock24Hour) {
                                            onUpdate(settings.copy(clock24Hour = it))
                                        }
                                        SettingSwitchRow("时钟跟随主题色", settings.clockFollowRgb) {
                                            onUpdate(settings.copy(clockFollowRgb = it))
                                        }
                                        SettingSwitchRow("显示歌名与歌手", settings.showTrackInfo) {
                                            onUpdate(settings.copy(showTrackInfo = it))
                                        }
                                        SettingSwitchRow("显示实时 BPM", settings.showBpm) {
                                            onUpdate(settings.copy(showBpm = it))
                                        }
                                    }
                                }

                                item(key = "display_screen") {
                                    SettingCard {
                                        SectionLabel("常亮与夜间")
                                        SettingSwitchRow("保持屏幕常亮", settings.keepScreenOn) {
                                            onUpdate(settings.copy(keepScreenOn = it))
                                        }
                                        SettingSliderRow(
                                            label = "控件自动隐藏延迟",
                                            value = settings.autoHideDelaySec.toFloat(),
                                            range = 2f..10f,
                                            formatValue = { "${it.roundToInt()} 秒" },
                                            onValueCommit = { onUpdate(settings.copy(autoHideDelaySec = it.roundToInt().coerceIn(2, 10))) },
                                        )
                                        SettingSwitchRow("夜间床头压暗 (0–7点)", settings.nightDimEnabled) {
                                            onUpdate(settings.copy(nightDimEnabled = it))
                                        }
                                        SettingSwitchRow("OLED 防烧屏漂移", settings.burnInProtection) {
                                            onUpdate(settings.copy(burnInProtection = it))
                                        }
                                    }
                                }
                            }

                            SettingsTab.PERFORMANCE -> {
                                item(key = "display_perf") {
                                    SettingCard {
                                        SectionLabel("性能与帧率")
                                                                                OptionGrid(
                                            items = PerformanceMode.entries,
                                            columns = 3,
                                            selected = { it == settings.performanceMode },
                                            label = { it.displayName },
                                            onSelect = { mode -> onUpdate(settings.copy(performanceMode = mode, powerSave30Fps = mode == PerformanceMode.POWER_SAVE)) },
                                        )
                                        Text(
                                            text = when (settings.performanceMode) {
                                                PerformanceMode.POWER_SAVE -> "省电：活跃约 30fps，静音降至 1fps"
                                                PerformanceMode.BALANCED -> "标准：活跃约 60fps，流畅与功耗均衡"
                                                PerformanceMode.FULL -> "全开：优选高刷新率"
                                            },
                                            color = Color(0xB8DDF6FF),
                                            fontSize = 11.sp,
                                        )
                                    }
                                }
                            }

                            SettingsTab.AUDIO -> {
                                item(key = "effects_input") {
                                    SettingCard {
                                        SectionLabel("音源灵敏度")
                                        SettingSwitchRow("自动增益 (AGC)", settings.autoGainEnabled) {
                                            onUpdate(settings.copy(autoGainEnabled = it))
                                        }
                                        SettingSliderRow(
                                            label = "频谱灵敏度",
                                            value = settings.sensitivity,
                                            range = 0.5f..2.2f,
                                            formatValue = { String.format("%.2fx", it) },
                                            onValueCommit = { onUpdate(settings.copy(sensitivity = it)) },
                                        )
                                    }
                                }

                                item(key = "system_media") {
                                    SettingCard {
                                        SectionLabel("通知与切歌授权")
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Text(
                                                text = if (hasMediaAccess) "已授权（可切歌/读取曲名）" else "未授权（点右侧去开启）",
                                                color = Color(0xD9FFFFFF),
                                                fontSize = 12.sp,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .padding(end = 8.dp),
                                            )
                                            Text(
                                                text = if (hasMediaAccess) "已开启" else "去授权",
                                                color = AccentCyan,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .background(Color(0x28FFFFFF))
                                                    .border(0.8.dp, Color(0x66CCF6FF), RoundedCornerShape(10.dp))
                                                    .clickable { ExternalMediaController.openNotificationAccessSettings(context) }
                                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                                            )
                                        }
                                    }
                                }
                            }

                            SettingsTab.SYSTEM -> {
                                item(key = "system_quick") {
                                    SettingCard {
                                        SectionLabel("快捷工具")
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            ActionTile("迷你小窗", onEnterPip, Modifier.weight(1f))
                                            ActionTile("纯净截图", onCaptureScreenshot, Modifier.weight(1f))
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            ActionTile("导出预设", onExportPreset, Modifier.weight(1f))
                                            ActionTile("导入预设", onImportPreset, Modifier.weight(1f))
                                        }
                                    }
                                }

                                item(key = "system_sleep") {
                                    SettingCard {
                                        SectionLabel(
                                            if (sleepRemainingMin > 0) "睡眠定时（剩 $sleepRemainingMin 分钟）" else "睡眠定时",
                                        )
                                                                                OptionGrid(
                                            items = listOf(0 to "关闭", 15 to "15分", 30 to "30分", 60 to "60分"),
                                            columns = 4,
                                            selected = { (min, _) -> (min == 0 && sleepRemainingMin == 0) || (min > 0 && sleepRemainingMin in (min - 14)..min) },
                                            label = { it.second },
                                            onSelect = { onSetSleepMinutes(it.first) },
                                        )
                                    }
                                }

                                item(key = "system_gesture") {
                                    SettingCard {
                                        SectionLabel("手势与快捷开关")
                                        SettingSwitchRow("防误触锁（禁用手势）", settings.touchLockEnabled) {
                                            onUpdate(settings.copy(touchLockEnabled = it))
                                        }
                                        SettingSwitchRow("下拉快捷开关磁贴", settings.quickTileEnabled) {
                                            onUpdate(settings.copy(quickTileEnabled = it))
                                        }
                                    }
                                }

                                item(key = "system_about") {
                                    SettingCard {
                                        SectionLabel("关于与法律")
                                        DiagnosticActionRow(
                                            label = "功能简介",
                                            hint = "了解本应用",
                                            onClick = { infoPage = InfoPage.INTRO },
                                        )
                                        HorizontalDivider(color = SubtleDivider, thickness = 0.6.dp)
                                        DiagnosticActionRow(
                                            label = "作者与反馈",
                                            hint = "微信 · 邮箱",
                                            onClick = { infoPage = InfoPage.AUTHOR },
                                        )
                                        HorizontalDivider(color = SubtleDivider, thickness = 0.6.dp)
                                        DiagnosticActionRow(
                                            label = "隐私政策",
                                            hint = PrivacyConsent.POLICY_VERSION,
                                            onClick = { infoPage = InfoPage.PRIVACY },
                                        )
                                        HorizontalDivider(color = SubtleDivider, thickness = 0.6.dp)
                                        DiagnosticActionRow(
                                            label = "用户协议",
                                            hint = "查看",
                                            onClick = { infoPage = InfoPage.TERMS },
                                        )
                                        HorizontalDivider(color = SubtleDivider, thickness = 0.6.dp)
                                        DiagnosticActionRow(
                                            label = "免责声明",
                                            hint = "建议阅读",
                                            onClick = { infoPage = InfoPage.DISCLAIMER },
                                        )
                                        HorizontalDivider(color = SubtleDivider, thickness = 0.6.dp)
                                        DiagnosticActionRow(
                                            label = "隐私授权",
                                            hint = if (consentStatus == PrivacyConsent.STATUS_ACCEPTED)
                                                "已同意 ${PrivacyConsent.POLICY_VERSION}"
                                            else "未开启自动上报",
                                            onClick = {
                                                if (consentStatus == PrivacyConsent.STATUS_ACCEPTED) {
                                                    showRevokeConsent = true
                                                } else {
                                                    showConsentDialog = true
                                                }
                                            },
                                        )
                                    }
                                }

                                item(key = "system_diag") {
                                    SettingCard {
                                        SectionLabel("诊断与帮助")
                                        val updateHint = when {
                                            com.music.spectrum.update.AppUpdater.checking -> "正在检查…"
                                            com.music.spectrum.update.AppUpdater.phase is com.music.spectrum.update.UpdatePhase.Downloading ->
                                                "下载中 ${(com.music.spectrum.update.AppUpdater.phase as com.music.spectrum.update.UpdatePhase.Downloading).percent}%"
                                            com.music.spectrum.update.AppUpdater.latest != null ->
                                                "发现 v${com.music.spectrum.update.AppUpdater.latest!!.versionName}"
                                            else ->
                                                "当前 v${com.music.spectrum.update.AppUpdater.currentVersionName(context)}"
                                        }
                                        UpdatePrimaryButton(
                                            hint = updateHint,
                                            hasUpdate = com.music.spectrum.update.AppUpdater.latest != null,
                                            busy = com.music.spectrum.update.AppUpdater.checking,
                                            onClick = {
                                                com.music.spectrum.update.AppUpdater.check(context, true)
                                            },
                                        )
                                        Spacer(Modifier.height(2.dp))
                                        DiagnosticActionRow(
                                            label = "新手引导",
                                            hint = "再看一次",
                                            onClick = onShowGuide,
                                        )
                                        HorizontalDivider(color = SubtleDivider, thickness = 0.6.dp)
                                        DiagnosticActionRow(
                                            label = "导出诊断日志",
                                            hint = "分享给开发者",
                                            onClick = { com.music.spectrum.diagnostics.DiagnosticShare.shareLog(context) },
                                        )
                                        DiagnosticActionRow(
                                            label = "上传诊断日志",
                                            hint = "立即上报",
                                            onClick = {
                                                android.widget.Toast.makeText(context, "正在上传日志…", android.widget.Toast.LENGTH_SHORT).show()
                                                com.music.spectrum.diagnostics.LogUploader.uploadLogsAsync(
                                                    "manual",
                                                    userInitiated = true,
                                                ) { success, message ->
                                                    android.widget.Toast.makeText(
                                                        context,
                                                        if (success) "日志已上传" else "上传失败：$message",
                                                        android.widget.Toast.LENGTH_LONG,
                                                    ).show()
                                                }
                                            },
                                        )
                                        HorizontalDivider(color = SubtleDivider, thickness = 0.6.dp)
                                        SettingSwitchRow(
                                            label = "更新使用统计",
                                            checked = settings.updateStatsEnabled,
                                            onCheckedChange = { onUpdate(settings.copy(updateStatsEnabled = it)) },
                                        )
                                        Text(
                                            text = "新版本第一次启动时上报一条匿名统计，只包含版本号与时间，不含设备信息、账号或音频内容。关掉即停止上报。",
                                            color = Color(0x8FFFFFFF),
                                            fontSize = 11.sp,
                                            lineHeight = 16.sp,
                                        )
                                    }
                                }

                                item(key = "system_reset") {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(Color(0x24FF5252))
                                            .border(0.8.dp, Color(0x66FF8A80), RoundedCornerShape(14.dp))
                                            .clickable { showResetDialog = true }
                                            .padding(vertical = 10.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = "恢复默认设置",
                                            color = DangerSoft,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Medium,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            containerColor = Color(0xEE101C26),
            title = {
                Text(
                    text = "恢复默认设置？",
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            },
            text = {
                Text(
                    text = "将把频谱效果、配色、灯光、律动、时钟、性能档位及收藏色槽全部恢复为初始默认状态。",
                    color = Color(0xCCFFFFFF),
                    fontSize = 13.sp,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showResetDialog = false
                        onResetDefaults()
                    },
                ) {
                    Text("确定恢复", color = DangerSoft, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetDialog = false }) {
                    Text("取消", color = AccentCyan)
                }
            },
        )
    }

    infoPage?.let { page ->
        InfoDialogHost(page = page, onClose = { infoPage = null })
    }

    if (showRevokeConsent) {
        AlertDialog(
            onDismissRequest = { showRevokeConsent = false },
            containerColor = Color(0xEE101C26),
            title = {
                Text(
                    text = "撤回隐私授权？",
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            },
            text = {
                Text(
                    text = "撤回后，崩溃与错误日志将不再自动上传，也不会在启动时静默检查更新。你仍可在本页手动上传日志或检查更新，本地频谱功能不受影响。",
                    color = Color(0xCCFFFFFF),
                    fontSize = 13.sp,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        PrivacyConsent.reset(context)
                        consentStatus = PrivacyConsent.STATUS_UNKNOWN
                        showRevokeConsent = false
                    },
                ) {
                    Text("撤回授权", color = DangerSoft, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showRevokeConsent = false }) {
                    Text("取消", color = AccentCyan)
                }
            },
        )
    }

    // 从设置重新授权：打开同意门；查看完整政策时（infoPage 非空）暂时让位于文档弹窗。
    if (showConsentDialog && infoPage == null) {
        PrivacyConsentDialog(
            onAccept = {
                PrivacyConsent.accept(context)
                com.music.spectrum.diagnostics.UpdateStats.reportIfNeeded(context)
                consentStatus = PrivacyConsent.STATUS_ACCEPTED
                showConsentDialog = false
            },
            onDecline = {
                PrivacyConsent.decline(context)
                consentStatus = PrivacyConsent.STATUS_DECLINED
                showConsentDialog = false
            },
            onShowDoc = { infoPage = it },
        )
    }
}

@Composable
private fun ExpandableCard(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(CardBg)
            .border(0.7.dp, SubtleBorder, RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = title,
                color = AccentCyan,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = if (expanded) "收起 ▲" else "展开 ▼",
                color = Color(0xB8DDF6FF),
                fontSize = 11.sp,
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(tween(150)) + fadeIn(tween(150)),
            exit = shrinkVertically(tween(120)) + fadeOut(tween(100)),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                HorizontalDivider(color = SubtleDivider, thickness = 0.6.dp)
                content()
            }
        }
    }
}

@Composable
private fun SettingCard(
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(CardBg)
            .border(0.7.dp, SubtleBorder, RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        content()
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        color = AccentCyan,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun SelectPill(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bg = if (selected) Color(0x30FFFFFF) else Color(0x1DFFFFFF)
    val border = if (selected) Color(0x99CCF6FF) else Color(0x3DFFFFFF)
    val fg = if (selected) Color.White else Color(0xE6FFFFFF)
    Text(
        text = text,
        color = fg,
        fontSize = 12.sp,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        textAlign = TextAlign.Center,
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .border(if (selected) 1.2.dp else 0.75.dp, border, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
    )
}

@Composable
private fun <T> OptionGrid(
    items: List<T>,
    columns: Int,
    selected: (T) -> Boolean,
    label: (T) -> String,
    onSelect: (T) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        items.chunked(columns).forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                rowItems.forEach { option ->
                    SelectPill(
                        text = label(option),
                        selected = selected(option),
                        onClick = { onSelect(option) },
                        modifier = Modifier.weight(1f),
                    )
                }
                // 末行不足时补等宽空位，保证每个胶囊宽度一致、网格对齐
                repeat(columns - rowItems.size) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun SettingSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = label, color = Color(0xE6FFFFFF), fontSize = 13.sp)
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = AccentCyan,
                checkedTrackColor = Color(0x4400E5FF),
                uncheckedThumbColor = Color(0xFFAAAAAA),
                uncheckedTrackColor = Color(0x22FFFFFF),
            ),
        )
    }
}

@Composable
private fun SettingSliderRow(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    formatValue: (Float) -> String,
    onValueCommit: (Float) -> Unit,
) {
    var localValue by remember { mutableFloatStateOf(value) }
    LaunchedEffect(value) {
        localValue = value
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(text = label, color = Color(0xE6FFFFFF), fontSize = 12.sp)
            Text(
                text = formatValue(localValue),
                color = AccentCyan,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
        }
        Slider(
            value = localValue,
            onValueChange = { localValue = it },
            onValueChangeFinished = { onValueCommit(localValue) },
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = AccentCyan,
                activeTrackColor = Color(0xCC00E5FF),
                inactiveTrackColor = Color(0x33FFFFFF),
            ),
        )
    }
}

@Composable
private fun CustomRgbColorPicker(
    hueStart: Float,
    hueSpan: Float,
    isCustomActive: Boolean,
    onSelectHue: (Float) -> Unit,
    onSelectSpan: (Float) -> Unit,
) {
    var localHue by remember { mutableFloatStateOf(hueStart) }
    LaunchedEffect(hueStart) { localHue = hueStart }
    val previewColor = SpectrumColorPalette.hsvColor(localHue, 0.92f, 1f)
    val swatches = remember {
        listOf(0f, 28f, 52f, 125f, 182f, 218f, 275f, 322f)
    }
    val rainbowColors = remember {
        listOf(
            Color(0xFFFF2A2A),
            Color(0xFFFF9800),
            Color(0xFFFFEB3B),
            Color(0xFF00E676),
            Color(0xFF00E5FF),
            Color(0xFF2979FF),
            Color(0xFFD500F9),
            Color(0xFFFF2A2A),
        )
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (isCustomActive) "自定义 RGB 色相" else "快捷自定义颜色",
                color = Color(0xE6FFFFFF),
                fontSize = 12.sp,
            )
            Box(
                modifier = Modifier
                    .size(16.dp)
                    .clip(CircleShape)
                    .background(previewColor)
                    .border(1.dp, Color.White, CircleShape),
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(30.dp),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .clip(RoundedCornerShape(5.dp)),
            ) {
                drawRect(brush = Brush.horizontalGradient(colors = rainbowColors))
            }
            Slider(
                value = localHue,
                onValueChange = {
                    localHue = it
                    SpectrumColorPalette.customHueStart = it
                },
                onValueChangeFinished = { onSelectHue(localHue) },
                valueRange = 0f..360f,
                colors = SliderDefaults.colors(
                    thumbColor = previewColor,
                    activeTrackColor = Color.Transparent,
                    inactiveTrackColor = Color.Transparent,
                ),
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            swatches.forEach { h ->
                val c = SpectrumColorPalette.hsvColor(h, 0.90f, 1f)
                val selected = isCustomActive && kotlin.math.abs(localHue - h) < 12f
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(c)
                        .border(
                            width = if (selected) 1.6.dp else 0.7.dp,
                            color = if (selected) Color.White else Color(0x55FFFFFF),
                            shape = RoundedCornerShape(6.dp),
                        )
                        .clickable {
                            localHue = h
                            onSelectHue(h)
                        },
                )
            }
        }

        if (isCustomActive) {
            SettingSliderRow(
                label = "配色渐变跨度",
                value = hueSpan,
                range = 0f..360f,
                formatValue = { if (it < 5f) "纯单色" else "${it.roundToInt()}°" },
                onValueCommit = { onSelectSpan(it) },
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ColorPresetSlotsRow(
    slotsRaw: String,
    onApply: (Float, Float) -> Unit,
    onSave: (String) -> Unit,
) {
    val parsed = remember(slotsRaw) {
        val parts = slotsRaw.split(";").mapNotNull { entry ->
            val p = entry.split(",")
            val h = p.getOrNull(0)?.toFloatOrNull()
            val s = p.getOrNull(1)?.toFloatOrNull()
            if (h != null && s != null) h.coerceIn(0f, 360f) to s.coerceIn(0f, 360f) else null
        }
        List(3) { idx -> parts.getOrNull(idx) ?: (listOf(0f, 280f, 185f)[idx] to 100f) }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "收藏色槽",
            color = Color(0xCCFFFFFF),
            fontSize = 11.sp,
        )
        parsed.forEachIndexed { idx, (hue, span) ->
            val c1 = SpectrumColorPalette.hsvColor(hue, 0.9f, 1f)
            val c2 = SpectrumColorPalette.hsvColor((hue + span * 0.5f) % 360f, 0.9f, 1f)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(24.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Brush.horizontalGradient(listOf(c1, c2)))
                    .border(0.8.dp, Color(0x77FFFFFF), RoundedCornerShape(8.dp))
                    .combinedClickable(
                        onClick = { onApply(hue, span) },
                        onLongClick = {
                            val next = parsed.toMutableList()
                            next[idx] = SpectrumColorPalette.customHueStart to SpectrumColorPalette.customHueSpan
                            onSave(next.joinToString(";") { "${it.first.roundToInt()},${it.second.roundToInt()}" })
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "槽${idx + 1}",
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun ActionTile(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        color = Color(0xE6FFFFFF),
        fontSize = 12.sp,
        textAlign = TextAlign.Center,
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0x28FFFFFF))
            .border(0.8.dp, Color(0x4DFFFFFF), RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 11.dp),
    )
}

/**
 * “检查更新”主按钮：亮色渐变 + 深色粗体字，在深色半透明面板里最扎眼。
 * 已经查到新版时整块换成暖色渐变并直接写“立即更新到 vX”，不用再让人去找。
 */
@Composable
private fun UpdatePrimaryButton(
    hint: String,
    hasUpdate: Boolean,
    busy: Boolean,
    onClick: () -> Unit,
) {
    val gradient = if (hasUpdate) {
        listOf(Color(0xFFFFA53D), Color(0xFFFF6B8B))
    } else if (busy) {
        listOf(Color(0xFF9FE8FF), Color(0xFF7FB6FF))
    } else {
        listOf(Color(0xFF4AF2FF), Color(0xFF3E8BFF))
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Brush.linearGradient(gradient))
            .border(1.dp, Color(0x99FFFFFF), RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (busy) "⟳" else if (hasUpdate) "↓" else "⟳",
            color = Color(0xFF061018),
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = when {
                busy -> "正在检查更新…"
                hasUpdate -> "立即更新"
                else -> "检查更新"
            },
            color = Color(0xFF061018),
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.weight(1f))
        Text(
            text = hint,
            color = Color(0xCC061018),
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
    }
    Spacer(Modifier.height(10.dp))
}

@Composable
private fun DiagnosticActionRow(
    label: String,
    hint: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = label, color = Color(0xE6FFFFFF), fontSize = 13.sp)
        Text(
            text = hint,
            color = Color(0xFF42F0FF),
            fontSize = 12.sp,
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0x28FFFFFF))
                .border(0.8.dp, Color(0x66CCF6FF), RoundedCornerShape(10.dp))
                .padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}
