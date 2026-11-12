package tw.hackathon.wuai.detect

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import org.json.JSONArray
import org.json.JSONObject
import tw.hackathon.wuai.assess.DetectedObject
import tw.hackathon.wuai.assess.NormBox
import java.nio.FloatBuffer

/**
 * 自訓障礙物偵測模型（台灣騎樓街景訓練的 YOLO11，ONNX Runtime 在手機上跑）。
 * 模型、類別、每類門檻都由 Gradle 從 training/export 複製到 assets。
 * 類別：motorcycle, bicycle, car, person, sign, goods, cone, trash_bin, barrier, stall。
 */
class YoloOnnxDetector(
    context: Context,
    modelAsset: String = MODEL,
    thresholdsAsset: String = THRESHOLDS,
) : ObstacleDetector {

    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession = context.assets.open(modelAsset).use { input ->
        env.createSession(input.readBytes(), OrtSession.SessionOptions().apply { setIntraOpNumThreads(4) })
    }
    private val inputName = session.inputNames.first()
    val labels: List<String> = context.assets.open(LABELS).bufferedReader().use { r ->
        val a = JSONArray(r.readText())
        List(a.length()) { a.getString(it) }
    }
    private val thresholds: FloatArray = run {
        val json = runCatching {
            JSONObject(context.assets.open(thresholdsAsset).bufferedReader().use { it.readText() })
        }.getOrNull()
        val def = json?.optDouble("default", 0.25)?.toFloat() ?: 0.25f
        val per = json?.optJSONObject("thresholds")
        FloatArray(labels.size) { i -> per?.optDouble(labels[i], def.toDouble())?.toFloat() ?: def }
    }

    private val size = YoloDecode.SIZE
    private val canvasBitmap: Bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(canvasBitmap)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val pixels = IntArray(size * size)
    private val chw = FloatBuffer.allocate(3 * size * size)

    override fun detect(bitmap: Bitmap, timestampMs: Long): List<DetectedObject> {
        val w = bitmap.width
        val h = bitmap.height
        val lb = YoloDecode.letterbox(w, h, size)
        // letterbox：灰底 114，等比縮放置中
        canvas.drawColor(Color.rgb(114, 114, 114))
        val left = lb.padX.toInt()
        val top = lb.padY.toInt()
        canvas.drawBitmap(bitmap, null, Rect(left, top, left + lb.newW, top + lb.newH), paint)
        canvasBitmap.getPixels(pixels, 0, size, 0, 0, size, size)
        val plane = size * size
        for (i in 0 until plane) {
            val p = pixels[i]
            chw.put(i, ((p shr 16) and 0xFF) / 255f)
            chw.put(plane + i, ((p shr 8) and 0xFF) / 255f)
            chw.put(2 * plane + i, (p and 0xFF) / 255f)
        }
        chw.rewind()
        val out: FloatArray
        val c: Int
        val n: Int
        OnnxTensor.createTensor(env, chw, longArrayOf(1, 3, size.toLong(), size.toLong())).use { tensor ->
            session.run(mapOf(inputName to tensor)).use { result ->
                val t = result[0] as OnnxTensor
                val shape = t.info.shape // [1, 4+nc, 8400]
                c = shape[1].toInt()
                n = shape[2].toInt()
                val buf = t.floatBuffer
                out = FloatArray(buf.remaining()).also { buf.get(it) }
            }
        }
        val dets = YoloDecode.decode(out, c - 4, n, thresholds, lb, w, h)
        return dets.map { d ->
            DetectedObject(
                labelEn = labels.getOrElse(d.cls) { "object" },
                score = d.score,
                box = NormBox(d.left, d.top, d.right, d.bottom),
            )
        }
    }

    override fun close() {
        session.close()
    }

    companion object {
        const val MODEL = "wuai_yolo11n.onnx"
        const val LABELS = "wuai_yolo_labels.json"
        const val THRESHOLDS = "wuai_yolo11n_thresholds.json"

        /** 自訓模型中準確度還不夠的類別：只說「障礙物」，不唸名稱（TRAINING_REPORT §5-3）。 */
        val WEAK = setOf("goods", "trash_bin", "barrier")

        fun available(context: Context): Boolean =
            runCatching { context.assets.open(MODEL).close(); true }.getOrDefault(false)
    }
}
