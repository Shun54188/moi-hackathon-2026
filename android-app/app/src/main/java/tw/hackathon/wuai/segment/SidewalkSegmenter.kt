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

/** 路面分割模型（設定可切換，方便實測比較）。 */
enum class SegModel(val asset: String, val zh: String, val short: String, val keep: List<Pair<Int, String>>) {
    /**
     * ADE20K 150 類：有「地板」（騎樓磁磚）、「步道」、「樓梯／台階」。預設。
     * 地板、步道併入 sidewalk（可走的地面）；樓梯、階梯、台階、手扶梯併成 stairs。
     */
    ADE(
        "segformer_b0_ade_q8.onnx", "新模型 ADE20K（含騎樓地板、樓梯）", "新模型",
        listOf(
            6 to "road", 11 to "sidewalk", 3 to "sidewalk", 52 to "sidewalk",
            53 to "stairs", 59 to "stairs", 121 to "stairs", 96 to "stairs",
            12 to "person", 20 to "car", 102 to "car", 83 to "truck", 80 to "bus",
            116 to "motorcycle", 127 to "bicycle",
        ),
    ),

    /** Cityscapes 19 類（歐洲街景），與 AI_race 網頁版同一個模型。 */
    CITYSCAPES(
        "segformer_b0_cityscapes_q8.onnx", "舊模型 Cityscapes（歐洲街景）", "舊模型",
        listOf(
            0 to "road", 1 to "sidewalk", 11 to "person", 12 to "rider", 13 to "car",
            14 to "truck", 15 to "bus", 17 to "motorcycle", 18 to "bicycle",
        ),
    ),
}

/**
 * 路面分割：SegFormer-B0（int8），用 ONNX Runtime 在手機上跑，影像不離開手機。
 *
 * 前處理與 transformers.js 的 SegformerFeatureExtractor 相同：
 * 縮放到 512×512、除以 255、減 ImageNet 平均、除標準差。輸出 1/4 解析度（128×128）的分數，取最大類別。
 */
class SidewalkSegmenter(context: Context, val model: SegModel = SegModel.ADE) : AutoCloseable {

    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession = context.assets.open(model.asset).use { input ->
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
        // 同一個名稱可能由好幾個類別合併（例如地板＋人行道＋步道＝sidewalk）
        val labels = model.keep.groupBy({ it.second }, { it.first }).mapNotNull { (name, ids) ->
            val idSet = ids.toHashSet()
            val data = ByteArray(outW * outH)
            var any = false
            for (i in data.indices) if (classes[i] in idSet) { data[i] = 1; any = true }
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
        private const val SIZE = 512
        private val MEAN = floatArrayOf(0.485f, 0.456f, 0.406f)
        private val STD = floatArrayOf(0.229f, 0.224f, 0.225f)
    }
}
