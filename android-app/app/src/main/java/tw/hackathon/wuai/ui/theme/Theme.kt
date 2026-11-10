package tw.hackathon.wuai.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** 與設計稿一致的顏色。全 App 不用綠色，避免被理解成「可以走」。 */
object WuaiColors {
    val Bg = Color(0xFF0B0C0E)
    val Surface = Color(0xFF16181C)
    val Surface2 = Color(0xFF23262C)
    val Border = Color(0xFF5C626C)
    val Text = Color(0xFFF5F5F2)
    val Muted = Color(0xFFD5D8DE)

    // 物件框
    val Front = Color(0xFFFF4D4D)   // 紅：行進範圍內
    val Side = Color(0xFFFFC93C)    // 黃：旁邊
    val Moving = Color(0xFF4DA3FF)  // 藍：行人、狗（會移動）

    // 狀態列底色（白字對比 ≥ 4.5:1）
    val FrontBg = Color(0xFFC81E1E)
    val SideBg = Color(0xFF4A3608)
    val MovingBg = Color(0xFF12305A)
}

@Composable
fun WuaiTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = WuaiColors.Text,
            onPrimary = WuaiColors.Bg,
            background = WuaiColors.Bg,
            onBackground = WuaiColors.Text,
            surface = WuaiColors.Surface,
            onSurface = WuaiColors.Text,
        ),
        content = content,
    )
}
