"""
訓練步驟 E：用 Ultralytics YOLO11 訓練障礙物偵測模型。

用法（在 training 資料夾執行）：
  python train.py                          # YOLO11n、640、100 epochs
  python train.py --model yolo11s.pt       # YOLO11s（比較用）
  python train.py --epochs 60 --name v0    # 自訂
  python train.py --resume runs/detect/wuai_yolo11n/weights/last.pt   # 中斷後接著訓練

結果在 runs/detect/<name>/（不 commit）。最佳權重：weights/best.pt。
授權：Ultralytics 是 AGPL-3.0，黑客松展示可用；若要商用需改用其他工具。
"""

from __future__ import annotations

import argparse
import sys
from pathlib import Path

import yaml

HERE = Path(__file__).resolve().parent


def check_dataset(data: Path) -> None:
    cfg = yaml.safe_load(data.read_text(encoding="utf-8"))
    classes = yaml.safe_load((HERE / "classes.yaml").read_text(encoding="utf-8"))
    want = {int(k): v for k, v in classes["names"].items()}
    got = {int(k): v for k, v in cfg["names"].items()}
    if want != got:
        raise SystemExit(f"dataset.yaml 的類別順序與 classes.yaml 不一致：\n{got}\n{want}")
    root = Path(cfg["path"])
    for split in ("train", "val"):
        src = root / cfg[split]
        if src.suffix == ".txt":  # 圖片清單（例如 oversample.py 的過採樣清單）
            lines = [l for l in src.read_text(encoding="utf-8").splitlines() if l.strip()]
            print(f"{split}: 清單 {len(lines)} 筆（不重複 {len(set(lines))} 張）", flush=True)
            continue
        imgs = list(src.glob("*.jpg"))
        labels = list((root / cfg[split].replace("images", "labels")).glob("*.txt"))
        print(f"{split}: 圖片 {len(imgs)} 張、標註檔 {len(labels)} 個", flush=True)
        if len(labels) < len(imgs):
            print(f"  注意：有 {len(imgs) - len(labels)} 張還沒標註（會被當成沒有物體）", flush=True)


def main() -> int:
    p = argparse.ArgumentParser(description="訓練 YOLO11 障礙物偵測模型")
    p.add_argument("--data", default=str(HERE / "data" / "dataset" / "dataset.yaml"))
    p.add_argument("--model", default="yolo11n.pt", help="yolo11n.pt（手機速度優先）或 yolo11s.pt")
    p.add_argument("--epochs", type=int, default=100)
    p.add_argument("--patience", type=int, default=20)
    p.add_argument("--imgsz", type=int, default=640)
    p.add_argument("--batch", type=int, default=64, help="5090（32 GB）：11n 用 64～128，11s 用 32～64")
    p.add_argument("--workers", type=int, default=8, help="Windows 出問題改 4 或 0")
    p.add_argument("--cache", default="ram", help="ram（128 GB 記憶體夠用）、disk 或 none")
    p.add_argument("--name", default="", help="輸出資料夾名稱（預設 wuai_<模型名>）")
    p.add_argument("--resume", default="", help="接著訓練：給 last.pt 路徑")
    p.add_argument("--fraction", type=float, default=1.0, help="只用部分 train 資料（測速用）")
    # 收尾微調用（從已訓練的 best.pt 出發，用低學習率、關掉 mosaic 再訓練一段）
    p.add_argument("--lr0", type=float, default=None, help="初始學習率（預設用 Ultralytics 的 0.01）")
    p.add_argument("--warmup-epochs", type=float, default=None)
    p.add_argument("--mosaic", type=float, default=None, help="mosaic 機率（0 表示關掉）")
    p.add_argument("--cos-lr", action="store_true", help="餘弦學習率")
    p.add_argument("--optimizer", default="auto",
                   help="auto（迭代少於 1 萬次時會改用 AdamW 並忽略 --lr0）、SGD、AdamW；微調請指定 SGD")
    p.add_argument("--time", type=float, default=0.0,
                   help="最多訓練幾小時（Ultralytics 會依每個 epoch 的實際時間調整 epoch 數；0 表示不限）")
    a = p.parse_args()

    from ultralytics import YOLO

    if a.resume:
        YOLO(a.resume).train(resume=True)
        return 0

    data = Path(a.data)
    if not data.exists():
        print(f"找不到 {data}。請先執行 python select_subset.py")
        return 1
    check_dataset(data)
    name = a.name or f"wuai_{Path(a.model).stem}"
    if Path(a.model).resolve().parent.is_relative_to(HERE / "runs"):
        # 從自己訓練的權重繼續（微調）：輸出資料夾名稱不能和來源相同，否則會覆蓋來源
        src_run = Path(a.model).resolve().parents[1].name
        if name == f"wuai_{Path(a.model).stem}" or name == src_run:
            raise SystemExit("從 runs/ 裡的權重微調時，請用 --name 指定新的輸出資料夾名稱")
    model = YOLO(a.model)
    model.train(
        data=str(data),
        epochs=a.epochs,
        patience=a.patience,
        imgsz=a.imgsz,
        batch=a.batch,
        workers=a.workers,
        cache=False if a.cache == "none" else a.cache,
        device=0,
        project=str(HERE / "runs" / "detect"),
        name=name,
        exist_ok=True,
        fraction=a.fraction,
        **({"time": a.time} if a.time > 0 else {}),
        **({"lr0": a.lr0} if a.lr0 is not None else {}),
        **({"warmup_epochs": a.warmup_epochs} if a.warmup_epochs is not None else {}),
        **({"mosaic": a.mosaic} if a.mosaic is not None else {}),
        **({"cos_lr": True} if a.cos_lr else {}),
        optimizer=a.optimizer,
        # 街景是正立的：不做上下翻轉；左右翻轉可以（台灣騎樓兩側都有）
        flipud=0.0,
        fliplr=0.5,
        plots=True,
    )
    print(f"\n完成。最佳權重：{HERE / 'runs' / 'detect' / name / 'weights' / 'best.pt'}")
    print("下一步：python export.py")
    return 0


if __name__ == "__main__":
    sys.exit(main())
