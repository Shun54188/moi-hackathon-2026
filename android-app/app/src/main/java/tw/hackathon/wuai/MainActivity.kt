package tw.hackathon.wuai

import android.graphics.Color
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import tw.hackathon.wuai.ui.theme.WuaiTheme
import tw.hackathon.wuai.v2.V2ViewModel
import tw.hackathon.wuai.v2.ui.V2App

class MainActivity : ComponentActivity() {
    // 與 V2App 裡 viewModel() 拿到的是同一個
    private val vm: V2ViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContent {
            WuaiTheme {
                // v2：功能選單 → 鏡頭判斷／路線提醒／治理端；v1 障礙提醒保留為「快速掃描」
                V2App(vm)
            }
        }
    }

    /** 測試紀錄錄製中：音量＋＝我看到障礙物了、音量－＝剛才報錯了（不調音量）。 */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if ((code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN) && vm.evalKeysActive) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) vm.evalMark(seen = code == KeyEvent.KEYCODE_VOLUME_UP)
            return true
        }
        return super.dispatchKeyEvent(event)
    }
}
