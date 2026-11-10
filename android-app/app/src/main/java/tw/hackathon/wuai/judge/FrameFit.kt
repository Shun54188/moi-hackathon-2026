package tw.hackathon.wuai.judge

import kotlin.math.max
import kotlin.math.min

/**
 * 影像像素 ↔ 畫面像素的換算。
 * fill=true：等比放大填滿、裁掉多出來的部分（相機預覽 FILL_CENTER）。
 * fill=false：等比縮小完整顯示、留黑邊（照片、影片、示範畫面）。
 */
class FrameFit(
    val imageWidth: Int,
    val imageHeight: Int,
    val viewWidth: Float,
    val viewHeight: Float,
    fill: Boolean,
) {
    val scale: Float = if (imageWidth <= 0 || imageHeight <= 0) 1f else {
        val sx = viewWidth / imageWidth
        val sy = viewHeight / imageHeight
        if (fill) max(sx, sy) else min(sx, sy)
    }
    val offsetX: Float = (viewWidth - imageWidth * scale) / 2f
    val offsetY: Float = (viewHeight - imageHeight * scale) / 2f

    fun toViewX(x: Double): Float = (x * scale + offsetX).toFloat()
    fun toViewY(y: Double): Float = (y * scale + offsetY).toFloat()

    /** 畫面上點到的位置 → 影像像素；落在影像外回傳 null。 */
    fun toImage(vx: Float, vy: Float): Pt? {
        val x = ((vx - offsetX) / scale).toDouble()
        val y = ((vy - offsetY) / scale).toDouble()
        return if (x < 0 || y < 0 || x > imageWidth || y > imageHeight) null else Pt(x, y)
    }
}
