package com.music.spectrum

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 舞台灯光的图标与排布。
 *
 * 图标一套画法两种笔触：
 * - 未选中：细线单色（方案 A），安静不抢眼；
 * - 选中：青→紫渐变 + 柔和光晕（方案 B 的加强态），一眼看出当前是哪一个。
 * 排布固定 3 列等宽网格，12 个场景各占一格，“关闭”单独一行通栏，不再参差。
 */

private val LineColor = Color(0xFFEAF6FF)
private val GradStart = Color(0xFF42F0FF)
private val GradEnd = Color(0xFF9B7BFF)

/** 一次格子点击 */
@Composable
fun StageModeGrid(
    selected: StageLightMode,
    onSelect: (StageLightMode) -> Unit,
    modifier: Modifier = Modifier,
    /** 自定义模式下已经点亮的叠加层（存枚举名） */
    customLayers: Set<String> = emptySet(),
) {
    /** 自定义模式下，单个图标算不算“亮着” */
    fun isOn(mode: StageLightMode): Boolean =
        if (selected == StageLightMode.CUSTOM) customLayers.contains(mode.name) else mode == selected
    val scenes = StageLightMode.entries.filter { it != StageLightMode.OFF }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(7.dp)) {
        scenes.chunked(3).forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                row.forEach { mode ->
                    StageModeCell(
                        mode = mode,
                        selected = isOn(mode),
                        modifier = Modifier.weight(1f),
                    ) { onSelect(mode) }
                }
                // 最后一行不满 3 个时补空位，保证网格始终对齐
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        StageModeCell(
            mode = StageLightMode.OFF,
            selected = selected == StageLightMode.OFF,
            modifier = Modifier.fillMaxWidth(),
        ) { onSelect(StageLightMode.OFF) }
    }
}

@Composable
private fun StageModeCell(
    mode: StageLightMode,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = modifier
            .height(40.dp)
            .clip(shape)
            .background(if (selected) Color(0x33FFFFFF) else Color(0x14FFFFFF))
            .border(
                width = if (selected) 1.2.dp else 0.7.dp,
                color = if (selected) Color(0x99CCF6FF) else Color(0x2EFFFFFF),
                shape = shape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        StageModeIcon(mode = mode, selected = selected, size = 18.dp)
        Spacer(Modifier.width(5.dp))
        Text(
            text = mode.displayName,
            color = if (selected) Color.White else Color(0xE6FFFFFF),
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
    }
}

/** 单个图标；选中时用渐变笔触并加一层光晕 */
@Composable
fun StageModeIcon(
    mode: StageLightMode,
    selected: Boolean,
    size: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val s = this.size.minDimension / 24f
        val brush = if (selected) {
            Brush.linearGradient(
                colors = listOf(GradStart, GradEnd),
                start = Offset(0f, this.size.height),
                end = Offset(this.size.width, 0f),
            )
        } else {
            SolidColor(LineColor)
        }
        val w = (if (selected) 2.0f else 1.5f) * s
        if (selected) {
            // 柔和光晕：不用系统模糊，画一层低透明度径向渐变就够
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x4D42F0FF), Color(0x00000000)),
                    center = Offset(12f * s, 12f * s),
                    radius = 13f * s,
                ),
                radius = 13f * s,
                center = Offset(12f * s, 12f * s),
            )
        }
        drawStageIcon(mode, brush, w, s)
    }
}

private fun DrawScope.line(brush: Brush, w: Float, x1: Float, y1: Float, x2: Float, y2: Float, s: Float) {
    drawLine(
        brush = brush,
        start = Offset(x1 * s, y1 * s),
        end = Offset(x2 * s, y2 * s),
        strokeWidth = w,
        cap = StrokeCap.Round,
    )
}

private fun DrawScope.ring(brush: Brush, w: Float, cx: Float, cy: Float, rx: Float, ry: Float, s: Float) {
    drawOval(
        brush = brush,
        topLeft = Offset((cx - rx) * s, (cy - ry) * s),
        size = Size(rx * 2 * s, ry * 2 * s),
        style = Stroke(width = w),
    )
}

private fun DrawScope.dot(brush: Brush, cx: Float, cy: Float, r: Float, s: Float) {
    drawCircle(brush = brush, radius = r * s, center = Offset(cx * s, cy * s))
}

private fun DrawScope.wave(brush: Brush, w: Float, y: Float, amp: Float, s: Float) {
    val p = Path()
    p.moveTo(3.6f * s, y * s)
    p.cubicTo(
        6.0f * s, (y - amp) * s,
        9.2f * s, (y + amp) * s,
        12.0f * s, y * s,
    )
    p.cubicTo(
        14.8f * s, (y - amp) * s,
        18.0f * s, (y + amp) * s,
        20.4f * s, y * s,
    )
    drawPath(path = p, brush = brush, style = Stroke(width = w, cap = StrokeCap.Round))
}

private fun DrawScope.drawStageIcon(mode: StageLightMode, brush: Brush, w: Float, s: Float) {
    when (mode) {
        StageLightMode.OFF -> {
            // 电源符号：上开口的圆弧 + 竖杆
            drawArc(
                brush = brush,
                startAngle = -60f,
                sweepAngle = 300f,
                useCenter = false,
                topLeft = Offset(4f * s, 4.2f * s),
                size = Size(16f * s, 16f * s),
                style = Stroke(width = w, cap = StrokeCap.Round),
            )
            line(brush, w, 12f, 2.6f, 12f, 10.4f, s)
        }

        StageLightMode.SPOTLIGHT -> {
            // 灯头 + 光锥 + 地面光斑
            val cone = Path().apply {
                moveTo(7.6f * s, 3.4f * s)
                lineTo(10.8f * s, 3.4f * s)
                lineTo(13.6f * s, 16.2f * s)
                lineTo(3.4f * s, 16.2f * s)
                close()
            }
            drawPath(cone, brush = brush, style = Stroke(width = w, cap = StrokeCap.Round))
            ring(brush, w * 0.9f, 8.5f, 18.4f, 5.6f, 1.5f, s)
        }

        StageLightMode.LASER -> {
            line(brush, w, 3.6f, 15.0f, 20.4f, 5.0f, s)
            line(brush, w * 0.8f, 3.6f, 18.2f, 20.4f, 8.2f, s)
            line(brush, w * 0.65f, 3.6f, 11.8f, 20.4f, 1.8f, s)
            dot(brush, 20.4f, 5.0f, 1.4f, s)
        }

        StageLightMode.FOG_WASH -> {
            wave(brush, w, 7.2f, 1.5f, s)
            wave(brush, w * 0.8f, 15.6f, 1.5f, s)
            dot(brush, 7.4f, 11.4f, 0.95f, s)
            dot(brush, 12f, 11.4f, 0.95f, s)
            dot(brush, 16.6f, 11.4f, 0.95f, s)
        }

        StageLightMode.BOKEH -> {
            ring(brush, w, 9f, 8.6f, 3.2f, 3.2f, s)
            ring(brush, w * 0.85f, 16.2f, 12f, 2.1f, 2.1f, s)
            ring(brush, w * 0.7f, 8.4f, 16.4f, 1.5f, 1.5f, s)
            ring(brush, w * 0.6f, 15.4f, 18.2f, 1.2f, 1.2f, s)
        }

        StageLightMode.AURORA_CLOUD -> {
            wave(brush, w, 9.4f, 2.2f, s)
            wave(brush, w * 0.8f, 15.6f, 2.2f, s)
        }

        StageLightMode.FIREFLY -> {
            // 四角星 + 几点萤火
            val star = Path().apply {
                moveTo(9.4f * s, 3.6f * s)
                lineTo(10.9f * s, 7.0f * s)
                lineTo(14.3f * s, 8.5f * s)
                lineTo(10.9f * s, 10.0f * s)
                lineTo(9.4f * s, 13.4f * s)
                lineTo(7.9f * s, 10.0f * s)
                lineTo(4.5f * s, 8.5f * s)
                lineTo(7.9f * s, 7.0f * s)
                close()
            }
            drawPath(star, brush = brush, style = Stroke(width = w, cap = StrokeCap.Round))
            dot(brush, 17f, 6.6f, 1.2f, s)
            dot(brush, 15.6f, 15.2f, 1.5f, s)
            dot(brush, 19f, 18.4f, 1.0f, s)
            dot(brush, 7.2f, 18.4f, 1.2f, s)
        }

        StageLightMode.LIQUID_WAVE -> {
            ring(brush, w, 12f, 12f, 2.0f, 2.0f, s)
            ring(brush, w * 0.8f, 12f, 12f, 5.4f, 4.2f, s)
            ring(brush, w * 0.6f, 12f, 12f, 8.8f, 6.6f, s)
        }

        StageLightMode.SMOKE_JET -> {
            // 喷口 + 立管 + 两侧雾丝 + 雾点
            drawRoundRect(
                brush = brush,
                topLeft = Offset(9.6f * s, 17.4f * s),
                size = Size(4.8f * s, 3.4f * s),
                cornerRadius = CornerRadius(0.8f * s),
                style = Stroke(width = w),
            )
            line(brush, w, 12f, 17.4f, 12f, 13.2f, s)
            line(brush, w * 0.85f, 12f, 13.2f, 6.6f, 7.4f, s)
            line(brush, w * 0.85f, 12f, 13.2f, 17.4f, 7.4f, s)
            dot(brush, 5.6f, 5.6f, 1.15f, s)
            dot(brush, 18.4f, 5.6f, 1.15f, s)
            dot(brush, 12f, 4.2f, 1.25f, s)
        }

        StageLightMode.COMBO_LIVE -> {
            // 麦克风
            drawRoundRect(
                brush = brush,
                topLeft = Offset(9.3f * s, 2.8f * s),
                size = Size(5.4f * s, 9.4f * s),
                cornerRadius = CornerRadius(2.7f * s),
                style = Stroke(width = w),
            )
            drawArc(
                brush = brush,
                startAngle = 0f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = Offset(6.4f * s, 6.0f * s),
                size = Size(11.2f * s, 11.2f * s),
                style = Stroke(width = w, cap = StrokeCap.Round),
            )
            line(brush, w, 12f, 17.2f, 12f, 20.4f, s)
            line(brush, w, 8.8f, 20.4f, 15.2f, 20.4f, s)
        }

        StageLightMode.COMBO_CLUB -> {
            // 反光灯球 + 射线 + 底座
            ring(brush, w, 12f, 9.4f, 4.4f, 4.4f, s)
            line(brush, w * 0.7f, 7.6f, 9.4f, 16.4f, 9.4f, s)
            line(brush, w * 0.7f, 12f, 5.0f, 12f, 13.8f, s)
            line(brush, w * 0.8f, 4.4f, 13.4f, 6.8f, 15.8f, s)
            line(brush, w * 0.8f, 19.6f, 13.4f, 17.2f, 15.8f, s)
            line(brush, w * 0.7f, 4.6f, 5.4f, 6.8f, 7.4f, s)
            line(brush, w * 0.7f, 19.4f, 5.4f, 17.2f, 7.4f, s)
        }

        StageLightMode.COMBO_DREAM -> {
            // 月牙 + 小星
            drawArc(
                brush = brush,
                startAngle = 50f,
                sweepAngle = 280f,
                useCenter = false,
                topLeft = Offset(4.6f * s, 4.6f * s),
                size = Size(13.4f * s, 13.4f * s),
                style = Stroke(width = w, cap = StrokeCap.Round),
            )
            val star = Path().apply {
                moveTo(17.4f * s, 6.4f * s)
                lineTo(18.2f * s, 8.6f * s)
                lineTo(20.4f * s, 9.4f * s)
                lineTo(18.2f * s, 10.2f * s)
                lineTo(17.4f * s, 12.4f * s)
                lineTo(16.6f * s, 10.2f * s)
                lineTo(14.4f * s, 9.4f * s)
                lineTo(16.6f * s, 8.6f * s)
                close()
            }
            drawPath(star, brush = brush, style = Stroke(width = w * 0.8f, cap = StrokeCap.Round))
        }

        StageLightMode.CUSTOM -> {
            // 两根滑杆
            line(brush, w, 4.4f, 8.4f, 19.6f, 8.4f, s)
            ring(brush, w, 15.2f, 8.4f, 2.0f, 2.0f, s)
            line(brush, w, 4.4f, 15.6f, 19.6f, 15.6f, s)
            ring(brush, w, 8.8f, 15.6f, 2.0f, 2.0f, s)
        }
    }
}
