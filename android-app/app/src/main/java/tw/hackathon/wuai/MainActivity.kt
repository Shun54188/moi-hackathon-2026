package tw.hackathon.wuai

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import tw.hackathon.wuai.ui.CameraPermissionGate
import tw.hackathon.wuai.ui.ScanScreen
import tw.hackathon.wuai.ui.theme.WuaiTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContent {
            WuaiTheme {
                CameraPermissionGate {
                    ScanScreen()
                }
            }
        }
    }
}
