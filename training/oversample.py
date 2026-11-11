"""
稀有類別過採樣（repeat factor sampling，LVIS 論文 Gupta et al. 2019 的做法）。

第一版自動標註裡，圍籬、雜物、垃圾桶、攤販桌椅等類別只出現在 6～15% 的訓練圖中，
遠少於行人（84%），模型學得不夠。做法：
  - 每類的重複係數 r_c = max(1, sqrt(t / f_c))，f_c = 含該類的訓練圖比例，t 預設 0.5
  - 每張圖重複 round(max r_c)（圖中所有類別取最大）次
  - 輸出 data/dataset/train_oversampled.txt（圖片路徑清單，重複的就列多次）與 dataset_oversampled.yaml
  - 只動 train；val、test 不變（評估才公平）

用法（在 training 資料夾執行）：
  python oversample.py
  python oversample.py --t 0.3
  python train.py --data data/dataset/dataset_oversampled.yaml ...
"""

from __future__ import annotations

import argparse
import math
import sys
from collections import Counter
from pathlib import Path

import yaml

HERE = Path(__file__).resolve().parent


def main() -> int:
    p = argparse.ArgumentParser(description="稀有類別過採樣")
    p.add_argument("--data", default=str(HERE / "data" / "dataset" / "dataset.yaml"))
    p.add_argument("--t", type=float, default=0.5, help="門檻：出現比例低於 t 的類別會被重複（預設 0.5）")
    a = p.parse_args()

    data = Path(a.data)
    cfg = yaml.safe_load(data.read_text(encoding="utf-8"))
    root = Path(cfg["path"])
    imgs = sorted((root / cfg["train"]).glob("*.jpg"))
    lbl_dir = root / cfg["train"].replace("images", "labels")
    classes_of = {}
    for img in imgs:
        lf = lbl_dir / (img.stem + ".txt")
        cls = set()
        if lf.exists():
            for line in lf.read_text(encoding="utf-8").splitlines():
                if line.strip():
                    cls.add(int(line.split()[0]))
        classes_of[img] = cls
    n = len(imgs)
    freq = Counter(c for cs in classes_of.values() for c in cs)
    r = {c: max(1.0, math.sqrt(a.t / (k / n))) for c, k in freq.items()}

    names = cfg["names"]
    print("類別        出現比例  重複係數")
    for c in sorted(r):
        print(f"{names[c]:10s}  {freq[c] / n:7.1%}  {r[c]:.2f}")

    lines, extra = [], Counter()
    for img, cs in classes_of.items():
        rep = max(1, round(max((r[c] for c in cs), default=1.0)))
        lines += [img.as_posix()] * rep
        extra[rep] += 1
    out_list = root / "train_oversampled.txt"
    out_list.write_text("\n".join(lines) + "\n", encoding="utf-8")
    new_cfg = {**cfg, "train": out_list.as_posix()}
    out_yaml = root / "dataset_oversampled.yaml"
    out_yaml.write_text(yaml.safe_dump(new_cfg, allow_unicode=True, sort_keys=False), encoding="utf-8")
    print(f"\n原本 {n} 張 → 過採樣後 {len(lines)} 張（" + "、".join(f"重複 {k} 次 {v} 張" for k, v in sorted(extra.items())) + "）")
    print(f"設定檔：{out_yaml}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
