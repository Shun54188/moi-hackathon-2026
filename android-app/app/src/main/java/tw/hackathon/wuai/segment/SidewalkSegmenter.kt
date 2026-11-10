package tw.hackathon.wuai.segment

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import tw.hackathon.wuai.judge.Mask
import tw.hackathon.wuai.judge.Pixels
import tw.hackathon.wuai.judge.Region
import tw.hackathon.wuai.judge.SegLabel
import java.nio.FloatBuffer

/**
 * 人行道分割：SegFormer-B0（Cityscapes 19 類，int8），與 AI_race 網頁版同一個模型。
 * 用 ONNX Runtime 在手機上跑，影像不離開手機。
 *
 * 前處理與 transformers.js 的 SegformerFeatureExtractor 相同：
 * 縮放到 512×512、除以 255、減 ImageNet 平均、除標準差。輸出 1/4 解析度（128×128）的分數，取最大類別。
 */
class SidewalkSegmenter(context: Context) : AutoCloseable {

    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession = context.assets.open(MODEL_ASSET).use { input ->
        val bytes = input.readBytes()
        env.createSession(bytes, OrtSession.SessionOptions().apply { setIntraOpNumThreads(2) })
    }
    private val inputName = session.inputNames.first()

    class Result(
        val labels: List<SegLabel>,
        /** 與遮罩同尺寸的像素（找藍綠色人行標線用）。 */
        val pixels: Pixels,
        val region: Region,
    )

    /** 分割 [frame] 中的 [region]（影像像素）。在背景執行緒呼叫。 */
    fun segment(frame: Bitmap, region: Region): Result {
        val crop = Bitmap.createBitmap(frame, region.x, region.y, region.width, region.height)
        val input = Bitmap.createScaledBitmap(crop, SIZE, SIZE, true)
        val px = IntArray(SIZE * SIZE)
        input.getPixels(px, 0, SIZE, 0, 0, SIZE, SIZE)
        val chw = FloatBuffer.allocate(3 * SIZE * SIZE)
        val plane = SIZE * SIZE
        for (i in 0 until plane) {
            val p = px[i]
            chw.put(i, (((p shr 16) and 0xFF) / 255f - MEAN[0]) / STD[0])
            chw.put(plane + i, (((p shr 8) and 0xFF) / 255f - MEAN[1]) / STD[1])
            chw.put(2 * plane + i, ((p and 0xFF) / 255f - MEAN[2]) / STD[2])
        }
        val classes: IntArray
        val outW: Int
        val outH: Int
        OnnxTensor.createTensor(env, chw, longArrayOf(1, 3, SIZE.toLong(), SIZE.toLong())).use { tensor ->
            session.run(mapOf(inputName to tensor)).use { out ->
                val logits = out[0] as OnnxTensor
                val shape = logits.info.shape // [1, 19, h, w]
                val n = shape[1].toInt()
                outH = shape[2].toInt()
                outW = shape[3].toInt()
                val buf = logits.floatBuffer
                val area = outW * outH
                classes = IntArray(area)
                val best = FloatArray(area) { Float.NEGATIVE_INFINITY }
                for (k in 0 until n) {
                    val base = k * area
                    for (i in 0 until area) {
                        val v = buf.get(base + i)
                        if (v > best[i]) { best[i] = v; classes[i] = k }
                    }
                }
            }
        }
        val labels = KEEP.mapNotNull { (id, name) ->
            val data = ByteArray(outW * outH)
            var any = false
            for (i in data.indices) if (classes[i] == id) { data[i] = 1; any = true }
            if (any) SegLabel(name, Mask(outW, outH, data)) else null
        }
        val small = Bitmap.createScaledBitmap(crop, outW, outH, true)
        val argb = IntArray(outW * outH)
        small.getPixels(argb, 0, outW, 0, 0, outW, outH)
        if (small !== crop) small.recycle()
        if (input !== crop) input.recycle()
        if (crop !== frame) crop.recycle()
        return Result(labels, Pixels(outW, outH, argb), region)
    }

    override fun close() {
        session.close()
    }

    companion object {
        const val MODEL_ASSET = "segformer_b0_cityscapes_q8.onnx"
        private const val SIZE = 512
        private val MEAN = floatArrayOf(0.485f, 0.456f, 0.406f)
        private val STD = floatArrayOf(0.229f, 0.224f, 0.225f)

        /** Cityscapes 類別 id → 名稱（只保留判斷會用到的）。 */
        private val KEEP = listOf(
            0 to "road", 1 to "sidewalk", 11 to "person", 12 to "rider", 13 to "car",
            14 to "truck", 15 to "bus", 17 to "motorcycle", 18 to "bicycle",
        )
    }
}
