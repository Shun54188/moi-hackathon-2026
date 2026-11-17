package tw.hackathon.wuai.v2.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import tw.hackathon.wuai.judge.JudgeStatus
import tw.hackathon.wuai.road.EventState
import tw.hackathon.wuai.road.EventStatus
import tw.hackathon.wuai.ui.theme.WuaiColors
import tw.hackathon.wuai.v2.JudgeView

/** v2 共用配色（沿用 v1 設計稿；全 App 不用綠色）。 */
object V2Colors {
    val Bg = WuaiColors.Bg
    val Card = Color(0xFF16181C)
    val Card2 = Color(0xFF23262C)
    val Line = Color(0xFF4A4F58)
    val LineStrong = Color(0xFF6B717C)
    val Text = WuaiColors.Text
    val Muted = Color(0xFFC9CDD3)
    val Muted2 = Color(0xFFD5D8DE)
    val Red = WuaiColors.Front
    val RedBg = WuaiColors.FrontBg
    val RedLine = Color(0xFFFF8A80)
    val Yellow = WuaiColors.Side
    val Blue = WuaiColors.Moving
    val Purple = Color(0xFFB9A8FF)
    val PurpleBg = Color(0xFF3A3354)
    val PurpleText = Color(0xFFECE7FF)
    val Cleared = Color(0xFFE9E7E0)
}

/** 一般頁面：上方「返回＋標題」，內容可捲動。 */
@Composable
fun Page(
    title: String,
    onBack: (() -> Unit)?,
    subtitle: String? = null,
    backLabel: String = "返回",
    scroll: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .background(V2Colors.Bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 12.dp)
            .let { if (scroll) it.verticalScroll(rememberScrollState()) else it },
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (onBack != null) {
                SecondaryButton(backLabel, onBack, minHeight = 64.dp, fill = false)
            }
            Column {
                Text(title, color = V2Colors.Text, fontSize = 27.sp, fontWeight = FontWeight.Black, lineHeight = 34.sp)
                if (subtitle != null) Text(subtitle, color = V2Colors.Muted, fontSize = 14.sp)
            }
        }
        content()
    }
}

@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    minHeight: Dp = 76.dp,
    enabled: Boolean = true,
    fill: Boolean = true,
    sub: String? = null,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(
            containerColor = V2Colors.Text, contentColor = V2Colors.Bg,
            disabledContainerColor = V2Colors.Card, disabledContentColor = V2Colors.Muted,
        ),
        border = if (enabled) null else BorderStroke(2.dp, V2Colors.LineStrong),
        shape = RoundedCornerShape(18.dp),
        modifier = modifier.heightIn(min = minHeight).let { if (fill) it.fillMaxWidth() else it },
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(text, fontSize = 21.sp, fontWeight = FontWeight.Black, textAlign = TextAlign.Center)
            if (sub != null) Text(sub, fontSize = 13.sp, textAlign = TextAlign.Center)
        }
    }
}

@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    minHeight: Dp = 64.dp,
    fill: Boolean = true,
    danger: Boolean = false,
    selected: Boolean = false,
    sub: String? = null,
    description: String? = null,
) {
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (selected) V2Colors.Text else V2Colors.Card2,
            contentColor = when {
                selected -> V2Colors.Bg
                danger -> V2Colors.RedLine
                else -> V2Colors.Text
            },
        ),
        border = if (selected) null else BorderStroke(2.dp, if (danger) Color(0xFF8A3A3A) else V2Colors.LineStrong),
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
            .heightIn(min = minHeight)
            .let { if (fill) it.fillMaxWidth() else it }
            .let { m -> if (description != null) m.semantics { contentDescription = description } else m },
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(text, fontSize = 18.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, lineHeight = 23.sp)
            if (sub != null) Text(sub, fontSize = 13.sp, textAlign = TextAlign.Center)
        }
    }
}

@Composable
fun RowScope.WeightedButton(
    text: String,
    onClick: () -> Unit,
    weight: Float = 1f,
    primary: Boolean = false,
    selected: Boolean = false,
    danger: Boolean = false,
    minHeight: Dp = 64.dp,
    sub: String? = null,
    description: String? = null,
) {
    if (primary) PrimaryButton(text, onClick, Modifier.weight(weight), minHeight = minHeight, sub = sub)
    else SecondaryButton(text, onClick, Modifier.weight(weight), minHeight, danger = danger, selected = selected, sub = sub, description = description)
}

/** 開關按鈕（語音、物件框、持續留意…）。 */
@Composable
fun ToggleRow(title: String, sub: String?, on: Boolean, onToggle: () -> Unit) {
    Button(
        onClick = onToggle,
        colors = ButtonDefaults.buttonColors(containerColor = V2Colors.Card, contentColor = V2Colors.Text),
        border = BorderStroke(2.dp, if (on) V2Colors.Text else V2Colors.Line),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .semantics {
                role = Role.Switch
                stateDescription = if (on) "開" else "關"
            },
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                if (sub != null) Text(sub, fontSize = 14.sp, color = V2Colors.Muted)
            }
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = if (on) V2Colors.Text else Color.Transparent,
                border = BorderStroke(2.dp, V2Colors.Text),
            ) {
                Text(
                    if (on) "開" else "關",
                    color = if (on) V2Colors.Bg else V2Colors.Text,
                    fontSize = 17.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                )
            }
        }
    }
}

@Composable
fun InfoCard(
    modifier: Modifier = Modifier,
    border: Color = V2Colors.Line,
    background: Color = V2Colors.Card,
    dashed: Boolean = false,
    live: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        color = background,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(if (dashed) 2.dp else 2.dp, border),
        modifier = modifier
            .fillMaxWidth()
            .let { if (live) it.semantics { liveRegion = LiveRegionMode.Polite } else it },
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp), content = content)
    }
}

@Composable
fun BodyText(text: String, color: Color = V2Colors.Muted2, size: Int = 16, bold: Boolean = false) {
    Text(text, color = color, fontSize = size.sp, lineHeight = (size * 1.5).sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)
}

@Composable
fun SectionTitle(text: String) {
    Text(text, color = V2Colors.Text, fontSize = 19.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
}

/**
 * 收起／展開按鈕：鏡頭畫面上按鈕太多時，收起來只留最常用的幾顆。
 */
@Composable
fun FoldButton(vm: tw.hackathon.wuai.v2.V2ViewModel, key: String, modifier: Modifier = Modifier) {
    val folded = vm.isFolded(key)
    SecondaryButton(
        if (folded) "展開按鈕 ▲" else "收起按鈕，看大畫面 ▼", { vm.toggleFold(key) }, modifier,
        minHeight = 52.dp, description = if (folded) "按鈕已收起，點一下展開" else "點一下收起按鈕",
    )
}

/** 在一排按鈕裡用的收起／展開（佔一格）。 */
@Composable
fun RowScope.FoldCell(vm: tw.hackathon.wuai.v2.V2ViewModel, key: String) {
    val folded = vm.isFolded(key)
    WeightedButton(if (folded) "展開按鈕" else "收起按鈕", { vm.toggleFold(key) })
}

/**
 * 可收起的區塊：標題列點一下收起／展開（例如設定頁的每一段）。
 */
@Composable
fun ColumnScope.FoldSection(
    vm: tw.hackathon.wuai.v2.V2ViewModel,
    key: String,
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    val open = !vm.isFolded(key)
    Surface(
        onClick = { vm.toggleFold(key) },
        color = V2Colors.Card,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(2.dp, V2Colors.Line),
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).semantics {
            role = Role.Button
            contentDescription = title
            stateDescription = if (open) "已展開，點一下收起" else "已收起，點一下展開"
        },
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = V2Colors.Text, fontSize = 19.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text(if (open) "收起 ▲" else "展開 ▼", color = V2Colors.Muted2, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        }
    }
    if (open) content()
}

/** 判斷結果卡：通行空間不足＝紅底；有候選動線＝白框；無法確認／確認中＝灰框。 */
@Composable
fun JudgeCard(view: JudgeView?, modifier: Modifier = Modifier) {
    val v = view ?: JudgeView(JudgeStatus.UNKNOWN, "無法確認", "請先選擇畫面來源並完成地面校正。", "")
    val (bg, line) = when {
        v.confirming -> V2Colors.Card.copy(alpha = 0.95f) to V2Colors.RedLine
        v.status == JudgeStatus.BLOCKED -> V2Colors.RedBg to V2Colors.RedLine
        v.status == JudgeStatus.CANDIDATE -> V2Colors.Card.copy(alpha = 0.95f) to V2Colors.Text
        else -> V2Colors.Card.copy(alpha = 0.95f) to V2Colors.Muted
    }
    Surface(
        color = bg,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(3.dp, line),
        modifier = modifier
            .fillMaxWidth()
            .semantics { liveRegion = if (v.status == JudgeStatus.BLOCKED) LiveRegionMode.Assertive else LiveRegionMode.Polite },
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(v.title, color = V2Colors.Text, fontSize = 25.sp, fontWeight = FontWeight.Black, lineHeight = 31.sp)
            Text(v.detail, color = if (v.status == JudgeStatus.BLOCKED) V2Colors.Text else V2Colors.Muted2, fontSize = 15.sp, lineHeight = 21.sp)
        }
    }
}

/** 隱私說明要跟實際行為一致：開了存訓練圖或測試紀錄，就照實說。 */
fun privacyText(vm: tw.hackathon.wuai.v2.V2ViewModel): String =
    if (vm.evalMode || vm.autoSaveSamples) "已開啟存圖（訓練圖或測試紀錄）：導引時畫面會存在這支手機，不會上傳。可在設定關閉。"
    else "影像只在手機內處理，不儲存、不上傳"

@Composable
fun PrivacyLine(text: String = "影像只在手機內處理，不儲存、不上傳") {
    Text(text, color = V2Colors.Muted2, fontSize = 14.sp, modifier = Modifier.fillMaxWidth())
}

/** 事件狀態標籤（與「我的回報」同一套：白框待確認、紫色現地確認、淺色已排除、灰虛線已過期）。 */
@Composable
fun StatusPill(status: EventStatus, state: EventState) {
    val (bg, fg, line, text) = when {
        state == EventState.EXPIRED -> Quad(Color.Transparent, V2Colors.Muted2, V2Colors.Muted, "已過期")
        status == EventStatus.PENDING -> Quad(Color.Transparent, V2Colors.Text, V2Colors.Text, "待確認")
        status == EventStatus.ONSITE -> Quad(V2Colors.PurpleBg, V2Colors.PurpleText, V2Colors.Purple, "現地確認")
        else -> Quad(V2Colors.Cleared, V2Colors.Bg, V2Colors.Cleared, "已排除")
    }
    Surface(color = bg, shape = RoundedCornerShape(999.dp), border = BorderStroke(2.dp, line)) {
        Text(text, color = fg, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp))
    }
}

data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

/** 畫面顯示期間保持螢幕常亮。 */
@Composable
fun KeepScreenOnV2() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}

@Composable
fun Spacer8() = androidx.compose.foundation.layout.Spacer(Modifier.size(8.dp))
