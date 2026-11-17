# 無礙智瞳 Android App｜v2.0.0

v2 的目標是涵蓋 [AI_race 網頁原型 v0.3.3](https://robert881125.github.io/AI_race/) 的全部功能，畫面依設計畫布 ④～⑥ 列（8-0～9-5）製作。v1 的障礙提醒保留在功能選單的「快速掃描」。

> **狀態（2026-11-10）**
> - 已在電腦上編譯成功，APK 約 110 MB（含兩個辨識模型與 ONNX Runtime）。
> - **65 個單元測試全部通過**，其中判斷邏輯的測試案例是從 AI_race 的測試原樣移植，兩版應得到相同結果。Android Lint 沒有錯誤。
> - **還沒裝到實機測試過**：相機、SegFormer 模型速度、語音辨識都要在手機上確認，請照 §4 安裝。

## 0-1. 通用導引（11-11 新增，首頁第一個按鈕）

視障者、輪椅使用者都適用。一按「開始導引」就開始，不用校正：

- 用語音＋震動報「左前方／前方／右前方」與「很近／前面／較遠」，例如「前方有椅子，很近」。不報公尺數，不說「安全」。
- 認不出名稱但擋住地面的東西（招牌、紙箱…）報「前方有東西擋住」；模型信心不足時說「障礙物」，不亂猜名稱。
- 最近 4 次有 3 次相同才唸；前方很近每 4 秒提醒一次；沒有東西時不出聲。
- 點畫面任何地方重唸，長按暫停。
- 設定 › 使用者：視障／輪椅／推嬰兒車。輪椅在支架固定後做一次地面校正（手機會記住），導引會多報「通行空間不足」。
- 物件偵測改用 EfficientDet-Lite2（門檻 0.35）。Redmi Note 11S 5G 實測每次約 0.2～0.35 秒。
- 程式：`guide/Guide.kt`（純 Kotlin，10 個單元測試）、`v2/ui/GuideScreen.kt`。

## 0-3. 自動校正（11-12，不用貼膠帶）

- 開啟鏡頭後**直接開始判斷**，不用點四角：用重力感測器量手機往下傾斜幾度、Camera2 讀鏡頭焦距，加上「設定 › 手機離地高度」（輪椅扶手 80、嬰兒車 100、胸前 120 公分，量一次即可），算出畫面與地面公分的對應。
- 手機角度變化超過 3 度自動重算；鏡頭太接近水平或看不到地面時，畫面會提示「請把鏡頭略往下」。
- 導引模式也用它：方位改成看物體是否碰到行進路線（中線左右各 40 公分；輪椅為需求寬度一半），遠近改成實際距離（1.5 公尺內很近、3 公尺內前面、6 公尺內較遠）。視障者不做輪椅寬度判斷。
- 原本的貼膠帶四點校正保留為「**精準校正（選用）**」；在校正畫面可按「改用自動校正」切回來。
- 假設前方是平地；離地高度差 10 公分，距離約差 10%。程式：`judge/AutoCalibration.kt`（6 個單元測試）、`v2/Sensors.kt`。

## 0-4. 週四校內測試回饋修正（11-13）

| 問題 | 原因 | 改法 |
|---|---|---|
| 語音沒播完就被切斷 | 每句都用「清空佇列」播放，新的一句會切掉正在唸的 | `guide/SpeechPlan.kt`：普通提醒排在後面、只留最新一句、等超過 3 秒或東西已不在就不唸；只有「前方很近」可以打斷普通提醒 |
| 轉彎後立刻出現的障礙物反應慢 | 要 4 次中 3 次一致才唸（約 1 秒以上），舊畫面的提醒還在唸 | `guide/TurnDetector.kt`：陀螺儀偵測轉彎，轉彎時停掉舊提醒；轉完立刻重新掃地面，2 秒內新東西看到 1 次就唸 |
| 太近的障礙物偵測不到 | 東西貼到眼前時模型認不出、看不到它貼地處 | 框佔畫面一半寬或三成面積 → 一律「前方很近」；框貼底邊 → 至少「很近」；剛才腳前還有地面、現在整片不是地面 → 「前方有東西擋住，很近」 |
| 移動中判斷不穩 | 每幀框會跳、方位在前方／側邊之間閃；自動校正隨晃動重算時掃描結果被丟掉 | `guide/ObjectTracker.kt`：跨幀追蹤、位置平滑、漏 1～2 幀不消失、名稱多數決；傾斜角平滑約 0.5 秒；自動校正微調時掃描結果照用 |
| 確認障礙物太久 | 同上，原本 3/4 規則對閃爍很敏感 | 追蹤器已過濾誤判，播報改為「前方很近」1 次、其他連續 2 次（約 0.6 秒） |
| 路面辨識不符、誤判、漏判 | 原路面模型 Cityscapes 是歐洲街景，沒有「地板」類別，台灣騎樓磁磚常認不出 | 預設改用 SegFormer-B0 **ADE20K**（`segformer_b0_ade_q8.onnx`，4.4 MB）：地板、人行道、步道都算可走地面；「設定 › 路面辨識模型」或判斷、導引畫面上的「路面辨識」按鈕一鍵切換新／舊模型對照，選擇會記住 |
| 樓梯偵測不到 | 原模型沒有樓梯類別 | ADE20K 的樓梯、階梯、台階、手扶梯在行進範圍內連續出現 → 「前方有樓梯或台階」；輪椅通行判斷也當成障礙 |
| 斜坡偵測不到 | 兩個模型都沒有斜坡類別，自動校正假設地面是平的 | 之後自行在 5090 訓練（加入斜坡等類別），本版不處理 |
| 需要留圖當訓練樣本 | — | `v2/SampleSaver.kt`：導引畫面「存這張」；設定可開關「自動存訓練圖」（報了障礙物、轉完彎、認不出名稱時，每 1.5 秒最多一張，上限 3000 張） |

**把訓練圖拉到電腦**（手機接線、開 USB 偵錯）：

```
adb pull /sdcard/Android/data/tw.hackathon.wuai/files/training_samples ../training/data/phone_samples
```

每張 `.jpg` 旁有同名 `.txt`，記錄當時模型看到的框（`英文名稱 信心 中心x 中心y 寬 高`，0～1 比例），只是參考，正式標註仍走 `training/` 的自動標註＋人工檢查。檔名結尾是存檔原因：`near`、`cue`、`turn`、`unsure`、`blocked`、`manual`。**影像有路人臉與車牌，`training/data/` 已被 git 忽略，不可推上 GitHub 或雲端。**

## 0-5. 測試紀錄模式（11-13，上線前量漏報、誤報、延遲）

**分工**：App 只負責記錄原始畫面和事件，不自己算漏報率。正確答案來自 App 外面：定點編號、音量鍵標記、事後人工或 LLM 看畫面。統計在電腦上算（流程見 [討論08](../討論08_修改建議報告.md) 第 1 項）。

**開法**：設定 › 測試紀錄模式 › 導引時錄測試紀錄（預設關）。開了之後，每次導引就自動錄一段，離開導引就停。導引畫面會出現紅框面板，顯示錄了多久、存了幾張、標記幾次。

| 測試 | 怎麼做 |
|---|---|
| 走路測試 | 點位停在「走路測試」。看到障礙物時按**音量＋**；App 報錯了按**音量－**。按下會短震一下表示收到。錄製中音量鍵不調音量 |
| 定點測試 | 手機上腳架，地上貼 0.5、1、1.5、2、3、5 公尺 × 左前、正前、右前，共 18 點。按 ▶ 換到下一點（會唸出點位），把障礙物擺上去等約 10 秒；「障礙物」按鈕可換種類 |

**存了什麼**（`/sdcard/Android/data/tw.hackathon.wuai/files/eval_sessions/<開始時間>/`）：
- `meta.txt`：App 版本、手機型號、辨識模型、路面模型、使用者身分、離地高度、畫面大小。
- `frames/<擷取時間毫秒>.jpg`：原始鏡頭畫面，每秒 4 張；每次播報依據的那張一定存。寫不完會跳過，不會拖慢導引。
- `events.csv`：欄位是 `t_ms,elapsed_ms,event,frame_ms,point,obstacle,text,dir,band,urgent,key,detail`。

| event | 意思 | 重點欄位 |
|---|---|---|
| `detect` | 每次物件偵測，沒偵測到也記 | `frame_ms`；`detail`＝`擷取到偵測完成毫秒數\|英文:中文:信心:左:上:右:下;…`；`key`＝當下最該報的事 |
| `cue` | 決定提醒（同時震動） | `text`、`dir`、`band`、`urgent`；`detail` 的 `latency`＝畫面擷取到決定提醒的毫秒數 |
| `announce`／`speak_start`／`speak_done`／`speak_stop` | 送進語音、真的開始唸、唸完、被打斷 | 同一個 `key` 串起來，可以算出從畫面到開口的時間，以及哪些話沒唸 |
| `mark_seen`／`mark_wrong` | 音量＋／音量－ | 跟最近的 `cue` 比，算出「人看到 → App 報」的時間差和誤報 |
| `turn_start`／`turn_end`、`pause`／`resume`、`ground`、`point` | 轉彎、暫停、路面判斷改變、換點位 | — |
| `heartbeat` | 每秒一行 | 這一秒處理了幾張畫面、偵測幾次、存幾張、跳過幾張、偵測平均毫秒數、手機溫度狀態（0＝正常）。中間有空白＝那段資料掉了，不能當成「沒事」 |

**拉到電腦**：

```
adb pull /sdcard/Android/data/tw.hackathon.wuai/files/eval_sessions ../training/data/eval
```

每分鐘約 10～20 MB；手機剩不到 500 MB 會自動停止。設定裡可以刪除手機上的紀錄。**畫面是原始影像（含路人臉、車牌），只放 `training/data/`，不可進 git。**

**第一次試錄（11-13，Redmi Note 11S，室內）**：
- 畫面 480×640；鏡頭每秒約 17 張；存檔每秒約 3.5 張，沒有跳過。
- 物件偵測每秒約 2 次，每次 0.37～0.46 秒。測試紀錄開或關都差不多，所以錄製不會拖慢偵測。比之前量到的 0.31 秒慢，推測是 ADE 路面模型同時在跑。
- 從畫面擷取到決定提醒 0.35～0.69 秒。
- 第一句導引提醒從送出到開始唸，隔了 1.2 秒，之後只要 0.17 秒，推測是語音引擎第一次要暖機。

**還要注意**：
- 時間點是手機自己記的。語音「開始」的回呼可能比真正聽到聲音早，藍牙耳機還會再慢一些，所以要用另一支手機以 240fps 慢動作拍下畫面，抽查 10 次來校正。
- 開了存訓練圖或測試紀錄時，首頁、設定、導引畫面的隱私說明會改成「畫面會存在這支手機，不會上傳」，跟實際行為一致。

## 0-2. 自訓障礙物模型（11-12 接上）

- 導引與鏡頭判斷的物件偵測，**優先使用自訓 YOLO11n**（`training/export/wuai_yolo11n.onnx`，台灣馬公、台北騎樓街景訓練），認得機車、自行車、汽車、行人、**招牌、雜物、三角錐、垃圾桶、圍籬、攤販桌椅**。找不到或載入失敗才退回 EfficientDet-Lite2。
- 編譯時 Gradle 任務 `copyYoloModel` 會把模型、類別（`wuai_yolo_labels.json`）、每類門檻（`wuai_yolo11n_thresholds.json`）從 `training/export` 複製進 assets。換新模型只要更新 `training/export` 再編譯。
- 前後處理：`detect/YoloDecode.kt`（letterbox、解碼 [1,14,8400]、每類 NMS，純 Kotlin，3 個單元測試）、`detect/YoloOnnxDetector.kt`（ONNX Runtime）。
- 雜物、垃圾桶、圍籬準確度還不夠（見訓練報告），一律唸「障礙物」不唸名稱。
- 導引畫面最下方會顯示「辨識模型：自訓 YOLO11n（台灣騎樓）」。Redmi Note 11S 5G 實測每次約 0.31 秒。
- 模型標註尚未人工檢查（草稿版），分數與限制見 [training/TRAINING_REPORT.md](../training/TRAINING_REPORT.md)。

## 0. v2 新功能（對照 AI_race）

| 設計畫面 | 功能 | 程式 |
|---|---|---|
| 8-0 功能選單 | 鏡頭判斷（使用者 A）／路線提醒（使用者 B）／治理端／快速掃描（v1）／我的紀錄／設定；展示模式說明 | `v2/ui/JudgeScreens.kt` HubScreen |
| 8-1 選路段與畫面來源 | 路段、行動方式與門檻、開啟鏡頭、影片或照片、4 種示範畫面 | SourceScreen |
| 8-2 地面四點校正 | 依序點近左→近右→遠右→遠左；即時鏡頭需勾選量測條件 | CalibrateScreen、`judge/Homography.kt` |
| 8-3 人行道掃描＋通行判斷 | SegFormer 掃描前方 4 公尺內人行道；有候選動線／通行空間不足／無法確認；連續 3 影格受阻才詢問回報；語音回答「好／不用」 | JudgeScreen、`judge/SidewalkScan.kt`、`segment/` |
| 8-4 俯視格網 | 地面格網、候選動線、瓶頸截面、判斷依據 | GridScreen、`judge/Passability.kt` |
| 8-5 標註修正 | 檢視／標註；可用地面、障礙物＋類別、看不清楚；完成範圍、復原、重新校正、清除 | AnnotateScreen |
| 8-6 影片播放與跳轉 | 播放、進度、跳 0.5 秒～1 分鐘、從指定時間播放；播放中 4 次 3 次相同才穩定 | VideoScreen |
| 8-7 校正與進階參數 | 11 項參數（－／＋ 按鈕）、物件框、語音、清除校正 | ParamsScreen、`judge/JudgeParams.kt` |
| 9-1 我要回報 | 7 種類別與有效時間；語音提示類別（仍要按按鈕） | `v2/ui/RoadScreens.kt` ManualReportScreen |
| 9-2 回報送出狀態 | 送出中／失敗（重新送出不重複建立）／已回報 | ReportSendScreen |
| 9-3 路線提醒 | 路線地圖（OpenStreetMap 線形）、出發前檢查、過期筆數、行進中每 5 秒更新 | RouteScreen、`road/RoadData.kt` |
| 9-4 替代路線 | 只切換到走查過且沒有回報的路線，顯示最近走查時間 | RouteAltScreen |
| 9-5 治理端 | 事件地圖、歷程、現地確認／已排除、過期標示 | AdminScreen |

和 AI_race 不同的地方：
- **不需要網路**：SegFormer 模型在編譯時下載、包進 App，用 ONNX Runtime 在手機上跑；地圖直接用 `config.json` 的路段線形畫，不載入網路地圖。
- **共享路況是展示模式**：事件只存在這支手機的記憶體（等同 AI_race 公開版），App 關掉就清空。之後接 `server.py` 才能兩支手機共用。
- **顏色**：沿用設計原則，不用綠色。人行道用白色點、疑似標線用白色斜線、掃描範圍用白色四角框。
- 路段、動線、走查時間、障礙類別都在 `app/src/main/assets/config.json`，格式與 AI_race 相同，試跑前依場地修改。

---

## 1. 專案結構

```
android-app/
├─ settings.gradle.kts
├─ build.gradle.kts                 外掛版本：AGP 9.5.1（內建 Kotlin）、Kotlin 2.4.21
├─ gradle.properties                含 android.overridePathCheck=true（路徑有中文）
├─ gradlew / gradlew.bat            Gradle 9.9.0 wrapper
├─ gradle/wrapper/
└─ app/
   ├─ build.gradle.kts              依賴套件＋自動下載模型的任務
   └─ src/
      ├─ main/
      │  ├─ AndroidManifest.xml     權限：相機、震動；移除網路權限；分享紀錄用的 FileProvider
      │  ├─ assets/
      │  │  └─ efficientdet_lite0.tflite   ← 模型檔（第一次編譯時自動下載）
      │  ├─ res/                    App 名稱、深色主題、App 圖示、xml/log_paths.xml
      │  └─ java/tw/hackathon/wuai/
      │     ├─ MainActivity.kt
      │     ├─ ScanViewModel.kt     串起偵測 → 判斷 → 畫面、震動、語音、紀錄
      │     ├─ detect/              【偵測】
      │     │  ├─ ObstacleDetector.kt          介面，之後換模型只改這一層
      │     │  └─ MediaPipeObstacleDetector.kt 用 LiteRT 跑 EfficientDet-Lite0
      │     ├─ camera/FrameAnalyzer.kt  CameraX 影像分析，只處理最新一幀
      │     ├─ assess/              【判斷】純 Kotlin，不依賴 Android
      │     │  ├─ Geometry.kt / CocoLabels.kt / TravelZone.kt / Viewport.kt
      │     │  ├─ ObstacleAssessor.kt  判斷單一幀：前方／旁邊／會移動 → 狀態
      │     │  ├─ StatusStabilizer.kt  防閃爍：最近 4 次有 3 次相同才更新
      │     │  └─ ScanStatus.kt     狀態文字、onStableChange 介面
      │     ├─ feedback/
      │     │  ├─ VibrationFeedback.kt  前方有障礙物時震兩下
      │     │  └─ SpeechFeedback.kt     語音播報，用手機內建的文字轉語音，不需要網路
      │     ├─ log/
      │     │  ├─ TestLog.kt        試用紀錄（純 Kotlin）：標記、場景、提醒秒數、CSV 格式
      │     │  └─ LogFile.kt        寫成 CSV 檔、透過分享選單傳出
      │     └─ ui/                  【畫面】Jetpack Compose
      │        ├─ CameraPermissionGate.kt / CameraPreview.kt / DetectionOverlay.kt
      │        ├─ ScanScreen.kt     狀態列、試用工具、回報詢問、螢幕常亮
      │        └─ theme/Theme.kt
      └─ test/java/tw/hackathon/wuai/
         ├─ assess/                 判斷模組的測試（24 個）
         └─ log/TestLogTest.kt      紀錄與語音規則的測試（8 個）
```

### 資料流

```
CameraX ImageAnalysis（640×480，只保留最新一幀）
  → FrameAnalyzer：把影像轉正（只在記憶體中）
  → ObstacleDetector.detect()：取得物件框（影像座標）
  → Viewport.fillCenter()：換算成螢幕座標
  → ObstacleAssessor.assess()：每個物件標成 FRONT／SIDE／MOVING，並得出單幀狀態
  → StatusStabilizer.offer()：最近 4 次有 3 次相同才算穩定
  → 穩定狀態改變時，通知所有 StatusListener.onStableChange(status)
       ├─ VibrationFeedback：前方有障礙物時震動
       ├─ SpeechFeedback：念出狀態
       ├─ TestLog：寫一列紀錄
       └─ 回報詢問（有開啟時）：顯示「要回報嗎？」
```

---

## 2. 判斷規則（`assess/`）

| 項目 | 規則 |
|---|---|
| 行進範圍 | 以螢幕畫面為準，下方置中的梯形：上緣在畫面高度 45% 處，上緣寬 32%；下緣貼齊畫面底部，寬 76% |
| 在前方 | 物件框的**底邊**（貼地的位置）碰到梯形。底邊高過梯形上緣（距離太遠）不算 |
| 顏色 | 前方＝紅色粗實線；旁邊＝黃色實線；行人、狗、貓＝藍色虛線（會移動，只當成擋住視線） |
| 狀態優先順序 | 前方障礙 ＞ 前方有行人擋住視線 ＞ 旁邊障礙 ＞ 未偵測到；同一類有好幾個時，取最靠近的 |
| 防閃爍 | 最近 4 次結果有 3 次相同，才更新狀態列、震動和語音 |

狀態文字：

- 「前方行進範圍有障礙物：機車」
- 「前方有行人擋住視線，路況無法確認」
- 「旁邊有機車，不在行進範圍內」
- 「未偵測到已知障礙物（不代表可以通過）」

辨識的類別（定義在 `CocoLabels.kt`）：
- 障礙物：機車、自行車、汽車、貨車、公車、椅子、長椅、盆栽、行李箱、桌子、沙發、背包、提袋、雨傘、滑板、消防栓、停車柱、標誌牌。
- 會移動的：行人、狗、貓。

> 限制：COCO 沒有「招牌」「紙箱」「雜物」這些類別，第一版認不出來。

---

### v2 新增的程式

```
app/src/main/
├─ assets/config.json                 路段（含 OSM 線形）、動線、走查時間、障礙類別、行動方式
├─ assets/segformer_b0_cityscapes_q8.onnx   ← 人行道分割模型（第一次編譯自動下載，約 4.4 MB）
└─ java/tw/hackathon/wuai/
   ├─ judge/        【通行判斷】純 Kotlin，移植自 AI_race
   │  ├─ Homography.kt     四點校正、影像 ↔ 地面公分
   │  ├─ Passability.kt    地面格網、找連續動線、瓶頸、三種結果
   │  ├─ SidewalkScan.kt   掃描範圍、整理分割結果、疑似標線、即時判斷、連續 3 次才詢問
   │  ├─ JudgeEngine.kt    合併 AI 掃描＋人工標註＋物件框；播放中防閃爍
   │  ├─ JudgeParams.kt    11 項參數與門檻
   │  ├─ Consent.kt        語音同意判斷、類別關鍵詞、標註步驟
   │  ├─ DemoScenes.kt     4 種示範畫面的幾何與預設標註
   │  └─ FrameFit.kt       影像 ↔ 螢幕座標
   ├─ road/RoadData.kt     【共享路況】事件、狀態順序、過期、路線檢查、替代路線
   ├─ segment/SidewalkSegmenter.kt   SegFormer（ONNX Runtime）
   └─ v2/
      ├─ V2ViewModel.kt    畫面狀態與流程
      ├─ Platform.kt       設定檔、相機取幀、照片、影片取幀、示範畫面繪製、語音
      └─ ui/               各畫面（Compose）
```

單元測試：`app/src/test/java/tw/hackathon/wuai/judge/`、`road/`。

## 3. 試用工具（給週四、週五實測用）

> v2 的「快速掃描」就是 v1 畫面，以下試用工具都在那裡。

畫面下方平常只有兩顆按鈕：**「標記・T1」**和**「試用工具」**。按「試用工具」後會再出現四顆：

| 按鈕 | 用途 |
|---|---|
| **標記・T○** | 測試者**一看清楚障礙物就按**。下一次狀態變成「前方有障礙物」時，App 會算出兩者相差幾秒，顯示在按鈕下方（例如「上次 1.8 秒」） |
| **下一個場景** | 場景編號從 T1 換成 T2…；之後每一列紀錄都會帶這個編號，對得上本周計劃的場景表 |
| **語音：全部／只念前方／關閉** | 點一下切換。有開 TalkBack 時預設「關閉」，避免同一句念兩次 |
| **回報詢問：開／關** | 預設關閉。打開後，每次前方出現障礙物會跳出大按鈕「回報」「不用」；12 秒沒回答就當作不用。**第一版只記在手機，不會送出** |
| **分享紀錄（筆數）** | 用手機的分享選單把 CSV 傳到 LINE、Email 或雲端硬碟 |

紀錄檔：
- 每次開啟 App 會新增一個檔案，例如 `wuai_log_20261112_093000.csv`。
- 位置：手機的 `Android/data/tw.hackathon.wuai/files/logs/`，用 USB 接電腦也能看到。
- 檔案用 UTF-8 加 BOM 存，Excel 直接開中文不會亂碼。
- 欄位：時間、經過秒數、場景、事件（開始／換場景／標記／狀態／回報／不回報）、狀態種類、物件、狀態文字、標記到提醒秒數。
- **只有文字，沒有影像。**

---

## 4. 用 Android Studio 安裝到手機

### 4-1 開啟專案

1. Android Studio → **File › Open** → 選 `android-app` 資料夾（裡面有 `settings.gradle.kts` 的那一層）。
2. 右下角會開始 **Gradle Sync**。第一次要下載 Gradle 9.9.0 和套件，大約 5～10 分鐘，需要網路。
3. 跳出「升級 Android Gradle Plugin」的提示時，選**不要升級**。專案目前用的 AGP 9.5.1 已經測試可以編譯。
4. 如果提示缺少 SDK 元件，點提示裡的連結安裝。

> 專案路徑裡有中文（`AI_內政部黑克松`）。AGP 預設會擋下這種路徑，所以 `gradle.properties` 加了 `android.overridePathCheck=true`。如果之後編譯出現路徑相關的奇怪錯誤，把整個資料夾搬到只有英文的路徑（例如 `C:\dev\wuai`）。

### 4-2 手機開啟「USB 偵錯」

1. 手機進入 **設定 › 關於手機**，連續點 **版本號碼** 7 次。部分品牌的版本號碼在「軟體資訊」裡。
2. 回到設定，打開 **開發人員選項**，開啟 **USB 偵錯**。
3. 用 USB 線接上電腦。手機跳出「允許 USB 偵錯？」時，勾選「一律允許」再按允許。
   - 也可以改用 Wi-Fi（Android 11 以上）：在開發人員選項開啟 **無線偵錯**，然後在 Android Studio 的裝置選單選「Pair Devices Using Wi-Fi」，用手機掃 QR Code。

### 4-3 安裝並執行

1. 在 Android Studio 上方的裝置選單選你的手機。
2. 按綠色 ▶ **Run 'app'**（或 Shift+F10）。
3. App 會自動在手機上開啟。按「允許使用相機」後，看到全螢幕畫面和白色虛線梯形，就成功了。
4. 第一次使用前，先到手機 **設定 › 文字轉語音輸出**，確認有中文（台灣）語音。如果沒有，App 上方會出現黃色提示。

### 4-4 跑單元測試

- 在 Android Studio 的 `app/src/test/java` 資料夾按右鍵，選 **Run 'All Tests'**。
- 或在 Android Studio 的 Terminal 執行：

```bash
./gradlew testDebugUnitTest
```

### 4-5 產生 APK 給其他手機

- 方法一：選 **Build › Build App Bundle(s) / APK(s) › Build APK(s)**，完成後點通知裡的 **locate**。
- 方法二：在 Terminal 執行 `./gradlew assembleDebug`，APK 會在 `app/build/outputs/apk/debug/app-debug.apk`。

把 APK 傳到其他手機就能安裝，但那支手機要先允許「安裝不明來源的應用程式」。APK 只包含 ARM 版本；要在電腦的模擬器上跑，請在 `app/build.gradle.kts` 的 `abiFilters` 加上 `"x86_64"`。

---

## 5. 實機測試流程

1. 把手機固定在輪椅扶手或前橫桿上，鏡頭朝前、略向下，確認白色梯形大致落在輪椅正前方的地面。
2. 梯形的位置和大小在 `assess/TravelZone.kt` 的 `DEFAULT` 調整，改完先跑單元測試。
3. 每換一個場景就按「下一個場景」；一看清楚障礙物就按「標記」。
4. 測完按「分享紀錄」把 CSV 傳出來，貼進 [`../試用紀錄表.csv`](../試用紀錄表.csv) 對照預期結果。

---

## 6. 隱私與用語

- 影像只在記憶體中處理，處理完立刻回收，**不寫檔、不上傳**。試用紀錄只記文字。
- `AndroidManifest.xml` 主動移除了 `INTERNET` 權限，這一版的 App 完全無法連網。
  - 分享 CSV 時，是由使用者自己選要交給哪個 App（例如 LINE）傳送。
  - 之後接回報 API 時，要拿掉移除網路權限的那一行。
- 語音由手機內建引擎合成，不需要網路。
- 介面用語：說「回報」不說「報案」；說「妨礙通行」不說「違法」；不說「安全」或「可以通過」。

---

## 7. 下一版要接的地方

- **回報 API**：`ScanViewModel.answerReport(true)` 目前只寫一列紀錄。之後在這裡呼叫網頁原型的 `server.py`，並移除 manifest 裡拿掉網路權限的那一行。
- **語音回答**：回報詢問改成也能用說的（「回報」或「不用」）。
- **看不清楚時的狀態**：鏡頭被遮住或支架歪掉時，目前沒有「無法確認」狀態。
- **自訓模型**：招牌、紙箱、雜物；或改用路面分割，搭配討論03／04 的俯視格網判斷。

---

## 8. 版本紀錄

| 版本 | 日期 | 內容 |
|---|---|---|
| v2.0.0 | 2026-11-10 | 涵蓋 AI_race 網頁原型全部功能：地面四點校正、SegFormer 人行道掃描、俯視格網通行判斷（有候選動線／通行空間不足／無法確認）、人工標註修正、影片跳轉、11 項參數、語音回答、手動回報 7 類、送出重試、路線提醒與替代路線、治理端。判斷邏輯為純 Kotlin，移植 AI_race 測試案例，共 65 個單元測試。新增 ONNX Runtime 1.31.1 |
| v1.0.0 | 2026-11-10 | 第一版：即時辨識、行進範圍梯形、防閃爍、震動、語音播報、試用紀錄（標記、場景、CSV 分享）、回報詢問（只記在手機）。工具版本：AGP 9.5.1、Gradle 9.9.0、Kotlin 2.4.21、CameraX 1.6.2、MediaPipe Tasks 1.2.2 |
