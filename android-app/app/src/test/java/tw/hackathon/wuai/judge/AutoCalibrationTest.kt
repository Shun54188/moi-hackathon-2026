package tw.hackathon.wuai.judge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class AutoCalibrationTest {

    private val size = ImageSize(480, 640)
    private val f = AutoCalibration.defaultFocalPx(640)

    @Test fun `重力換算姿態：直立 0 度、平放 90 度、往下 45 度`() {
        assertEquals(0.0, AutoCalibration.poseFromGravity(0.0, 9.8, 0.0)!!.pitchDeg, 1e-6)
        assertEquals(90.0, AutoCalibration.poseFromGravity(0.0, 0.0, 9.8)!!.pitchDeg, 1e-6)
        assertEquals(45.0, AutoCalibration.poseFromGravity(0.0, 6.93, 6.93)!!.pitchDeg, 0.1)
        assertEquals(0.0, AutoCalibration.poseFromGravity(0.0, 6.93, 6.93)!!.rollDeg, 1e-6)
    }

    @Test fun `往下 45 度、離地 100 公分：畫面正中央看到前方 100 公分的地面`() {
        val cam = AutoCalibration.Camera(f, 240.0, 320.0, 100.0, AutoCalibration.Pose(45.0, 0.0))
        val g = cam.imageToGround(240.0, 320.0)!!
        assertEquals(0.0, g.x, 1e-6)
        assertEquals(100.0, g.y, 1e-6)
        // 地平線以上（畫面最上方，往上看）看不到地面
        val cam10 = AutoCalibration.Camera(f, 240.0, 320.0, 100.0, AutoCalibration.Pose(10.0, 0.0))
        assertNull(cam10.imageToGround(240.0, 0.0))
    }

    @Test fun `影像與地面可以來回換算，左右也正確`() {
        val cam = AutoCalibration.Camera(f, 240.0, 320.0, 80.0, AutoCalibration.Pose(35.0, 4.0))
        for ((x, y) in listOf(0.0 to 150.0, -50.0 to 200.0, 60.0 to 300.0)) {
            val img = cam.groundToImage(x, y)!!
            val back = cam.imageToGround(img.x, img.y)!!
            assertEquals(x, back.x, 1e-6)
            assertEquals(y, back.y, 1e-6)
        }
        val cam0 = AutoCalibration.Camera(f, 240.0, 320.0, 80.0, AutoCalibration.Pose(35.0, 0.0))
        assertTrue("右邊的地面在畫面右半邊", cam0.groundToImage(50.0, 200.0)!!.x > 240)
    }

    @Test fun `建立的校正與相機模型一致，可直接給通行判斷用`() {
        val r = AutoCalibration.build(size, f, 80.0, AutoCalibration.Pose(35.0, 0.0))
        assertNotNull(r)
        r!!
        assertEquals(120.0, r.rect.widthCm, 1e-9)
        assertTrue(r.rect.nearCm >= 20 && r.rect.nearCm + r.rect.lengthCm <= NEAR_LIMIT_CM)
        // 任意一點：Calibration（單應矩陣）和相機模型算出的地面座標一樣
        for (p in listOf(Pt(240.0, 500.0), Pt(100.0, 400.0), Pt(400.0, 600.0))) {
            val a = r.calibration.imageToGround(p)!!
            val b = r.camera.imageToGround(p.x, p.y)!!
            assertTrue(abs(a.x - b.x) < 1e-3 && abs(a.y - b.y) < 1e-3)
        }
    }

    @Test fun `手機太接近水平或朝正下方時不建立`() {
        assertNull(AutoCalibration.build(size, f, 80.0, AutoCalibration.Pose(2.0, 0.0)))
        assertNull(AutoCalibration.build(size, f, 80.0, AutoCalibration.Pose(89.0, 0.0)))
    }

    @Test fun `姿態變化超過 3 度才重算`() {
        val a = AutoCalibration.Pose(30.0, 0.0)
        assertTrue(!AutoCalibration.changedEnough(a, AutoCalibration.Pose(32.0, 1.0)))
        assertTrue(AutoCalibration.changedEnough(a, AutoCalibration.Pose(34.0, 0.0)))
        assertTrue(AutoCalibration.changedEnough(null, a))
    }
}
