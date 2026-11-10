package tw.hackathon.wuai.judge

import kotlin.math.max
import kotlin.math.min

/** 行動方式（來自 config.json 的 profiles）。 */
data class Profile(val id: String, val name: String, val widthCm: Double, val sideMarginCm: Double)

/**
 * 校正與進階參數（畫面 8-7）。null＝自動：分析距離依矩形遠端、車寬與餘裕依行動方式。
 */
data class ParamSettings(
    val rectWidthCm: Double = 120.0,
    val rectLengthCm: Double = 200.0,
    val nearCm: Double = 50.0,
    val edgeLeftCm: Double = 0.0,
    val edgeRightCm: Double = 0.0,
    val rangeCm: Double? = null,
    val startXCm: Double = 0.0,
    val cellCm: Double = 5.0,
    val marginCm: Double = 5.0,
    val widthCm: Double? = null,
    val sideCm: Double? = null,
) {
    val rect: RectSpec get() = RectSpec(rectWidthCm, rectLengthCm, nearCm)

    /**
     * 算出實際使用的判斷參數。即時鏡頭固定用手動輪椅 90 公分（與 AI_race 一致）；
     * 即時鏡頭與影片最遠只看前方 4 公尺。
     */
    fun resolve(profile: Profile, kind: SourceKind?): JudgeParams {
        val live = kind == SourceKind.LIVE
        val limit = if (live || kind == SourceKind.VIDEO) NEAR_LIMIT_CM else Double.POSITIVE_INFINITY
        val w = if (live) 70.0 else widthCm ?: profile.widthCm
        val s = if (live) 10.0 else sideCm ?: profile.sideMarginCm
        return JudgeParams(
            rect = rect,
            corridor = Corridor(-rectWidthCm / 2 - edgeLeftCm, rectWidthCm / 2 + edgeRightCm),
            range = Span(nearCm, min(limit, rangeCm ?: (nearCm + rectLengthCm))),
            startXCm = startXCm,
            cellCm = max(2.0, cellCm),
            marginCm = max(0.0, marginCm),
            widthCm = w,
            sideCm = s,
        )
    }
}

data class JudgeParams(
    val rect: RectSpec,
    val corridor: Corridor,
    val range: Span,
    val startXCm: Double,
    val cellCm: Double,
    val marginCm: Double,
    val widthCm: Double,
    val sideCm: Double,
) {
    val requiredCm: Double get() = widthCm + 2 * sideCm

    fun thresholdText(): String =
        "車寬 ${widthCm.fmt()} 公分＋兩側餘裕各 ${sideCm.fmt()} 公分＝需要 ${requiredCm.fmt()} 公分"
}

internal fun Double.fmt(): String = if (this == Math.floor(this)) toLong().toString() else "%.1f".format(this)
