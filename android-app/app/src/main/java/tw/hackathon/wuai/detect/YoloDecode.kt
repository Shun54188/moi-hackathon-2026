package tw.hackathon.wuai.detect

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 自訓 YOLO11 模型（training/export/wuai_yolo11n.onnx）的前後處理，純 Kotlin、可單元測試。
 *
 * 模型規格（training/TRAINING_REPORT.md §1）：
 *  - 輸入 [1, 3, 640, 640]，RGB，0～1，letterbox（等比縮放＋灰邊 114，置中）
 *  - 輸出 [1, 4+類別數, 8400]：cx, cy, w, h（640 座標）＋各類分數；不含 NMS
 */
object YoloDecode {
    const val SIZE = 640

    /** 原圖 → 640×640 的等比縮放與置中位移。 */
    data class Letterbox(val scale: Float, val padX: Float, val padY: Float, val newW: Int, val newH: Int)

    fun letterbox(imageW: Int, imageH: Int, size: Int = SIZE): Letterbox {
        val scale = min(size.toFloat() / imageW, size.toFloat() / imageH)
        val newW = (imageW * scale).roundToInt()
        val newH = (imageH * scale).roundToInt()
        return Letterbox(scale, (size - newW) / 2f, (size - newH) / 2f, newW, newH)
    }

    /** 一個偵測結果：類別序號、分數、原圖上的 0～1 比例框。 */
    data class Det(val cls: Int, val score: Float, val left: Float, val top: Float, val right: Float, val bottom: Float)

    /**
     * 解碼＋每類 NMS。
     * @param out 模型輸出（[1, C, N] 攤平，C＝4＋類別數）
     * @param thresholds 每類分數門檻（長度＝類別數）
     */
    fun decode(
        out: FloatArray,
        numClasses: Int,
        numAnchors: Int,
        thresholds: FloatArray,
        lb: Letterbox,
        imageW: Int,
        imageH: Int,
        iou: Float = 0.6f,
        maxDets: Int = 30,
    ): List<Det> {
        require(out.size >= (4 + numClasses) * numAnchors) { "輸出長度不符" }
        val raw = ArrayList<Det>()
        for (i in 0 until numAnchors) {
            var best = -1
            var bestScore = 0f
            for (c in 0 until numClasses) {
                val s = out[(4 + c) * numAnchors + i]
                if (s > bestScore) { bestScore = s; best = c }
            }
            if (best < 0 || bestScore < thresholds[best]) continue
            val cx = out[i]
            val cy = out[numAnchors + i]
            val w = out[2 * numAnchors + i]
            val h = out[3 * numAnchors + i]
            // 640 座標 → 原圖像素（扣掉灰邊、除以縮放）→ 0～1
            val l = ((cx - w / 2 - lb.padX) / lb.scale / imageW).coerceIn(0f, 1f)
            val t = ((cy - h / 2 - lb.padY) / lb.scale / imageH).coerceIn(0f, 1f)
            val r = ((cx + w / 2 - lb.padX) / lb.scale / imageW).coerceIn(0f, 1f)
            val b = ((cy + h / 2 - lb.padY) / lb.scale / imageH).coerceIn(0f, 1f)
            if (r - l <= 0f || b - t <= 0f) continue
            raw += Det(best, bestScore, l, t, r, b)
        }
        // 每類各自做 NMS
        val kept = ArrayList<Det>()
        raw.groupBy { it.cls }.values.forEach { group ->
            val sorted = group.sortedByDescending { it.score }.toMutableList()
            while (sorted.isNotEmpty()) {
                val top = sorted.removeAt(0)
                kept += top
                sorted.removeAll { iou(top, it) > iou }
            }
        }
        return kept.sortedByDescending { it.score }.take(maxDets)
    }

    fun iou(a: Det, b: Det): Float {
        val ix = max(0f, min(a.right, b.right) - max(a.left, b.left))
        val iy = max(0f, min(a.bottom, b.bottom) - max(a.top, b.top))
        val inter = ix * iy
        val union = (a.right - a.left) * (a.bottom - a.top) + (b.right - b.left) * (b.bottom - b.top) - inter
        return if (union <= 0f) 0f else inter / union
    }
}
