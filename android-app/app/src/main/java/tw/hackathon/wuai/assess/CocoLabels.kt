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

        // v2 通用導引新增：騎樓常見的大型雜物（棄置家電、家具）與其他會擋路的東西
        "bed" to LabelInfo("床墊", ObjectRole.OBSTACLE),
        "refrigerator" to LabelInfo("冰箱", ObjectRole.OBSTACLE),
        "tv" to LabelInfo("電視", ObjectRole.OBSTACLE),
        "oven" to LabelInfo("烤箱", ObjectRole.OBSTACLE),
        "toilet" to LabelInfo("馬桶", ObjectRole.OBSTACLE),
        "sink" to LabelInfo("水槽", ObjectRole.OBSTACLE),
        "traffic light" to LabelInfo("號誌桿", ObjectRole.OBSTACLE),
        "horse" to LabelInfo("馬", ObjectRole.MOVING),
        "bird" to LabelInfo("鳥", ObjectRole.MOVING),

        // 自訓 YOLO 模型（training/classes.yaml）新增的類別；motorcycle、bicycle、car、person 沿用上面
        "sign" to LabelInfo("招牌", ObjectRole.OBSTACLE),
        "goods" to LabelInfo("雜物", ObjectRole.OBSTACLE),
        "cone" to LabelInfo("三角錐", ObjectRole.OBSTACLE),
        "trash_bin" to LabelInfo("垃圾桶", ObjectRole.OBSTACLE),
        "barrier" to LabelInfo("圍籬", ObjectRole.OBSTACLE),
        "stall" to LabelInfo("攤販桌椅", ObjectRole.OBSTACLE),
    )

    fun lookup(labelEn: String): LabelInfo? = table[labelEn.trim().lowercase()]
}
