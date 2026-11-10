package tw.hackathon.wuai.judge

import kotlin.math.abs
import kotlin.math.sign

/**
 * 平面透視轉換（地面四點校正）。純 Kotlin，移植自 AI_race 網頁原型 homography.js，
 * 輸入輸出與驗收案例保持一致。
 *
 * 地面座標：以校正矩形中線為 x=0（向右為正），輪椅前緣為 y=0（向前為正），單位公分。
 */
data class Pt(val x: Double, val y: Double)

typealias Poly = List<Pt>

data class RectSpec(val widthCm: Double, val lengthCm: Double, val nearCm: Double)

data class ImageSize(val width: Int, val height: Int)

typealias Mat3 = Array<DoubleArray>

object Homography {

    /** 由 4 組對應點求 3x3 矩陣 H，使 H * src ≈ dst。 */
    fun solve(src: List<Pt>, dst: List<Pt>): Mat3? {
        require(src.size == 4 && dst.size == 4) { "需要 4 組對應點" }
        val a = ArrayList<DoubleArray>(8)
        val b = ArrayList<Double>(8)
        for (i in 0 until 4) {
            val (x, y) = src[i]
            val (u, v) = dst[i]
            a += doubleArrayOf(x, y, 1.0, 0.0, 0.0, 0.0, -u * x, -u * y); b += u
            a += doubleArrayOf(0.0, 0.0, 0.0, x, y, 1.0, -v * x, -v * y); b += v
        }
        val h = solveLinear(a, b) ?: return null
        return arrayOf(
            doubleArrayOf(h[0], h[1], h[2]),
            doubleArrayOf(h[3], h[4], h[5]),
            doubleArrayOf(h[6], h[7], 1.0),
        )
    }

    private fun solveLinear(a: List<DoubleArray>, b: List<Double>): DoubleArray? {
        val n = b.size
        val m = Array(n) { i -> DoubleArray(n + 1).also { row -> a[i].copyInto(row); row[n] = b[i] } }
        for (col in 0 until n) {
            var pivot = col
            for (r in col + 1 until n) if (abs(m[r][col]) > abs(m[pivot][col])) pivot = r
            if (abs(m[pivot][col]) < 1e-12) return null // 四點共線或重複
            val tmp = m[col]; m[col] = m[pivot]; m[pivot] = tmp
            for (r in 0 until n) {
                if (r == col) continue
                val f = m[r][col] / m[col][col]
                for (c in col..n) m[r][c] -= f * m[col][c]
            }
        }
        return DoubleArray(n) { i -> m[i][n] / m[i][i] }
    }

    fun invert(m: Mat3): Mat3? {
        val (a, b, c) = m[0].toList()
        val (d, e, f) = m[1].toList()
        val (g, h, i) = m[2].toList()
        val ca = e * i - f * h
        val cb = -(d * i - f * g)
        val cc = d * h - e * g
        val det = a * ca + b * cb + c * cc
        if (abs(det) < 1e-15) return null
        return arrayOf(
            doubleArrayOf(ca / det, -(b * i - c * h) / det, (b * f - c * e) / det),
            doubleArrayOf(cb / det, (a * i - c * g) / det, -(a * f - c * d) / det),
            doubleArrayOf(cc / det, -(a * h - b * g) / det, (a * e - b * d) / det),
        )
    }

    /** 套用 H。w 的正負用來判斷點是否落在地平線另一側。 */
    fun apply(h: Mat3, p: Pt): Pair<Pt, Double>? {
        val u = h[0][0] * p.x + h[0][1] * p.y + h[0][2]
        val v = h[1][0] * p.x + h[1][1] * p.y + h[1][2]
        val w = h[2][0] * p.x + h[2][1] * p.y + h[2][2]
        if (abs(w) < 1e-12) return null
        return Pt(u / w, v / w) to w
    }
}

/**
 * 地面校正。imagePts 依序是影像上的【近左、近右、遠右、遠左】四角（像素）。
 * 建立失敗（四點交叉、尺寸無效、超出畫面）回傳 null。
 */
class Calibration private constructor(
    val imagePts: List<Pt>,
    val rect: RectSpec,
    val imageSize: ImageSize,
    private val imgToGround: Mat3,
    private val groundToImg: Mat3,
    private val signG2I: Double,
    private val signI2G: Double,
) {
    /** 影像 → 地面（公分）。落在地平線以上回傳 null。 */
    fun imageToGround(p: Pt): Pt? {
        val (q, w) = Homography.apply(imgToGround, p) ?: return null
        return if (sign(w) == signI2G) q else null
    }

    /** 地面（公分）→ 影像。在鏡頭後方回傳 null。 */
    fun groundToImage(p: Pt): Pt? {
        val (q, w) = Homography.apply(groundToImg, p) ?: return null
        return if (sign(w) == signG2I) q else null
    }

    companion object {
        val CORNER_NAMES = listOf("近左", "近右", "遠右", "遠左")

        fun make(imagePts: List<Pt>, rect: RectSpec, imageSize: ImageSize): Calibration? {
            val (w, l, d0) = rect
            if (!listOf(w, l, d0).all { it.isFinite() } || w <= 0 || l <= 0 || d0 < 0) return null
            if (imagePts.size != 4) return null
            if (!imagePts.all {
                    it.x.isFinite() && it.y.isFinite() && it.x >= 0 && it.y >= 0 &&
                        it.x <= imageSize.width && it.y <= imageSize.height
                }
            ) return null
            val turns = imagePts.indices.map { i ->
                val a = imagePts[i]
                val b = imagePts[(i + 1) % 4]
                val c = imagePts[(i + 2) % 4]
                (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x)
            }
            if (!turns.all { it > 0 } && !turns.all { it < 0 }) return null
            val ground = listOf(Pt(-w / 2, d0), Pt(w / 2, d0), Pt(w / 2, d0 + l), Pt(-w / 2, d0 + l))
            val i2g = Homography.solve(imagePts, ground) ?: return null
            val g2i = Homography.invert(i2g) ?: return null
            val ref = Homography.apply(g2i, Pt(0.0, d0 + l / 2)) ?: return null
            val back = Homography.apply(i2g, ref.first) ?: return null
            return Calibration(imagePts.toList(), rect, imageSize, i2g, g2i, sign(ref.second), sign(back.second))
        }
    }
}
