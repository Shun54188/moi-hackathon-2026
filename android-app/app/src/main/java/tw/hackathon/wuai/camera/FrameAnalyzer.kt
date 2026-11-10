package tw.hackathon.wuai.camera

import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import tw.hackathon.wuai.assess.DetectedObject
import tw.hackathon.wuai.detect.ObstacleDetector

/** 一幀的偵測結果：影像尺寸（轉正後）＋影像正規化座標的物件框。 */
data class DetectorFrame(
    val imageWidth: Int,
    val imageHeight: Int,
    val objects: List<DetectedObject>,
)

/**
 * CameraX 的影像分析器。搭配 STRATEGY_KEEP_ONLY_LATEST：分析忙碌時舊影格直接丟掉，只處理最新一幀。
 *
 * 隱私：影像只在這個函式內的記憶體中存在，處理完立刻回收；不寫檔、不上傳。
 */
class FrameAnalyzer(
    private val detector: ObstacleDetector,
    private val onFrame: (DetectorFrame) -> Unit,
    private val onError: (Throwable) -> Unit,
) : ImageAnalysis.Analyzer {

    override fun analyze(image: ImageProxy) {
        try {
            val rotation = image.imageInfo.rotationDegrees
            val raw = image.toBitmap()
            val upright = if (rotation == 0) {
                raw
            } else {
                val m = Matrix().apply { postRotate(rotation.toFloat()) }
                Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true).also {
                    if (it !== raw) raw.recycle()
                }
            }
            val objects = detector.detect(upright, image.imageInfo.timestamp / 1_000_000L)
            onFrame(DetectorFrame(upright.width, upright.height, objects))
            upright.recycle()
        } catch (t: Throwable) {
            onError(t)
        } finally {
            image.close()
        }
    }
}
