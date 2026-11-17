package tw.hackathon.wuai.v2

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import tw.hackathon.wuai.judge.AutoCalibration
import kotlin.math.max

/** 讀後鏡頭的焦距與感光元件尺寸，給自動校正換算畫面視角。 */
object CameraIntrinsics {
    /**
     * 主鏡頭焦距 ÷ 感光元件長邊（兩者都是公釐）。乘上影像長邊的像素數，就是焦距（像素）。
     * 讀不到時回傳 null，改用預設視角。
     */
    fun focalPerLongSide(context: Context): Double? = try {
        val cm = context.getSystemService(CameraManager::class.java)
        val id = cm.cameraIdList.firstOrNull {
            cm.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        }
        id?.let {
            val ch = cm.getCameraCharacteristics(it)
            val f = ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
            val s = ch.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
            if (f != null && s != null && f > 0) f.toDouble() / max(s.width, s.height) else null
        }
    } catch (_: Throwable) {
        null
    }
}

/**
 * 重力感測器 → 手機往下傾斜幾度、左右歪幾度。沒有重力感測器的手機改用加速度計＋低通濾波。
 * App 鎖定直向，所以感測器座標就是手機直拿時的座標。
 * 走路時手機會上下晃，傾斜角做較強的平滑（約 0.5 秒），距離才不會一直跳。
 *
 * 另外讀陀螺儀，換算成「繞重力方向的轉速」（rad/s）給 [onYaw]，用來判斷轉彎。
 */
class GravitySensor(
    context: Context,
    private val onYaw: ((rateRadS: Double, tMs: Long) -> Unit)? = null,
    private val onPose: (AutoCalibration.Pose) -> Unit,
) : SensorEventListener {
    private val sm = context.getSystemService(SensorManager::class.java)
    private val gravity = sm?.getDefaultSensor(Sensor.TYPE_GRAVITY)
    private val accel = sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val gyro = sm?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val g = DoubleArray(3)
    private var started = false
    private var primed = false

    fun start() {
        if (started || sm == null) return
        val s = gravity ?: accel ?: return
        started = sm.registerListener(this, s, SensorManager.SENSOR_DELAY_UI)
        if (onYaw != null && gyro != null) sm.registerListener(this, gyro, SensorManager.SENSOR_DELAY_GAME)
        primed = false
    }

    fun stop() {
        if (!started) return
        sm?.unregisterListener(this)
        started = false
    }

    override fun onSensorChanged(e: SensorEvent) {
        if (e.sensor.type == Sensor.TYPE_GYROSCOPE) {
            if (!primed) return
            val n = kotlin.math.sqrt(g[0] * g[0] + g[1] * g[1] + g[2] * g[2])
            if (n < 1e-3) return
            val yaw = (e.values[0] * g[0] + e.values[1] * g[1] + e.values[2] * g[2]) / n
            onYaw?.invoke(yaw, e.timestamp / 1_000_000)
            return
        }
        // 加速度計含手部晃動，濾波較強；重力感測器本身已經平滑，濾波稍放寬（UI 頻率約每 60 毫秒一筆）
        val a = if (e.sensor.type == Sensor.TYPE_GRAVITY) 0.15 else 0.08
        for (i in 0..2) g[i] = if (!primed) e.values[i].toDouble() else g[i] + a * (e.values[i] - g[i])
        primed = true
        AutoCalibration.poseFromGravity(g[0], g[1], g[2])?.let(onPose)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
