package tw.hackathon.wuai.judge

/**
 * 示範畫面（移植自 AI_race demo.js）：用已知的「假相機」畫出騎樓地面、校正膠帶與紙箱。
 * 這裡只產生幾何（要畫的多邊形與人工標註），實際繪圖在 Android 端。
 * 障礙與遮擋以「人工標註」預先放好（模型認不出畫出來的紙箱）。
 */
object DemoScenes {
    val SIZE = ImageSize(960, 720)
    val RECT = RectSpec(160.0, 200.0, 50.0)
    val CALIB_PTS = listOf(Pt(230.0, 660.0), Pt(730.0, 660.0), Pt(600.0, 330.0), Pt(360.0, 330.0))

    enum class Key(val zh: String, val expect: String) {
        CLEAR("淨空", "有候選動線"),
        SIDE("紙箱靠邊", "有候選動線"),
        MIDDLE("紙箱在中間", "通行空間不足"),
        HIDDEN("行人擋住視線", "無法確認"),
    }

    private data class Block(val x0: Double, val x1: Double, val y0: Double, val y1: Double, val h: Double)

    private fun boxesOf(key: Key) = when (key) {
        Key.CLEAR -> emptyList()
        Key.SIDE, Key.HIDDEN -> listOf(Block(30.0, 80.0, 120.0, 160.0, 45.0))
        Key.MIDDLE -> listOf(Block(-35.0, 35.0, 120.0, 160.0, 45.0))
    }

    private fun pillarsOf(key: Key) =
        if (key == Key.HIDDEN) listOf(Block(-40.0, -10.0, 90.0, 110.0, 160.0)) else emptyList()

    /** 要畫的形狀。顏色是 ARGB。 */
    data class Shape(val points: Poly, val fill: Long? = null, val stroke: Long? = null, val strokeWidth: Float = 1f)

    data class ImageObstacle(val poly: Poly, val category: String, val label: String)

    class Scene(
        val key: Key,
        val calibration: Calibration,
        val shapes: List<Shape>,
        val obstacles: List<ImageObstacle>,
        val occluders: List<Poly>,
    ) {
        /** 預設可用地面＝校正矩形本身。 */
        val floor: List<Poly> get() = listOf(CALIB_PTS)
    }

    private fun quad(x0: Double, x1: Double, y0: Double, y1: Double) =
        listOf(Pt(x0, y0), Pt(x1, y0), Pt(x1, y1), Pt(x0, y1))

    fun build(key: Key): Scene {
        val calib = Calibration.make(CALIB_PTS, RECT, SIZE) ?: error("示範校正失敗")
        fun p(pt: Pt) = calib.groundToImage(pt) ?: Pt(pt.x, pt.y)
        fun Poly.img() = map { p(it) }
        val shapes = mutableListOf<Shape>()
        shapes += Shape(listOf(Pt(0.0, 0.0), Pt(960.0, 0.0), Pt(960.0, 720.0), Pt(0.0, 720.0)), fill = 0xFF9A948A)
        shapes += Shape(quad(-400.0, -80.0, -20.0, 520.0).img(), fill = 0xFF4A4A4A) // 左側車道
        shapes += Shape(quad(80.0, 400.0, -20.0, 520.0).img(), fill = 0xFFB5AB98) // 右側店面牆腳
        shapes += Shape(quad(-80.0, 80.0, -20.0, 520.0).img(), fill = 0xFFD9D3C6) // 騎樓地面
        var y = 0.0
        while (y <= 520) { shapes += Shape(listOf(p(Pt(-80.0, y)), p(Pt(80.0, y))), stroke = 0x1F000000); y += 40 }
        var x = -80.0
        while (x <= 80) { shapes += Shape(listOf(p(Pt(x, -20.0)), p(Pt(x, 520.0))), stroke = 0x1F000000); x += 40 }
        shapes += Shape(listOf(p(Pt(-80.0, -20.0)), p(Pt(-80.0, 520.0))), stroke = 0xFFEFEFEF, strokeWidth = 4f) // 路緣
        shapes += Shape(quad(-RECT.widthCm / 2, RECT.widthCm / 2, RECT.nearCm, RECT.nearCm + RECT.lengthCm).img() + p(Pt(-RECT.widthCm / 2, RECT.nearCm)),
            stroke = 0xFFF2C200, strokeWidth = 5f) // 校正膠帶

        val obstacles = mutableListOf<ImageObstacle>()
        val occluders = mutableListOf<Poly>()
        val things = (pillarsOf(key).map { it to false } + boxesOf(key).map { it to true }).sortedByDescending { it.first.y0 }
        for ((t, isBox) in things) {
            val foot = quad(t.x0, t.x1, t.y0, t.y1).img() // 近左 近右 遠右 遠左
            val pxNear = (foot[1].x - foot[0].x) / (t.x1 - t.x0)
            val pxFar = (foot[2].x - foot[3].x) / (t.x1 - t.x0)
            val hn = t.h * pxNear
            val hf = t.h * pxFar
            fun up(q: Pt, h: Double) = Pt(q.x, q.y - h)
            val top = listOf(up(foot[0], hn), up(foot[1], hn), up(foot[2], hf), up(foot[3], hf))
            val front = listOf(foot[0], foot[1], top[1], top[0])
            val colors = if (isBox) Triple(0xFFB0824F, 0xFFC99A63, 0xFF8E6639) else Triple(0xFF2F4A6B, 0xFF3D5D85, 0xFF263D59)
            shapes += Shape(front, fill = colors.first, stroke = 0x59000000, strokeWidth = 1.5f)
            shapes += Shape(top, fill = colors.second, stroke = 0x59000000, strokeWidth = 1.5f)
            shapes += Shape(listOf(foot[1], foot[2], top[2], top[1]), fill = colors.third)
            if (isBox) obstacles += ImageObstacle(foot, "goods", "紙箱")
            else occluders += listOf(foot[0], foot[1], foot[2], top[2], top[3], top[0]) // 行人與後方地面都看不到
        }
        return Scene(key, calib, shapes, obstacles, occluders)
    }
}
