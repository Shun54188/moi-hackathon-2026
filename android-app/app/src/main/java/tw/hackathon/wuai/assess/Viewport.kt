package tw.hackathon.wuai.assess

import kotlin.math.max

/**
 * 影像座標 → 螢幕座標。
 *
 * 預覽畫面用 PreviewView 的 FILL_CENTER（等比放大填滿、裁掉多出來的邊），
 * 所以分析影像的左右（或上下）有一部分不會出現在螢幕上。
 * 行進範圍是用「螢幕上看到的畫面」定義的，因此物件框要先換到同一個座標系再判斷。
 */
object Viewport {
    fun fillCenter(
        box: NormBox,
        imageWidth: Int,
        imageHeight: Int,
        viewWidth: Int,
        viewHeight: Int,
    ): NormBox {
        if (imageWidth <= 0 || imageHeight <= 0 || viewWidth <= 0 || viewHeight <= 0) return box
        val scale = max(viewWidth.toFloat() / imageWidth, viewHeight.toFloat() / imageHeight)
        val dx = (viewWidth - imageWidth * scale) / 2f
        val dy = (viewHeight - imageHeight * scale) / 2f
        fun mapX(x: Float) = (x * imageWidth * scale + dx) / viewWidth
        fun mapY(y: Float) = (y * imageHeight * scale + dy) / viewHeight
        return NormBox(mapX(box.left), mapY(box.top), mapX(box.right), mapY(box.bottom))
    }
}
