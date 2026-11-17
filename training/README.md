# 自訓偵測模型（台灣騎樓、人行道障礙物）

目標：讓 App 認得現有模型不認得的東西（招牌、紙箱、三角錐、垃圾桶、施工圍籬、攤販桌椅），
並對台灣常見的機車、自行車更準。類別見 [classes.yaml](classes.yaml)。
v2（11-17）多了「樓梯」偵測，以及新的**路面分割模型**（人行道／騎樓地面、車道、斑馬線、路緣，類別見 [seg_classes.yaml](seg_classes.yaml)）。

> 素材來源與授權：見 [CREDITS.md](CREDITS.md)。**企畫書最後要標註「Taiwan Wanderer 台灣亂流散步」與「Taiwan Walker」頻道**（作者同意使用的條件）。
>
> 隱私：影片、抽出的畫面、標註、訓練結果都**只放在這台電腦**（`videos/`、`data/`、`runs/` 已列入 .gitignore）。
> 影片會拍到人臉與車牌，不要上傳到雲端或 GitHub；報告用圖要先模糊化。

---

## 流程與進度

| 步驟 | 誰做 | 指令／工具 | 狀態 |
|---|---|---|---|
| 1. 拍影片、放進 `training/videos/` | 你 | `python download_videos.py` | ✅ 11-11：Taiwan Wanderer 馬公 2 支＋台北 2 支、Taiwan Walker 台北 1 支（約 3 小時 43 分，1080p，經作者同意，見 CREDITS.md）；自己拍的影片待補 |
| 2. 抽出畫面 | Claude | `python extract_frames.py` | ✅ 共 13,390 張 |
| 2b. 切 train／val／test（依時間） | Claude | `python select_subset.py --keep-every 1 --val 0.15 --test 0.15` | ✅ 9,364／2,014／2,012 張 |
| 3. 自動預先標註 | Claude | `python autolabel.py`（YOLO11x＋Grounding DINO） | ✅ 11-12，約 14.3 萬個框 |
| 3b. 弱類別標註機器複查 | Claude | `python verify_labels.py`（Qwen2.5-VL） | ✅ 11-12 v1：雜物、垃圾桶、圍籬、攤販桌椅 |
| 3c. 樓梯標註（兩道機器確認） | Claude | `python verify_labels.py run --set stairs`、`python stairs_labels.py` | ✅ 11-17 v2：樓梯 2,242 框（抽查約 8 成正確）；樓梯上下、路緣、斜坡試過但錯太多，沒有採用 |
| 3d. 路面分割自動標註 | Claude | `python seg_autolabel.py`（Mask2Former） | ✅ 11-17：13,390 張；導盲磚試過但幾乎都錯，沒有採用 |
| 4. 人工檢查修正標註 | 你和組員 | 標註工具（X-AnyLabeling） | ⬜ **草稿版 v0 跳過**；下一步先檢查 test 集 |
| 5. 訓練 | Claude | RTX 5090：`python train.py`、`python train_seg.py` | ✅ 11-17 v2：YOLO11n、YOLO11s（11 類，含樓梯）；路面分割 SegFormer-B0 |
| 6. 驗證、轉成手機格式 | Claude | `python export.py`、`python thresholds.py` | ✅ `export/wuai_yolo11n.onnx`、`wuai_yolo11s.onnx`（v2）＋每類門檻、`export/wuai_seg_b0_q8.onnx`（路面分割），結果見 **[TRAINING_REPORT.md](TRAINING_REPORT.md)** |
| 7. 放進 App | Claude（另一台） | Gradle `copyYoloModel` 自動複製 | ✅ 11-12：App 優先使用 `wuai_yolo11n.onnx`＋每類門檻；雜物、垃圾桶、圍籬只唸「障礙物」；Redmi Note 11S 5G 每次約 0.31 秒 |
| 7b. 樓梯、路面分割放進 App | 組員 | 見 TRAINING_REPORT.md §7、§8 | ⬜ v2 偵測模型 App 不用改程式（樓梯目前被忽略）；路面分割輸出改成 5 類，`SidewalkSegmenter` 要改對照 |

---

## 在另一台電腦（例如 RTX 5090）上訓練

**完整交接說明見 [HANDOFF_5090.md](HANDOFF_5090.md)**：在 5090 上用 Claude 開啟 repo，請它「照 `training/HANDOFF_5090.md` 開始訓練」。

### 取得資料

影片與畫面不在 GitHub 上（有人臉、車牌，檔案也太大）。在訓練用的電腦：

```bash
git clone https://github.com/Shun54188/moi-hackathon-2026.git
cd moi-hackathon-2026/training
pip install yt-dlp opencv-python numpy
python download_videos.py      # 重新下載 2 支授權影片（約 3 GB）
python extract_frames.py       # 抽出畫面，結果與原本相同（約 4552 張）
```

> RTX 5090 安裝 PyTorch 要用支援 CUDA 12.8 以上的版本，例如：
> `pip install torch torchvision --index-url https://download.pytorch.org/whl/cu128`

---

## 第 1 步：怎麼拍影片

| 項目 | 建議 |
|---|---|
| 高度與角度 | **跟 App 實際使用時一樣**：輪椅扶手高度（約 70～90 公分）或胸前高度（約 120 公分），鏡頭朝前、略向下 |
| 手機方向 | **直拿**（跟 App 一樣） |
| 移動方式 | 正常步行或推輪椅的速度，不要太快；遇到障礙物可以放慢、從不同距離經過 |
| 場景 | 騎樓、人行道、巷弄；有機車停放、招牌、紙箱、攤販、施工的路段越多越好 |
| 時段 | 白天、陰天、傍晚、晚上都要有；晴天強光與陰影也要有 |
| 長度 | 合計 **30 分鐘以上**；分成多支短片（每支 1～5 分鐘）比一支長片好 |
| 格式 | 手機原本的 MP4／MOV 即可，1080p 就夠，不用 4K |
| 注意 | 拍攝時注意安全，不要擋住行人與車輛；不要特寫路人臉部 |

影片放進：`AI_內政部黑克松/training/videos/`（可以再分子資料夾，例如 `videos/1112校園/`）。

---

## 第 2 步：抽出畫面

在 `training` 資料夾執行：

```bash
python extract_frames.py
```

- 每 1 秒取一張，跳過模糊與幾乎沒變化的畫面，最長邊縮到 1280。
- 結果在 `data/frames/<影片名稱>/`，`data/frames/summary.csv` 記錄每支影片抽了幾張、跳過幾張。
- 可調整：`--every 0.5`（更密）、`--blur 40`（夜間影片放寬模糊門檻）、`--dup 1`（放寬重複判斷）。
- 支援含中文的路徑與檔名。

目標：**1000～3000 張**。30 分鐘影片每秒一張約 1800 張，扣掉模糊與重複後通常剛好。
