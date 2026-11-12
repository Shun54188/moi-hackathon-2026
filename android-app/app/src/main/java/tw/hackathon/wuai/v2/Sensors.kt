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
 */
class GravitySensor(context: Context, private val onPose: (AutoCalibration.Pose) -> Unit) : SensorEventListener {
    private val sm = context.getSystemService(SensorManager::class.java)
    private val gravity = sm?.getDefaultSensor(Sensor.TYPE_GRAVITY)
    private val accel = sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val g = DoubleArray(3)
    private var started = false
    private var primed = false

    fun start() {
        if (started || sm == null) return
        val s = gravity ?: accel ?: return
        started = sm.registerListener(this, s, SensorManager.SENSOR_DELAY_UI)
        primed = false
    }

    fun stop() {
        if (!started) return
        sm?.unregisterListener(this)
        started = false
    }

    override fun onSensorChanged(e: SensorEvent) {
        // 加速度計含手部晃動，用低通濾波只留重力；重力感測器本身已經平滑，濾波係數放寬
        val a = if (e.sensor.type == Sensor.TYPE_GRAVITY) 0.5 else 0.1
        for (i in 0..2) g[i] = if (!primed) e.values[i].toDouble() else g[i] + a * (e.values[i] - g[i])
        primed = true
        AutoCalibration.poseFromGravity(g[0], g[1], g[2])?.let(onPose)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
