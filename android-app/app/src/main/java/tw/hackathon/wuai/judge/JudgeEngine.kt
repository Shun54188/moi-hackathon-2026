package tw.hackathon.wuai.judge

/**
 * 把校正、AI 掃描、人工標註、物件框合在一起判斷一個畫面（移植自 AI_race app.js 的 analyze()）。
 * 即時鏡頭另走 [assessLiveScan] ＋ [LiveReport]。
 */
data class AnnotatedObstacle(val poly: Poly, val category: String, val label: String)

data class Annotations(
    val floor: List<Poly> = emptyList(),
    val obstacles: List<AnnotatedObstacle> = emptyList(),
    val occluders: List<Poly> = emptyList(),
) {
    val isEmpty: Boolean get() = floor.isEmpty() && obstacles.isEmpty() && occluders.isEmpty()
}

/** 判斷用到的物品（給「前方有○○」與回報類別用）。 */
data class GroundLabel(val ground: Poly?, val label: String?, val category: String, val fromModel: Boolean)

data class Analysis(
    val grid: Grid?,
    val result: Assessment,
    /** 判斷依據，例如「AI 掃描＋地面校正（影片 12.5 秒）」。 */
    val origin: String,
    val labels: List<GroundLabel>,
)

object JudgeEngine {

    /**
     * @param scan 這個畫面的 AI 掃描結果（沒有或已過期傳 null）
     * @param scanFrameSec 影片掃描的時間點（秒），只用來寫判斷依據
     * @param detectionBoxes 物件框（影像多邊形）；開啟「顯示物件框」時框內保留為未知
     */
    fun analyze(
        kind: SourceKind,
        calib: Calibration?,
        params: JudgeParams,
        scan: ScanInput?,
        scanFrameSec: Double?,
        annotations: Annotations,
        detectionBoxes: List<Poly> = emptyList(),
    ): Analysis {
        val labels = mutableListOf<GroundLabel>()
        val manual = !annotations.isEmpty
        var origin = if (scan != null) "AI 已掃描，請完成地面校正" else "人工標註"
        var grid: Grid? = null
        var result: Assessment? = null
        if (calib != null) {
            val blockedGround = mutableListOf<Poly>()
            val unknownImage = annotations.occluders.toMutableList()
            for (o in annotations.obstacles) {
                val ground = o.poly.map { calib.imageToGround(it) }
                if (ground.any { it == null }) { unknownImage += o.poly; continue }
                val g = ground.filterNotNull()
                blockedGround += g
                labels += GroundLabel(g, o.label, o.category, fromModel = false)
            }
            val automatic = scan?.let {
                assessLiveScan(it, calib, params, Overrides(annotations.floor, unknownImage, blockedGround))
            }
            if (automatic != null && (automatic.grid != null || !manual)) {
                grid = automatic.grid
                result = automatic.result
                origin = if (manual) "AI 掃描＋人工圈選修正＋地面校正" else "AI 掃描＋地面校正"
                if (kind == SourceKind.VIDEO && scanFrameSec != null) origin += "（影片 %.1f 秒）".format(scanFrameSec)
                automatic.obstacle?.let { labels += GroundLabel(null, it.label, it.category, fromModel = true) }
            } else {
                unknownImage += detectionBoxes
                origin = when {
                    kind == SourceKind.DEMO -> "示範預設標註"
                    manual -> "人工標註"
                    else -> "等待已校正影格的掃描"
                }
                if (detectionBoxes.isNotEmpty()) origin += "＋模型標出的未知區"
                grid = buildGrid(
                    calib = calib,
                    corridor = params.corridor,
                    range = params.range,
                    cellCm = params.cellCm,
                    freeImage = annotations.floor,
                    blockedGround = blockedGround,
                    unknownImage = unknownImage,
                    marginCm = params.marginCm,
                )
            }
        }
        val r = result ?: assess(grid, params.requiredCm, params.startXCm)
        return Analysis(grid, r, origin, labels)
    }

    /** 離瓶頸最近的物品；沒有就回傳「物品／其他」。 */
    fun nearestLabel(labels: List<GroundLabel>, yCm: Double?): GroundLabel {
        if (labels.isEmpty()) return GroundLabel(null, null, "other", fromModel = false)
        if (yCm == null) return labels[0]
        var best = labels[0]
        var bestD = Double.POSITIVE_INFINITY
        for (l in labels) {
            val g = l.ground ?: continue
            val minY = g.minOf { it.y }
            val maxY = g.maxOf { it.y }
            val d = if (yCm < minY) minY - yCm else if (yCm > maxY) yCm - maxY else 0.0
            if (d < bestD) { bestD = d; best = l }
        }
        return best
    }
}

/** 動態畫面（播放中的影片）：最近 4 次至少 3 次相同才算穩定；靜態畫面直接採用。 */
class JudgeStabilizer {
    private val history = ArrayDeque<JudgeStatus>()
    var stable: JudgeStatus? = null
        private set

    /** 回傳 (之前的穩定狀態, 現在的穩定狀態)。 */
    fun offer(status: JudgeStatus, dynamic: Boolean): Pair<JudgeStatus?, JudgeStatus?> {
        history.addLast(status)
        if (history.size > 4) history.removeFirst()
        var next: JudgeStatus? = status
        if (dynamic && history.count { it == status } < 3) next = stable
        val prev = stable
        stable = next
        return prev to next
    }

    fun reset() {
        history.clear()
        stable = null
    }
}
