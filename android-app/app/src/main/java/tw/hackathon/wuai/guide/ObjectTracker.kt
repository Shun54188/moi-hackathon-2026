package tw.hackathon.wuai.guide

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 簡單的物體追蹤：把這一幀的框和前幾幀的框配對起來。
 *  - 同一個東西要被看到 [minHits] 次才輸出（閃一下的誤判不報）
 *  - 走路晃動、模糊漏掉 1～[maxMisses] 幀時，沿用上次的位置（不會一下有一下沒有）
 *  - 位置做平滑；但「往下（變近）」立刻採用新的值，寧可早報
 *  - 名稱用投票：多數幀認成什麼就叫什麼
 * 純 Kotlin，座標是影像 0～1 比例。
 */
class ObjectTracker(
    private val minHits: Int = 2,
    private val maxMisses: Int = 2,
    private val alpha: Double = 0.6,
) {
    private class Track(val id: Int, var obj: GuideObject) {
        var hits = 1
        var misses = 0
        val votes = HashMap<String, Int>()
        var movingVotes = 0
    }

    private val tracks = ArrayList<Track>()
    private var nextId = 1

    /**
     * 輸入這一幀偵測到的物體，回傳目前確定存在的物體（依出現先後排序，排序穩定）。
     * @param minHits 這次要看到幾次才算（剛轉完彎時可以傳 1）
     */
    fun update(dets: List<GuideObject>, minHits: Int = this.minHits): List<GuideObject> {
        val pairs = ArrayList<Triple<Double, Int, Int>>()
        for ((ti, t) in tracks.withIndex()) for ((di, d) in dets.withIndex()) {
            val s = similarity(t.obj, d)
            if (s > 0) pairs += Triple(s, ti, di)
        }
        pairs.sortByDescending { it.first }
        val usedT = HashSet<Int>()
        val usedD = HashSet<Int>()
        for ((_, ti, di) in pairs) {
            if (ti in usedT || di in usedD) continue
            usedT += ti; usedD += di
            val t = tracks[ti]
            val d = dets[di]
            t.obj = smooth(t.obj, d)
            t.hits++
            t.misses = 0
            vote(t, d)
        }
        for ((ti, t) in tracks.withIndex()) if (ti !in usedT) t.misses++
        tracks.removeAll { it.misses > maxMisses }
        for ((di, d) in dets.withIndex()) if (di !in usedD) {
            tracks += Track(nextId++, d).also { vote(it, d) }
        }
        return tracks.filter { it.hits >= minHits }.sortedBy { it.id }.map { t ->
            t.obj.copy(label = labelOf(t), moving = t.movingVotes * 2 >= t.hits)
        }
    }

    fun reset() {
        tracks.clear()
    }

    private fun vote(t: Track, d: GuideObject) {
        t.votes[d.label] = (t.votes[d.label] ?: 0) + 1
        if (d.moving) t.movingVotes++
    }

    /** 票數最多的名稱；同票時優先用具體名稱而不是「障礙物」。 */
    private fun labelOf(t: Track): String =
        t.votes.entries.maxWithOrNull(compareBy<Map.Entry<String, Int>> { it.value }.thenBy { if (it.key == GENERIC) 0 else 1 })?.key
            ?: t.obj.label

    private fun smooth(old: GuideObject, new: GuideObject): GuideObject {
        fun mix(a: Double, b: Double) = a + alpha * (b - a)
        return new.copy(
            left = mix(old.left, new.left),
            top = mix(old.top, new.top),
            right = mix(old.right, new.right),
            bottom = max(new.bottom, mix(old.bottom, new.bottom)),
        )
    }

    /** 0＝不是同一個；越大越像。手機在動，框會跳，所以重疊不夠時也看中心距離。 */
    private fun similarity(a: GuideObject, b: GuideObject): Double {
        val iw = min(a.right, b.right) - max(a.left, b.left)
        val ih = min(a.bottom, b.bottom) - max(a.top, b.top)
        val inter = if (iw > 0 && ih > 0) iw * ih else 0.0
        val union = area(a) + area(b) - inter
        val iou = if (union > 0) inter / union else 0.0
        if (iou >= 0.2) return 1.0 + iou
        val dx = abs((a.left + a.right) / 2 - (b.left + b.right) / 2)
        val dy = abs((a.top + a.bottom) / 2 - (b.top + b.bottom) / 2)
        val wa = a.right - a.left
        val wb = b.right - b.left
        val sizeOk = min(wa, wb) / max(max(wa, wb), 1e-6) >= 0.5
        val near = dx < 0.12 && dy < 0.12
        return if (sizeOk && near) 0.5 - (dx + dy) else 0.0
    }

    private fun area(o: GuideObject) = max(0.0, o.right - o.left) * max(0.0, o.bottom - o.top)

    private companion object {
        const val GENERIC = "障礙物"
    }
}
