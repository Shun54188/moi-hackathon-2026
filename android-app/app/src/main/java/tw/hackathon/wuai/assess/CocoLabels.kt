package tw.hackathon.wuai.assess

/** 物件的角色：會擋路的靜止物，或會自己移動的（只當作擋住視線）。 */
enum class ObjectRole { OBSTACLE, MOVING }

data class LabelInfo(val nameZh: String, val role: ObjectRole)

/**
 * COCO 類別 → 中文名稱與角色。
 * 不在表上的類別（例如杯子、手機、飛機）一律忽略，不畫框也不影響狀態。
 */
object CocoLabels {
    private val table: Map<String, LabelInfo> = mapOf(
        // 會移動：只說「擋住視線」
        "person" to LabelInfo("行人", ObjectRole.MOVING),
        "dog" to LabelInfo("狗", ObjectRole.MOVING),
        "cat" to LabelInfo("貓", ObjectRole.MOVING),

        // 車輛
        "motorcycle" to LabelInfo("機車", ObjectRole.OBSTACLE),
        "bicycle" to LabelInfo("自行車", ObjectRole.OBSTACLE),
        "car" to LabelInfo("汽車", ObjectRole.OBSTACLE),
        "truck" to LabelInfo("貨車", ObjectRole.OBSTACLE),
        "bus" to LabelInfo("公車", ObjectRole.OBSTACLE),

        // 騎樓、人行道常見雜物
        "chair" to LabelInfo("椅子", ObjectRole.OBSTACLE),
        "bench" to LabelInfo("長椅", ObjectRole.OBSTACLE),
        "potted plant" to LabelInfo("盆栽", ObjectRole.OBSTACLE),
        "suitcase" to LabelInfo("行李箱", ObjectRole.OBSTACLE),
        "dining table" to LabelInfo("桌子", ObjectRole.OBSTACLE),
        "couch" to LabelInfo("沙發", ObjectRole.OBSTACLE),
        "backpack" to LabelInfo("背包", ObjectRole.OBSTACLE),
        "handbag" to LabelInfo("提袋", ObjectRole.OBSTACLE),
        "umbrella" to LabelInfo("雨傘", ObjectRole.OBSTACLE),
        "skateboard" to LabelInfo("滑板", ObjectRole.OBSTACLE),
        "fire hydrant" to LabelInfo("消防栓", ObjectRole.OBSTACLE),
        "parking meter" to LabelInfo("停車柱", ObjectRole.OBSTACLE),
        "stop sign" to LabelInfo("標誌牌", ObjectRole.OBSTACLE),
    )

    fun lookup(labelEn: String): LabelInfo? = table[labelEn.trim().lowercase()]
}
