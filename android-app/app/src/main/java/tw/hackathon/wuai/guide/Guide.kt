package tw.hackathon.wuai.guide

import tw.hackathon.wuai.judge.Mask
import tw.hackathon.wuai.judge.Region
import tw.hackathon.wuai.judge.SegLabel
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * 通用導引（視障、輪椅都適用）的純邏輯：把偵測結果變成「左前方／前方／右前方、很近／前面／較遠」
 * 的一句話，決定什麼時候唸、要不要震動。純 Kotlin，可單元測試。
 *
 * 座標一律是「相機影像」的 0～1 比例（左上為 0,0）。
 * 不報公尺數：沒有校正時距離只能粗估，報數字容易誤導。
 */
enum class Direction(val zh: String) { LEFT("左前方"), FRONT("前方"), RIGHT("右前方") }

enum class Band(val zh: String) { NEAR("很近"), MID("前面"), FAR("較遠") }

enum class Vibe { NONE, SHORT1, SHORT2, LONG2 }

/** 使用者身分（設定 › 使用者）。 */
enum class GuideUser(val zh: String, val profileId: String?) {
    BLIND("視障（白手杖／導盲犬）", null),
    WHEELCHAIR("輪椅", "manual"),
    STROLLER("推嬰兒車", "stroller"),
}

/** 一個偵測到的物體（影像 0～1 比例）。 */
data class GuideObject(
    val label: String,
    val moving: Boolean,
    val left: Double,
    val top: Double,
    val right: Double,
    val bottom: Double,
)

/** 要告訴使用者的一件事。 */
data class GuideCue(
    val direction: Direction,
    val band: Band,
    val label: String,
    val moving: Boolean,
    val unknown: Boolean = false,
) {
    val message: String
        get() = when (band) {
            Band.FAR -> "${direction.zh}較遠處有$label"
            Band.NEAR -> "${direction.zh}有$label，很近"
            Band.MID -> "${direction.zh}有$label"
        }

    /** 同一件事的識別（方位＋遠近＋名稱都一樣才算同一件）。 */
    val key: String get() = "${direction.name}|${band.name}|$label"

    val priority: Int
        get() {
            var p = if (direction == Direction.FRONT) 300 else 100
            p += when (band) { Band.NEAR -> 60; Band.MID -> 30; Band.FAR -> 0 }
            if (moving && !(direction == Direction.FRONT && band == Band.NEAR)) p -= 20
            return p
        }

    val vibe: Vibe
        get() = when {
            direction == Direction.FRONT && band == Band.NEAR -> Vibe.LONG2
            moving -> Vibe.NONE
            direction == Direction.FRONT -> Vibe.SHORT2
            band == Band.FAR -> Vibe.NONE
            else -> Vibe.SHORT1
        }
}

/**
 * 行進範圍（影像比例）：下方置中的梯形。手機直立時預覽會裁掉影像左右各約 20%，
 * 所以梯形比 v1 窄，確保落在使用者看得到的畫面內。
 */
object GuideZone {
    const val CENTER = 0.5
    const val TOP_Y = 0.45
    const val TOP_HALF = 0.08
    const val BOTTOM_HALF = 0.20
    const val NEAR_Y = 0.85
    const val MID_Y = 0.65

    fun halfWidthAt(y: Double): Double {
        val t = ((y - TOP_Y) / (1.0 - TOP_Y)).coerceIn(0.0, 1.0)
        return TOP_HALF + (BOTTOM_HALF - TOP_HALF) * t
    }

    fun bandOf(footY: Double): Band? = when {
        footY >= NEAR_Y -> Band.NEAR
        footY >= MID_Y -> Band.MID
        footY >= TOP_Y -> Band.FAR
        else -> null // 底邊在地平線附近以上：太遠或不在地上
    }
}

object GuideAssessor {

    /** 單一物體 → 一件事；太遠或在畫面兩側很遠處回傳 null。 */
    fun classify(o: GuideObject): GuideCue? {
        val foot = min(o.bottom, 1.0)
        val band = GuideZone.bandOf(foot) ?: return null
        val half = GuideZone.halfWidthAt(foot)
        val zl = GuideZone.CENTER - half
        val zr = GuideZone.CENTER + half
        val dir = when {
            o.right >= zl && o.left <= zr -> Direction.FRONT
            o.right < zl -> Direction.LEFT
            else -> Direction.RIGHT
        }
        // 兩側只報近的，遠處兩側的東西不影響行走
        if (dir != Direction.FRONT && band == Band.FAR) return null
        // 完全在畫面最外側（使用者前進方向外）的不報
        if (o.right < 0.08 || o.left > 0.92) return null
        return GuideCue(dir, band, o.label, o.moving)
    }

    /** 物體貼地處的地面座標（公分）：左右兩端的 x 與往前的距離 y。 */
    data class Footprint(val leftX: Double, val rightX: Double, val y: Double)

    /**
     * 有校正（自動或手動）時，用地面公分判斷：
     *  - 遠近：1.5 公尺內「很近」、3 公尺內「前面」、6 公尺內「較遠」
     *  - 方位：物體左右範圍碰到行進路線（中線左右各 [halfPathCm]）＝前方，否則左前／右前
     */
    fun classifyGround(label: String, moving: Boolean, f: Footprint, halfPathCm: Double = 45.0): GuideCue? {
        if (f.y < 0 || f.y > 600) return null
        val band = when {
            f.y < 150 -> Band.NEAR
            f.y < 300 -> Band.MID
            else -> Band.FAR
        }
        val dir = when {
            f.rightX >= -halfPathCm && f.leftX <= halfPathCm -> Direction.FRONT
            f.rightX < -halfPathCm -> Direction.LEFT
            else -> Direction.RIGHT
        }
        if (dir != Direction.FRONT) {
            val gap = if (dir == Direction.LEFT) -halfPathCm - f.rightX else f.leftX - halfPathCm
            if (band == Band.FAR || gap > 150) return null // 遠處或離路線 1.5 公尺以上的兩側物體不影響行走
        }
        return GuideCue(dir, band, label, moving)
    }

    /**
     * 所有物體＋「認不出但擋住」→ 依重要性排序。
     * @param footprint 有校正時把物體換成地面座標（換不出來就退回用畫面比例判斷）
     */
    fun cues(
        objects: List<GuideObject>,
        unknownBlock: Band?,
        footprint: ((GuideObject) -> Footprint?)? = null,
        halfPathCm: Double = 45.0,
    ): List<GuideCue> {
        val list = objects.mapNotNull { o ->
            val f = footprint?.invoke(o)
            if (f != null) classifyGround(o.label, o.moving, f, halfPathCm) else classify(o)
        }.toMutableList()
        if (unknownBlock != null && list.none { it.direction == Direction.FRONT && !it.moving }) {
            list += GuideCue(Direction.FRONT, unknownBlock, "東西擋住", moving = false, unknown = true)
        }
        return list.sortedByDescending { it.priority }
    }
}

/** 要唸的話＋震動。 */
data class Utterance(val text: String, val vibe: Vibe)

/**
 * 決定什麼時候唸：
 *  - 最重要的那件事在最近 4 次中出現 3 次才算穩定（防閃爍）
 *  - 穩定的事改變時唸一次
 *  - 同一件事持續存在：「前方很近」每 4 秒提醒一次，其他每 12 秒
 *  - 沒有東西時不出聲（不說「安全」或「可以走」）
 */
class GuideSpeaker {
    private val history = ArrayDeque<String>()
    private val cuesByKey = HashMap<String, GuideCue>()
    var stable: GuideCue? = null
        private set
    private var lastSpokenAt = 0L

    fun offer(top: GuideCue?, nowMs: Long): Utterance? {
        val key = top?.key ?: NONE
        if (top != null) cuesByKey[key] = top
        history.addLast(key)
        if (history.size > 4) history.removeFirst()
        if (history.count { it == key } < 3) return repeatIfDue(nowMs)
        val next = if (key == NONE) null else cuesByKey[key]
        val prev = stable
        stable = next
        if (next == null) return null
        if (prev?.key != next.key) {
            lastSpokenAt = nowMs
            return Utterance(next.message, next.vibe)
        }
        return repeatIfDue(nowMs)
    }

    private fun repeatIfDue(nowMs: Long): Utterance? {
        val s = stable ?: return null
        val interval = if (s.direction == Direction.FRONT && s.band == Band.NEAR) 4_000L else 12_000L
        if (nowMs - lastSpokenAt < interval) return null
        lastSpokenAt = nowMs
        return Utterance(s.message, if (s.vibe == Vibe.LONG2) Vibe.SHORT2 else Vibe.NONE)
    }

    /** 使用者點畫面「重唸」。 */
    fun current(): String = stable?.message ?: "未偵測到已知障礙物"

    fun reset() {
        history.clear()
        stable = null
        lastSpokenAt = 0L
    }

    private companion object {
        const val NONE = "-"
    }
}

/**
 * 「認不出但擋住路」：用人行道分割結果，看行進範圍內的地面是不是在某個距離被擋斷。
 * 條件很保守：近處要先看得到地面，往前看時地面突然只剩不到 35% 才算。
 * 已經有偵測框的位置不重複報。
 */
object UnknownObstacle {

    fun groundOf(labels: List<SegLabel>): Mask? {
        val road = labels.firstOrNull { it.label == "road" }?.mask
        val walk = labels.firstOrNull { it.label == "sidewalk" }?.mask
        val base = walk ?: road ?: return null
        if (walk == null || road == null) return base
        return Mask(base.width, base.height, ByteArray(base.width * base.height) { i -> if (walk[i] || road[i]) 1 else 0 })
    }

    /**
     * @param ground 地面遮罩（覆蓋 [region]）
     * @param imageW 影像寬（像素）
     * @param imageH 影像高（像素）
     * @param covered 已有偵測框的物體（不重複報）
     * @return 擋住的位置屬於哪個遠近，沒有回傳 null
     */
    fun detect(ground: Mask, region: Region, imageW: Int, imageH: Int, covered: List<GuideObject> = emptyList()): Band? {
        val rows = ground.height
        val fractions = DoubleArray(rows) { -1.0 }
        for (r in 0 until rows) {
            val yImg = (region.y + (r + 0.5) / rows * region.height) / imageH
            if (yImg < GuideZone.TOP_Y) continue
            val half = GuideZone.halfWidthAt(yImg)
            val xl = ((GuideZone.CENTER - half) * imageW - region.x) / region.width * ground.width
            val xr = ((GuideZone.CENTER + half) * imageW - region.x) / region.width * ground.width
            val c0 = max(0, floor(xl).toInt())
            val c1 = min(ground.width - 1, floor(xr).toInt())
            if (c1 <= c0) continue
            var on = 0
            for (c in c0..c1) if (ground[r * ground.width + c]) on++
            fractions[r] = on.toDouble() / (c1 - c0 + 1)
        }
        // 近處（最下面 15% 的列）要看得到地面，否則無法判斷（例如鏡頭朝天或被遮住）
        val nearRows = (rows * 0.85).toInt() until rows
        val nearVals = nearRows.map { fractions[it] }.filter { it >= 0 }
        if (nearVals.isEmpty() || nearVals.average() < 0.6) return null
        // 由近往遠找連續 3 列地面不足 35%
        var run = 0
        for (r in rows - 1 downTo 0) {
            val f = fractions[r]
            if (f < 0) break
            run = if (f < 0.35) run + 1 else 0
            if (run >= 3) {
                val rowY = (region.y + (r + 2 + 0.5) / rows * region.height) / imageH
                val xMid = GuideZone.CENTER
                val explained = covered.any { xMid in it.left..it.right && rowY in it.top..(it.bottom + 0.05) }
                if (explained) return null
                return GuideZone.bandOf(rowY)
            }
        }
        return null
    }
}
