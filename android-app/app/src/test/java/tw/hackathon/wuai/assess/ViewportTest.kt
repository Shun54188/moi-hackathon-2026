package tw.hackathon.wuai.assess

import org.junit.Assert.assertEquals
import org.junit.Test

class ViewportTest {
    private val eps = 1e-4f

    @Test
    fun sameAspect_isIdentity() {
        val box = NormBox(0.1f, 0.2f, 0.3f, 0.4f)
        val out = Viewport.fillCenter(box, 480, 640, 960, 1280)
        assertEquals(box.left, out.left, eps)
        assertEquals(box.bottom, out.bottom, eps)
    }

    @Test
    fun tallScreen_cropsImageSides() {
        // 影像 3:4（480×640），螢幕 1080×2340：放大 3.656 倍，影像寬 1755，左右各裁 337.5
        val center = Viewport.fillCenter(NormBox(0.5f, 0.5f, 0.5f, 0.5f), 480, 640, 1080, 2340)
        assertEquals(0.5f, center.left, eps)
        assertEquals(0.5f, center.top, eps)

        val leftEdge = Viewport.fillCenter(NormBox(0f, 0f, 0f, 1f), 480, 640, 1080, 2340)
        assertEquals(-337.5f / 1080f, leftEdge.left, 1e-3f) // 影像最左邊在螢幕外
        assertEquals(1f, leftEdge.bottom, eps)              // 上下剛好填滿
    }
}
