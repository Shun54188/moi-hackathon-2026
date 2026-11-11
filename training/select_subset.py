"""
訓練步驟 B：從抽出的畫面挑出要標註、訓練的子集，並依時間切出 train／val。

做的事：
  - 每支影片的畫面依時間排序，每 N 張取 1 張（預設 3，相鄰畫面幾乎一樣，取太密沒有幫助）
  - 每支影片時間軸「最後 20%」的畫面當 val，其餘當 train（不隨機切，避免驗證分數虛高）
  - 放到 data/dataset/images/{train,val}/（用硬連結，不多占空間；不支援時改複製）
  - 產生 data/dataset/dataset.yaml（類別順序取自 classes.yaml）與 subset_summary.csv

可重複執行：已存在的圖片會跳過；不會刪除或覆蓋 labels/ 裡已有的標註。

用法（在 training 資料夾執行）：
  python select_subset.py                 # 每 3 張取 1 張
  python select_subset.py --keep-every 1  # 全部都用（資料量大、要整晚訓練時）
  python select_subset.py --val 0.2       # val 比例（預設 0.2）

隱私：畫面有人臉、車牌，data/ 已列入 .gitignore，不要上傳。
"""

from __future__ import annotations

import argparse
import csv
import os
import re
import shutil
import sys
from pathlib import Path

import yaml

HERE = Path(__file__).resolve().parent
TIME_RE = re.compile(r"_(\d+(?:\.\d+)?)s$")


def frame_time(p: Path) -> float:
    m = TIME_RE.search(p.stem)
    return float(m.group(1)) if m else 0.0


def link_or_copy(src: Path, dst: Path) -> None:
    if dst.exists():
        return
    dst.parent.mkdir(parents=True, exist_ok=True)
    try:
        os.link(src, dst)
    except OSError:
        shutil.copyfile(src, dst)


def write_dataset_yaml(ds: Path) -> Path:
    classes = yaml.safe_load((HERE / "classes.yaml").read_text(encoding="utf-8"))
    names = {int(k): v for k, v in classes["names"].items()}
    cfg = {
        "path": str(ds.resolve()).replace("\\", "/"),
        "train": "images/train",
        "val": "images/val",
        "names": names,
    }
    if (ds / "images" / "test").exists():
        cfg = {**{k: cfg[k] for k in ("path", "train", "val")}, "test": "images/test", "names": names}
    out = ds / "dataset.yaml"
    out.write_text(yaml.safe_dump(cfg, allow_unicode=True, sort_keys=False), encoding="utf-8")
    return out


def main() -> int:
    p = argparse.ArgumentParser(description="挑選要標註與訓練的畫面，依時間切 train／val")
    p.add_argument("--frames", default=str(HERE / "data" / "frames"), help="抽出的畫面（預設 data/frames）")
    p.add_argument("--out", default=str(HERE / "data" / "dataset"), help="資料集資料夾（預設 data/dataset）")
    p.add_argument("--keep-every", type=int, default=3, help="每支影片每幾張取 1 張（預設 3）")
    p.add_argument("--val", type=float, default=0.2, help="每支影片多少比例當 val（預設 0.2）")
    p.add_argument("--test", type=float, default=0.0, help="每支影片最後多少比例當 test（預設 0，不切 test）")
    a = p.parse_args()

    frames = Path(a.frames)
    videos = sorted(d for d in frames.iterdir() if d.is_dir()) if frames.exists() else []
    if not videos:
        print(f"找不到畫面。請先執行 python extract_frames.py（輸出在 {frames}）")
        return 1

    ds = Path(a.out)
    rows = []
    for vd in videos:
        imgs = sorted(vd.glob("*.jpg"), key=frame_time)
        picked = imgs[:: max(1, a.keep_every)]
        if not picked:
            continue
        # 依時間切：train → val → test（test 在最後，完全不參與訓練與挑模型）
        t0, t1 = frame_time(imgs[0]), frame_time(imgs[-1])
        cut_val = t0 + (t1 - t0) * (1 - a.val - a.test)
        cut_test = t0 + (t1 - t0) * (1 - a.test)
        n = {"train": 0, "val": 0, "test": 0}
        for img in picked:
            t = frame_time(img)
            split = "test" if a.test and t >= cut_test else "val" if t >= cut_val else "train"
            link_or_copy(img, ds / "images" / split / img.name)
            (ds / "labels" / split).mkdir(parents=True, exist_ok=True)
            n[split] += 1
        rows.append({"video": vd.name, "frames": len(imgs), "picked": len(picked), **n})
        print(f"{vd.name}: {len(imgs)} 張 → 取 {len(picked)} 張（train {n['train']}、val {n['val']}、test {n['test']}）", flush=True)

    ds.mkdir(parents=True, exist_ok=True)
    with open(ds / "subset_summary.csv", "w", newline="", encoding="utf-8-sig") as f:
        w = csv.DictWriter(f, fieldnames=list(rows[0].keys()))
        w.writeheader()
        w.writerows(rows)
    y = write_dataset_yaml(ds)
    tr, va, te = (sum(r[k] for r in rows) for k in ("train", "val", "test"))
    print(f"\n完成：{len(rows)} 支影片，train {tr} 張、val {va} 張、test {te} 張")
    print(f"資料集設定：{y}")
    print("下一步：python autolabel.py（自動預先標註）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
