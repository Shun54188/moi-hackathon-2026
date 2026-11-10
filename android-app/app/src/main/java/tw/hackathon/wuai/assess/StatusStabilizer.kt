package tw.hackathon.wuai.assess

/**
 * 防閃爍：最近 [window] 次結果中，有 [required] 次相同，才更新穩定狀態。
 * 預設 4 次中 3 次。純 Kotlin，可單元測試。
 */
class StatusStabilizer(
    private val window: Int = 4,
    private val required: Int = 3,
) {
    init {
        require(window >= 1) { "window 至少為 1" }
        require(required in 1..window) { "required 必須介於 1 與 window 之間" }
    }

    private val recent = ArrayDeque<ScanStatus>()

    /** 目前的穩定狀態；還沒累積到足夠次數前是 null。 */
    var current: ScanStatus? = null
        private set

    /**
     * 放入一筆新的單幀結果。
     * @return 穩定狀態「改變」時回傳新狀態；沒有改變時回傳 null。
     */
    fun offer(status: ScanStatus): ScanStatus? {
        recent.addLast(status)
        while (recent.size > window) recent.removeFirst()

        val candidate = recent
            .groupingBy { it }
            .eachCount()
            .entries
            .firstOrNull { it.value >= required }
            ?.key
            ?: return null

        if (candidate == current) return null
        current = candidate
        return candidate
    }

    fun reset() {
        recent.clear()
        current = null
    }
}
