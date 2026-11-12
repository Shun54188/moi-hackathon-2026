package tw.hackathon.wuai.detect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YoloDecodeTest {

    private val nc = 10
    private val n = 8400
    private val thr = FloatArray(nc) { 0.3f }

    private fun output(vararg boxes: FloatArray): FloatArray {
        // 每個 box：cx, cy, w, h, cls, score
        val out = FloatArray((4 + nc) * n)
        boxes.forEachIndexed { i, b ->
            out[i] = b[0]; out[n + i] = b[1]; out[2 * n + i] = b[2]; out[3 * n + i] = b[3]
            out[(4 + b[4].toInt()) * n + i] = b[5]
        }
        return out
    }

    @Test fun `直立 480×640 影像：左右有灰邊，座標要扣回來`() {
        val lb = YoloDecode.letterbox(480, 640)
        assertEquals(1f, lb.scale, 1e-6f)
        assertEquals(80f, lb.padX, 1e-6f)
        assertEquals(0f, lb.padY, 1e-6f)
        // 640 座標中心 (320, 320)、寬 160、高 320 → 原圖 x 160～320、y 160～480
        val dets = YoloDecode.decode(output(floatArrayOf(320f, 320f, 160f, 320f, 0f, 0.9f)), nc, n, thr, lb, 480, 640)
        val d = dets.single()
        assertEquals(0, d.cls)
        assertEquals(160f / 480, d.left, 1e-4f)
        assertEquals(320f / 480, d.right, 1e-4f)
        assertEquals(0.25f, d.top, 1e-4f)
        assertEquals(0.75f, d.bottom, 1e-4f)
    }

    @Test fun `低於該類門檻的不要`() {
        val lb = YoloDecode.letterbox(640, 640)
        val t = thr.copyOf().also { it[4] = 0.5f }
        val dets = YoloDecode.decode(output(floatArrayOf(100f, 100f, 50f, 50f, 4f, 0.4f)), nc, n, t, lb, 640, 640)
        assertTrue(dets.isEmpty())
    }

    @Test fun `同類重疊框只留分數高的，不同類各自保留`() {
        val lb = YoloDecode.letterbox(640, 640)
        val dets = YoloDecode.decode(
            output(
                floatArrayOf(200f, 200f, 100f, 100f, 0f, 0.9f),
                floatArrayOf(205f, 205f, 100f, 100f, 0f, 0.7f),
                floatArrayOf(205f, 205f, 100f, 100f, 3f, 0.8f),
            ),
            nc, n, thr, lb, 640, 640,
        )
        assertEquals(2, dets.size)
        assertEquals(listOf(0, 3), dets.map { it.cls })
        assertEquals(0.9f, dets[0].score, 1e-6f)
    }
}
