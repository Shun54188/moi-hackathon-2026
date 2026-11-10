package tw.hackathon.wuai.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import tw.hackathon.wuai.assess.FrameAssessment
import tw.hackathon.wuai.assess.Placement
import tw.hackathon.wuai.assess.TravelZone
import tw.hackathon.wuai.ui.theme.WuaiColors

/**
 * 畫行進範圍（白色虛線梯形）與物件框。
 * 顏色＋線型＋文字三重區分：紅粗實線＝前方、黃實線＝旁邊、藍虛線＝會移動。
 * 這一層只是視覺輔助；給 TalkBack 的資訊在狀態列。
 */
@Composable
fun DetectionOverlay(
    assessment: FrameAssessment?,
    zone: TravelZone,
    modifier: Modifier = Modifier,
) {
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = TextStyle(color = WuaiColors.Bg, fontSize = 16.sp, fontWeight = FontWeight.Bold)

    Canvas(modifier) {
        drawZone(zone)

        assessment?.objects?.forEach { obj ->
            val b = obj.source.box
            val left = b.left * size.width
            val top = b.top * size.height
            val right = b.right * size.width
            val bottom = b.bottom * size.height
            val color = when (obj.placement) {
                Placement.FRONT -> WuaiColors.Front
                Placement.SIDE -> WuaiColors.Side
                Placement.MOVING -> WuaiColors.Moving
            }
            val strokeWidth = (if (obj.placement == Placement.FRONT) 6.dp else 4.dp).toPx()
            val dash = if (obj.placement == Placement.MOVING) {
                PathEffect.dashPathEffect(floatArrayOf(18f, 12f))
            } else {
                null
            }

            // 外圈加一道半透明黑邊，任何背景下都看得清楚
            drawRect(
                color = Color.Black.copy(alpha = 0.55f),
                topLeft = Offset(left, top),
                size = Size(right - left, bottom - top),
                style = Stroke(width = strokeWidth + 4.dp.toPx()),
            )
            drawRect(
                color = color,
                topLeft = Offset(left, top),
                size = Size(right - left, bottom - top),
                style = Stroke(width = strokeWidth, pathEffect = dash),
            )

            val text = when (obj.placement) {
                Placement.FRONT -> "前方・${obj.nameZh}"
                Placement.SIDE -> "旁邊・${obj.nameZh}"
                Placement.MOVING -> "${obj.nameZh}・會移動"
            }
            val layout = textMeasurer.measure(text, labelStyle)
            val padX = 8.dp.toPx()
            val padY = 2.dp.toPx()
            val chipW = layout.size.width + padX * 2
            val chipH = layout.size.height + padY * 2
            val chipX = left.coerceIn(0f, (size.width - chipW).coerceAtLeast(0f))
            val chipY = (top - chipH - 2.dp.toPx()).coerceAtLeast(0f)
            drawRect(color, topLeft = Offset(chipX, chipY), size = Size(chipW, chipH))
            drawText(layout, topLeft = Offset(chipX + padX, chipY + padY))
        }
    }
}

private fun DrawScope.drawZone(zone: TravelZone) {
    val path = Path().apply {
        zone.corners().forEachIndexed { i, (x, y) ->
            val px = x * size.width
            val py = y * size.height
            if (i == 0) moveTo(px, py) else lineTo(px, py)
        }
        close()
    }
    drawPath(path, Color.White.copy(alpha = 0.08f))
    drawPath(
        path,
        Color.White,
        style = Stroke(
            width = 3.dp.toPx(),
            join = StrokeJoin.Round,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(24f, 18f)),
        ),
    )
}
