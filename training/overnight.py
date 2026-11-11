"""
整晚無人看管的流程：自動標註 → 訓練 YOLO11n → 訓練 YOLO11s → 匯出 ONNX → test 集評估。

- 執行期間要求 Windows 不要進入睡眠（SetThreadExecutionState，程式結束就自動解除，不改系統設定）
- 每個階段的開始、結束時間與結果寫進 runs/overnight_log.json（報告用）
- 某個階段失敗會記錄下來並繼續後面能做的（例如 11s 失敗仍會匯出 11n）

用法（在 training 資料夾執行，前提：已跑完 extract_frames.py 與 select_subset.py）：
  python overnight.py
  python overnight.py --epochs-n 150 --epochs-s 150 --skip-autolabel
"""

from __future__ import annotations

import argparse
import ctypes
import json
import subprocess
import sys
import time
from datetime import datetime
from pathlib import Path

HERE = Path(__file__).resolve().parent
PY = sys.executable
LOG = HERE / "runs" / "overnight_log.json"


def keep_awake(on: bool) -> None:
    if sys.platform != "win32":
        return
    ES_CONTINUOUS, ES_SYSTEM_REQUIRED = 0x80000000, 0x00000001
    ctypes.windll.kernel32.SetThreadExecutionState(ES_CONTINUOUS | (ES_SYSTEM_REQUIRED if on else 0))


def save(log: dict) -> None:
    LOG.parent.mkdir(parents=True, exist_ok=True)
    LOG.write_text(json.dumps(log, ensure_ascii=False, indent=2), encoding="utf-8")


def stage(log: dict, name: str, cmd: list[str]) -> bool:
    t0 = time.time()
    print(f"\n===== {name} 開始 {datetime.now():%H:%M:%S} =====\n{' '.join(cmd)}", flush=True)
    rc = subprocess.call(cmd, cwd=HERE)
    log["stages"].append({"name": name, "start": datetime.fromtimestamp(t0).isoformat(timespec="seconds"),
                          "minutes": round((time.time() - t0) / 60, 1), "returncode": rc})
    save(log)
    print(f"===== {name} 結束（{(time.time() - t0) / 60:.1f} 分鐘，rc={rc}）=====", flush=True)
    return rc == 0


def evaluate(log: dict, tag: str, run: str = "", data: Path = HERE / "data" / "dataset" / "dataset.yaml") -> None:
    """在 val 與 test 集評估，存每類 mAP50、precision、recall 到 export/wuai_<tag>_metrics.json。"""
    run = run or f"wuai_{tag}"
    code = f"""
import json, sys
from ultralytics import YOLO
m = YOLO(r'{HERE / "runs" / "detect" / run / "weights" / "best.pt"}')
out = {{}}
for split in ('val', 'test'):
    r = m.val(data=r'{data}', split=split, imgsz=640, batch=32,
              device=0, plots=True, project=r'{HERE / "runs" / "eval"}', name='{tag}_' + split, exist_ok=True, verbose=False)
    per = {{}}
    for i, c in enumerate(r.box.ap_class_index):
        p, rc, ap50, ap = r.box.class_result(i)
        per[m.names[int(c)]] = dict(precision=round(float(p), 3), recall=round(float(rc), 3),
                                    mAP50=round(float(ap50), 3), mAP50_95=round(float(ap), 3))
    out[split] = dict(mAP50=round(float(r.box.map50), 3), mAP50_95=round(float(r.box.map), 3),
                      precision=round(float(r.box.mp), 3), recall=round(float(r.box.mr), 3), per_class=per)
open(r'{HERE / "export" / f"wuai_{tag}_metrics.json"}', 'w', encoding='utf-8').write(json.dumps(out, ensure_ascii=False, indent=2))
print(json.dumps(out, ensure_ascii=False, indent=2))
"""
    stage(log, f"評估 {tag}", [PY, "-c", code])


def main() -> int:
    p = argparse.ArgumentParser(description="整晚訓練流程")
    p.add_argument("--epochs-n", type=int, default=150)
    p.add_argument("--epochs-s", type=int, default=150)
    p.add_argument("--patience", type=int, default=30)
    p.add_argument("--batch-n", type=int, default=64)
    p.add_argument("--batch-s", type=int, default=48)
    p.add_argument("--time-n", type=float, default=2.5, help="YOLO11n 最多訓練幾小時")
    p.add_argument("--time-s", type=float, default=3.5, help="YOLO11s 最多訓練幾小時")
    p.add_argument("--skip-autolabel", action="store_true")
    p.add_argument("--skip-s", action="store_true", help="不訓練 YOLO11s")
    p.add_argument("--skip-train", action="store_true", help="不做主訓練（只做 --finetune）")
    p.add_argument("--finetune", action="store_true",
                   help="主訓練後再做收尾微調：過採樣稀有類別、SGD lr0 0.002、關 mosaic、餘弦學習率")
    p.add_argument("--ft-epochs", type=int, default=40)
    a = p.parse_args()

    keep_awake(True)
    (HERE / "export").mkdir(exist_ok=True)
    log = {"started": datetime.now().isoformat(timespec="seconds"), "args": vars(a), "stages": []}
    save(log)
    try:
        if not a.skip_autolabel:
            stage(log, "自動標註", [PY, "autolabel.py"])
        common = ["--patience", str(a.patience)]
        if not a.skip_train:
            if stage(log, "訓練 YOLO11n", [PY, "train.py", "--model", "yolo11n.pt", "--epochs", str(a.epochs_n),
                                           "--batch", str(a.batch_n), "--time", str(a.time_n), *common]):
                stage(log, "匯出 YOLO11n", [PY, "export.py", "--weights", "runs/detect/wuai_yolo11n/weights/best.pt"])
                evaluate(log, "yolo11n")
            if not a.skip_s and stage(log, "訓練 YOLO11s", [PY, "train.py", "--model", "yolo11s.pt",
                                                             "--epochs", str(a.epochs_s), "--batch", str(a.batch_s),
                                                             "--time", str(a.time_s), *common]):
                stage(log, "匯出 YOLO11s", [PY, "export.py", "--weights", "runs/detect/wuai_yolo11s/weights/best.pt"])
                evaluate(log, "yolo11s")
        if a.finetune:
            stage(log, "過採樣稀有類別", [PY, "oversample.py"])
            for size, batch in (("n", a.batch_n), ("s", a.batch_s)):
                src = HERE / "runs" / "detect" / f"wuai_yolo11{size}" / "weights" / "best.pt"
                if not src.exists():
                    continue
                run = f"wuai_yolo11{size}_ft"
                if stage(log, f"微調 YOLO11{size}", [
                        PY, "train.py", "--model", str(src), "--name", run,
                        "--data", str(HERE / "data" / "dataset" / "dataset_oversampled.yaml"),
                        "--epochs", str(a.ft_epochs), "--patience", "15", "--batch", str(batch),
                        "--optimizer", "SGD", "--lr0", "0.002", "--warmup-epochs", "0", "--mosaic", "0", "--cos-lr"]):
                    evaluate(log, f"yolo11{size}_ft", run)
    finally:
        log["finished"] = datetime.now().isoformat(timespec="seconds")
        save(log)
        keep_awake(False)
    print(f"\n全部完成。紀錄：{LOG}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
