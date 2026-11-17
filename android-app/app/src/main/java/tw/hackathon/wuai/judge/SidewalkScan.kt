package tw.hackathon.wuai.judge

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 人行道掃描的純邏輯（移植自 AI_race scan.js、scan-region.js、live-scan.js）：
 * 掃描範圍、整理分割結果、疑似人行標線、把分割結果變成地面格網並判斷、連續三次受阻才詢問。
 */

/** 只看前方 4 公尺內（較遠處誤差太大）。 */
const val NEAR_LIMIT_CM = 400.0

enum class SourceKind { LIVE, VIDEO, IMAGE, DEMO }

/** 分割遮罩：data 非 0 表示屬於該類別。 */
class Mask(val width: Int, val height: Int, val data: ByteArray) {
    operator fun get(i: Int): Boolean = data[i].toInt() != 0
    fun count(): Int = data.count { it.toInt() != 0 }
}

class SegLabel(val label: String, val mask: Mask)

/** ARGB 像素（與遮罩同尺寸），用來找藍綠色人行標線。 */
class Pixels(val width: Int, val height: Int, val argb: IntArray)

/** 掃描範圍（影像像素）。endCm＝校正後最遠掃到哪裡，未校正為 null。 */
data class Region(val x: Int, val y: Int, val width: Int, val height: Int, val endCm: Double?)

fun nearScanRange(calib: Calibration): Span? {
    val endCm = min(NEAR_LIMIT_CM, calib.rect.nearCm + calib.rect.lengthCm)
    return if (endCm > calib.rect.nearCm) Span(calib.rect.nearCm, endCm) else null
}

fun scanRegion(kind: SourceKind, width: Int, height: Int, calib: Calibration?): Region? {
    if (kind != SourceKind.VIDEO && kind != SourceKind.LIVE) return Region(0, 0, width, height, null)
    if (calib == null) {
        val x = floor(width * 0.08).toInt()
        val y = floor(height * 0.45).toInt()
        return Region(x, y, width - 2 * x, height - y, null)
    }
    val range = nearScanRange(calib) ?: return null
    val half = calib.rect.widthCm / 2
    val corners = listOf(range.startCm, range.endCm).flatMap { d ->
        listOf(-half, half).map { x -> calib.groundToImage(Pt(x, d)) }
    }
    if (corners.any { it == null || !it.x.isFinite() || !it.y.isFinite() }) return null
    val pts = corners.filterNotNull()
    val x = max(0, floor(pts.minOf { it.x }).toInt())
    val y = max(0, floor(pts.minOf { it.y }).toInt())
    val right = min(width, ceil(pts.maxOf { it.x }).toInt())
    val bottom = min(height, ceil(pts.maxOf { it.y }).toInt())
    if (right <= x || bottom <= y) return null
    return Region(x, y, right - x, bottom - y, range.endCm)
}

data class ScanSummary(val sidewalk: Mask?, val possibleObstacles: List<String>, val painted: Boolean)

private val SCAN_OBSTACLE_NAMES = linkedMapOf(
    "person" to "行人", "rider" to "騎乘者", "bicycle" to "自行車", "motorcycle" to "機車",
    "car" to "汽車", "truck" to "貨車", "bus" to "公車", "stairs" to "樓梯或台階",
)

/** 找連到畫面近端、由下往前延伸的連續藍綠色塗裝（疑似人行標線）。 */
fun findPaintedLane(pixels: Pixels?, road: Mask?): Mask? {
    if (pixels == null || road == null || road.width != pixels.width || road.height != pixels.height) return null
    val width = pixels.width
    val height = pixels.height
    val candidate = BooleanArray(width * height)
    for (i in floor(height * 0.33).toInt() * width until candidate.size) {
        if (!road[i]) continue
        val p = pixels.argb[i]
        val r = (p shr 16) and 0xFF
        val g = (p shr 8) and 0xFF
        val b = p and 0xFF
        if (g > r + 14 && b > r + 12 && kotlin.math.abs(g - b) < (g + b) * 0.18) candidate[i] = true
    }
    val queue = IntArray(candidate.size)
    var largest = max(4.0, width * height * 0.015)
    var result: ByteArray? = null
    for (y in floor(height * 0.85).toInt() until height) {
        var x = floor(width * 0.25).toInt()
        while (x < width * 0.75) {
            val seed = y * width + x
            x++
            if (!candidate[seed]) continue
            var end = 1
            var minRow = y
            queue[0] = seed
            candidate[seed] = false
            var start = 0
            while (start < end) {
                val i = queue[start++]
                val col = i % width
                minRow = min(minRow, i / width)
                val neighbors = ArrayList<Int>(4)
                neighbors += i - width; neighbors += i + width
                if (col > 0) neighbors += i - 1
                if (col < width - 1) neighbors += i + 1
                for (j in neighbors) {
                    if (j < 0 || j >= candidate.size || !candidate[j]) continue
                    candidate[j] = false
                    queue[end++] = j
                }
            }
            if (minRow >= height * 0.72 || end < largest) continue
            largest = end.toDouble()
            result = ByteArray(candidate.size).also { out -> for (k in 0 until end) out[queue[k]] = 1 }
        }
    }
    return result?.let { Mask(width, height, it) }
}

/** 整理一次分割結果：人行道遮罩、疑似靠近人行道的物體、是否只找到疑似標線。 */
fun summarizeScan(segments: List<SegLabel>, pixels: Pixels? = null, nearOnly: Boolean = false): ScanSummary {
    var sidewalk = segments.firstOrNull { it.label == "sidewalk" }?.mask
    val area = sidewalk?.count() ?: 0
    val painted = sidewalk == null || area < max(4.0, sidewalk.width * sidewalk.height * 0.0025)
    if (painted) sidewalk = findPaintedLane(pixels, segments.firstOrNull { it.label == "road" }?.mask)
    val walk = sidewalk ?: return ScanSummary(null, emptyList(), false)
    val width = walk.width
    val height = walk.height
    val possible = segments.filter { seg ->
        val mask = seg.mask
        if (seg.label !in SCAN_OBSTACLE_NAMES || mask.width != width || mask.height != height) return@filter false
        val firstRow = if (nearOnly) 0 else floor(height * 0.45).toInt()
        val contactDepth = max(1, (height * 0.025).roundToInt())
        var adjoining = 0
        for (x in 0 until width) {
            var y = height - 1
            while (y >= firstRow && !mask[y * width + x]) y--
            var contact = false
            if (y >= firstRow) {
                for (row in y + 1..min(y + contactDepth, height - 1)) {
                    if (walk[row * width + x]) { contact = true; break }
                }
            }
            adjoining = if (contact) adjoining + 1 else 0
            if (adjoining >= max(3, ceil(width * 0.012).toInt())) return@filter true
        }
        false
    }.map { SCAN_OBSTACLE_NAMES.getValue(it.label) }
    return ScanSummary(walk, possible, painted)
}

/** 一次掃描（分割結果＋這次掃的範圍）。 */
class ScanInput(
    val labels: List<SegLabel>,
    val sidewalk: Mask?,
    val painted: Boolean,
    val region: Region?,
)

data class ObstacleInfo(val label: String, val category: String)

/** 使用者在照片／暫停影片上圈的範圍，用來修正 AI 掃描結果。 */
data class Overrides(
    val freeImage: List<Poly> = emptyList(),
    val unknownImage: List<Poly> = emptyList(),
    val blockedGround: List<Poly> = emptyList(),
)

class LiveAssessment(val grid: Grid?, val result: Assessment, val obstacle: ObstacleInfo?)

private val STATIC_OBSTACLES = linkedMapOf(
    "bicycle" to ObstacleInfo("自行車", "bicycle"),
    "motorcycle" to ObstacleInfo("機車", "motorcycle"),
    "car" to ObstacleInfo("車輛", "other"),
    "truck" to ObstacleInfo("貨車", "other"),
    "bus" to ObstacleInfo("公車", "other"),
    "stairs" to ObstacleInfo("樓梯或台階", "other"),
)

/**
 * 地面＝模型標成 sidewalk 或 road 的像素。街景模型常把台灣騎樓、人行道標成 road；
 * 校正矩形已由使用者確認是要走的路面，所以在校正範圍內兩者都當作地面。
 */
private fun groundMask(labels: List<SegLabel>, sidewalk: Mask?): Mask? {
    val road = labels.firstOrNull { it.label == "road" }?.mask
    val base = sidewalk ?: road ?: return null
    if (sidewalk == null || road == null || road.width != base.width || road.height != base.height) return base
    val data = ByteArray(base.width * base.height) { i -> if (sidewalk[i] || road[i]) 1 else 0 }
    return Mask(base.width, base.height, data)
}

/** 把一次分割結果變成地面格網並判斷（即時鏡頭、影片、照片共用）。 */
fun assessLiveScan(
    scan: ScanInput,
    calib: Calibration?,
    params: JudgeParams,
    overrides: Overrides = Overrides(),
): LiveAssessment {
    val range = calib?.let { nearScanRange(it) }
    val ground = if (range != null && !scan.painted) groundMask(scan.labels, scan.sidewalk) else null
    if (calib == null || range == null || ground == null) {
        val reason = if (range != null) Reason.NO_GROUND_EVIDENCE else Reason.OUTSIDE_CALIBRATION
        return LiveAssessment(null, Assessment(JudgeStatus.UNKNOWN, reason), null)
    }
    val width = ground.width
    val height = ground.height
    val crop = scan.region ?: Region(0, 0, calib.imageSize.width, calib.imageSize.height, null)
    val obstacles = scan.labels.filter {
        it.label in STATIC_OBSTACLES && it.mask.width == width && it.mask.height == height
    }
    val contactDepth = max(2, (height * 0.015).roundToInt())
    val touched = LinkedHashSet<String>()
    val grid = buildGrid(
        calib = calib,
        corridor = Corridor(-calib.rect.widthCm / 2, calib.rect.widthCm / 2),
        range = range,
        cellCm = params.cellCm,
        marginCm = params.marginCm,
        blockedGround = overrides.blockedGround,
        sampleImage = sample@{ p ->
            if (overrides.unknownImage.any { pointInPolygon(p, it) }) return@sample Cell.UNKNOWN
            if (overrides.freeImage.any { pointInPolygon(p, it) }) return@sample Cell.FREE
            val x = floor((p.x - crop.x) / crop.width * width).toInt()
            val y = floor((p.y - crop.y) / crop.height * height).toInt()
            if (x < 0 || y < 0 || x >= width || y >= height) return@sample Cell.UNKNOWN
            val index = y * width + x
            if (ground[index]) return@sample Cell.FREE
            if (x < 1 || x >= width - 1) return@sample Cell.UNKNOWN
            val obstacle = obstacles.firstOrNull { it.mask[index - 1] && it.mask[index] && it.mask[index + 1] }
                ?: return@sample Cell.UNKNOWN
            var row = y + 1
            while (row < height && row <= y + contactDepth) {
                if (ground[row * width + x]) {
                    touched += obstacle.label
                    return@sample Cell.BLOCKED
                }
                row++
            }
            Cell.UNKNOWN
        },
    )
    grid?.widthErrorCm = 2 * params.marginCm
    val result = assess(grid, params.requiredCm, params.startXCm)
    val obstacle = if (touched.size == 1) STATIC_OBSTACLES[touched.first()] else null
    return LiveAssessment(grid, result, obstacle)
}

/** 連續三次受阻才詢問；持續受阻或偶爾看不清時不重複詢問，連續兩次有動線後才重新計算。 */
data class LiveReport(val blocked: Int, val clear: Int, val prompted: Boolean, val shouldPrompt: Boolean) {
    companion object {
        fun update(previous: LiveReport?, status: JudgeStatus): LiveReport {
            val blocked = if (status == JudgeStatus.BLOCKED) (previous?.blocked ?: 0) + 1 else 0
            val clear = if (status == JudgeStatus.CANDIDATE) (previous?.clear ?: 0) + 1 else 0
            val wasPrompted = (previous?.prompted ?: false) && clear < 2
            val shouldPrompt = blocked >= 3 && !wasPrompted
            return LiveReport(blocked, clear, wasPrompted || shouldPrompt, shouldPrompt)
        }
    }
}
