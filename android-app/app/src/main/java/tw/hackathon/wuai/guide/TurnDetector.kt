package tw.hackathon.wuai.guide

import kotlin.math.abs

/**
 * 用陀螺儀判斷使用者是不是在轉彎（繞著重力方向轉）。
 *  - 轉速超過 [startRadS] 開始累積角度；走路左右晃會正負抵消
 *  - 累積轉了 [minAngleDeg] 以上 → STARTED（舊畫面的提醒作廢）
 *  - 之後轉速低於 [endRadS] 持續 [settleMs] → ENDED（馬上重新偵測、新東西 1 次就唸）
 */
class TurnDetector(
    private val startRadS: Double = 0.6,
    private val endRadS: Double = 0.3,
    private val settleMs: Long = 250,
    private val minAngleDeg: Double = 25.0,
) {
    enum class Event { STARTED, ENDED }

    private var active = false
    private var announced = false
    private var angleRad = 0.0
    private var lastT = -1L
    private var calmSince = -1L

    val turning: Boolean get() = announced

    /** @param yawRate 繞重力方向的轉速（rad/s） */
    fun update(yawRate: Double, tMs: Long): Event? {
        val dt = if (lastT < 0) 0.0 else (tMs - lastT).coerceIn(0, 200) / 1000.0
        lastT = tMs
        val w = abs(yawRate)
        if (!active) {
            if (w < startRadS) return null
            active = true
            announced = false
            angleRad = 0.0
            calmSince = -1
        }
        angleRad += yawRate * dt
        if (!announced && Math.toDegrees(abs(angleRad)) >= minAngleDeg) {
            announced = true
            calmSince = if (w < endRadS) tMs else -1
            return Event.STARTED
        }
        if (w < endRadS) {
            if (calmSince < 0) calmSince = tMs
            if (tMs - calmSince >= settleMs) {
                active = false
                val was = announced
                announced = false
                return if (was) Event.ENDED else null
            }
        } else {
            calmSince = -1
        }
        return null
    }
}
