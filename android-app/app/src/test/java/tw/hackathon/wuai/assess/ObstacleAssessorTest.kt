package tw.hackathon.wuai.assess

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ObstacleAssessorTest {
    private val assessor = ObstacleAssessor()

    private fun obj(label: String, l: Float, t: Float, r: Float, b: Float) =
        DetectedObject(label, 0.8f, NormBox(l, t, r, b))

    private val inPath = floatArrayOf(0.40f, 0.50f, 0.60f, 0.80f)
    private val side = floatArrayOf(0.80f, 0.40f, 0.95f, 0.60f)

    private fun at(label: String, p: FloatArray) = obj(label, p[0], p[1], p[2], p[3])

    @Test
    fun nothing_isNone() {
        val r = assessor.assess(emptyList())
        assertEquals(ScanStatus.NONE, r.status)
        assertEquals("未偵測到已知障礙物（不代表可以通過）", r.status.message)
    }

    @Test
    fun motorcycleInPath_isInPathRed() {
        val r = assessor.assess(listOf(at("motorcycle", inPath)))
        assertEquals(ScanStatus(StatusKind.IN_PATH, "機車"), r.status)
        assertEquals("前方行進範圍有障礙物：機車", r.status.message)
        assertEquals(Placement.FRONT, r.objects.single().placement)
    }

    @Test
    fun motorcycleBeside_isSideYellow() {
        val r = assessor.assess(listOf(at("motorcycle", side)))
        assertEquals("旁邊有機車，不在行進範圍內", r.status.message)
        assertEquals(Placement.SIDE, r.objects.single().placement)
    }

    @Test
    fun personInPath_blocksView() {
        val r = assessor.assess(listOf(at("person", inPath)))
        assertEquals("前方有行人擋住視線，路況無法確認", r.status.message)
        assertEquals(Placement.MOVING, r.objects.single().placement)
    }

    @Test
    fun personBeside_isIgnoredForStatusButStillDrawn() {
        val r = assessor.assess(listOf(at("person", side)))
        assertEquals(ScanStatus.NONE, r.status)
        assertEquals(Placement.MOVING, r.objects.single().placement)
    }

    @Test
    fun frontObstacle_beatsPersonAndSide() {
        val r = assessor.assess(
            listOf(at("person", inPath), at("chair", side), at("potted plant", inPath)),
        )
        assertEquals(ScanStatus(StatusKind.IN_PATH, "盆栽"), r.status)
    }

    @Test
    fun multipleFront_picksNearest() {
        val far = obj("chair", 0.45f, 0.40f, 0.55f, 0.55f)
        val near = obj("suitcase", 0.45f, 0.70f, 0.55f, 0.92f)
        assertEquals("行李箱", assessor.assess(listOf(far, near)).status.label)
    }

    @Test
    fun unknownLabel_isIgnored() {
        val r = assessor.assess(listOf(at("cup", inPath)))
        assertTrue(r.objects.isEmpty())
        assertEquals(ScanStatus.NONE, r.status)
    }

    @Test
    fun messages_neverUseForbiddenWords() {
        val all = StatusKind.entries.map { ScanStatus(it, "機車").message }
        all.forEach { msg ->
            assertFalse(msg, msg.contains("安全"))
            assertFalse(msg, msg.contains("報案"))
            assertFalse(msg, msg.contains("違法"))
        }
    }
}
