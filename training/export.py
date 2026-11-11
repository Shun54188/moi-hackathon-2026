"""
訓練步驟 F：把訓練好的模型匯出成 App 用的 ONNX，並在 CPU 上驗證。

規格（App 端依此解碼，不要改）：
  - ONNX opset 17、simplify、不內建 NMS
  - 輸入 images：float32 [1, 3, 640, 640]，RGB，0～1，letterbox（等比縮放＋灰邊 114，置中）
  - 輸出：[1, 4+10, 8400]（cx, cy, w, h 為 640 座標＋10 類分數）
  - 檔名 export/wuai_yolo11n.onnx（或 wuai_yolo11s.onnx），類別對照 export/wuai_yolo_labels.json

驗證：用 onnxruntime（CPU）跑 5 張 val 圖，自己做 letterbox、解碼、NMS，
和 PyTorch 版的框比對（同類別 IoU），並記錄 CPU 單張推論時間。結果寫進 export/<模型>_check.json。

用法（在 training 資料夾執行）：
  python export.py                                              # 預設 runs/detect/wuai_yolo11n/weights/best.pt
  python export.py --weights runs/detect/wuai_yolo11s/weights/best.pt
"""

from __future__ import annotations

import argparse
import json
import shutil
import sys
import time
from pathlib import Path

import cv2
import numpy as np
import torch
import yaml
from torchvision.ops import batched_nms, box_iou

HERE = Path(__file__).resolve().parent


def letterbox(img: np.ndarray, size: int = 640):
    h, w = img.shape[:2]
    r = min(size / h, size / w)
    nw, nh = round(w * r), round(h * r)
    dw, dh = (size - nw) / 2, (size - nh) / 2
    img = cv2.resize(img, (nw, nh), interpolation=cv2.INTER_LINEAR)
    top, bottom = round(dh - 0.1), round(dh + 0.1)
    left, right = round(dw - 0.1), round(dw + 0.1)
    img = cv2.copyMakeBorder(img, top, bottom, left, right, cv2.BORDER_CONSTANT, value=(114, 114, 114))
    return img, r, left, top


def preprocess(bgr: np.ndarray, size: int = 640):
    lb, r, px, py = letterbox(bgr, size)
    x = cv2.cvtColor(lb, cv2.COLOR_BGR2RGB).astype(np.float32) / 255.0
    return np.ascontiguousarray(x.transpose(2, 0, 1)[None]), r, px, py


def decode(out: np.ndarray, r, px, py, conf=0.25, iou=0.7):
    """App 端要做的事：[1,14,8400] → 每類 NMS → 還原到原圖座標。"""
    p = torch.from_numpy(out[0]).T  # (8400, 14)
    scores, cls = p[:, 4:].max(1)
    k = scores > conf
    p, scores, cls = p[k], scores[k], cls[k]
    cx, cy, w, h = p[:, 0], p[:, 1], p[:, 2], p[:, 3]
    boxes = torch.stack([cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2], 1)
    keep = batched_nms(boxes, scores, cls, iou)
    boxes, scores, cls = boxes[keep], scores[keep], cls[keep]
    boxes[:, [0, 2]] = (boxes[:, [0, 2]] - px) / r
    boxes[:, [1, 3]] = (boxes[:, [1, 3]] - py) / r
    return boxes, scores, cls


def main() -> int:
    p = argparse.ArgumentParser(description="匯出 ONNX 並驗證")
    p.add_argument("--weights", default=str(HERE / "runs" / "detect" / "wuai_yolo11n" / "weights" / "best.pt"))
    p.add_argument("--name", default="", help="輸出檔名（預設依模型大小：wuai_yolo11n / wuai_yolo11s）")
    p.add_argument("--imgsz", type=int, default=640)
    a = p.parse_args()

    import onnxruntime as ort
    from ultralytics import YOLO

    w = Path(a.weights)
    if not w.exists():
        print(f"找不到 {w}。請先執行 python train.py")
        return 1
    model = YOLO(str(w))
    size_tag = "yolo11s" if "11s" in str(w) else "yolo11n"
    name = a.name or f"wuai_{size_tag}"
    exp = HERE / "export"
    exp.mkdir(exist_ok=True)

    onnx_tmp = Path(model.export(format="onnx", opset=17, simplify=True, imgsz=a.imgsz,
                                 batch=1, dynamic=False, nms=False, half=False, device="cpu"))
    onnx_path = exp / f"{name}.onnx"
    shutil.copyfile(onnx_tmp, onnx_path)

    classes = yaml.safe_load((HERE / "classes.yaml").read_text(encoding="utf-8"))
    labels = [classes["names"][i] for i in sorted(int(k) for k in classes["names"])]
    if [model.names[i] for i in range(len(model.names))] != labels:
        raise SystemExit(f"模型類別與 classes.yaml 不一致：{model.names}")
    (exp / "wuai_yolo_labels.json").write_text(json.dumps(labels), encoding="utf-8")

    sess = ort.InferenceSession(str(onnx_path), providers=["CPUExecutionProvider"])
    inp, out = sess.get_inputs()[0], sess.get_outputs()[0]
    print(f"輸入 {inp.name} {inp.shape} {inp.type}；輸出 {out.name} {out.shape}")
    assert inp.name == "images" and list(inp.shape) == [1, 3, a.imgsz, a.imgsz], inp.shape
    assert list(out.shape) == [1, 4 + len(labels), 8400], out.shape

    data = yaml.safe_load((HERE / "data" / "dataset" / "dataset.yaml").read_text(encoding="utf-8"))
    vals = sorted((Path(data["path"]) / data["val"]).glob("*.jpg"))
    picks = [vals[i] for i in np.linspace(0, len(vals) - 1, 5).astype(int)] if vals else []
    checks, times = [], []
    for ip in picks:
        bgr = cv2.imdecode(np.fromfile(str(ip), dtype=np.uint8), cv2.IMREAD_COLOR)
        x, r, px, py = preprocess(bgr, a.imgsz)
        sess.run(None, {"images": x})  # 暖機
        t = time.perf_counter()
        for _ in range(10):
            o = sess.run(None, {"images": x})[0]
        times.append((time.perf_counter() - t) / 10 * 1000)
        ob, os_, oc = decode(o, r, px, py)
        # PyTorch 版吃「同一個」letterbox 後的 640×640 張量，才是公平比對（predict 自己的 letterbox 補邊方式不同）
        res = model.predict(torch.from_numpy(x), imgsz=a.imgsz, conf=0.25, iou=0.7, verbose=False, device="cpu")[0]
        tb, tc = res.boxes.xyxy.cpu().clone(), res.boxes.cls.cpu().long()
        tb[:, [0, 2]] = (tb[:, [0, 2]] - px) / r
        tb[:, [1, 3]] = (tb[:, [1, 3]] - py) / r
        ious = []
        for b, c in zip(tb, tc):
            same = ob[oc == c]
            ious.append(float(box_iou(b[None], same).max()) if len(same) else 0.0)
        checks.append({"image": ip.name, "pytorch_boxes": len(tb), "onnx_boxes": len(ob),
                       "mean_iou": round(float(np.mean(ious)), 3) if ious else None})
        print(f"{ip.name}: PyTorch {len(tb)} 框、ONNX {len(ob)} 框、平均 IoU {checks[-1]['mean_iou']}")

    report = {
        "onnx": onnx_path.name,
        "size_mb": round(onnx_path.stat().st_size / 1e6, 2),
        "input": {"name": inp.name, "shape": inp.shape},
        "output": {"name": out.name, "shape": out.shape},
        "labels": labels,
        "cpu_ms_per_image": round(float(np.mean(times)), 1) if times else None,
        "checks": checks,
    }
    (exp / f"{name}_check.json").write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"\n已匯出 {onnx_path}（{report['size_mb']} MB），CPU 單張 {report['cpu_ms_per_image']} ms")
    return 0


if __name__ == "__main__":
    sys.exit(main())
