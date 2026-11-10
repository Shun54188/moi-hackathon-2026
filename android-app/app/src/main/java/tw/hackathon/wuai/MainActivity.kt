package tw.hackathon.wuai

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import tw.hackathon.wuai.ui.theme.WuaiTheme
import tw.hackathon.wuai.v2.ui.V2App

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContent {
            WuaiTheme {
                // v2：功能選單 → 鏡頭判斷／路線提醒／治理端；v1 障礙提醒保留為「快速掃描」
                V2App()
            }
        }
    }
}
