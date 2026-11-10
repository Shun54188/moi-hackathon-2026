package tw.hackathon.wuai.judge

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 通行判斷核心：地面格網 → 找連續動線 → 找瓶頸。純 Kotlin，移植自 AI_race assess.js。
 *
 * 簡化（畫面與報告都要標明）：
 *  - 只檢查「輪椅寬度＋兩側餘裕」的橫截面，尚未計入車身長度與轉彎。
 *  - 每前進一格最多左右偏移一格（約 45°），屬於「緩轉候選」。
 */
object Cell {
    const val FREE: Byte = 0
    const val BLOCKED: Byte = 1
    const val UNKNOWN: Byte = 2
}

data class Corridor(val leftCm: Double, val rightCm: Double)

data class Span(val startCm: Double, val endCm: Double)

enum class JudgeStatus(val zh: String) {
    CANDIDATE("有候選動線"),
    BLOCKED("通行空間不足"),
    UNKNOWN("無法確認"),
}

enum class Reason(val zh: String) {
    PATH_FOUND("找到一條全程夠寬的連續動線（緩轉候選）"),
    NARROW_CROSS_SECTION("有一個橫截面，即使把未知區都當成空地，剩餘寬度仍不足"),
    OCCLUDED("可能的動線要經過看不到或量不準的區域"),
    NO_VERIFIED_PATH("找不到已驗證的連續動線，也無法證明有瓶頸"),
    OUTSIDE_CALIBRATION("尚未完成地面校正，無法判斷"),
    INVALID_PROFILE("輪椅通行寬度必須大於零"),
    NO_GROUND_EVIDENCE("尚無可確認的地面或阻隔，請用暫停影片或照片標註"),
    LIVE_CALIBRATION_REQUIRED("完成四點校正並確認量測條件後，才會自動判斷輪椅淨寬。"),
    LIVE_SCANNING("已啟用輪椅淨寬判斷，等待下一個掃描影格。"),
    LIVE_CONFIRMING_BLOCK("偵測到可能受阻，正在用後續影格確認。"),
    LIVE_SCAN_FAILED("目前沒有可用的掃描結果。請重新掃描。"),
    STALE_FRAME("畫面已過期"),
}

data class Bottleneck(val row: Int, val yCm: Double, val maxGapCm: Double)

data class Assessment(
    val status: JudgeStatus,
    val reason: Reason,
    val path: List<Pt>? = null,
    val bottleneck: Bottleneck? = null,
)

class Grid(
    val rows: Int,
    val cols: Int,
    val cellCm: Double,
    val corridor: Corridor,
    val range: Span,
    val cells: ByteArray,
    val observedRows: BooleanArray?,
    val hasEvidence: Boolean,
) {
    /** 寬度上限的額外誤差（即時掃描用 2 × 量測誤差）。 */
    var widthErrorCm: Double = 0.0

    fun at(r: Int, c: Int): Byte = cells[r * cols + c]
    fun xOfCol(c: Int) = corridor.leftCm + (c + 0.5) * cellCm
    fun yOfRow(r: Int) = range.startCm + (r + 0.5) * cellCm
    fun colOfX(x: Double) = floor((x - corridor.leftCm) / cellCm).toInt()
}

fun pointInPolygon(p: Pt, poly: Poly): Boolean {
    var inside = false
    var j = poly.size - 1
    for (i in poly.indices) {
        val (xi, yi) = poly[i]
        val (xj, yj) = poly[j]
        if ((yi > p.y) != (yj > p.y) && p.x < (xj - xi) * (p.y - yi) / (yj - yi) + xi) inside = !inside
        j = i
    }
    return inside
}

private fun segmentTouchesCell(a: Pt, b: Pt, x: Double, y: Double, half: Double): Boolean {
    var enter = 0.0
    var exit = 1.0
    val ca = doubleArrayOf(a.x, a.y)
    val cb = doubleArrayOf(b.x, b.y)
    val center = doubleArrayOf(x, y)
    for (axis in 0..1) {
        val low = center[axis] - half
        val high = center[axis] + half
        val delta = cb[axis] - ca[axis]
        if (delta == 0.0) {
            if (ca[axis] < low || ca[axis] > high) return false
            continue
        }
        val first = (low - ca[axis]) / delta
        val second = (high - ca[axis]) / delta
        enter = max(enter, min(first, second))
        exit = min(exit, max(first, second))
        if (enter > exit) return false
    }
    return true
}

/**
 * 建立地面格網。
 * @param calib 校正（null＝手工格網，不檢查可見性）
 * @param freeImage 已確認可用的地面（影像多邊形）
 * @param sampleImage 依影像座標取樣格子狀態（AI 掃描用）；有它時取代 freeImage
 * @param blockedGround 確定的貼地阻隔（地面多邊形）
 * @param unknownGround 人工標的未知區（地面多邊形）
 * @param unknownImage 被物體遮住的畫面區域（影像多邊形）
 * @param marginCm 量測誤差：阻隔周圍這段距離內的空地改為未知
 */
fun buildGrid(
    calib: Calibration?,
    corridor: Corridor,
    range: Span,
    cellCm: Double = 5.0,
    freeImage: List<Poly> = emptyList(),
    sampleImage: ((Pt) -> Byte)? = null,
    blockedGround: List<Poly> = emptyList(),
    unknownGround: List<Poly> = emptyList(),
    unknownImage: List<Poly> = emptyList(),
    marginCm: Double = 5.0,
): Grid? {
    val cols = floor((corridor.rightCm - corridor.leftCm) / cellCm).toInt()
    val rows = floor((range.endCm - range.startCm) / cellCm).toInt()
    if (!(cols > 0 && rows > 0 && cols.toLong() * rows <= 100_000)) return null
    val cells = ByteArray(rows * cols)
    val observedRows = if (sampleImage != null) BooleanArray(rows) else null
    val imgW = calib?.imageSize?.width ?: 0
    val imgH = calib?.imageSize?.height ?: 0

    for (r in 0 until rows) {
        val y = range.startCm + (r + 0.5) * cellCm
        for (c in 0 until cols) {
            val x = corridor.leftCm + (c + 0.5) * cellCm
            val ip = calib?.groundToImage(Pt(x, y))
            val inFrame = ip != null && ip.x >= 0 && ip.y >= 0 && ip.x < imgW && ip.y < imgH
            var s = Cell.FREE
            if (calib != null) {
                if (sampleImage != null) {
                    s = if (inFrame) sampleImage(ip) else Cell.UNKNOWN
                } else if (!inFrame || freeImage.none { pointInPolygon(ip, it) } ||
                    unknownImage.any { pointInPolygon(ip, it) }
                ) {
                    s = Cell.UNKNOWN // 沒有已確認地面，或視線被遮住
                }
            }
            val g = Pt(x, y)
            if ((calib == null || inFrame) && blockedGround.any { pointInPolygon(g, it) }) {
                s = Cell.BLOCKED
            } else if (s == Cell.FREE && (
                    blockedGround.any { poly ->
                        poly.indices.any { i -> segmentTouchesCell(poly[i], poly[(i + 1) % poly.size], x, y, cellCm / 2) }
                    } || unknownGround.any { pointInPolygon(g, it) }
                    )
            ) {
                s = Cell.UNKNOWN // 碰到障礙邊界，整格不能當作可用
            }
            cells[r * cols + c] = s
            if (observedRows != null && s != Cell.UNKNOWN) observedRows[r] = true
        }
    }

    // 誤差邊帶：阻隔旁 marginCm 內的空地改成未知
    val m = (marginCm / cellCm).roundToInt()
    if (m > 0) {
        val src = cells.copyOf()
        for (r in 0 until rows) for (c in 0 until cols) {
            if (src[r * cols + c] != Cell.FREE) continue
            var near = false
            loop@ for (dr in -m..m) for (dc in -m..m) {
                val rr = r + dr
                val cc = c + dc
                if (rr < 0 || cc < 0 || rr >= rows || cc >= cols) continue
                if (src[rr * cols + cc] == Cell.BLOCKED) { near = true; break@loop }
            }
            if (near) cells[r * cols + c] = Cell.UNKNOWN
        }
    }
    val hasEvidence = calib == null || cells.any { it != Cell.UNKNOWN }
    return Grid(rows, cols, cellCm, corridor, range, cells, observedRows, hasEvidence)
}

private fun Grid.fits(r: Int, c: Int, halfCells: Int): Boolean {
    if (c - halfCells < 0 || c + halfCells >= cols) return false
    for (k in c - halfCells..c + halfCells) if (at(r, k) != Cell.FREE) return false
    return true
}

/** 每一列中「非確定阻隔」的最長連續寬度；若某列連這個上限都不足，就是確定瓶頸。 */
fun findDefiniteBottleneck(grid: Grid, requiredCm: Double): Bottleneck? {
    for (r in 0 until grid.rows) {
        if (grid.observedRows != null && !grid.observedRows[r]) continue
        var best = 0
        var run = 0
        for (c in 0 until grid.cols) {
            if (grid.at(r, c) == Cell.BLOCKED) run = 0 else { run++; best = max(best, run) }
        }
        // 格網取整：寬度上限多給一格，避免把取整誤差算成阻隔
        val upperCm = (best + 1) * grid.cellCm + grid.widthErrorCm
        if (upperCm < requiredCm) return Bottleneck(r, grid.yOfRow(r), best * grid.cellCm)
    }
    return null
}

/** 從輪椅位置到分析範圍最遠端，找一條全程夠寬的連續動線。 */
fun searchForward(grid: Grid, requiredCm: Double, startXCm: Double, maxShiftCells: Int = 1): List<Pt>? {
    val half = ceil(requiredCm / 2 / grid.cellCm - 0.5).toInt()
    val startCol = grid.colOfX(startXCm)
    if (!grid.fits(0, startCol, half)) return null

    var frontier = LinkedHashMap<Int, Int>().apply { put(startCol, -1) }
    val parents = mutableListOf<LinkedHashMap<Int, Int>>(frontier)
    for (r in 1 until grid.rows) {
        val next = LinkedHashMap<Int, Int>()
        for (c in frontier.keys) {
            for (d in -maxShiftCells..maxShiftCells) {
                val nc = c + d
                if (next.containsKey(nc)) continue
                if (grid.fits(r, nc, half)) next[nc] = c
            }
        }
        if (next.isEmpty()) return null
        parents += next
        frontier = next
    }
    // 回溯：優先選離起點欄最近的終點（較直）
    var c = frontier.keys.sortedBy { abs(it - startCol) }.first()
    val path = ArrayList<Pt>(grid.rows)
    for (r in grid.rows - 1 downTo 0) {
        path += Pt(grid.xOfCol(c), grid.yOfRow(r))
        c = parents[r][c] ?: break
    }
    return path.reversed()
}

/** 主判斷：有候選動線／通行空間不足／無法確認。 */
fun assess(grid: Grid?, requiredCm: Double, startXCm: Double = 0.0, maxShiftCells: Int = 1): Assessment {
    if (grid == null) return Assessment(JudgeStatus.UNKNOWN, Reason.OUTSIDE_CALIBRATION)
    if (!requiredCm.isFinite() || requiredCm <= 0) return Assessment(JudgeStatus.UNKNOWN, Reason.INVALID_PROFILE)
    if (!grid.hasEvidence) return Assessment(JudgeStatus.UNKNOWN, Reason.NO_GROUND_EVIDENCE)

    searchForward(grid, requiredCm, startXCm, maxShiftCells)?.let {
        return Assessment(JudgeStatus.CANDIDATE, Reason.PATH_FOUND, path = it)
    }
    findDefiniteBottleneck(grid, requiredCm)?.let {
        return Assessment(JudgeStatus.BLOCKED, Reason.NARROW_CROSS_SECTION, bottleneck = it)
    }
    val hasUnknown = grid.cells.any { it == Cell.UNKNOWN }
    return Assessment(JudgeStatus.UNKNOWN, if (hasUnknown) Reason.OCCLUDED else Reason.NO_VERIFIED_PATH)
}

/** 給畫面的理由文字（含瓶頸寬度）。 */
fun Assessment.reasonText(requiredCm: Double): String {
    val b = bottleneck ?: return reason.zh
    return reason.zh + "（最寬缺口約 ${b.maxGapCm.roundToInt()} 公分，需要 ${requiredCm.roundToInt()} 公分）"
}
