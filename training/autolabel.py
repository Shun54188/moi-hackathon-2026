"""
訓練步驟 C：自動預先標註，輸出 YOLO 格式。

兩路標註（實測 23 個片語塞同一句提示詞時，分數被稀釋、漏掉大量行人，所以拆開）：
  1. COCO 本來就有的類別（機車、自行車、汽車、行人）→ 用預訓練 YOLO11x（imgsz 1280）
     COCO 對照：motorcycle→機車、bicycle→自行車、car/bus/truck→汽車、person→行人
  2. COCO 沒有的類別（招牌、雜物、三角錐、垃圾桶、圍籬、攤販桌椅）→ Grounding DINO，
     每類「單獨一句」提示詞（classes.yaml 的 prompts，小寫、用「 . 」分隔）

過濾：每類 NMS；面積小於畫面 0.1% 或大於 60% 的框丟掉。
輸出：data/dataset/labels/<split>/<同檔名>.txt，每行 `class cx cy w h`（0～1）。
沒偵測到東西也會寫空檔（代表「已處理」）；已存在的標註檔一律跳過，不會蓋掉人工修正。

用法（在 training 資料夾執行）：
  python autolabel.py --preview 24     # 先抽 24 張畫框到 data/preview/ 給人看，不寫標註
  python autolabel.py                  # 全部標註（可中斷，再執行會接著做）
  python autolabel.py --overwrite      # 重新標註（會蓋掉既有標註，人工修正過的不要用）
  python autolabel.py --only goods,trash_bin,barrier,stall --candidates data/candidates.jsonl
                                       # 只對指定類別找「候選框」（門檻較低），寫進 jsonl 給 verify_labels.py 複查，
                                       # 不動既有標註檔（v1 用這個修弱類別）

注意：自動標註一定會漏、會錯。正式版訓練前要人工檢查（至少 val／test 全部檢查）。
授權：YOLO11x 預訓練權重來自 Ultralytics（AGPL-3.0）。
隱私：畫面與預覽圖有人臉、車牌，data/ 已列入 .gitignore，不要上傳。
"""

from __future__ import annotations

import argparse
import json
import random
import shutil
import sys
import time
from pathlib import Path

import cv2
import numpy as np
import torch
import yaml
from PIL import Image
from torch.utils.data import DataLoader, Dataset
from torchvision.ops import batched_nms

HERE = Path(__file__).resolve().parent
COLORS = [(0, 0, 255), (0, 128, 255), (255, 0, 0), (0, 200, 0), (255, 0, 255),
          (0, 255, 255), (0, 140, 255), (128, 128, 0), (255, 255, 0), (128, 0, 128)]
# COCO id → 我們的類別 id（0 機車、1 自行車、2 汽車、3 行人）
COCO_MAP = {3: 0, 1: 1, 2: 2, 5: 2, 7: 2, 0: 3}
COCO_CLASSES = {"motorcycle", "bicycle", "car", "person"}
# 依預覽圖調整的每類 DINO box 門檻（沒列的用 --box-thr）：
#   stall 會把壁畫、大平台當成桌椅 → 提高；sign 地上立牌常漏 → 降低
CLASS_BOX_THR = {"stall": 0.40, "sign": 0.30}
# DINO 類別的框比 COCO 類別更容易誤判成整面牆，面積上限較嚴
DINO_MAX_AREA = 0.35
# v2：近距離的樓梯、斜坡本來就會佔大半個畫面，這幾類用一般上限（--max-area）
LARGE_CLASSES = {"stairs", "stairs_up", "stairs_down", "ramp"}
# DINO 類別都是「貼地」的障礙物（App 用框底邊判斷遠近）。底邊在畫面上半部的
# 通常是高掛的店招、窗戶，不是會擋路的東西 → 丟掉
DINO_MIN_BOTTOM = 0.5
# 提示詞裡描述位置的字（例如 "on the ground"）：模型回傳的片語只含這些字時代表框到地面，要丟掉
CONTEXT_WORDS = {"a", "an", "the", "on", "of", "in", "ground", "floor", "-", "frame"}
# 候選框模式（--candidates）的 DINO 門檻：故意放低多抓一些，錯的交給 verify_labels.py 的視覺語言模型剔除
CAND_THR = {"stall": 0.30}
CAND_THR_DEFAULT = 0.25


def head_words(prompt: str) -> set[str]:
    words = set(prompt.lower().replace(".", " ").replace("-", " ").split())
    return words - CONTEXT_WORDS


class Frames(Dataset):
    def __init__(self, paths, processor):
        self.paths, self.proc = paths, processor

    def __len__(self):
        return len(self.paths)

    def __getitem__(self, i):
        p = self.paths[i]
        bgr = cv2.imdecode(np.fromfile(str(p), dtype=np.uint8), cv2.IMREAD_COLOR)
        img = Image.fromarray(cv2.cvtColor(bgr, cv2.COLOR_BGR2RGB))
        pv = self.proc.image_processor(images=img, return_tensors="pt")["pixel_values"][0]
        return pv, bgr, (img.height, img.width), str(p)


def collate(batch):
    h = max(b[0].shape[1] for b in batch)
    w = max(b[0].shape[2] for b in batch)
    pv = torch.zeros(len(batch), 3, h, w)
    mask = torch.zeros(len(batch), h, w, dtype=torch.long)
    for i, (x, _, _, _) in enumerate(batch):
        pv[i, :, : x.shape[1], : x.shape[2]] = x
        mask[i, : x.shape[1], : x.shape[2]] = 1
    return pv, mask, [b[1] for b in batch], [b[2] for b in batch], [b[3] for b in batch]


def label_path(img: Path) -> Path:
    parts = list(img.parts)
    i = len(parts) - 1 - parts[::-1].index("images")
    parts[i] = "labels"
    return Path(*parts).with_suffix(".txt")


def dino_boxes(processor, outputs, input_ids, sizes, box_thr, text_thr, heads: set[str]):
    kw = dict(text_threshold=text_thr, target_sizes=sizes)
    try:
        res = processor.post_process_grounded_object_detection(outputs, input_ids, threshold=box_thr, **kw)
    except TypeError:  # 舊版 transformers 參數名稱是 box_threshold
        res = processor.post_process_grounded_object_detection(outputs, input_ids, box_threshold=box_thr, **kw)
    out = []
    for r in res:
        texts = r.get("text_labels", r.get("labels"))
        keep = [i for i, t in enumerate(texts) if set(str(t).lower().replace("-", " ").split()) & heads]
        out.append((r["boxes"].float().cpu()[keep], r["scores"].float().cpu()[keep]))
    return out


def finalize(cand, h, w, a, dino_ids=frozenset()):
    """cand: [(cid, x1, y1, x2, y2, score)] → 面積過濾＋每類 NMS。"""
    keep_b, keep_s, keep_c = [], [], []
    for cid, x1, y1, x2, y2, s in cand:
        x1, y1, x2, y2 = max(0.0, x1), max(0.0, y1), min(float(w), x2), min(float(h), y2)
        area = (x2 - x1) * (y2 - y1)
        large = cid in getattr(a, "large_ids", ())
        max_area = min(a.max_area, DINO_MAX_AREA) if cid in dino_ids and not large else a.max_area
        if area < a.min_area * w * h or area > max_area * w * h:
            continue
        if cid in dino_ids and y2 < DINO_MIN_BOTTOM * h:
            continue
        keep_b.append([x1, y1, x2, y2]); keep_s.append(s); keep_c.append(cid)
    if not keep_b:
        return []
    bt, st, ct = torch.tensor(keep_b), torch.tensor(keep_s), torch.tensor(keep_c)
    k = batched_nms(bt, st, ct, a.nms).tolist()
    return [(int(ct[j]), *bt[j].tolist(), float(st[j])) for j in k]


def write_yolo(path: Path, dets, h, w):
    path.parent.mkdir(parents=True, exist_ok=True)
    lines = [f"{c} {(x1 + x2) / 2 / w:.6f} {(y1 + y2) / 2 / h:.6f} {(x2 - x1) / w:.6f} {(y2 - y1) / h:.6f}"
             for c, x1, y1, x2, y2, _ in dets]
    path.write_text("\n".join(lines) + ("\n" if lines else ""), encoding="utf-8")


def draw(bgr, img_path: str, dets, names, out: Path):
    img = bgr.copy()
    for cid, x1, y1, x2, y2, s in dets:
        c = COLORS[cid % len(COLORS)]
        cv2.rectangle(img, (int(x1), int(y1)), (int(x2), int(y2)), c, 2)
        cv2.putText(img, f"{names[cid]} {s:.2f}", (int(x1), max(15, int(y1) - 5)),
                    cv2.FONT_HERSHEY_SIMPLEX, 0.6, c, 2)
    out.mkdir(parents=True, exist_ok=True)
    ok, buf = cv2.imencode(".jpg", img, [cv2.IMWRITE_JPEG_QUALITY, 85])
    buf.tofile(str(out / Path(img_path).name))


def main() -> int:
    p = argparse.ArgumentParser(description="自動預先標註（YOLO11x＋Grounding DINO，輸出 YOLO 格式）")
    p.add_argument("--images", default=str(HERE / "data" / "dataset" / "images"), help="圖片資料夾（會往下找所有 jpg）")
    p.add_argument("--dino", default="IDEA-Research/grounding-dino-base")
    p.add_argument("--coco", default="yolo11x.pt", help="標機車、自行車、汽車、行人的 COCO 預訓練模型")
    p.add_argument("--coco-conf", type=float, default=0.35)
    p.add_argument("--coco-imgsz", type=int, default=1280)
    p.add_argument("--box-thr", type=float, default=0.35, help="Grounding DINO box 門檻")
    p.add_argument("--text-thr", type=float, default=0.25, help="Grounding DINO text 門檻")
    p.add_argument("--nms", type=float, default=0.5, help="每類 NMS 的 IoU 門檻")
    p.add_argument("--min-area", type=float, default=0.001, help="小於畫面這個比例的框丟掉（預設 0.1%%）")
    p.add_argument("--max-area", type=float, default=0.6, help="大於畫面這個比例的框丟掉（預設 60%%）")
    p.add_argument("--batch", type=int, default=8)
    p.add_argument("--workers", type=int, default=4, help="Windows 出問題改 0")
    p.add_argument("--preview", type=int, default=0, help="只抽 N 張畫框到 data/preview/，不寫標註")
    p.add_argument("--seed", type=int, default=0, help="預覽抽樣的亂數種子")
    p.add_argument("--overwrite", action="store_true", help="蓋掉已存在的標註（人工修正過的不要用）")
    p.add_argument("--limit", type=int, default=0, help="只處理前 N 張（測速用）")
    p.add_argument("--only", default="", help="只處理這些類別（逗號分隔，限 DINO 類別），需搭配 --candidates")
    p.add_argument("--candidates", default="", help="候選框輸出 jsonl（不寫標註檔；可中斷，再執行會接著做）")
    a = p.parse_args()

    from transformers import AutoModelForZeroShotObjectDetection, AutoProcessor
    from ultralytics import YOLO

    c = yaml.safe_load((HERE / "classes.yaml").read_text(encoding="utf-8"))
    names = {int(k): v for k, v in c["names"].items()}
    dino_classes = [(cid, n) for cid, n in names.items() if n not in COCO_CLASSES]
    cand_out = Path(a.candidates) if a.candidates else None
    if a.only:
        if not cand_out:
            raise SystemExit("--only 要搭配 --candidates（避免只寫部分類別、蓋掉其他類別的標註）")
        only = {x.strip() for x in a.only.split(",") if x.strip()}
        bad = only - {n for _, n in dino_classes}
        if bad:
            raise SystemExit(f"--only 只能用 DINO 類別：{bad}")
        dino_classes = [(cid, n) for cid, n in dino_classes if n in only]

    imgs = sorted(Path(a.images).rglob("*.jpg"))
    if not imgs:
        print(f"找不到圖片：{a.images}。請先執行 python select_subset.py")
        return 1
    if a.preview:
        random.seed(a.seed)
        imgs = random.sample(imgs, min(a.preview, len(imgs)))
    elif cand_out:
        done_set = set()
        if cand_out.exists():
            for line in cand_out.read_text(encoding="utf-8").splitlines():
                if line.strip():
                    done_set.add(json.loads(line)["image"])
        imgs = [i for i in imgs if str(i) not in done_set]
    elif not a.overwrite:
        imgs = [i for i in imgs if not label_path(i).exists()]
    if a.limit:
        imgs = imgs[: a.limit]
    if not imgs:
        print("全部圖片都已有標註。要重新標註請加 --overwrite。")
        return 0

    dev = "cuda" if torch.cuda.is_available() else "cpu"
    print(f"載入 {a.coco} 與 {a.dino}（{dev}）… 待標註 {len(imgs)} 張", flush=True)
    coco = None if cand_out else YOLO(a.coco)
    processor = AutoProcessor.from_pretrained(a.dino)
    model = AutoModelForZeroShotObjectDetection.from_pretrained(a.dino).to(dev).eval()
    prompts = []
    for cid, n in dino_classes:
        text = " . ".join(ph.strip().lower() for ph in c["prompts"][n].split(".") if ph.strip()) + " ."
        thr = CAND_THR.get(n, CAND_THR_DEFAULT) if cand_out else CLASS_BOX_THR.get(n, a.box_thr)
        prompts.append((cid, thr, processor.tokenizer([text], return_tensors="pt"), head_words(text)))
        print(f"  {n}（box {thr}）：{text}", flush=True)
    dino_ids = frozenset(cid for cid, _ in dino_classes)
    a.large_ids = frozenset(cid for cid, n in names.items() if n in LARGE_CLASSES)

    dl = DataLoader(Frames(imgs, processor), batch_size=a.batch, num_workers=a.workers,
                    collate_fn=collate, pin_memory=dev == "cuda", persistent_workers=a.workers > 0)
    preview_dir = HERE / "data" / "preview"
    if a.preview and preview_dir.exists():
        shutil.rmtree(preview_dir)
    counts = [0] * len(names)
    done, t0 = 0, time.time()
    for pv, mask, bgrs, sizes, paths in dl:
        n = pv.shape[0]
        cand = [[] for _ in range(n)]
        # 1) COCO 類別：YOLO11x（候選框模式不跑）
        res = [] if coco is None else coco.predict(bgrs, imgsz=a.coco_imgsz, conf=a.coco_conf, iou=0.6,
                                                   classes=list(COCO_MAP), device=0 if dev == "cuda" else "cpu",
                                                   verbose=False)
        for i, r in enumerate(res):
            for (x1, y1, x2, y2), s, k in zip(r.boxes.xyxy.tolist(), r.boxes.conf.tolist(), r.boxes.cls.tolist()):
                cand[i].append((COCO_MAP[int(k)], x1, y1, x2, y2, s))
        # 2) 其他類別：Grounding DINO，每類一句提示詞
        pv_d, mask_d = pv.to(dev, non_blocking=True), mask.to(dev)
        for cid, thr, tok, heads in prompts:
            ids = {k: v.repeat(n, 1).to(dev) for k, v in tok.items()}
            with torch.inference_mode(), torch.autocast(dev, dtype=torch.bfloat16, enabled=dev == "cuda"):
                out = model(pixel_values=pv_d, pixel_mask=mask_d, **ids)
            out.logits, out.pred_boxes = out.logits.float(), out.pred_boxes.float()
            for i, (bx, sc) in enumerate(dino_boxes(processor, out, ids["input_ids"], sizes, thr, a.text_thr, heads)):
                for b, s in zip(bx.tolist(), sc.tolist()):
                    cand[i].append((cid, *b, s))
        for i, ((h, w), ip) in enumerate(zip(sizes, paths)):
            d = finalize(cand[i], h, w, a, dino_ids)
            for x in d:
                counts[x[0]] += 1
            if a.preview:
                draw(bgrs[i], ip, d, names, preview_dir)
            elif cand_out:
                with cand_out.open("a", encoding="utf-8") as f:
                    f.write(json.dumps({"image": ip, "h": h, "w": w,
                                        "boxes": [[c_, round(x1, 1), round(y1, 1), round(x2, 1), round(y2, 1), round(s, 3)]
                                                  for c_, x1, y1, x2, y2, s in d]}) + "\n")
            else:
                write_yolo(label_path(Path(ip)), d, h, w)
        done += n
        if done % (a.batch * 25) < n or done == len(imgs):
            el = time.time() - t0
            rate = done / el
            eta = (len(imgs) - done) / rate if rate else 0
            print(f"{done}/{len(imgs)}  {rate:.1f} 張/秒  剩約 {eta / 60:.0f} 分鐘", flush=True)

    print("\n各類框數：" + "、".join(f"{names[i]} {k}" for i, k in enumerate(counts)))
    if a.preview:
        print(f"預覽圖在 {preview_dir}，確認提示詞與門檻合理後再執行 python autolabel.py")
    else:
        print("完成。下一步：人工檢查修正標註（至少 val／test 全部檢查），再執行 python train.py")
    return 0


if __name__ == "__main__":
    sys.exit(main())
