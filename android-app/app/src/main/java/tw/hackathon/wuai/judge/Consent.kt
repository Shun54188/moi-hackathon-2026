package tw.hackathon.wuai.judge

/**
 * 語音回答的意圖判斷（關鍵詞，離線可用；移植自 AI_race intent.js）。
 * 原則：寧可「不清楚」也不要誤判為同意。
 */
enum class Consent { YES, NO, UNCLEAR }

object ConsentClassifier {
    private val NO = Regex("^(?:(?:先)?(?:不要|不用|不必|不需要|別)(?:回報)?(?:了)?|算了|等一下|等等)(?:謝謝)?$")
    private val YES = Regex(
        "^(?:好(?:的|啊|喔)?|要|可以|對|是|同意|請回報|我要回報|(?:好|要|可以|同意|麻煩你)?回報|麻煩你|沒問題|ok|okay)(?:謝謝)?$",
        RegexOption.IGNORE_CASE,
    )
    private val PUNCT = Regex("[，。！、\\s,.!]")

    fun classify(raw: String?): Consent {
        val text = (raw ?: "").trim()
        if (text.contains('？') || text.contains('?')) return Consent.UNCLEAR
        val t = text.replace(PUNCT, "")
        if (NO.matches(t)) return Consent.NO
        if (YES.matches(t)) return Consent.YES
        return Consent.UNCLEAR
    }

    private val CATEGORY_WORDS = listOf(
        "motorcycle" to Regex("機車|摩托"),
        "bicycle" to Regex("腳踏車|自行車|單車|腳車"),
        "goods" to Regex("雜物|箱|東西|貨|垃圾|桶"),
        "sign" to Regex("招牌|立牌|看板|牌子"),
        "fence" to Regex("圍籬|施工|工程"),
        "step" to Regex("落差|台階|階梯|坑|洞|不平"),
        "other" to Regex("其他|別的"),
    )

    /** 手動回報時聽到的話 → 類別 id；聽不出來回傳 null。只用來提示，仍要按按鈕確認。 */
    fun categoryOf(heard: String?): String? {
        val t = heard ?: return null
        return CATEGORY_WORDS.firstOrNull { it.second.containsMatchIn(t) }?.first
    }
}

/** 標註流程：① 校正四角 → ② 圈範圍 → ③ 選它是什麼（移植自 annotate.js）。 */
enum class AnnotateStep { CALIB, DRAW, CHOOSE }

enum class RegionKind(val zh: String) {
    FLOOR("可用地面"),
    OBSTACLE("障礙物"),
    OCCLUDER("看不清楚（遮擋）"),
}

object Annotate {
    fun step(calibCount: Int, hasCalibration: Boolean, hasPending: Boolean): AnnotateStep = when {
        !hasCalibration || calibCount < 4 -> AnnotateStep.CALIB
        hasPending -> AnnotateStep.CHOOSE
        else -> AnnotateStep.DRAW
    }

    fun hint(step: AnnotateStep, calibCount: Int = 0, draftCount: Int = 0, live: Boolean = false): String = when (step) {
        AnnotateStep.CALIB ->
            "步驟 1／3 地面校正：依序點地上量好尺寸的矩形四角，下一點：${Calibration.CORNER_NAMES[calibCount % 4]}（已點 $calibCount／4）。"
        AnnotateStep.CHOOSE -> "步驟 3／3 這個範圍是什麼？請選下方按鈕。"
        AnnotateStep.DRAW -> when {
            live -> "已完成地面校正。即時鏡頭會自動掃描；要人工圈範圍，請改用照片或暫停的影片。"
            draftCount > 0 -> "步驟 2／3 圈範圍：已點 $draftCount 點，點回第一點或按「完成這個範圍」。障礙物請圈「貼地的範圍」，不是物體頂部。"
            else -> "步驟 2／3 圈範圍：在畫面上逐點圈出可用地面、障礙物或看不清楚的區域。不圈也可以，系統會用 AI 掃描結果判斷。"
        }
    }
}
