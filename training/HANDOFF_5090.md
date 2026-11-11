# 交接說明：在 RTX 5090 電腦訓練障礙物偵測模型

> 給 5090 電腦上的 Claude（以及使用者）。從另一台電腦的 Claude 交接，2026-11-11。
> 使用方式：在 5090 上 clone 這個 repo，用 Claude 開啟 repo 資料夾，對它說「照 `training/HANDOFF_5090.md` 開始訓練」。

---

## 1. 背景（先讀這段）

- 專案「**無礙智瞳**」（2026 內政部黑客松）：Android App 用手機鏡頭即時提醒**視障者與輪椅使用者**前方騎樓、人行道的障礙物。
- App 目前用 Google 的 EfficientDet-Lite2（COCO 80 類），**認不出招牌、紙箱、三角錐、垃圾桶、施工圍籬、攤販桌椅**，對台灣騎樓成排的機車也不夠準。
- 這次任務：用台灣街景訓練**自己的偵測模型**，匯出成 **ONNX**，交回另一台電腦接進 App。App 已內建 ONNX Runtime（人行道分割就是用它），所以 ONNX 是最省事的格式。
- 相關文件：[README.md](README.md)（流程）、[classes.yaml](classes.yaml)（類別）、[CREDITS.md](CREDITS.md)（授權）、`../android-app/README.md`（App 架構）、`../討論07_視障導引與上路計劃.md` §9（訓練計劃）。

---

## 2. 一定要遵守的規則

| 規則 | 說明 |
|---|---|
| **授權標註** | 訓練影片來自 YouTube 頻道「**Taiwan Wanderer 台灣亂流散步**」，經作者同意使用，條件是**企畫書最後要標註頻道**（文字見 CREDITS.md）。任何報告、簡報用到這些畫面或模型成果，都要保留這個標註 |
| **資料不上傳** | 影片、抽出的畫面、標註、訓練過程檔案（`videos/`、`data/`、`runs/`、`.venv/`、`*.pt`）**不能 commit、不能上傳雲端**——裡面有路人臉與車牌。已列入 `.gitignore`，commit 前用 `git status` 確認 |
| **可以 commit 的** | 程式、設定、說明文件、**匯出的 ONNX 模型與報告**（模型不含照片；單檔要小於 100 MB） |
| **人工檢查不能省** | 自動標註一定會漏、會錯。自動標註完要**停下來請使用者檢查修正**，不要直接拿去訓練正式版 |
| **用語** | 報告與註解遵守專案用語：說「回報」不說「報案」、說「妨礙通行」不說「違法」、不說「安全」或「可以通過」 |
| **授權注意** | Ultralytics（YOLO）是 AGPL-3.0，黑客松展示可用；若之後要商用，需改用其他工具。在報告中註明 |

---

## 3. 環境（Windows＋RTX 5090）

1. Python 3.10～3.12，在 `training/` 建虛擬環境：
   ```bash
   python -m venv .venv
   ```
   ```bash
   .venv\Scripts\activate
   ```
2. **PyTorch 要用支援 CUDA 12.8 以上的版本**（RTX 5090 是 Blackwell 架構 sm_120，舊版 PyTorch 會報「no kernel image」）：
   ```bash
   pip install torch torchvision --index-url https://download.pytorch.org/whl/cu128
   ```
   確認：`python -c "import torch; print(torch.__version__, torch.cuda.is_available(), torch.cuda.get_device_name(0))"` 要印出 True 與 RTX 5090。
3. 其他套件：`ultralytics`、`transformers`（Grounding DINO 自動標註）、`opencv-python`、`numpy`、`pyyaml`、`tqdm`、`onnx`、`onnxruntime`、`onnxslim`、`yt-dlp`。
4. Windows 注意：訓練與資料載入的程式都要有 `if __name__ == "__main__":`；`workers` 先用 4，出問題改 0。

---

## 4. 工作步驟

### 步驟 A：取得資料（已有程式）
```bash
python download_videos.py
```
```bash
python extract_frames.py
```
預期：2 支影片約 3 GB，抽出約 **4552 張**（另一台實測：2241＋2311 張）。

### 步驟 B：挑選要標註的畫面
- 4552 張太多，人工檢查不完。**每支影片每 3 張取 1 張，約 1500 張**，放到 `data/dataset/images/`。
- **驗證集依時間切，不要隨機切**：每支影片時間軸最後 20% 的畫面當 val，其餘當 train。相鄰畫面幾乎一樣，隨機切會讓驗證分數虛高。
- 寫成 `select_subset.py`，可重複執行。

### 步驟 C：自動預先標註
- 用 **Grounding DINO**（Hugging Face transformers，例如 `IDEA-Research/grounding-dino-base`），文字提示用 `classes.yaml` 的 `prompts`。
  - 提示詞要小寫、用「 . 」分隔。把偵測到的片語對回類別 id（`prompts` 裡每類的片語）。
  - 門檻先用 box 0.35、text 0.25，每類做 NMS；太小的框（面積小於畫面 0.1%）丟掉。
- 輸出 **YOLO 格式**：`data/dataset/labels/<同檔名>.txt`，每行 `class cx cy w h`（0～1）。
- 抽 20 張把框畫在圖上給使用者看，確認提示詞與門檻大致合理再全部跑。
- 寫成 `autolabel.py`。

### 步驟 D：人工檢查修正（**使用者做，Claude 協助架設**）
- 幫使用者裝好可以讀寫 YOLO 格式的標註工具（例如 **X-AnyLabeling** 或 **Label Studio**），匯入 `data/dataset/images` 與 `labels`，說明操作。
- 標註原則（也寫在 classes.yaml）：框整個物體、**包含貼地的部分**（App 用框的底邊判斷遠近）；遮住一半以上或太小看不清楚的不框；成排機車一台一個框。
- 時間不夠時：至少把 **val 集全部檢查完**，train 集抽查。在報告寫清楚檢查了多少。
- **這一步要等使用者說「檢查完了」才往下。**

### 步驟 E：訓練
- 基礎模型 **YOLO11n**（手機速度優先）；時間夠再訓練 YOLO11s 比較。
- 建議：`imgsz=640`、`epochs=100`、`patience=20`、`batch` 依顯示卡記憶體調整（5090 可以用大一點）、`device=0`。
- 資料集設定 `data/dataset/dataset.yaml`，類別順序**必須與 `classes.yaml` 的 `names` 完全一致**（0 機車 … 9 攤販桌椅）。
- 訓練結果放在 `runs/`（不 commit）。

### 步驟 F：匯出給 App（**格式要照這個，App 端才接得上**）
| 項目 | 規格 |
|---|---|
| 格式 | ONNX，opset 17，`simplify=True` |
| 輸入 | `images`，float32，形狀 **[1, 3, 640, 640]**，RGB，數值 0～1，letterbox（等比縮放＋灰邊 114） |
| 輸出 | Ultralytics 原生輸出 **[1, 4+10, 8400]**（cx, cy, w, h 為 640 座標＋10 類分數），**不要內建 NMS**（App 端自己做） |
| 檔名 | `training/export/wuai_yolo11n.onnx`（YOLO11s 則為 `wuai_yolo11s.onnx`） |
| 類別對照 | `training/export/wuai_yolo_labels.json`：`["motorcycle","bicycle","car","person","sign","goods","cone","trash_bin","barrier","stall"]`，順序同 classes.yaml |
| 驗證 | 匯出後用 onnxruntime 在 CPU 上跑 5 張 val 圖，確認框的位置與 PyTorch 版一致；記錄 CPU 單張推論時間 |

### 步驟 G：報告與交回
1. 寫 `training/TRAINING_REPORT.md`：
   - 資料：用了幾張、train／val 各幾張、人工檢查了多少
   - 每類的 **mAP50、precision、recall**，以及哪幾類最弱、可能原因
   - 模型大小、5090 訓練時間、CPU 推論時間
   - 已知問題（例如視角是眼睛高度、與 App 胸前／輪椅高度不同）
   - 授權標註文字（照 CREDITS.md）與 Ultralytics AGPL 說明
2. `git add training/export training/TRAINING_REPORT.md` 加上新寫的程式（`select_subset.py`、`autolabel.py`、`train.py`、`export.py` 等），**再用 `git status` 確認沒有任何圖片、影片、`.pt`**，然後 commit、push。
3. 告訴使用者：「模型已推上 GitHub，請在另一台電腦拉下來接進 App」。

---

## 5. 驗收標準（第一版）

| 項目 | 目標 |
|---|---|
| 機車、行人、汽車 mAP50 | ≥ 0.6 |
| 招牌、雜物、三角錐等新類別 mAP50 | ≥ 0.3（第一版資料少，能認出來就有價值） |
| ONNX 模型大小 | YOLO11n 約 10 MB |
| CPU 推論 | 電腦 CPU 單張 < 100 ms（手機會再慢 2～4 倍） |

達不到也沒關係，把數字和原因寫進報告；下一版會補使用者自己用手機（胸前／輪椅高度、直拿）拍的影片。

---

## 6. 交回之後（另一台電腦會做的事，供參考）

另一台電腦的 Claude 會：拉下 `wuai_yolo11n.onnx` → 放進 `android-app/app/src/main/assets/` → 寫 ONNX 版 YOLO 偵測器（letterbox、解碼 [1,14,8400]、NMS、類別對中文）→ 有這個模型就自動取代 EfficientDet → 編譯、裝到 Redmi Note 11S 5G 實測。
