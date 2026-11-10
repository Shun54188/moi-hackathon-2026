package tw.hackathon.wuai.detect

import android.content.Context
import android.graphics.Bitmap
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector
import tw.hackathon.wuai.assess.DetectedObject
import tw.hackathon.wuai.assess.NormBox

/**
 * 用 MediaPipe Tasks（底層為 LiteRT / TensorFlow Lite）執行 EfficientDet-Lite0（COCO 80 類）。
 * 模型檔：app/src/main/assets/efficientdet_lite0.tflite（編譯時自動下載）。
 */
class MediaPipeObstacleDetector(
    context: Context,
    modelAsset: String = MODEL_ASSET,
    scoreThreshold: Float = 0.45f,
    maxResults: Int = 10,
) : ObstacleDetector {

    private val detector: ObjectDetector
    private var lastTimestampMs = -1L

    init {
        val baseOptions = BaseOptions.builder()
            .setModelAssetPath(modelAsset)
            .setDelegate(Delegate.CPU)
            .build()
        val options = ObjectDetector.ObjectDetectorOptions.builder()
            .setBaseOptions(baseOptions)
            .setRunningMode(RunningMode.VIDEO)
            .setScoreThreshold(scoreThreshold)
            .setMaxResults(maxResults)
            .build()
        detector = ObjectDetector.createFromOptions(context, options)
    }

    override fun detect(bitmap: Bitmap, timestampMs: Long): List<DetectedObject> {
        // VIDEO 模式要求時間戳嚴格遞增
        val ts = if (timestampMs <= lastTimestampMs) lastTimestampMs + 1 else timestampMs
        lastTimestampMs = ts

        val image = BitmapImageBuilder(bitmap).build()
        try {
            val result = detector.detectForVideo(image, ts)
            val w = bitmap.width.toFloat()
            val h = bitmap.height.toFloat()
            return result.detections().mapNotNull { d ->
                val best = d.categories().maxByOrNull { it.score() } ?: return@mapNotNull null
                val r = d.boundingBox()
                DetectedObject(
                    labelEn = best.categoryName(),
                    score = best.score(),
                    box = NormBox(r.left / w, r.top / h, r.right / w, r.bottom / h),
                )
            }
        } finally {
            image.close()
        }
    }

    override fun close() {
        detector.close()
    }

    companion object {
        const val MODEL_ASSET = "efficientdet_lite0.tflite"
    }
}
