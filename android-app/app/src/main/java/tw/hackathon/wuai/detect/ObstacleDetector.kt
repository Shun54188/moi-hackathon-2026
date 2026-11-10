package tw.hackathon.wuai.detect

import android.graphics.Bitmap
import tw.hackathon.wuai.assess.DetectedObject

/**
 * 物件偵測器介面：只負責「畫面裡有什麼、在哪裡」，不判斷能不能走。
 * 之後要換模型（自訓模型、ML Kit、分割模型）時，只要實作這個介面。
 */
interface ObstacleDetector : AutoCloseable {
    /**
     * @param bitmap 已經轉正（直立）的影像，只在記憶體中使用，不儲存、不上傳
     * @param timestampMs 影格時間（毫秒，需遞增）
     * @return 物件框為「影像」正規化座標（0..1）
     */
    fun detect(bitmap: Bitmap, timestampMs: Long): List<DetectedObject>
}
