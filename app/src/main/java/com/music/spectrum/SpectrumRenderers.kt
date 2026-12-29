package com.music.spectrum

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * 频谱绘制帧上下文（复用对象，减少每帧分配）
 */
class SpectrumRenderContext(
    val bands: FloatArray,
    val peakCaps: FloatArray,
    val settings: SpectrumSettings,
    val phaseDeg: Float,
    val timeSec: Float,
    val bassPulse: Float,
    val driftOffset: Offset,
    val baselineAlpha: Float,
)

/**
 * 独立于 Compose 的上升星尘粒子
 */
class SparkParticle(
    var xNorm: Float = 0f,
    var yNorm: Float = 0f,
    var vy: Float = 0f,
    var vx: Float = 0f,
    var life: Float = 0f,
    var radius: Float = 1.6f,
    var hueOffset: Float = 0f,
)

/**
 * 频谱渲染器统一策略接口
 */
interface SpectrumRenderer {
    fun draw(scope: DrawScope, ctx: SpectrumRenderContext)
}

/**
 * 纯 2D 频谱渲染器集合与工厂
 * 全部渲染器共享预分配 Path 与全宽布局（左右仅保留 10dp 小边距）
 */
object SpectrumRenderers {

    private val sharedPath = Path()
    private val sharedPath2 = Path()
    private val particles = Array(110) { SparkParticle() }
    private var lastParticleTime = 0f

    fun create(style: SpectrumStyle): SpectrumRenderer = when (style) {
        SpectrumStyle.CLASSIC_PEAKS -> ClassicPeaksRenderer
        SpectrumStyle.RGB_FLOW_PEAKS -> RgbFlowPeaksRenderer
        SpectrumStyle.SYMMETRIC_MIRROR -> SymmetricMirrorRenderer
        SpectrumStyle.BARS_EQ -> BarsEqRenderer
        SpectrumStyle.WINAMP_LED -> WinampLedRenderer
        SpectrumStyle.PILL_CAPSULES -> PillCapsulesRenderer
        SpectrumStyle.DOT_MATRIX -> DotMatrixRenderer
        SpectrumStyle.NEON_WINGS -> NeonWingsRenderer
        SpectrumStyle.FIRE_WALL -> FireWallRenderer
    }

    /** 新样式统一取色：开流光走主题/自定义色相，关流光回退经典频谱配色 */
    private fun accentColor(
        ctx: SpectrumRenderContext,
        xNorm: Float,
        energy: Float,
        alpha: Float = 1f,
    ): Color {
        val e = energy.coerceIn(0f, 1f)
        val theme = ctx.settings.rgbTheme
        // 只要选了具体主题（含自定义色相），即使关掉流光也让颜色跟主题走，只是相位不流动；
        // 仅"关流光 + 彩虹主题"才回退经典彩虹，保持老观感。
        return if (ctx.settings.rgbFlowEnabled || theme != RgbTheme.RAINBOW) {
            val phase = if (ctx.settings.rgbFlowEnabled) ctx.phaseDeg else 0f
            SpectrumColorPalette.sampleColor(theme, xNorm, e, phase, alpha)
        } else {
            SpectrumColorPalette.classicPeakColor(e, alpha)
        }
    }

    /** 火舌/火墙用的白热根部色（跟随主色相轻微染色，避免死白） */
    private fun hotCoreColor(ctx: SpectrumRenderContext, xNorm: Float, alpha: Float): Color {
        val base = accentColor(ctx, xNorm, 1f, alpha)
        return Color(
            red = (base.red * 0.55f + 0.45f).coerceIn(0f, 1f),
            green = (base.green * 0.55f + 0.45f).coerceIn(0f, 1f),
            blue = (base.blue * 0.55f + 0.45f).coerceIn(0f, 1f),
            alpha = alpha.coerceIn(0f, 1f),
        )
    }

    private fun DrawScope.horizontalBounds(): Pair<Float, Float> {
        val pad = SpectrumConfig.HORIZONTAL_PADDING_DP * density
        val width = (size.width - pad * 2f).coerceAtLeast(1f)
        return pad to width
    }

    private fun DrawScope.drawBassBackdropGlow(ctx: SpectrumRenderContext, baseY: Float) {
        if (!ctx.settings.beatGlowEnabled || ctx.bassPulse <= 0.03f) return
        val intensity = (ctx.bassPulse * 0.24f).coerceIn(0f, 0.26f)
        val glowColor = if (ctx.settings.rgbFlowEnabled) {
            SpectrumColorPalette.sampleColor(ctx.settings.rgbTheme, 0.5f, 0.8f, ctx.phaseDeg, alpha = intensity)
        } else {
            Color(0xFF00E5FF).copy(alpha = intensity)
        }
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(glowColor, Color.Transparent),
                center = Offset(size.width * 0.5f, baseY),
                radius = max(size.width * 0.55f, size.height * 0.65f),
            ),
            topLeft = Offset.Zero,
            size = size,
        )
    }

    private fun DrawScope.drawGlowingBaseline(
        startX: Float,
        drawW: Float,
        baseY: Float,
        ctx: SpectrumRenderContext,
    ) {
        val driftY = baseY + ctx.driftOffset.y * 0.6f
        val lineColor = if (ctx.settings.rgbFlowEnabled) {
            SpectrumColorPalette.sampleColor(ctx.settings.rgbTheme, 0.5f, 0.5f, ctx.phaseDeg, alpha = ctx.baselineAlpha)
        } else {
            Color(0xFF8EEFFF).copy(alpha = ctx.baselineAlpha)
        }
        drawLine(
            color = lineColor,
            start = Offset(startX, driftY),
            end = Offset(startX + drawW, driftY),
            strokeWidth = 1.2f,
        )
    }

    private fun DrawScope.drawReflectionHalo(
        startX: Float,
        drawW: Float,
        baseY: Float,
        maxReflectH: Float,
        ctx: SpectrumRenderContext,
    ) {
        if (!ctx.settings.showReflection) return
        val s = ctx.settings.reflectionStrength.coerceIn(0.1f, 1.0f)
        val pulseBoost = if (ctx.settings.beatGlowEnabled) 1f + ctx.bassPulse * 0.35f else 1f
        val alphaTop = (0.34f * s * pulseBoost).coerceIn(0f, 0.52f)
        val colorTop = if (ctx.settings.rgbFlowEnabled) {
            SpectrumColorPalette.sampleColor(ctx.settings.rgbTheme, 0.5f, 0.3f, ctx.phaseDeg, alpha = alphaTop)
        } else {
            Color(0xFF00E6A8).copy(alpha = alphaTop)
        }
        val colorMid = colorTop.copy(alpha = alphaTop * 0.38f)
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(colorTop, colorMid, Color.Transparent),
                startY = baseY + 1f,
                endY = baseY + maxReflectH,
            ),
            topLeft = Offset(startX, baseY + 1f),
            size = Size(drawW, maxReflectH),
        )
    }

    private fun updateAndDrawSparks(
        scope: DrawScope,
        startX: Float,
        drawW: Float,
        baseY: Float,
        maxH: Float,
        ctx: SpectrumRenderContext,
        useRgb: Boolean,
    ) {
        val bands = ctx.bands
        val n = bands.size
        if (n <= 0) return
        val dt = if (ctx.timeSec < lastParticleTime || ctx.timeSec - lastParticleTime > 0.5f) {
            0.016f
        } else {
            (ctx.timeSec - lastParticleTime).coerceIn(0.008f, 0.05f)
        }
        lastParticleTime = ctx.timeSec
        // 从高能峰顶发射微粒
        for (p in particles) {
            if (p.life <= 0f) {
                val idx = Random.nextInt(n)
                val v = bands[idx]
                if (v > 0.30f && Random.nextFloat() < 0.25f) {
                    p.xNorm = idx.toFloat() / (n - 1).coerceAtLeast(1)
                    p.yNorm = v
                    p.vy = 0.08f + v * 0.16f
                    p.vx = (Random.nextFloat() - 0.5f) * 0.03f
                    p.life = 0.65f + Random.nextFloat() * 0.55f
                    p.radius = 1.2f + Random.nextFloat() * 1.6f
                    p.hueOffset = Random.nextFloat() * 35f
                }
            } else {
                p.life -= dt * 1.15f
                p.xNorm = (p.xNorm + p.vx * dt).coerceIn(0f, 1f)
                p.yNorm = (p.yNorm + p.vy * dt).coerceAtMost(1.32f)
                val x = startX + p.xNorm * drawW
                val y = baseY - p.yNorm * maxH
                val a = p.life.coerceIn(0f, 1f) * 0.85f
                val color = if (useRgb) {
                    SpectrumColorPalette.sampleColor(ctx.settings.rgbTheme, p.xNorm, 0.9f, ctx.phaseDeg + p.hueOffset, a)
                } else {
                    Color.White.copy(alpha = a)
                }
                scope.drawCircle(color = color, radius = p.radius, center = Offset(x, y))
            }
        }
    }


    /** 1. 经典多峰彩虹（原图风格 + 白色颗粒峰顶 + 全宽底部青绿倒影） */
    private object ClassicPeaksRenderer : SpectrumRenderer {
        override fun draw(scope: DrawScope, ctx: SpectrumRenderContext) = with(scope) {
            val (startX, drawW) = horizontalBounds()
            val baseY = size.height * 0.72f
            val maxH = size.height * 0.52f
            val n = min(ctx.bands.size, ctx.peakCaps.size)
            if (n <= 0) return@with
            val step = drawW / (n - 1).coerceAtLeast(1)

            drawBassBackdropGlow(ctx, baseY)
            drawReflectionHalo(startX, drawW, baseY, size.height * 0.19f, ctx)

            // 连续底色填充（跟随配色，关闭流光时自动回退经典青绿）
            sharedPath.reset()
            sharedPath.moveTo(startX, baseY)
            for (i in 0 until n) {
                val x = startX + i * step
                val y = baseY - ctx.bands[i] * maxH
                sharedPath.lineTo(x, y)
            }
            sharedPath.lineTo(startX + drawW, baseY)
            sharedPath.close()
            drawPath(
                path = sharedPath,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        accentColor(ctx, 0.42f, 0.85f, 0.40f),
                        accentColor(ctx, 0.42f, 0.55f, 0.14f),
                        Color.Transparent,
                    ),
                    startY = baseY - maxH * 0.4f,
                    endY = baseY,
                ),
            )

            // 锐利多峰彩虹尖峰
            val halfBase = max(step * 0.62f, 2.2f)
            for (i in 0 until n) {
                val v = ctx.bands[i]
                val cx = startX + i * step
                val peakY = baseY - v * maxH
                if (v > 0.015f) {
                    val left = (cx - halfBase).coerceAtLeast(startX)
                    val right = (cx + halfBase).coerceAtMost(startX + drawW)
                    sharedPath2.reset()
                    sharedPath2.moveTo(left, baseY)
                    sharedPath2.lineTo(cx, peakY)
                    sharedPath2.lineTo(right, baseY)
                    sharedPath2.close()

                    val xNorm = if (n > 1) i.toFloat() / (n - 1) else 0.5f
                    val topColor = accentColor(ctx, xNorm, v, 1f)
                    val midColor = accentColor(ctx, xNorm, v * 0.5f, 1f)
                    drawPath(
                        path = sharedPath2,
                        brush = Brush.verticalGradient(
                            colors = listOf(topColor, midColor, accentColor(ctx, xNorm, 0.12f, 1f)),
                            startY = peakY,
                            endY = baseY,
                        ),
                    )
                }

                // 白色峰值保持颗粒点
                val capV = ctx.peakCaps[i]
                if (capV > 0.03f) {
                    val capY = baseY - capV * maxH - 3f
                    drawCircle(
                        color = Color.White.copy(alpha = (0.45f + capV * 0.55f).coerceIn(0f, 1f)),
                        radius = 1.6f,
                        center = Offset(cx, capY),
                    )
                }
            }

            updateAndDrawSparks(this, startX, drawW, baseY, maxH, ctx, useRgb = ctx.settings.rgbFlowEnabled || ctx.settings.rgbTheme != RgbTheme.RAINBOW)
            drawGlowingBaseline(startX, drawW, baseY, ctx)
        }
    }

    /** 2. 星雨流光（彩色细尖峰 + 星点飘落，HSV 色相随时间与频段连续流动） */
    private object RgbFlowPeaksRenderer : SpectrumRenderer {
        override fun draw(scope: DrawScope, ctx: SpectrumRenderContext) = with(scope) {
            val (startX, drawW) = horizontalBounds()
            val baseY = size.height * 0.72f
            val maxH = size.height * 0.54f
            val n = min(ctx.bands.size, ctx.peakCaps.size)
            if (n <= 0) return@with
            val step = drawW / (n - 1).coerceAtLeast(1)

            drawBassBackdropGlow(ctx, baseY)
            drawReflectionHalo(startX, drawW, baseY, size.height * 0.19f, ctx)

            val halfBase = max(step * 0.68f, 2.5f)
            for (i in 0 until n) {
                val xNorm = i.toFloat() / (n - 1).coerceAtLeast(1)
                val v = ctx.bands[i]
                val cx = startX + i * step
                val peakY = baseY - v * maxH

                if (v > 0.015f) {
                    val left = (cx - halfBase).coerceAtLeast(startX)
                    val right = (cx + halfBase).coerceAtMost(startX + drawW)
                    sharedPath.reset()
                    sharedPath.moveTo(left, baseY)
                    sharedPath.lineTo(cx, peakY)
                    sharedPath.lineTo(right, baseY)
                    sharedPath.close()

                    val topC = SpectrumColorPalette.sampleColor(ctx.settings.rgbTheme, xNorm, v, ctx.phaseDeg)
                    val baseC = SpectrumColorPalette.sampleColor(ctx.settings.rgbTheme, xNorm, 0.25f, ctx.phaseDeg + 28f, alpha = 0.85f)
                    drawPath(
                        path = sharedPath,
                        brush = Brush.verticalGradient(
                            colors = listOf(topC, baseC),
                            startY = peakY,
                            endY = baseY,
                        ),
                    )
                }

                val capV = ctx.peakCaps[i]
                if (capV > 0.03f) {
                    val capY = baseY - capV * maxH - 3.5f
                    drawCircle(
                        color = SpectrumColorPalette.sampleColor(ctx.settings.rgbTheme, xNorm, 1f, ctx.phaseDeg + 20f, 0.95f),
                        radius = 1.9f,
                        center = Offset(cx, capY),
                    )
                }
            }

            updateAndDrawSparks(this, startX, drawW, baseY, maxH, ctx, useRgb = true)
            drawGlowingBaseline(startX, drawW, baseY, ctx)
        }
    }

    /** 3. 上下对称镜像 */
    private object SymmetricMirrorRenderer : SpectrumRenderer {
        override fun draw(scope: DrawScope, ctx: SpectrumRenderContext) = with(scope) {
            val (startX, drawW) = horizontalBounds()
            if (ctx.bands.isEmpty()) return@with
            val centerY = size.height * 0.50f
            val maxH = size.height * 0.40f
            val barCount = if (ctx.settings.performanceMode == PerformanceMode.POWER_SAVE) 56 else 96
            val step = drawW / barCount
            val barW = max(step * 0.62f, 2f)

            drawBassBackdropGlow(ctx, centerY)

            for (i in 0 until barCount) {
                val xNorm = i.toFloat() / (barCount - 1).coerceAtLeast(1)
                val bandIdx = (xNorm * (ctx.bands.size - 1)).toInt()
                val v = ctx.bands[bandIdx]
                val h = max(v * maxH, 2.5f)
                val left = startX + i * step + (step - barW) * 0.5f

                val cMain = if (ctx.settings.rgbFlowEnabled) {
                    SpectrumColorPalette.sampleColor(ctx.settings.rgbTheme, xNorm, v, ctx.phaseDeg)
                } else {
                    SpectrumColorPalette.classicPeakColor(v)
                }
                val mirrorAlpha = if (ctx.settings.showReflection) ctx.settings.reflectionStrength * 0.65f else 0f

                drawRoundRect(
                    color = cMain,
                    topLeft = Offset(left, centerY - h),
                    size = Size(barW, h),
                    cornerRadius = CornerRadius(barW * 0.5f, barW * 0.5f),
                )
                if (mirrorAlpha > 0.02f) {
                    drawRoundRect(
                        color = cMain.copy(alpha = mirrorAlpha),
                        topLeft = Offset(left, centerY + 2f),
                        size = Size(barW, h * 0.85f),
                        cornerRadius = CornerRadius(barW * 0.5f, barW * 0.5f),
                    )
                }
            }
            drawGlowingBaseline(startX, drawW, centerY, ctx)
        }
    }

    /** 4. 圆角柱状均衡器（带峰值保持横条） */
    private object BarsEqRenderer : SpectrumRenderer {
        override fun draw(scope: DrawScope, ctx: SpectrumRenderContext) = with(scope) {
            val (startX, drawW) = horizontalBounds()
            if (ctx.bands.isEmpty() || ctx.peakCaps.isEmpty()) return@with
            val baseY = size.height * 0.74f
            val maxH = size.height * 0.56f
            val barCount = if (ctx.settings.performanceMode == PerformanceMode.POWER_SAVE) 40 else 64
            val step = drawW / barCount
            val barW = max(step * 0.66f, 3f)

            drawBassBackdropGlow(ctx, baseY)
            drawReflectionHalo(startX, drawW, baseY, size.height * 0.16f, ctx)

            for (i in 0 until barCount) {
                val xNorm = i.toFloat() / (barCount - 1).coerceAtLeast(1)
                val bandIdx = (xNorm * (ctx.bands.size - 1)).toInt()
                val v = ctx.bands[bandIdx]
                val capV = ctx.peakCaps[bandIdx]
                val h = max(v * maxH, 3f)
                val left = startX + i * step + (step - barW) * 0.5f
                val top = baseY - h

                val topColor = if (ctx.settings.rgbFlowEnabled) {
                    SpectrumColorPalette.sampleColor(ctx.settings.rgbTheme, xNorm, v, ctx.phaseDeg)
                } else {
                    SpectrumColorPalette.classicPeakColor(v)
                }
                val botColor = if (ctx.settings.rgbFlowEnabled) {
                    SpectrumColorPalette.sampleColor(ctx.settings.rgbTheme, xNorm, 0.25f, ctx.phaseDeg + 25f, 0.9f)
                } else {
                    Color(0xFF00D4FF)
                }

                drawRoundRect(
                    brush = Brush.verticalGradient(listOf(topColor, botColor), startY = top, endY = baseY),
                    topLeft = Offset(left, top),
                    size = Size(barW, h),
                    cornerRadius = CornerRadius(barW * 0.45f, barW * 0.45f),
                )

                if (capV > 0.03f) {
                    val capY = baseY - capV * maxH - 4f
                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.88f),
                        topLeft = Offset(left, capY),
                        size = Size(barW, 2.8f),
                        cornerRadius = CornerRadius(1.4f, 1.4f),
                    )
                }
            }
            drawGlowingBaseline(startX, drawW, baseY, ctx)
        }
    }

    /** 6. 经典LED阶梯（Winamp 三色段 + 白色 Peak Hold 峰值帽） */
    private object WinampLedRenderer : SpectrumRenderer {
        override fun draw(scope: DrawScope, ctx: SpectrumRenderContext) = with(scope) {
            val (startX, drawW) = horizontalBounds()
            val baseY = size.height * 0.78f
            val maxH = size.height * 0.56f
            val powerSave = ctx.settings.performanceMode == PerformanceMode.POWER_SAVE
            val colCount = if (powerSave) 24 else 36
            val rows = if (powerSave) 16 else 22
            val colStep = drawW / colCount
            val barW = colStep * 0.76f
            val rowStep = maxH / rows
            val segH = rowStep * 0.72f
            val bandCount = ctx.bands.size.coerceAtLeast(1)

            drawBassBackdropGlow(ctx, baseY)
            drawGlowingBaseline(startX, drawW, baseY, ctx)

            val green = Color(0xFF00E676)
            val yellow = Color(0xFFFFD600)
            val red = Color(0xFFFF3D00)
            val dimCell = Color(0xFF161616)

            for (c in 0 until colCount) {
                val frac = c.toFloat() / (colCount - 1).coerceAtLeast(1)
                val bIdx = (frac * (bandCount - 1)).toInt().coerceIn(0, bandCount - 1)
                val v = ctx.bands[bIdx].coerceIn(0f, 1f)
                val pk = ctx.peakCaps[bIdx].coerceIn(0f, 1f)
                val lit = (v * rows).toInt().coerceIn(0, rows)
                val x = startX + c * colStep + (colStep - barW) * 0.5f

                for (r in 0 until rows) {
                    val y = baseY - (r + 1) * rowStep + (rowStep - segH) * 0.5f
                    if (r < lit) {
                        val hFrac = r.toFloat() / rows
                        val col = if (ctx.settings.rgbFlowEnabled) {
                            SpectrumColorPalette.sampleColor(ctx.settings.rgbTheme, frac, hFrac, ctx.phaseDeg, alpha = 0.94f)
                        } else {
                            when {
                                hFrac < 0.60f -> green
                                hFrac < 0.84f -> yellow
                                else -> red
                            }
                        }
                        drawRoundRect(
                            color = col,
                            topLeft = Offset(x, y),
                            size = Size(barW, segH),
                            cornerRadius = CornerRadius(2f, 2f),
                        )
                    } else if (!powerSave) {
                        drawRoundRect(
                            color = dimCell,
                            topLeft = Offset(x, y),
                            size = Size(barW, segH),
                            cornerRadius = CornerRadius(2f, 2f),
                        )
                    }
                }
                val pRow = (pk * (rows - 1)).toInt().coerceIn(0, rows - 1)
                if (pk > 0.03f) {
                    val py = baseY - (pRow + 1) * rowStep + (rowStep - segH) * 0.5f
                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.94f),
                        topLeft = Offset(x, py),
                        size = Size(barW, segH),
                        cornerRadius = CornerRadius(2f, 2f),
                    )
                }
                if (ctx.settings.showReflection && lit > 0) {
                    val reflRows = min(lit, 5)
                    for (rr in 0 until reflRows) {
                        val ry = baseY + 4f + rr * rowStep
                        val ra = (1f - rr / 5f) * 0.24f * ctx.settings.reflectionStrength
                        val col = if (ctx.settings.rgbFlowEnabled) {
                            SpectrumColorPalette.sampleColor(ctx.settings.rgbTheme, frac, 0.2f, ctx.phaseDeg, alpha = ra)
                        } else {
                            green.copy(alpha = ra)
                        }
                        drawRoundRect(
                            color = col,
                            topLeft = Offset(x, ry),
                            size = Size(barW, segH),
                            cornerRadius = CornerRadius(2f, 2f),
                        )
                    }
                }
            }
        }
    }




    /** 10. 胶囊音符律动（居中对称圆头胶囊，配色同步系统主题） */
    private object PillCapsulesRenderer : SpectrumRenderer {
        override fun draw(scope: DrawScope, ctx: SpectrumRenderContext) = with(scope) {
            val (startX, drawW) = horizontalBounds()
            val cy = size.height * 0.52f
            val maxH = size.height * 0.56f
            val powerSave = ctx.settings.performanceMode == PerformanceMode.POWER_SAVE
            val count = if (powerSave) 18 else 26
            val step = drawW / count
            val barW = max(5f, step * 0.44f)
            val bandCount = ctx.bands.size.coerceAtLeast(1)
            val phase = if (ctx.settings.rgbFlowEnabled) ctx.phaseDeg else 0f

            drawBassBackdropGlow(ctx, cy)

            for (i in 0 until count) {
                val frac = i.toFloat() / (count - 1).coerceAtLeast(1)
                val bIdx = (frac * (bandCount - 1)).toInt().coerceIn(0, bandCount - 1)
                val v = ctx.bands[bIdx].coerceIn(0f, 1f)
                val bh = max(barW, v * maxH)
                val x = startX + i * step + (step - barW) * 0.5f
                val y = cy - bh * 0.5f
                val alpha = (0.34f + v * 0.62f).coerceIn(0.25f, 0.96f)
                val col = SpectrumColorPalette.sampleColor(ctx.settings.rgbTheme, frac, v, phase, alpha = alpha)

                drawRoundRect(
                    color = col,
                    topLeft = Offset(x, y),
                    size = Size(barW, bh),
                    cornerRadius = CornerRadius(barW * 0.5f, barW * 0.5f),
                )
                if (!powerSave && v > 0.45f) {
                    drawRoundRect(
                        color = Color.White.copy(alpha = ((v - 0.45f) * 0.48f).coerceIn(0f, 0.35f)),
                        topLeft = Offset(x + barW * 0.22f, y + bh * 0.16f),
                        size = Size(barW * 0.56f, bh * 0.68f),
                        cornerRadius = CornerRadius(barW * 0.3f, barW * 0.3f),
                    )
                }
            }
        }
    }

    /** 8. 点阵矩阵：整面圆点墙，能量从底部逐排点亮，未点亮处保留暗色底阵 */
    private object DotMatrixRenderer : SpectrumRenderer {
        override fun draw(scope: DrawScope, ctx: SpectrumRenderContext) = with(scope) {
            val (startX, drawW) = horizontalBounds()
            if (ctx.bands.isEmpty()) return@with
            val u = size.height / 720f
            val baseY = size.height * 0.88f
            val gridH = size.height * 0.66f
            val perf = ctx.settings.performanceMode
            val save = perf == PerformanceMode.POWER_SAVE
            val cols = when (perf) {
                PerformanceMode.FULL -> 64
                PerformanceMode.BALANCED -> 54
                PerformanceMode.POWER_SAVE -> 42
            }
            val rows = if (save) 10 else 13
            val gapX = drawW / (cols - 1).coerceAtLeast(1)
            val gapY = gridH / (rows - 1).coerceAtLeast(1)
            val bandCount = ctx.bands.size
            val dimDot = Color(0xFF8FB4E8).copy(alpha = 0.09f)

            if (!save) drawBassBackdropGlow(ctx, baseY)

            for (c in 0 until cols) {
                val frac = c.toFloat() / (cols - 1).coerceAtLeast(1)
                val bIdx = (frac * (bandCount - 1)).toInt().coerceIn(0, bandCount - 1)
                val v = ctx.bands[bIdx].coerceIn(0f, 1f)
                val lit = v * rows
                val x = startX + c * gapX
                for (r in 0 until rows) {
                    val fromBottom = rows - 1 - r
                    val y = baseY - fromBottom * gapY
                    if (fromBottom < lit) {
                        val heat = 1f - fromBottom.toFloat() / rows
                        val rad = (2.6f + heat * 4.4f) * u
                        if (!save) {
                            drawCircle(
                                color = accentColor(ctx, frac, 0.7f, 0.10f + heat * 0.16f),
                                radius = rad * 2f,
                                center = Offset(x, y),
                            )
                        }
                        drawCircle(
                            color = accentColor(ctx, frac, 0.45f + heat * 0.55f, 0.55f + heat * 0.45f),
                            radius = rad,
                            center = Offset(x, y),
                        )
                        if (heat > 0.72f) {
                            drawCircle(Color.White.copy(alpha = 0.5f * heat), rad * 0.42f, Offset(x, y))
                        }
                    } else if (!save) {
                        drawCircle(dimDot, 2.3f * u, Offset(x, y))
                    }
                }
            }
        }
    }

    /** 9. 霓虹光翼：频谱从底部中央向左右上方对称展开成发光羽翼 */
    private object NeonWingsRenderer : SpectrumRenderer {
        override fun draw(scope: DrawScope, ctx: SpectrumRenderContext) = with(scope) {
            val (startX, drawW) = horizontalBounds()
            if (ctx.bands.isEmpty()) return@with
            val u = size.height / 720f
            val ox = startX + drawW * 0.5f
            val baseY = size.height * 0.97f
            val maxH = size.height * 0.80f
            val perf = ctx.settings.performanceMode
            val save = perf == PerformanceMode.POWER_SAVE
            val count = when (perf) {
                PerformanceMode.FULL -> 60
                PerformanceMode.BALANCED -> 48
                PerformanceMode.POWER_SAVE -> 36
            }

            for (sideIndex in 0..1) {
                val side = if (sideIndex == 0) -1f else 1f
                for (i in 0 until count) {
                    val frac = i.toFloat() / (count - 1).coerceAtLeast(1)
                    val bIdx = (frac * (ctx.bands.size - 1)).toInt().coerceIn(0, ctx.bands.size - 1)
                    val v = ctx.bands[bIdx].coerceIn(0f, 1f)
                    val ex = ox + side * frac * drawW * 0.48f
                    val ey = baseY - v * maxH - frac * size.height * 0.03f
                    val cx = ox + side * frac * drawW * 0.20f
                    val cy = baseY - v * size.height * 0.30f - frac * size.height * 0.08f
                    val width = (1f + v * 5.5f) * u * if (save) 0.8f else 1f

                    sharedPath.reset()
                    sharedPath.moveTo(ox, baseY)
                    sharedPath.quadraticTo(cx, cy, ex, ey)
                    drawPath(
                        path = sharedPath,
                        color = accentColor(ctx, frac, v, 0.16f + v * 0.78f),
                        style = Stroke(width = width, cap = StrokeCap.Round),
                    )

                    if (v > 0.55f && !save) {
                        val er = (1.6f + v * 3.0f) * u
                        drawCircle(accentColor(ctx, frac, 1f, 0.9f), er, Offset(ex, ey))
                        drawCircle(Color.White.copy(alpha = 0.75f), er * 0.42f, Offset(ex, ey))
                    }
                }
            }

            // 根部横向光带（方案B）：一条发光地平线盖住光束硬汇聚尖点，颜色跟随当前配色
            val bandW = drawW * 0.46f
            val xL = ox - bandW * 0.5f
            val xR = ox + bandW * 0.5f
            val nxL = ((xL - startX) / drawW).coerceIn(0f, 1f)
            val nxR = ((xR - startX) / drawW).coerceIn(0f, 1f)
            val nxLM = nxL + (0.5f - nxL) * 0.5f
            val nxRM = 0.5f + (nxR - 0.5f) * 0.5f
            val pulse = 0.85f + ctx.bassPulse * 0.35f
            val midColor = accentColor(ctx, 0.5f, 1f, 1f)
            val bandBrush = Brush.horizontalGradient(
                colors = listOf(
                    accentColor(ctx, nxL, 0.8f, 0f),
                    accentColor(ctx, nxLM, 0.85f, 0.55f),
                    midColor,
                    accentColor(ctx, nxRM, 0.85f, 0.55f),
                    accentColor(ctx, nxR, 0.8f, 0f),
                ),
                startX = xL,
                endX = xR,
            )
            if (!save) {
                drawLine(
                    bandBrush, Offset(xL, baseY), Offset(xR, baseY),
                    strokeWidth = 15f * u, cap = StrokeCap.Round, alpha = 0.20f * pulse,
                )
                drawLine(
                    bandBrush, Offset(xL, baseY), Offset(xR, baseY),
                    strokeWidth = 6f * u, cap = StrokeCap.Round, alpha = 0.45f * pulse,
                )
            }
            drawLine(
                bandBrush, Offset(xL, baseY), Offset(xR, baseY),
                strokeWidth = 2.4f * u, cap = StrokeCap.Round, alpha = pulse.coerceAtMost(1f),
            )
            if (!save) {
                val coreR = 13f * u
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(midColor.copy(alpha = 0.55f * pulse), Color.Transparent),
                        center = Offset(ox, baseY),
                        radius = coreR * 2.4f,
                    ),
                    radius = coreR * 2.4f,
                    center = Offset(ox, baseY),
                )
            }
            drawCircle(midColor, 3.6f * u, Offset(ox, baseY))
        }
    }


    /** 11. 融合火墙：连续波动的多层火焰幕墙，底部白热火床 + 上升火星 */
    private object FireWallRenderer : SpectrumRenderer {
        override fun draw(scope: DrawScope, ctx: SpectrumRenderContext) = with(scope) {
            val (startX, drawW) = horizontalBounds()
            val n = ctx.bands.size
            if (n <= 1) return@with
            val u = size.height / 720f
            // 墙脚贴死屏幕底边（再出血 1%，避免抗锯齿/圆角屏留下细缝），波峰顶点保持原高度
            val baseY = size.height * 1.01f
            val maxH = size.height * 0.79f
            val perf = ctx.settings.performanceMode
            val save = perf == PerformanceMode.POWER_SAVE
            val layers = when (perf) {
                PerformanceMode.FULL -> 3
                PerformanceMode.BALANCED -> 2
                PerformanceMode.POWER_SAVE -> 1
            }
            val step = drawW / (n - 1)

            drawBassBackdropGlow(ctx, baseY)

            for (l in 0 until layers) {
                val hScale = when (l) { 0 -> 1f; 1 -> 0.80f; 2 -> 0.62f; else -> 0.44f }
                val bodyAlpha = when (l) { 0 -> 0.28f; 1 -> 0.34f; 2 -> 0.42f; else -> 0.55f }
                val flickAmp = maxH * 0.05f * hScale

                sharedPath.reset()
                sharedPath.moveTo(startX, baseY)
                var prevX = startX
                var prevY = baseY
                for (i in 0 until n) {
                    val raw = ctx.bands[i].coerceIn(0f, 1f)
                    val left = ctx.bands[(i - 1).coerceAtLeast(0)]
                    val right = ctx.bands[(i + 1).coerceAtMost(n - 1)]
                    val sv = ((left + raw * 2f + right) * 0.25f).coerceIn(0f, 1f)
                    val x = startX + i * step
                    val flick = (
                        sin(i * 0.35f + ctx.timeSec * 4.2f + l * 1.7f) * 0.5f +
                            sin(i * 0.9f - ctx.timeSec * 6.7f + l * 2.4f) * 0.3f +
                            sin(i * 1.7f + ctx.timeSec * 9.1f) * 0.2f
                        ) * flickAmp * (0.35f + sv)
                    val y = baseY - sv * maxH * hScale + flick
                    if (i == 0) {
                        sharedPath.lineTo(x, y)
                    } else {
                        val mx = (prevX + x) * 0.5f
                        val my = (prevY + y) * 0.5f
                        sharedPath.quadraticTo(prevX, prevY, mx, my)
                    }
                    prevX = x
                    prevY = y
                }
                sharedPath.lineTo(startX + drawW, baseY)
                sharedPath.close()

                // 横向彩虹：色相随左右位置铺开，外层压暗、内层提亮，叠出"根部白热、顶部渐隐"的火感
                val lum = when (l) { 0 -> 0.30f; 1 -> 0.62f; else -> 0.95f }
                drawPath(
                    path = sharedPath,
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            accentColor(ctx, 0.06f, lum, bodyAlpha),
                            accentColor(ctx, 0.34f, lum, bodyAlpha),
                            accentColor(ctx, 0.62f, lum, bodyAlpha),
                            accentColor(ctx, 0.90f, lum, bodyAlpha),
                        ),
                        startX = startX,
                        endX = startX + drawW,
                    ),
                )
            }

            // 底部白热火床：贴死屏幕底边的一条横向渐变亮带（下沿出血出屏，避免露出黑缝）
            val bedH = 10f * u
            drawRect(
                brush = Brush.horizontalGradient(
                    colors = listOf(
                        hotCoreColor(ctx, 0.08f, 0.40f),
                        hotCoreColor(ctx, 0.50f, 0.58f),
                        hotCoreColor(ctx, 0.92f, 0.40f),
                    ),
                    startX = startX,
                    endX = startX + drawW,
                ),
                topLeft = Offset(startX, size.height - bedH * 0.5f),
                size = Size(drawW, bedH * 1.2f),
            )

            if (!save) {
                updateAndDrawSparks(scope, startX, drawW, size.height, maxH * 0.9f, ctx, true)
            }
        }
    }
}

/**
 * 舞台灯光氛围覆盖层（柔光升级版 + 3 种灵动新氛围，纯 GPU 叠加混合 + 零每帧堆分配）
 * - 使用 BlendMode.Plus / Screen 与多层羽化渐变，配合外层高斯模糊实现自然电影感柔光
 * - 默认关闭保持纯净 OLED 黑底
 */
object StageLightOverlay {
    private val beamPath = Path()
    private val wavePath = Path()
    private val spotOrigins = floatArrayOf(0.16f, 0.50f, 0.84f)
    private val spotFreqs = floatArrayOf(0.36f, 0.27f, 0.33f)
    private val spotSpreads = floatArrayOf(0.20f, 0.15f, 0.20f)
    private val spotHueNorms = floatArrayOf(0.15f, 0.52f, 0.85f)
    private val fogAnchors = floatArrayOf(0.12f, 0.32f, 0.50f, 0.70f, 0.88f)
    private val fogHueNorms = floatArrayOf(0.10f, 0.30f, 0.52f, 0.72f, 0.90f)
    private val auroraOffsets = floatArrayOf(0f, 36f, 74f)
    private val auroraHeights = floatArrayOf(0.22f, 0.34f, 0.44f)
    private val smokeNozzles = floatArrayOf(0.12f, 0.30f, 0.50f, 0.70f, 0.88f)
    private const val SMOKE_MAX = 56
    private val smokeActive = BooleanArray(SMOKE_MAX)
    private val smokeX = FloatArray(SMOKE_MAX)
    private val smokeY = FloatArray(SMOKE_MAX)
    private val smokeVx = FloatArray(SMOKE_MAX)
    private val smokeVy = FloatArray(SMOKE_MAX)
    private val smokeAge = FloatArray(SMOKE_MAX)
    private val smokeLife = FloatArray(SMOKE_MAX)
    private val smokeSize = FloatArray(SMOKE_MAX)
    private val smokeHue = FloatArray(SMOKE_MAX)
    private var smokeLastTimeSec = -1f
    private var smokeNextPuffSec = 0f
    private var smokeCursor = 0

    // 预生成 22 颗虚化散景参数（xNorm, yOffset, speed, radiusRatio, hueShift）
    private val bokehSeeds = arrayOf(
        floatArrayOf(0.08f, 0.12f, 0.026f, 0.042f, 0f),
        floatArrayOf(0.16f, 0.65f, 0.020f, 0.028f, 35f),
        floatArrayOf(0.24f, 0.34f, 0.032f, 0.056f, 70f),
        floatArrayOf(0.31f, 0.82f, 0.018f, 0.022f, 110f),
        floatArrayOf(0.39f, 0.48f, 0.024f, 0.048f, 15f),
        floatArrayOf(0.45f, 0.22f, 0.029f, 0.034f, 160f),
        floatArrayOf(0.52f, 0.74f, 0.022f, 0.062f, 200f),
        floatArrayOf(0.58f, 0.40f, 0.034f, 0.026f, 55f),
        floatArrayOf(0.65f, 0.15f, 0.019f, 0.048f, 95f),
        floatArrayOf(0.72f, 0.60f, 0.027f, 0.036f, 130f),
        floatArrayOf(0.79f, 0.29f, 0.023f, 0.052f, 210f),
        floatArrayOf(0.86f, 0.88f, 0.030f, 0.030f, 25f),
        floatArrayOf(0.92f, 0.44f, 0.018f, 0.044f, 175f),
        floatArrayOf(0.12f, 0.90f, 0.025f, 0.020f, 45f),
        floatArrayOf(0.28f, 0.08f, 0.021f, 0.026f, 145f),
        floatArrayOf(0.42f, 0.62f, 0.033f, 0.032f, 80f),
        floatArrayOf(0.56f, 0.06f, 0.024f, 0.024f, 195f),
        floatArrayOf(0.69f, 0.85f, 0.028f, 0.038f, 10f),
        floatArrayOf(0.83f, 0.18f, 0.017f, 0.020f, 120f),
        floatArrayOf(0.95f, 0.72f, 0.026f, 0.034f, 60f),
        floatArrayOf(0.35f, 0.52f, 0.016f, 0.018f, 155f),
        floatArrayOf(0.74f, 0.46f, 0.031f, 0.022f, 230f),
    )

    // 预生成 28 颗星尘流萤种子（xNorm, yOffset, speed, swirlFreq, radiusPxBase, hueShift）
    private val fireflySeeds = arrayOf(
        floatArrayOf(0.06f, 0.14f, 0.055f, 1.3f, 2.8f, 0f),
        floatArrayOf(0.11f, 0.72f, 0.042f, 0.9f, 1.8f, 22f),
        floatArrayOf(0.15f, 0.44f, 0.068f, 1.7f, 3.6f, 40f),
        floatArrayOf(0.19f, 0.88f, 0.048f, 1.1f, 2.2f, 12f),
        floatArrayOf(0.23f, 0.28f, 0.062f, 1.5f, 3.0f, 55f),
        floatArrayOf(0.27f, 0.61f, 0.039f, 0.8f, 1.9f, 28f),
        floatArrayOf(0.32f, 0.09f, 0.072f, 1.9f, 4.1f, 8f),
        floatArrayOf(0.36f, 0.52f, 0.046f, 1.2f, 2.4f, 64f),
        floatArrayOf(0.41f, 0.79f, 0.058f, 1.4f, 3.2f, 18f),
        floatArrayOf(0.45f, 0.35f, 0.044f, 1.0f, 2.0f, 48f),
        floatArrayOf(0.49f, 0.94f, 0.066f, 1.6f, 3.8f, 32f),
        floatArrayOf(0.53f, 0.18f, 0.051f, 1.2f, 2.5f, 70f),
        floatArrayOf(0.57f, 0.67f, 0.040f, 0.9f, 1.7f, 15f),
        floatArrayOf(0.61f, 0.41f, 0.074f, 2.0f, 4.2f, 36f),
        floatArrayOf(0.65f, 0.83f, 0.049f, 1.1f, 2.6f, 58f),
        floatArrayOf(0.69f, 0.24f, 0.059f, 1.5f, 3.1f, 6f),
        floatArrayOf(0.73f, 0.56f, 0.043f, 1.0f, 2.1f, 42f),
        floatArrayOf(0.77f, 0.11f, 0.064f, 1.8f, 3.5f, 24f),
        floatArrayOf(0.81f, 0.76f, 0.052f, 1.3f, 2.7f, 62f),
        floatArrayOf(0.85f, 0.38f, 0.047f, 1.1f, 2.3f, 10f),
        floatArrayOf(0.89f, 0.91f, 0.069f, 1.7f, 3.9f, 46f),
        floatArrayOf(0.93f, 0.29f, 0.054f, 1.4f, 2.9f, 30f),
        floatArrayOf(0.09f, 0.58f, 0.041f, 0.9f, 1.6f, 52f),
        floatArrayOf(0.29f, 0.96f, 0.061f, 1.6f, 3.3f, 20f),
        floatArrayOf(0.47f, 0.05f, 0.045f, 1.0f, 2.0f, 38f),
        floatArrayOf(0.63f, 0.50f, 0.070f, 1.9f, 3.7f, 14f),
        floatArrayOf(0.79f, 0.64f, 0.043f, 0.8f, 1.8f, 44f),
        floatArrayOf(0.91f, 0.15f, 0.057f, 1.5f, 2.8f, 26f),
    )

    fun draw(
        scope: DrawScope,
        settings: SpectrumSettings,
        phaseDeg: Float,
        timeSec: Float,
        bassPulse: Float,
        dimAlpha: Float,
        stageEnergy: Float = 1f,
        beatFlash: Float = 0f,
    ) {
        val mode = settings.stageLightMode
        val wantsStandaloneSmoke = settings.stageSmokeJetEnabled && stageEnergy > 0.02f
        val hasLingeringSmoke = hasActiveSmoke()
        if (mode == StageLightMode.OFF && !wantsStandaloneSmoke && !hasLingeringSmoke) return

        val clampedEnergy = stageEnergy.coerceIn(0f, 1f)
        val baseStrength = (settings.stageLightStrength * dimAlpha).coerceIn(0f, 1f)
        val strength = (baseStrength * clampedEnergy).coerceIn(0f, 1f)
        val phase = if (settings.rgbFlowEnabled) phaseDeg else 0f
        val flareAlpha = if (settings.stageLensFlareEnabled) {
            (settings.stageLensFlareStrength * dimAlpha * clampedEnergy).coerceIn(0f, 1f)
        } else 0f

        if (strength > 0.008f) {
            when (mode) {
                StageLightMode.OFF -> Unit
                StageLightMode.SPOTLIGHT -> drawSpotlights(scope, settings.rgbTheme, phase, timeSec, bassPulse, strength, beatFlash, flareAlpha, clampedEnergy)
                StageLightMode.LASER -> drawLaserFan(scope, settings.rgbTheme, phase, timeSec, bassPulse, strength)
                StageLightMode.FOG_WASH -> drawFogWash(scope, settings.rgbTheme, phase, timeSec, bassPulse, strength)
                StageLightMode.BOKEH -> drawBokeh(scope, settings.rgbTheme, phase, timeSec, bassPulse, strength)
                StageLightMode.AURORA_CLOUD -> drawAuroraCloud(scope, settings.rgbTheme, phase, timeSec, bassPulse, strength)
                StageLightMode.FIREFLY -> drawFirefly(scope, settings.rgbTheme, phase, timeSec, bassPulse, strength)
                StageLightMode.LIQUID_WAVE -> drawLiquidWave(scope, settings.rgbTheme, phase, timeSec, bassPulse, strength)
                StageLightMode.SMOKE_JET -> Unit // 由下方统一气柱喷雾层驱动
                StageLightMode.COMBO_LIVE -> {
                    // 演唱会：雾光打底 + 自由追光（含怼眼爆闪） + 少量流萤点缀
                    drawFogWash(scope, settings.rgbTheme, phase, timeSec, bassPulse, strength * 0.52f)
                    drawSpotlights(scope, settings.rgbTheme, phase, timeSec, bassPulse, strength * 0.68f, beatFlash, flareAlpha, clampedEnergy)
                    drawFirefly(scope, settings.rgbTheme, phase, timeSec, bassPulse, strength * 0.52f)
                }
                StageLightMode.COMBO_CLUB -> {
                    // 夜店电音：辉光激光为主 + 柔雾底光托底 + 重拍怼眼脉冲
                    drawFogWash(scope, settings.rgbTheme, phase, timeSec, bassPulse, strength * 0.48f)
                    drawLaserFan(scope, settings.rgbTheme, phase, timeSec, bassPulse, strength * 0.72f)
                    if (flareAlpha > 0.05f && beatFlash > 0.25f) {
                        drawLensFlareHit(scope, scope.size.width * 0.5f, scope.size.height * 0.26f, settings.rgbTheme, phase, flareAlpha * beatFlash * 0.72f)
                    }
                }
                StageLightMode.COMBO_DREAM -> {
                    // 梦幻星空：极光流云 + 虚化散景 + 星尘流萤
                    drawAuroraCloud(scope, settings.rgbTheme, phase, timeSec, bassPulse, strength * 0.60f)
                    drawBokeh(scope, settings.rgbTheme, phase, timeSec, bassPulse, strength * 0.55f)
                    drawFirefly(scope, settings.rgbTheme, phase, timeSec, bassPulse, strength * 0.62f)
                }
                StageLightMode.CUSTOM -> {
                    val raw = settings.stageLightCustomLayers
                    val hasFog = raw.contains("FOG_WASH")
                    val hasAurora = raw.contains("AURORA_CLOUD")
                    val hasWave = raw.contains("LIQUID_WAVE")
                    val hasSpot = raw.contains("SPOTLIGHT")
                    val hasLaser = raw.contains("LASER")
                    val hasBokeh = raw.contains("BOKEH")
                    val hasFirefly = raw.contains("FIREFLY")
                    val hasSmoke = raw.contains("SMOKE_JET")
                    val activeCount = (if (hasFog) 1 else 0) +
                        (if (hasAurora) 1 else 0) +
                        (if (hasWave) 1 else 0) +
                        (if (hasSpot) 1 else 0) +
                        (if (hasLaser) 1 else 0) +
                        (if (hasBokeh) 1 else 0) +
                        (if (hasFirefly) 1 else 0) +
                        (if (hasSmoke) 1 else 0)
                    // 沿用上一版连续叠层，但通过远/中/近景权重拉开层次感，避免全部同样亮糊成一片
                    val scale = when {
                        activeCount >= 4 -> 0.46f
                        activeCount == 3 -> 0.60f
                        activeCount == 2 -> 0.78f
                        else -> 1.0f
                    }
                    val s = strength * scale
                    if (hasFog) drawFogWash(scope, settings.rgbTheme, phase, timeSec, bassPulse, s * 0.62f)
                    if (hasAurora) drawAuroraCloud(scope, settings.rgbTheme, phase, timeSec, bassPulse, s * 0.72f)
                    if (hasWave) drawLiquidWave(scope, settings.rgbTheme, phase, timeSec, bassPulse, s * 0.70f)
                    if (hasSpot) drawSpotlights(scope, settings.rgbTheme, phase, timeSec, bassPulse, s * 1.12f, beatFlash, flareAlpha, clampedEnergy)
                    if (hasLaser) drawLaserFan(scope, settings.rgbTheme, phase, timeSec, bassPulse, s * 1.08f)
                    if (hasBokeh) drawBokeh(scope, settings.rgbTheme, phase, timeSec, bassPulse, s * 0.76f)
                    if (hasFirefly) drawFirefly(scope, settings.rgbTheme, phase, timeSec, bassPulse, s * 0.90f)
                }
            }
        }

        // 底部 CO2 气柱喷雾层：支持独立开关 + 强度滑块，停播时立即停喷并缓慢消散
        val smokeModeRequested = mode == StageLightMode.SMOKE_JET ||
            mode == StageLightMode.COMBO_LIVE ||
            mode == StageLightMode.COMBO_CLUB ||
            (mode == StageLightMode.CUSTOM && settings.stageLightCustomLayers.contains("SMOKE_JET"))
        val allowEmit = (settings.stageSmokeJetEnabled || smokeModeRequested) && clampedEnergy > 0.14f
        val smokeGain = (settings.stageSmokeJetStrength * dimAlpha).coerceIn(0f, 1f)
        if (allowEmit || hasLingeringSmoke) {
            drawSmokeJets(
                scope = scope,
                theme = settings.rgbTheme,
                phase = phase,
                timeSec = timeSec,
                bassPulse = bassPulse,
                beatFlash = beatFlash,
                stageEnergy = clampedEnergy,
                allowEmit = allowEmit,
                strength = smokeGain,
            )
        }
    }

    private fun hasActiveSmoke(): Boolean {
        for (i in 0 until SMOKE_MAX) if (smokeActive[i]) return true
        return false
    }

    private fun spawnSmokePuff(nozzleXNorm: Float, hueNorm: Float, power: Float) {
        val idx = smokeCursor
        smokeCursor = (smokeCursor + 1) % SMOKE_MAX
        smokeActive[idx] = true
        val jitter = sin(smokeCursor * 12.9898f) * 0.015f
        smokeX[idx] = (nozzleXNorm + jitter).coerceIn(0.05f, 0.95f)
        smokeY[idx] = 1.03f
        smokeVx[idx] = sin(smokeCursor * 7.31f + hueNorm * 9f) * 0.045f
        smokeVy[idx] = -(0.34f + power * 0.42f + (idx % 3) * 0.06f)
        smokeAge[idx] = 0f
        smokeLife[idx] = 1.7f + power * 1.4f + (idx % 4) * 0.22f
        smokeSize[idx] = 0.055f + power * 0.045f
        smokeHue[idx] = hueNorm
    }

    private fun drawSmokeJets(
        scope: DrawScope,
        theme: RgbTheme,
        phase: Float,
        timeSec: Float,
        bassPulse: Float,
        beatFlash: Float,
        stageEnergy: Float,
        allowEmit: Boolean,
        strength: Float,
    ) = with(scope) {
        val dt = if (smokeLastTimeSec < 0f || timeSec < smokeLastTimeSec || timeSec - smokeLastTimeSec > 0.5f) {
            0.016f
        } else {
            (timeSec - smokeLastTimeSec).coerceIn(0f, 0.08f)
        }
        smokeLastTimeSec = timeSec

        // 间歇喷射 + 重拍猛喷（音乐暂停时 allowEmit=false，立刻停止产生新烟雾）
        if (allowEmit && strength > 0.04f) {
            if (beatFlash > 0.56f && timeSec >= smokeNextPuffSec - 0.14f) {
                val baseN = ((timeSec * 3.7f).toInt().mod(5))
                spawnSmokePuff(smokeNozzles[baseN], baseN * 0.2f, 0.85f + bassPulse * 0.35f)
                spawnSmokePuff(smokeNozzles[(baseN + 2) % 5], ((baseN + 2) % 5) * 0.2f, 0.72f + bassPulse * 0.35f)
                if (bassPulse > 0.55f) {
                    spawnSmokePuff(smokeNozzles[(baseN + 4) % 5], ((baseN + 4) % 5) * 0.2f, 0.65f)
                }
                smokeNextPuffSec = timeSec + 0.22f
            } else if (timeSec >= smokeNextPuffSec) {
                val nIdx = ((timeSec * 1.9f).toInt().mod(5))
                spawnSmokePuff(smokeNozzles[nIdx], nIdx * 0.2f, 0.42f + bassPulse * 0.30f)
                smokeNextPuffSec = timeSec + (0.48f - bassPulse * 0.22f).coerceIn(0.22f, 0.58f)
            }
        }

        val w = size.width
        val h = size.height
        val minDim = min(w, h)
        for (i in 0 until SMOKE_MAX) {
            if (!smokeActive[i]) continue
            smokeAge[i] += dt
            val life = smokeLife[i]
            if (smokeAge[i] >= life) {
                smokeActive[i] = false
                continue
            }
            val t = smokeAge[i] / life
            // 气柱喷出后受空气阻力迅速减速并向外卷曲飘散
            val drag = 1f - (dt * (if (stageEnergy > 0.15f) 1.5f else 2.2f)).coerceIn(0f, 0.35f)
            smokeVy[i] *= drag
            smokeVx[i] += sin(timeSec * 2.1f + i * 1.7f) * 0.04f * dt
            smokeX[i] += smokeVx[i] * dt
            smokeY[i] += smokeVy[i] * dt

            val fadeIn = (t * 8f).coerceIn(0f, 1f)
            val fadeOut = (1f - t) * (1f - t)
            val alpha = (fadeIn * fadeOut * strength * (0.28f + bassPulse * 0.16f)).coerceIn(0f, 0.42f)
            if (alpha <= 0.005f) continue

            val px = smokeX[i] * w
            val py = smokeY[i] * h
            val radius = minDim * smokeSize[i] * (0.65f + t * 2.35f)
            val tint = SpectrumColorPalette.sampleColor(theme, smokeHue[i], 0.42f, phase, alpha = alpha * 0.58f)
            val core = Color(0xFFF2F7FF).copy(alpha = alpha * 0.92f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(core, tint, Color.Transparent),
                    center = Offset(px, py),
                    radius = radius,
                ),
                radius = radius,
                center = Offset(px, py),
                blendMode = BlendMode.Plus,
            )
        }
    }

    private fun drawLensFlareHit(
        scope: DrawScope,
        cx: Float,
        cy: Float,
        theme: RgbTheme,
        phase: Float,
        intensity: Float,
    ) = with(scope) {
        if (intensity <= 0.01f) return
        val w = size.width
        val h = size.height
        val tint = SpectrumColorPalette.sampleColor(theme, 0.52f, 0.78f, phase)
        val coreR = min(w, h) * (0.14f + intensity * 0.16f)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    Color.White.copy(alpha = (0.72f * intensity).coerceIn(0f, 0.78f)),
                    tint.copy(alpha = (0.36f * intensity).coerceIn(0f, 0.42f)),
                    Color.Transparent,
                ),
                center = Offset(cx, cy),
                radius = coreR,
            ),
            radius = coreR,
            center = Offset(cx, cy),
            blendMode = BlendMode.Plus,
        )
        // 横向与斜向镜头星芒（拟真眩光感）
        val rayHalfW = w * (0.18f + intensity * 0.22f)
        val rayH = min(w, h) * 0.018f
        drawRect(
            brush = Brush.horizontalGradient(
                colors = listOf(Color.Transparent, Color.White.copy(alpha = 0.42f * intensity), Color.Transparent),
                startX = cx - rayHalfW,
                endX = cx + rayHalfW,
            ),
            topLeft = Offset(cx - rayHalfW, cy - rayH * 0.5f),
            size = Size(rayHalfW * 2f, rayH),
            blendMode = BlendMode.Plus,
        )
    }

    /** 1. 追光束（柔光升级版：多层羽化光锥 + 顶部灯头耀斑 + 叠加混合） */
    private fun drawSpotlights(
        scope: DrawScope,
        theme: RgbTheme,
        phase: Float,
        timeSec: Float,
        bassPulse: Float,
        strength: Float,
        beatFlash: Float = 0f,
        flareAlpha: Float = 0f,
        stageEnergy: Float = 1f,
    ) = with(scope) {
        val w = size.width
        val h = size.height
        val pulse = 1f + bassPulse * 0.48f

        for (i in 0..2) {
            val ox = w * spotOrigins[i]
            // 多频叠加 Lissajous 自由乱扫，告别死板左右往复
            val swayX = (sin(timeSec * spotFreqs[i] + i * 2.15f) * 0.65f +
                sin(timeSec * (spotFreqs[i] * 2.13f) + i * 0.9f) * 0.35f) * w * (spotSpreads[i] + 0.14f)
            val targetX = (ox + swayX).coerceIn(w * 0.02f, w * 0.98f)
            val beamBottom = h * (0.30f + 0.64f * stageEnergy)
            val baseColor = SpectrumColorPalette.sampleColor(theme, spotHueNorms[i], 0.95f, phase + i * 24f)

            // 当光束扫过镜头中央上方时触发真实“怼眼”眩光爆闪
            if (flareAlpha > 0.04f && i == 1) {
                val centerProximity = (1f - kotlin.math.abs(targetX - w * 0.5f) / (w * 0.22f)).coerceIn(0f, 1f)
                val flarePower = (centerProximity * 0.72f + beatFlash * 0.48f).coerceIn(0f, 1f) * flareAlpha
                if (flarePower > 0.14f) {
                    drawLensFlareHit(scope, ox, h * 0.11f, theme, phase + i * 24f, flarePower)
                }
            }

            // 上一版饱满柔和光锥 + 本版白热灯芯配色，既有氛围又有层次
            for (layer in 0..2) {
                val topHalfW = w * (0.040f - layer * 0.011f)
                val botHalfW = w * ((0.22f - layer * 0.055f) + bassPulse * 0.03f)
                val layerAlpha = (when (layer) {
                    0 -> 0.11f
                    1 -> 0.18f
                    else -> 0.30f
                } * strength * pulse).coerceIn(0f, 0.46f)

                beamPath.reset()
                beamPath.moveTo(ox - topHalfW, -h * 0.02f)
                beamPath.lineTo(ox + topHalfW, -h * 0.02f)
                beamPath.lineTo(targetX + botHalfW, beamBottom)
                beamPath.lineTo(targetX - botHalfW, beamBottom)
                beamPath.close()

                val cTop = when (layer) {
                    2 -> Color(0xFFF6FAFF).copy(alpha = layerAlpha)
                    1 -> Color(
                        red = (baseColor.red * 0.62f + 0.38f).coerceIn(0f, 1f),
                        green = (baseColor.green * 0.62f + 0.38f).coerceIn(0f, 1f),
                        blue = (baseColor.blue * 0.62f + 0.38f).coerceIn(0f, 1f),
                        alpha = layerAlpha,
                    )
                    else -> baseColor.copy(alpha = layerAlpha)
                }
                drawPath(
                    path = beamPath,
                    brush = Brush.verticalGradient(
                        colors = listOf(cTop, cTop.copy(alpha = layerAlpha * 0.36f), Color.Transparent),
                        startY = 0f,
                        endY = beamBottom,
                    ),
                    blendMode = BlendMode.Plus,
                )
            }

            // 顶部灯头柔光耀斑
            val lensR = w * (0.065f + bassPulse * 0.015f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color.White.copy(alpha = (0.58f * strength * pulse).coerceIn(0f, 0.78f)),
                        baseColor.copy(alpha = (0.30f * strength * pulse).coerceIn(0f, 0.45f)),
                        Color.Transparent,
                    ),
                    center = Offset(ox, 0f),
                    radius = lensR,
                ),
                radius = lensR,
                center = Offset(ox, 0f),
                blendMode = BlendMode.Plus,
            )
        }
    }

    /** 2. 激光风扇（辉光升级版：粗柔光外晕 + 亮芯 + 交叉叠亮 + 顶角发射光斑） */
    private fun drawLaserFan(
        scope: DrawScope,
        theme: RgbTheme,
        phase: Float,
        timeSec: Float,
        bassPulse: Float,
        strength: Float,
    ) = with(scope) {
        val w = size.width
        val h = size.height
        val beamsPerSide = 4
        val pulse = 1f + bassPulse * 0.48f

        for (side in 0..1) {
            val ox = if (side == 0) w * 0.03f else w * 0.97f
            val oy = h * 0.02f
            val dir = if (side == 0) 1f else -1f
            val baseAngle = if (side == 0) 0.40f else (PI.toFloat() - 0.40f)
            val sweep = sin(timeSec * 0.50f + side * 1.5f) * 0.17f

            for (b in 0 until beamsPerSide) {
                val frac = b.toFloat() / (beamsPerSide - 1).coerceAtLeast(1)
                val angle = baseAngle + dir * (frac * 0.50f - 0.08f) + sweep
                val len = max(w, h) * 1.18f
                val ex = ox + cos(angle) * len
                val ey = oy + sin(angle) * len
                val xNorm = if (side == 0) 0.12f + frac * 0.34f else 0.88f - frac * 0.34f
                val c = SpectrumColorPalette.sampleColor(theme, xNorm, 0.95f, phase + b * 22f + side * 48f)
                val endPt = Offset(ex, ey)
                val startPt = Offset(ox, oy)
                val beamBrush = Brush.linearGradient(
                    colors = listOf(c, c.copy(alpha = 0.55f), Color.Transparent),
                    start = startPt,
                    end = endPt,
                )

                // 沿用上一版饱满辉光宽度 + 本版白芯激光配色
                drawLine(
                    brush = beamBrush,
                    start = startPt,
                    end = endPt,
                    strokeWidth = 22f + bassPulse * 6f,
                    cap = StrokeCap.Round,
                    alpha = (0.12f * strength * pulse).coerceIn(0f, 0.22f),
                    blendMode = BlendMode.Plus,
                )
                drawLine(
                    brush = beamBrush,
                    start = startPt,
                    end = endPt,
                    strokeWidth = 8.5f,
                    cap = StrokeCap.Round,
                    alpha = (0.24f * strength * pulse).coerceIn(0f, 0.38f),
                    blendMode = BlendMode.Plus,
                )
                drawLine(
                    brush = Brush.linearGradient(
                        colors = listOf(Color.White, c.copy(alpha = 0.85f), Color.Transparent),
                        start = startPt,
                        end = endPt,
                    ),
                    start = startPt,
                    end = endPt,
                    strokeWidth = 2.4f,
                    cap = StrokeCap.Round,
                    alpha = (0.66f * strength * pulse).coerceIn(0f, 0.86f),
                    blendMode = BlendMode.Plus,
                )
            }

            // 顶角发射光斑
            val emitterColor = SpectrumColorPalette.sampleColor(theme, if (side == 0) 0.15f else 0.85f, 1f, phase)
            val er = w * 0.055f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color.White.copy(alpha = (0.65f * strength * pulse).coerceIn(0f, 0.85f)),
                        emitterColor.copy(alpha = (0.35f * strength * pulse).coerceIn(0f, 0.52f)),
                        Color.Transparent,
                    ),
                    center = Offset(ox, oy),
                    radius = er,
                ),
                radius = er,
                center = Offset(ox, oy),
                blendMode = BlendMode.Plus,
            )
        }
    }

    /** 3. 雾光（层次升级版：5 团多层缓慢漂移的柔和体积雾云） */
    private fun drawFogWash(
        scope: DrawScope,
        theme: RgbTheme,
        phase: Float,
        timeSec: Float,
        bassPulse: Float,
        strength: Float,
    ) = with(scope) {
        val w = size.width
        val h = size.height
        val baseY = h * 0.72f
        val pulse = 1f + bassPulse * 0.40f

        for (i in fogAnchors.indices) {
            val driftX = sin(timeSec * (0.20f + i * 0.045f) + i * 1.7f) * w * 0.08f
            val driftY = cos(timeSec * (0.16f + i * 0.038f) + i * 1.1f) * h * 0.055f
            val cx = w * fogAnchors[i] + driftX
            val cy = baseY - h * (0.08f + (i % 3) * 0.09f) + driftY
            val radius = max(w * 0.34f, h * 0.50f) * (0.90f + bassPulse * 0.16f)
            val alpha = ((0.09f + (i % 2) * 0.03f) * strength * pulse).coerceIn(0f, 0.16f)
            val col = SpectrumColorPalette.sampleColor(theme, fogHueNorms[i], 0.85f, phase + i * 26f, alpha)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(col, col.copy(alpha = alpha * 0.42f), Color.Transparent),
                    center = Offset(cx, cy),
                    radius = radius,
                ),
                radius = radius,
                center = Offset(cx, cy),
                blendMode = BlendMode.Plus,
            )
        }
    }

    /** 4. 散景（虚化升级版：景深光斑 + 柔和镜头边缘环 + 顶部光晕） */
    private fun drawBokeh(
        scope: DrawScope,
        theme: RgbTheme,
        phase: Float,
        timeSec: Float,
        bassPulse: Float,
        strength: Float,
    ) = with(scope) {
        val w = size.width
        val h = size.height
        val minDim = min(w, h)
        val pulse = 1f + bassPulse * 0.44f

        // 顶部柔和暖光晕
        val haloR = minDim * (0.50f + bassPulse * 0.14f)
        val haloColor = SpectrumColorPalette.sampleColor(theme, 0.50f, 0.90f, phase, (0.20f * strength * pulse).coerceIn(0f, 0.32f))
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(haloColor, Color.Transparent),
                center = Offset(w * 0.5f, h * 0.06f),
                radius = haloR,
            ),
            radius = haloR,
            center = Offset(w * 0.5f, h * 0.06f),
            blendMode = BlendMode.Plus,
        )

        for (seed in bokehSeeds) {
            val baseX = seed[0]
            val yStart = seed[1]
            val speed = seed[2]
            val rRatio = seed[3]
            val hueShift = seed[4]

            val yNorm = (yStart - (timeSec * speed) % 1f + 1f) % 1f
            val xNorm = baseX + sin(timeSec * 0.45f + yStart * 7f) * 0.024f
            val cx = xNorm * w
            val cy = yNorm * h * 0.86f
            val r = minDim * rRatio * (0.94f + bassPulse * 0.18f)
            val edgeFade = sin(yNorm * PI).toFloat().coerceIn(0f, 1f)
            val alpha = (0.20f * strength * edgeFade * pulse).coerceIn(0f, 0.36f)
            if (alpha <= 0.01f) continue

            val c = SpectrumColorPalette.sampleColor(theme, xNorm.coerceIn(0f, 1f), 0.95f, phase + hueShift, alpha)
            // 奶油感散景圆盘（中心微亮 + 边缘一圈柔亮光圈）
            drawCircle(
                brush = Brush.radialGradient(
                    colorStops = arrayOf(
                        0f to c.copy(alpha = alpha * 0.55f),
                        0.72f to c.copy(alpha = alpha * 0.78f),
                        0.90f to c.copy(alpha = alpha * 0.42f),
                        1f to Color.Transparent,
                    ),
                    center = Offset(cx, cy),
                    radius = r,
                ),
                radius = r,
                center = Offset(cx, cy),
                blendMode = BlendMode.Plus,
            )
        }
    }

    /** 5. 极光流云（丝绸状半透明极光雾带缓缓漂浮在纯黑上方） */
    private fun drawAuroraCloud(
        scope: DrawScope,
        theme: RgbTheme,
        phase: Float,
        timeSec: Float,
        bassPulse: Float,
        strength: Float,
    ) = with(scope) {
        val w = size.width
        val h = size.height
        val pulse = 1f + bassPulse * 0.36f
        val segs = 24
        val step = w / segs

        for (layer in 0..2) {
            val baseCy = h * auroraHeights[layer]
            val bandH = h * (0.16f + layer * 0.03f) * (1f + bassPulse * 0.18f)
            val hueShift = auroraOffsets[layer]
            val alpha = (0.24f * strength * pulse).coerceIn(0f, 0.38f)

            wavePath.reset()
            var prevX = 0f
            var prevY = baseCy + sin(timeSec * (0.45f + layer * 0.12f) + layer * 1.4f) * h * 0.07f
            wavePath.moveTo(0f, prevY)

            for (i in 1..segs) {
                val x = i * step
                val frac = i.toFloat() / segs
                val y = baseCy +
                    sin(frac * 4.5f + timeSec * (0.42f + layer * 0.10f) + layer * 1.8f) * h * 0.075f +
                    cos(frac * 2.8f - timeSec * 0.30f + layer) * h * 0.045f
                val midX = (prevX + x) * 0.5f
                val midY = (prevY + y) * 0.5f
                wavePath.quadraticTo(prevX, prevY, midX, midY)
                prevX = x
                prevY = y
            }
            wavePath.lineTo(w, prevY)
            wavePath.lineTo(w, prevY + bandH)
            wavePath.lineTo(0f, baseCy + bandH)
            wavePath.close()

            val c1 = SpectrumColorPalette.sampleColor(theme, 0.12f, 0.90f, phase + hueShift, alpha)
            val c2 = SpectrumColorPalette.sampleColor(theme, 0.52f, 0.95f, phase + hueShift + 35f, alpha * 1.1f)
            val c3 = SpectrumColorPalette.sampleColor(theme, 0.88f, 0.85f, phase + hueShift + 70f, alpha * 0.85f)
            drawPath(
                path = wavePath,
                brush = Brush.horizontalGradient(listOf(Color.Transparent, c1, c2, c3, Color.Transparent)),
                blendMode = BlendMode.Plus,
            )
        }
    }

    /** 6. 星尘流萤（28 颗大小不一、轻柔盘旋上升的双层光晕流萤粒子） */
    private fun drawFirefly(
        scope: DrawScope,
        theme: RgbTheme,
        phase: Float,
        timeSec: Float,
        bassPulse: Float,
        strength: Float,
    ) = with(scope) {
        val w = size.width
        val h = size.height
        val pulse = 1f + bassPulse * 0.55f

        for (seed in fireflySeeds) {
            val baseX = seed[0]
            val yStart = seed[1]
            val speed = seed[2]
            val swirlFreq = seed[3]
            val baseR = seed[4] * density * 0.95f
            val hueShift = seed[5]

            val yNorm = (yStart - (timeSec * speed) % 1f + 1f) % 1f
            val xNorm = (baseX + sin(timeSec * swirlFreq + yStart * 9f) * 0.035f).coerceIn(0f, 1f)
            val cx = xNorm * w
            val cy = yNorm * h * 0.90f
            val twinkle = 0.55f + 0.45f * sin(timeSec * (2.2f + swirlFreq) + hueShift).coerceIn(-1f, 1f)
            val edgeFade = sin(yNorm * PI).toFloat().coerceIn(0f, 1f)
            val alpha = (0.72f * strength * twinkle * edgeFade * pulse).coerceIn(0f, 0.95f)
            if (alpha <= 0.03f) continue

            val c = SpectrumColorPalette.sampleColor(theme, xNorm, 0.98f, phase + hueShift)
            val haloR = baseR * (3.6f + bassPulse * 1.2f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(c.copy(alpha = alpha * 0.55f), Color.Transparent),
                    center = Offset(cx, cy),
                    radius = haloR,
                ),
                radius = haloR,
                center = Offset(cx, cy),
                blendMode = BlendMode.Plus,
            )
            drawCircle(
                color = Color.White.copy(alpha = (alpha * 0.92f).coerceIn(0f, 1f)),
                radius = (baseR * 0.55f).coerceAtLeast(1.2f),
                center = Offset(cx, cy),
                blendMode = BlendMode.Plus,
            )
        }
    }

    /** 7. 液态波纹（3 条柔和交叉的半透明丝带光波在频谱背后律动） */
    private fun drawLiquidWave(
        scope: DrawScope,
        theme: RgbTheme,
        phase: Float,
        timeSec: Float,
        bassPulse: Float,
        strength: Float,
    ) = with(scope) {
        val w = size.width
        val h = size.height
        val centerY = h * 0.54f
        val pulse = 1f + bassPulse * 0.45f
        val segs = 32
        val step = w / segs

        for (layer in 0..2) {
            val hueShift = layer * 48f
            val amp = h * (0.08f + layer * 0.025f) * (1f + bassPulse * 0.35f)
            val freq = 3.2f + layer * 0.9f
            val speed = 0.85f + layer * 0.28f

            wavePath.reset()
            var prevX = 0f
            var prevY = centerY + sin(timeSec * speed + layer * 1.6f) * amp
            wavePath.moveTo(0f, prevY)

            for (i in 1..segs) {
                val x = i * step
                val frac = i.toFloat() / segs
                val env = sin(frac * PI).toFloat()
                val y = centerY + sin(frac * freq * PI.toFloat() + timeSec * speed + layer * 1.6f) * amp * env
                val midX = (prevX + x) * 0.5f
                val midY = (prevY + y) * 0.5f
                wavePath.quadraticTo(prevX, prevY, midX, midY)
                prevX = x
                prevY = y
            }
            wavePath.lineTo(w, centerY)

            val c1 = SpectrumColorPalette.sampleColor(theme, 0.14f, 0.95f, phase + hueShift)
            val c2 = SpectrumColorPalette.sampleColor(theme, 0.52f, 1.0f, phase + hueShift + 35f)
            val c3 = SpectrumColorPalette.sampleColor(theme, 0.86f, 0.90f, phase + hueShift + 70f)
            val waveBrush = Brush.horizontalGradient(listOf(Color.Transparent, c1, c2, c3, Color.Transparent))

            drawPath(
                path = wavePath,
                brush = waveBrush,
                style = Stroke(width = 26f + bassPulse * 10f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                alpha = (0.20f * strength * pulse).coerceIn(0f, 0.34f),
                blendMode = BlendMode.Plus,
            )
            drawPath(
                path = wavePath,
                brush = waveBrush,
                style = Stroke(width = 6f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                alpha = (0.50f * strength * pulse).coerceIn(0f, 0.72f),
                blendMode = BlendMode.Plus,
            )
        }
    }
}
