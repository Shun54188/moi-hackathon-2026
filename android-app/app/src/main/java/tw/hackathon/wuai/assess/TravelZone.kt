package tw.hackathon.wuai.assess

/**
 * 行進範圍：畫面下方中間的梯形（座標為「螢幕上看到的畫面」正規化座標）。
 *
 * 預設：上緣在畫面高度 45%，上寬 32%，下緣在畫面底部，下寬 76%，左右置中。
 */
data class TravelZone(
    val topY: Float = 0.45f,
    val topWidth: Float = 0.32f,
    val bottomY: Float = 1.0f,
    val bottomWidth: Float = 0.76f,
    val centerX: Float = 0.5f,
) {
    init {
        require(bottomY > topY) { "bottomY 必須大於 topY" }
    }

    /** 在高度 y 時，梯形的半寬。y 超出範圍時夾在上下緣。 */
    fun halfWidthAt(y: Float): Float {
        val t = ((y - topY) / (bottomY - topY)).coerceIn(0f, 1f)
        return (topWidth + (bottomWidth - topWidth) * t) / 2f
    }

    /**
     * 物件框的底邊（物件貼地處）有沒有碰到梯形。
     * 底邊低於畫面底部（物件很近、被切掉）時，用畫面底部判斷。
     * 底邊在梯形上緣以上（太遠），不算碰到。
     */
    fun bottomEdgeTouches(box: NormBox): Boolean {
        val y = box.bottom.coerceAtMost(bottomY)
        if (y < topY) return false
        val hw = halfWidthAt(y)
        return box.left <= centerX + hw && box.right >= centerX - hw
    }

    /** 四個角（左上、右上、右下、左下），畫虛線用。 */
    fun corners(): List<Pair<Float, Float>> = listOf(
        (centerX - topWidth / 2f) to topY,
        (centerX + topWidth / 2f) to topY,
        (centerX + bottomWidth / 2f) to bottomY,
        (centerX - bottomWidth / 2f) to bottomY,
    )

    companion object {
        val DEFAULT = TravelZone()
    }
}
