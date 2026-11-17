"""
路面分割模型 v0：SegFormer-B0 從 Cityscapes 權重微調成台灣人行道、騎樓的 5 類。

為什麼選 SegFormer-B0：App 現在的 SidewalkSegmenter 就是 SegFormer-B0（Cityscapes 19 類），
換成這個模型時前處理完全相同，App 只要改「類別 id → 名稱」對照表。

類別（seg_classes.yaml）：0 其他、1 人行道／騎樓地面、2 車道、3 斑馬線、4 路緣
標註：seg_autolabel.py 產生的 data/seg/masks/<split>/<檔名>.png（像素值＝類別，255＝不計）

輸入：float32 [1, 3, 512, 512]，RGB，(x/255 − ImageNet 平均) / 標準差，直接縮放（不 letterbox，和 App 相同）
輸出：logits [1, 5, 128, 128]（1/4 解析度），取最大類別

用法（在 training 資料夾執行）：
  python train_seg.py                     # 訓練，模型、ONNX、評估都在 runs/seg/<name>/
  python train_seg.py --export-only runs/seg/wuai_seg_b0/best.pt   # 只匯出 ONNX 與評估
授權：SegFormer 程式碼與 Cityscapes 預訓練權重是 NVIDIA Source Code License（非商業），
      和 App 現在用的模型相同；黑客松展示可用，商用前要換成其他架構（例如 torchvision LRASPP）。
"""

from __future__ import annotations

import argparse
import json
import math
import random
import sys
import time
from pathlib import Path

import cv2
import numpy as np
import torch
import torch.nn.functional as F
import yaml
from torch.utils.data import DataLoader, Dataset

HERE = Path(__file__).resolve().parent
DS = HERE / "data" / "dataset"
SEG = HERE / "data" / "seg"
BASE = "nvidia/segformer-b0-finetuned-cityscapes-512-1024"
SIZE = 512
MEAN = np.array([0.485, 0.456, 0.406], np.float32)
STD = np.array([0.229, 0.224, 0.225], np.float32)
IGNORE = 255


def class_names() -> list[str]:
    c = yaml.safe_load((HERE / "seg_classes.yaml").read_text(encoding="utf-8"))
    return [c["names"][i] for i in sorted(c["names"])]


def pairs(split: str):
    out = []
    for img in sorted((DS / "images" / split).glob("*.jpg")):
        m = SEG / "masks" / split / (img.stem + ".png")
        if m.exists():
            out.append((img, m))
    return out


def preprocess(rgb: np.ndarray) -> np.ndarray:
    x = cv2.resize(rgb, (SIZE, SIZE), interpolation=cv2.INTER_LINEAR).astype(np.float32) / 255.0
    return ((x - MEAN) / STD).transpose(2, 0, 1)


class SegData(Dataset):
    def __init__(self, items, train: bool):
        self.items, self.train = items, train

    def __len__(self):
        return len(self.items)

    def __getitem__(self, i):
        ip, mp = self.items[i]
        bgr = cv2.imdecode(np.fromfile(str(ip), dtype=np.uint8), cv2.IMREAD_COLOR)
        rgb = cv2.cvtColor(bgr, cv2.COLOR_BGR2RGB)
        m = cv2.imdecode(np.fromfile(str(mp), dtype=np.uint8), cv2.IMREAD_UNCHANGED)
        m = cv2.resize(m, (rgb.shape[1], rgb.shape[0]), interpolation=cv2.INTER_NEAREST)
        if self.train:
            # App 會裁掉畫面一部分再縮成 512×512：隨機裁切（保留 50～100% 寬高）模擬
            h, w = m.shape
            s = random.uniform(0.5, 1.0)
            ch, cw = int(h * random.uniform(s, 1.0)), int(w * random.uniform(s, 1.0))
            y0, x0 = random.randint(0, h - ch), random.randint(0, w - cw)
            rgb, m = rgb[y0:y0 + ch, x0:x0 + cw], m[y0:y0 + ch, x0:x0 + cw]
            if random.random() < 0.5:
                rgb, m = rgb[:, ::-1], m[:, ::-1]
            # 亮度、對比、色調（夜間、陰天）
            hsv = cv2.cvtColor(np.ascontiguousarray(rgb), cv2.COLOR_RGB2HSV).astype(np.float32)
            hsv[..., 1] *= random.uniform(0.7, 1.3)
            hsv[..., 2] *= random.uniform(0.6, 1.4)
            rgb = cv2.cvtColor(np.clip(hsv, 0, 255).astype(np.uint8), cv2.COLOR_HSV2RGB)
        x = preprocess(np.ascontiguousarray(rgb))
        y = cv2.resize(np.ascontiguousarray(m), (SIZE, SIZE), interpolation=cv2.INTER_NEAREST)
        return torch.from_numpy(x), torch.from_numpy(y.astype(np.int64))


def build(nc: int):
    from transformers import SegformerForSemanticSegmentation
    names = class_names()
    return SegformerForSemanticSegmentation.from_pretrained(
        BASE, num_labels=nc, id2label=dict(enumerate(names)), label2id={n: i for i, n in enumerate(names)},
        ignore_mismatched_sizes=True)


@torch.inference_mode()
def evaluate(model, dl, nc: int) -> dict:
    model.eval()
    inter, union, total = torch.zeros(nc), torch.zeros(nc), torch.zeros(nc)
    for x, y in dl:
        x, y = x.cuda(non_blocking=True), y.cuda(non_blocking=True)
        with torch.autocast("cuda", dtype=torch.bfloat16):
            logits = model(pixel_values=x).logits
        pred = F.interpolate(logits.float(), size=y.shape[-2:], mode="bilinear", align_corners=False).argmax(1)
        valid = y != IGNORE
        for c in range(nc):
            p, t = (pred == c) & valid, (y == c) & valid
            inter[c] += (p & t).sum().cpu()
            union[c] += (p | t).sum().cpu()
            total[c] += t.sum().cpu()
    names = class_names()
    iou = {names[c]: round(float(inter[c] / union[c]), 3) if union[c] > 0 else None for c in range(nc)}
    present = [v for c, v in enumerate(iou.values()) if v is not None and total[c] > 0]
    return {"mIoU": round(float(np.mean(present)), 3), "IoU": iou,
            "pixels": {names[c]: int(total[c]) for c in range(nc)}}


def export(model, out: Path, nc: int) -> dict:
    """ONNX：輸入 [1,3,512,512]，輸出 logits [1,nc,128,128]；另外存一份 int8（和 App 現有模型同格式）。"""
    import onnxruntime as ort
    from onnxruntime.quantization import QuantType, quantize_dynamic

    class Wrap(torch.nn.Module):
        def __init__(self, m):
            super().__init__()
            self.m = m

        def forward(self, pixel_values):
            return self.m(pixel_values=pixel_values).logits

    model = model.float().cpu().eval()
    x = torch.zeros(1, 3, SIZE, SIZE)
    fp32 = out.with_suffix(".fp32.onnx")
    torch.onnx.export(Wrap(model), x, str(fp32), input_names=["pixel_values"], output_names=["logits"],
                      opset_version=17, dynamo=False)
    quantize_dynamic(str(fp32), str(out), weight_type=QuantType.QInt8)
    info = {}
    for p in (fp32, out):
        s = ort.InferenceSession(str(p), providers=["CPUExecutionProvider"])
        o = s.get_outputs()[0]
        xi = np.random.rand(1, 3, SIZE, SIZE).astype(np.float32)
        s.run(None, {"pixel_values": xi})
        t = time.perf_counter()
        for _ in range(10):
            r = s.run(None, {"pixel_values": xi})[0]
        info[p.name] = {"size_mb": round(p.stat().st_size / 1e6, 2), "output_shape": list(r.shape),
                        "cpu_ms": round((time.perf_counter() - t) / 10 * 1000, 1), "output_name": o.name}
    return info


def main() -> int:
    p = argparse.ArgumentParser(description="路面分割（SegFormer-B0）")
    p.add_argument("--epochs", type=int, default=40)
    p.add_argument("--batch", type=int, default=32)
    p.add_argument("--lr", type=float, default=2e-4)
    p.add_argument("--workers", type=int, default=8)
    p.add_argument("--name", default="wuai_seg_b0")
    p.add_argument("--patience", type=int, default=8, help="val mIoU 連續幾個 epoch 沒進步就停")
    p.add_argument("--export-only", default="")
    p.add_argument("--class-weights", default="", help="每類 loss 權重，逗號分隔（例如 1,1,1,1.5,3 加重路緣）")
    a = p.parse_args()

    names = class_names()
    nc = len(names)
    run = HERE / "runs" / "seg" / a.name
    run.mkdir(parents=True, exist_ok=True)
    tr, va, te = pairs("train"), pairs("val"), pairs("test")
    print(f"train {len(tr)}、val {len(va)}、test {len(te)} 張；類別 {names}", flush=True)
    mk = lambda items, train: DataLoader(SegData(items, train), batch_size=a.batch, shuffle=train,
                                         num_workers=a.workers, pin_memory=True, drop_last=train,
                                         persistent_workers=a.workers > 0)
    dl_va, dl_te = mk(va, False), mk(te, False)

    model = build(nc).cuda()
    if a.export_only:
        model.load_state_dict(torch.load(a.export_only, map_location="cuda"))
    else:
        dl_tr = mk(tr, True)
        cw = torch.tensor([float(x) for x in a.class_weights.split(',')]).cuda() if a.class_weights else None
        if cw is not None and len(cw) != nc:
            raise SystemExit(f'--class-weights 要有 {nc} 個數字')
        opt = torch.optim.AdamW([
            {"params": model.segformer.parameters(), "lr": a.lr},
            {"params": model.decode_head.parameters(), "lr": a.lr * 10},
        ], weight_decay=0.01)
        steps = a.epochs * len(dl_tr)
        sched = torch.optim.lr_scheduler.LambdaLR(opt, lambda s: min(1.0, s / 300) * (1 - s / steps) ** 0.9)
        best, bad, log = -1.0, 0, []
        for ep in range(1, a.epochs + 1):
            model.train()
            t0, tot = time.time(), 0.0
            for x, y in dl_tr:
                x, y = x.cuda(non_blocking=True), y.cuda(non_blocking=True)
                with torch.autocast("cuda", dtype=torch.bfloat16):
                    logits = model(pixel_values=x).logits
                logits = F.interpolate(logits.float(), size=y.shape[-2:], mode="bilinear", align_corners=False)
                loss = F.cross_entropy(logits, y, ignore_index=IGNORE, weight=cw)
                opt.zero_grad(set_to_none=True)
                loss.backward()
                opt.step()
                sched.step()
                tot += loss.item()
            r = evaluate(model, dl_va, nc)
            log.append({"epoch": ep, "loss": round(tot / len(dl_tr), 4), "val_mIoU": r["mIoU"], "val_IoU": r["IoU"],
                        "minutes": round((time.time() - t0) / 60, 2)})
            (run / "log.json").write_text(json.dumps(log, ensure_ascii=False, indent=2), encoding="utf-8")
            print(f"epoch {ep}  loss {log[-1]['loss']}  val mIoU {r['mIoU']}  {r['IoU']}  "
                  f"{log[-1]['minutes']} 分", flush=True)
            if r["mIoU"] > best:
                best, bad = r["mIoU"], 0
                torch.save(model.state_dict(), run / "best.pt")
            else:
                bad += 1
                if bad >= a.patience:
                    print(f"val mIoU {a.patience} 個 epoch 沒進步，停止", flush=True)
                    break
        model.load_state_dict(torch.load(run / "best.pt", map_location="cuda"))

    res = {"val": evaluate(model, dl_va, nc), "test": evaluate(model, dl_te, nc)}
    exp = run  # 每一輪各自存；採用的那一輪再複製到 export/（見 TRAINING_REPORT）
    res["onnx"] = export(model, exp / "wuai_seg_b0_q8.onnx", nc)
    res["classes"] = names
    res["input"] = {"name": "pixel_values", "shape": [1, 3, SIZE, SIZE],
                    "preprocess": "RGB, resize to 512x512 (no letterbox), (x/255 - [0.485,0.456,0.406]) / [0.229,0.224,0.225]"}
    (exp / "wuai_seg_labels.json").write_text(json.dumps(names), encoding="utf-8")
    (exp / "wuai_seg_metrics.json").write_text(json.dumps(res, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps(res, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    sys.exit(main())
