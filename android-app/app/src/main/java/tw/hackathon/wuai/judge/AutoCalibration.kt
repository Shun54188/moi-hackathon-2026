package tw.hackathon.wuai.judge

import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * 自動地面校正（不用貼膠帶、不用點四角）。
 *
 * 只要知道三件事，就能把畫面換算成地上的公分：
 *  1. 手機往下傾斜幾度、左右歪幾度：手機的重力感測器
 *  2. 鏡頭視角（焦距）：手機回報的鏡頭規格
 *  3. 手機離地多高：使用者設定一次（輪椅扶手約 80 公分、胸前約 120 公分）
 *
 * 假設前方是平地。算出來的對應關係用一個「虛擬長方形」的四角交給 [Calibration]，
 * 後面的格網、掃描範圍、通行判斷都不用改。
 *
 * 座標：
 *  - 影像：x 向右、y 向下（像素），主點在畫面中央
 *  - 相機：X 向右、Y 向下、Z 向前（看出去的方向）
 *  - 地面：x 向右、y 向前（公分），原點在手機正下方的地面
 */
object AutoCalibration {

    /** 手機姿態。pitch＝往下傾斜幾度（0＝水平看出去，90＝朝正下方），roll＝在畫面平面內歪幾度。 */
    data class Pose(val pitchDeg: Double, val rollDeg: Double)

    /**
     * 由重力感測器（Android 座標：手機直立時 y 朝上，背面鏡頭朝 -z）算姿態。
     * 感測器讀到的是「向上」的反作用力：手機平放桌面時 z≈+9.8。
     */
    fun poseFromGravity(gx: Double, gy: Double, gz: Double): Pose? {
        val g = sqrt(gx * gx + gy * gy + gz * gz)
        if (g < 1e-3) return null
        val pitch = Math.toDegrees(asin((gz / g).coerceIn(-1.0, 1.0)))
        val roll = Math.toDegrees(atan2(gx, gy))
        return Pose(pitch, roll)
    }

    /** 沒有鏡頭資料時的預設焦距：長邊視角約 66 度（多數手機主鏡頭）。 */
    fun defaultFocalPx(longSide: Int): Double = (longSide / 2.0) / tan(Math.toRadians(66.0 / 2))

    class Camera(
        val focalPx: Double,
        val cx: Double,
        val cy: Double,
        val heightCm: Double,
        pose: Pose,
    ) {
        private val up: DoubleArray
        private val fwd: DoubleArray
        private val right: DoubleArray

        init {
            val t = Math.toRadians(pose.pitchDeg)
            val r = Math.toRadians(pose.rollDeg)
            // 相機座標中的「向上」方向（由重力換算；相機 Y 向下、Z 向前）
            up = doubleArrayOf(cos(t) * sin(r), -cos(t) * cos(r), -sin(t))
            // 地面上的「向前」＝相機 Z 投影到地面；「向右」＝向前 × 向上
            val z = doubleArrayOf(0.0, 0.0, 1.0)
            val zu = dot(z, up)
            fwd = normalize(doubleArrayOf(z[0] - zu * up[0], z[1] - zu * up[1], z[2] - zu * up[2]))
            right = cross(fwd, up)
        }

        /** 地面（公分）→ 影像像素；在鏡頭後方回傳 null。 */
        fun groundToImage(x: Double, y: Double): Pt? {
            val p = DoubleArray(3) { i -> x * right[i] + y * fwd[i] - heightCm * up[i] }
            if (p[2] <= 1e-6) return null
            return Pt(focalPx * p[0] / p[2] + cx, focalPx * p[1] / p[2] + cy)
        }

        /** 影像像素 → 地面（公分）；在地平線以上回傳 null。 */
        fun imageToGround(u: Double, v: Double): Pt? {
            val ray = doubleArrayOf((u - cx) / focalPx, (v - cy) / focalPx, 1.0)
            val d = dot(ray, up)
            if (d >= -1e-6) return null
            val t = -heightCm / d
            val p = DoubleArray(3) { ray[it] * t }
            return Pt(dot(p, right), dot(p, fwd))
        }
    }

    class Result(val calibration: Calibration, val rect: RectSpec, val imagePts: List<Pt>, val camera: Camera)

    /**
     * 建立自動校正。手機太接近水平（看不到夠近的地面）或拍不到地面時回傳 null。
     * @param maxRangeCm 最遠看到哪裡（通行判斷只看前方 4 公尺內）
     */
    fun build(
        size: ImageSize,
        focalPx: Double,
        heightCm: Double,
        pose: Pose,
        widthCm: Double = 120.0,
        maxRangeCm: Double = NEAR_LIMIT_CM,
    ): Result? {
        if (heightCm <= 0 || pose.pitchDeg < 5 || pose.pitchDeg > 85) return null
        val cam = Camera(focalPx, size.width / 2.0, size.height / 2.0, heightCm, pose)
        fun inside(p: Pt?) = p != null && p.x >= 0 && p.y >= 0 && p.x <= size.width && p.y <= size.height
        val half = widthCm / 2
        // 找最近、且長方形近端兩角都在畫面內的距離
        var near = 20.0
        while (near < maxRangeCm - 100) {
            if (inside(cam.groundToImage(-half, near)) && inside(cam.groundToImage(half, near))) break
            near += 10
        }
        if (near >= maxRangeCm - 100) return null
        // 遠端：盡量到 4 公尺，但兩角都要在畫面內
        var far = maxRangeCm
        while (far > near + 60) {
            if (inside(cam.groundToImage(-half, far)) && inside(cam.groundToImage(half, far))) break
            far -= 10
        }
        if (far <= near + 60) return null
        val ground = listOf(Pt(-half, near), Pt(half, near), Pt(half, far), Pt(-half, far))
        val pts = ground.map { cam.groundToImage(it.x, it.y)!! }
        val rect = RectSpec(widthCm, far - near, near)
        val calib = Calibration.make(pts, rect, size) ?: return null
        return Result(calib, rect, pts, cam)
    }

    /** 姿態變化夠大才重算（避免手機輕微晃動就一直重設掃描）。 */
    fun changedEnough(a: Pose?, b: Pose, thresholdDeg: Double = 3.0): Boolean =
        a == null || abs(a.pitchDeg - b.pitchDeg) > thresholdDeg || abs(a.rollDeg - b.rollDeg) > thresholdDeg

    private fun dot(a: DoubleArray, b: DoubleArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
    private fun cross(a: DoubleArray, b: DoubleArray) = doubleArrayOf(
        a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0],
    )
    private fun normalize(a: DoubleArray): DoubleArray {
        val n = sqrt(dot(a, a))
        return doubleArrayOf(a[0] / n, a[1] / n, a[2] / n)
    }
}
