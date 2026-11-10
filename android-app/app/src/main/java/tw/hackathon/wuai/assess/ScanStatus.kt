package tw.hackathon.wuai.assess

enum class StatusKind {
    /** 行進範圍內有靜止障礙物（紅）。 */
    IN_PATH,

    /** 行進範圍內有行人／狗，擋住視線，路況無法確認（藍）。 */
    VIEW_BLOCKED,

    /** 只有旁邊有障礙物，不在行進範圍內（黃）。 */
    SIDE,

    /** 沒有偵測到已知障礙物。 */
    NONE,
}

/**
 * 掃描狀態。只記「種類＋最主要的物件名稱」，
 * 這樣穩定化時不會因為次要物件進出畫面而一直跳動。
 *
 * 用語規則：說「回報」不說「報案」；不說「安全」，也不說可以走。
 */
data class ScanStatus(
    val kind: StatusKind,
    val label: String? = null,
) {
    val message: String
        get() = when (kind) {
            StatusKind.IN_PATH -> "前方行進範圍有障礙物：${label ?: "不明物體"}"
            StatusKind.VIEW_BLOCKED -> "前方有${label ?: "行人"}擋住視線，路況無法確認"
            StatusKind.SIDE -> "旁邊有${label ?: "障礙物"}，不在行進範圍內"
            StatusKind.NONE -> "未偵測到已知障礙物（不代表可以通過）"
        }

    companion object {
        val NONE = ScanStatus(StatusKind.NONE)
    }
}

/**
 * 穩定狀態改變時的通知介面。
 * 目前接了震動；下一步接 TextToSpeech 語音播報與回報 API。
 * 注意：會在影像分析執行緒上被呼叫，實作要自己處理執行緒（TTS 可直接呼叫）。
 */
fun interface StatusListener {
    fun onStableChange(status: ScanStatus)
}
