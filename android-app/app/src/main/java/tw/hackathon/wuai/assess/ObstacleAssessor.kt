package tw.hackathon.wuai.assess

/** 單一物件在畫面上的位置判斷，決定框的顏色。 */
enum class Placement {
    /** 靜止障礙物，底邊碰到行進範圍（紅）。 */
    FRONT,

    /** 靜止障礙物，不在行進範圍內（黃）。 */
    SIDE,

    /** 行人、狗等會移動的（藍），不論位置。 */
    MOVING,
}

data class AssessedObject(
    val source: DetectedObject,
    val nameZh: String,
    val placement: Placement,
    /** 底邊是否碰到行進範圍（MOVING 也會算，用來判斷是否擋住視線）。 */
    val touchesZone: Boolean,
)

data class FrameAssessment(
    val objects: List<AssessedObject>,
    val status: ScanStatus,
)

/**
 * 單幀判斷：純函式，不記狀態（穩定化交給 [StatusStabilizer]）。
 *
 * 輸入的物件框必須已經是「螢幕畫面」正規化座標（見 [Viewport.fillCenter]）。
 * 優先順序：前方障礙 ＞ 前方有行人擋住視線 ＞ 旁邊障礙 ＞ 未偵測到。
 * 同類有多個時，取底邊最低（最靠近輪椅）的那個當作狀態列的名稱。
 */
class ObstacleAssessor(
    private val zone: TravelZone = TravelZone.DEFAULT,
) {
    fun assess(objects: List<DetectedObject>): FrameAssessment {
        val assessed = objects.mapNotNull { obj ->
            val info = CocoLabels.lookup(obj.labelEn) ?: return@mapNotNull null
            val touches = zone.bottomEdgeTouches(obj.box)
            val placement = when {
                info.role == ObjectRole.MOVING -> Placement.MOVING
                touches -> Placement.FRONT
                else -> Placement.SIDE
            }
            AssessedObject(obj, info.nameZh, placement, touches)
        }

        fun nearest(filter: (AssessedObject) -> Boolean) =
            assessed.filter(filter).maxByOrNull { it.source.box.bottom }

        val front = nearest { it.placement == Placement.FRONT }
        val blocking = nearest { it.placement == Placement.MOVING && it.touchesZone }
        val side = nearest { it.placement == Placement.SIDE }

        val status = when {
            front != null -> ScanStatus(StatusKind.IN_PATH, front.nameZh)
            blocking != null -> ScanStatus(StatusKind.VIEW_BLOCKED, blocking.nameZh)
            side != null -> ScanStatus(StatusKind.SIDE, side.nameZh)
            else -> ScanStatus.NONE
        }
        return FrameAssessment(assessed, status)
    }
}
