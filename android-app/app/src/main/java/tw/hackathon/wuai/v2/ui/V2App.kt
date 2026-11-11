package tw.hackathon.wuai.v2.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import tw.hackathon.wuai.ui.CameraPermissionGate
import tw.hackathon.wuai.ui.ScanScreen
import tw.hackathon.wuai.v2.Screen
import tw.hackathon.wuai.v2.V2ViewModel

/** v2 App 入口：依 [V2ViewModel.screen] 切換畫面；系統返回鍵回上一頁。 */
@Composable
fun V2App(vm: V2ViewModel = viewModel()) {
    BackHandler(enabled = vm.backStack.size > 1) { vm.back() }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(vm.notice) {
        val n = vm.notice ?: return@LaunchedEffect
        snackbar.showSnackbar(n)
        vm.notice = null
    }
    Box(Modifier.fillMaxSize()) {
        when (vm.screen) {
            Screen.HUB -> HubScreen(vm)
            Screen.GUIDE -> GuideScreen(vm)
            Screen.SOURCE -> SourceScreen(vm)
            Screen.CALIBRATE -> CalibrateScreen(vm)
            Screen.JUDGE -> JudgeScreen(vm)
            Screen.GRID -> GridScreen(vm)
            Screen.ANNOTATE -> AnnotateScreen(vm)
            Screen.VIDEO -> VideoScreen(vm)
            Screen.PARAMS -> ParamsScreen(vm)
            Screen.MANUAL_REPORT -> ManualReportScreen(vm)
            Screen.REPORT_SEND -> ReportSendScreen(vm)
            Screen.ROUTE -> RouteScreen(vm)
            Screen.ROUTE_ALT -> RouteAltScreen(vm)
            Screen.ADMIN -> AdminScreen(vm)
            Screen.HISTORY -> HistoryScreen(vm)
            Screen.SETTINGS -> SettingsScreen(vm)
            Screen.QUICK_SCAN -> CameraPermissionGate { ScanScreen() }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(12.dp)) { data ->
            Snackbar { Text(data.visuals.message, fontSize = 17.sp) }
        }
    }
}
