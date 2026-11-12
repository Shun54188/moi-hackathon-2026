"""
每個類別各自的分數門檻：在 val 集找 F1 最高的門檻，再到 test 集看用這組門檻的 precision／recall。

為什麼：App 原本所有類別都用同一個門檻（0.25）。但各類別的分數分布不同，
行人、機車的分數普遍高，雜物、圍籬普遍低。每類各自選門檻，可以讓常見類別少漏報、弱類別少誤報。

輸出 export/<模型>_thresholds.json（App 讀這個檔；wuai_yolo_labels.json 格式不變）：
  {"model": ..., "default": 0.25, "thresholds": {"motorcycle": 0.31, ...}, "val": {...}, "test": {...}}

做法：
  - 用 Ultralytics val（conf 0.001、NMS IoU 0.7，與 App 相同）取得每類的 F1／P／R 對門檻曲線
  - 曲線先做移動平均（避免選到單點雜訊），在 0.15～0.70 之間取 F1 最高的門檻
  - 門檻只用 val 選；test 只用來回報（才公平）

用法（在 training 資料夾執行）：
  python thresholds.py --weights runs/detect/wuai_yolo11n/weights/best.pt
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

import numpy as np

HERE = Path(__file__).resolve().parent
LO, HI = 0.15, 0.70


def smooth(y: np.ndarray, k: int = 31) -> np.ndarray:
    pad = np.pad(y, k // 2, mode="edge")
    return np.convolve(pad, np.ones(k) / k, mode="valid")


def curves(model, data: str, split: str, name: str):
    r = model.val(data=data, split=split, imgsz=640, batch=32, device=0, plots=False, verbose=False,
                  project=str(HERE / "runs" / "eval"), name=name, exist_ok=True)
    b = r.box
    idx = {int(c): i for i, c in enumerate(b.ap_class_index)}
    return np.asarray(b.px), np.asarray(b.f1_curve), np.asarray(b.p_curve), np.asarray(b.r_curve), idx


def main() -> int:
    p = argparse.ArgumentParser(description="每類別分數門檻")
    p.add_argument("--weights", required=True)
    p.add_argument("--data", default=str(HERE / "data" / "dataset" / "dataset.yaml"))
    p.add_argument("--name", default="", help="輸出檔名前綴（預設依模型大小 wuai_yolo11n / wuai_yolo11s）")
    p.add_argument("--default", type=float, default=0.25, help="比較用的單一門檻")
    a = p.parse_args()

    from ultralytics import YOLO

    model = YOLO(a.weights)
    name = a.name or ("wuai_yolo11s" if "11s" in a.weights else "wuai_yolo11n")
    px, f1v, pv, rv, iv = curves(model, a.data, "val", f"{name}_thr_val")
    _, f1t, pt, rt, it = curves(model, a.data, "test", f"{name}_thr_test")
    band = (px >= LO) & (px <= HI)
    d = int(np.abs(px - a.default).argmin())

    out = {"model": name, "default": a.default, "thresholds": {}, "val": {}, "test": {},
           "method": f"val 集 F1 最高（曲線移動平均、限 {LO}～{HI}）；test 只回報"}
    print(f"{'類別':10s} 門檻   val F1(0.25→自選)   test P/R/F1 @0.25        test P/R/F1 @自選")
    for c, cname in model.names.items():
        if c not in iv:
            continue
        f = smooth(f1v[iv[c]])
        j = int(np.where(band)[0][f[band].argmax()])
        thr = round(float(px[j]), 2)
        out["thresholds"][cname] = thr
        out["val"][cname] = {"f1_at_default": round(float(f1v[iv[c]][d]), 3), "f1_at_thr": round(float(f1v[iv[c]][j]), 3)}
        if c in it:
            k = it[c]
            out["test"][cname] = {
                "at_default": {"precision": round(float(pt[k][d]), 3), "recall": round(float(rt[k][d]), 3), "f1": round(float(f1t[k][d]), 3)},
                "at_thr": {"precision": round(float(pt[k][j]), 3), "recall": round(float(rt[k][j]), 3), "f1": round(float(f1t[k][j]), 3)},
            }
            td, tt = out["test"][cname]["at_default"], out["test"][cname]["at_thr"]
            print(f"{cname:10s} {thr:.2f}   {out['val'][cname]['f1_at_default']:.3f}→{out['val'][cname]['f1_at_thr']:.3f}"
                  f"        {td['precision']:.2f}/{td['recall']:.2f}/{td['f1']:.3f}         {tt['precision']:.2f}/{tt['recall']:.2f}/{tt['f1']:.3f}")
    mt = lambda key: round(float(np.mean([v[key]["f1"] for v in out["test"].values()])), 3)
    out["test_mean_f1"] = {"at_default": mt("at_default"), "at_thr": mt("at_thr")}
    print(f"\ntest 平均 F1：單一門檻 {out['test_mean_f1']['at_default']} → 每類門檻 {out['test_mean_f1']['at_thr']}")
    dst = HERE / "export" / f"{name}_thresholds.json"
    dst.write_text(json.dumps(out, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"已寫入 {dst}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
