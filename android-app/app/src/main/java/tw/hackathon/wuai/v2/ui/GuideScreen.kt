package tw.hackathon.wuai.v2.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import tw.hackathon.wuai.guide.GuideUser
import tw.hackathon.wuai.judge.JudgeStatus
import tw.hackathon.wuai.ui.CameraPermissionGate
import tw.hackathon.wuai.v2.Screen
import tw.hackathon.wuai.v2.V2ViewModel

/**
 * 通用導引（視障、輪椅都適用）：一按就開始，不用看螢幕。
 * 點畫面任何地方＝重唸目前狀況；長按＝暫停／繼續。
 * 狀態文字不設 liveRegion：語音由 App 自己唸，避免 TalkBack 重複唸。
 */
@Composable
fun GuideScreen(vm: V2ViewModel) {
    CameraPermissionGate {
        KeepScreenOnV2()
        Box(Modifier.fillMaxSize().background(V2Colors.Bg)) {
            FrameStage(
                vm,
                Modifier.fillMaxSize().semantics { contentDescription = "鏡頭畫面。點一下重唸，長按暫停" },
                StageLayers(calibration = false, annotations = false),
                onAnyTap = { vm.guideRepeat() },
                onLongPress = { vm.toggleGuidePause() },
            )
            Column(
                Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val blocked = vm.calibReady && vm.judgeView?.status == JudgeStatus.BLOCKED
                Surface(
                    color = if (blocked) V2Colors.RedBg else V2Colors.Card.copy(alpha = 0.94f),
                    shape = RoundedCornerShape(20.dp),
                    border = BorderStroke(3.dp, if (vm.guidePaused) V2Colors.Muted else V2Colors.Text),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Text(
                            if (vm.guidePaused) "已暫停" else "導引中・${vm.guideUser.zh}",
                            color = V2Colors.Muted2, fontSize = 15.sp,
                        )
                        Text(vm.guideText, color = V2Colors.Text, fontSize = 28.sp, fontWeight = FontWeight.Black, lineHeight = 36.sp)
                        vm.autoStatus?.let { Text(it, color = V2Colors.Muted2, fontSize = 13.sp) }
                        if (vm.calibReady && vm.judgeView != null && vm.guideUser != GuideUser.BLIND) {
                            Text("通行寬度：${vm.judgeView!!.title}", color = V2Colors.Text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                if (!vm.isFolded("guide")) Text(
                    "點畫面任何地方重唸・長按暫停",
                    color = V2Colors.Muted2, fontSize = 14.sp,
                    modifier = Modifier.background(V2Colors.Bg.copy(alpha = 0.85f), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .background(V2Colors.Bg.copy(alpha = 0.92f)).navigationBarsPadding().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (vm.evalSession != null && vm.dialog == null) EvalPanel(vm)
                if (vm.dialog != null) {
                    ConsentCard(vm)
                } else if (vm.isFolded("guide")) {
                    // 收起時只留最常用的兩顆＋展開
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        WeightedButton("重唸", { vm.guideRepeat() }, primary = true, minHeight = 84.dp)
                        WeightedButton(if (vm.guidePaused) "繼續" else "暫停", { vm.toggleGuidePause() }, minHeight = 84.dp)
                    }
                    FoldButton(vm, "guide")
                } else {
                    FoldButton(vm, "guide")
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        WeightedButton("重唸", { vm.guideRepeat() }, primary = true, minHeight = 84.dp)
                        WeightedButton(if (vm.guidePaused) "繼續" else "暫停", { vm.toggleGuidePause() }, minHeight = 84.dp)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        WeightedButton("我要回報", { vm.openManualReport() })
                        WeightedButton("存這張", { vm.saveSampleNow() })
                        WeightedButton("語音：${if (vm.voiceOn) "開" else "關"}", { vm.voiceOn = !vm.voiceOn })
                    }
                    SecondaryButton(
                        "路面辨識：${vm.segModel.short}（點一下切換）", { vm.toggleSegModel() },
                        minHeight = 56.dp,
                    )
                    if (vm.guideUser != GuideUser.BLIND && !vm.calibReady) {
                        SecondaryButton(
                            "精準校正（貼膠帶，選用）", { vm.go(Screen.CALIBRATE) },
                            sub = "自動校正抓不到地面時使用",
                        )
                    }
                    Text(
                        "輔助提醒，請搭配白手杖、導盲犬或照常注意路況。" +
                            (if (vm.evalSession != null || vm.autoSaveSamples) "畫面會存在這支手機（不上傳）。" else "影像只在手機內處理。") +
                            "\n辨識模型：${vm.detectorName}・路面：${vm.segModel.name}" +
                            if (vm.sampleCount >= 0) "・訓練圖 ${vm.sampleCount} 張" + (if (vm.autoSaveSamples) "（自動存）" else "") else "",
                        color = V2Colors.Muted, fontSize = 13.sp,
                    )
                }
            }
        }
    }
}

/**
 * 測試紀錄面板（只在設定開了「測試紀錄模式」時出現）。
 * 走路測試：看到障礙物按音量＋、報錯了按音量－。定點測試：每擺好一個位置按「下一點」。
 */
@Composable
private fun EvalPanel(vm: V2ViewModel) {
    Surface(
        color = V2Colors.Card,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(2.dp, V2Colors.Red),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "● 測試紀錄中 ${vm.evalSeconds / 60}:${"%02d".format(vm.evalSeconds % 60)}・畫面 ${vm.evalFrames} 張・標記 ${vm.evalMarks}",
                color = V2Colors.Text, fontSize = 15.sp, fontWeight = FontWeight.Bold,
            )
            Text("音量＋＝看到障礙物・音量－＝剛才報錯了", color = V2Colors.Muted2, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                WeightedButton("◀", { vm.evalStep(-1) }, weight = 0.6f, minHeight = 48.dp, description = "上一點")
                Text(
                    tw.hackathon.wuai.eval.StaticGrid.label(vm.evalPoint),
                    color = V2Colors.Text, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1.6f),
                )
                WeightedButton("▶", { vm.evalStep(1) }, weight = 0.6f, minHeight = 48.dp, description = "下一點")
            }
            if (vm.evalPoint > 0) {
                SecondaryButton("障礙物：${vm.evalObstacle}（點一下換）", { vm.evalNextObstacle() }, minHeight = 48.dp)
            }
        }
    }
}
