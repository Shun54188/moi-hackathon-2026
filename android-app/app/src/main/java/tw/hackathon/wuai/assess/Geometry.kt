package tw.hackathon.wuai.assess

/**
 * 正規化座標的方框：0..1，原點在左上，x 向右、y 向下。
 * 判斷模組（assess 套件）只用純 Kotlin 型別，不依賴 Android，可直接寫單元測試。
 */
data class NormBox(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
}

/** 偵測器輸出的一個物件（labelEn 為 COCO 英文類別名稱）。 */
data class DetectedObject(
    val labelEn: String,
    val score: Float,
    val box: NormBox,
)
