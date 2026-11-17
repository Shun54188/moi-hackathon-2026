"""
路面分割的自動標註：Mask2Former（Mapillary Vistas 預訓練）→ 對應成 seg_classes.yaml 的 6 類。
導盲磚 Vistas 沒有，另外用 Grounding DINO 找框、SAM2 切形狀、視覺語言模型確認（--tactile）。
（11-17 試過：抽查大多是水溝蓋、整片人行道等，沒有採用；見 seg_classes.yaml 的說明）

輸出：data/seg/masks/<split>/<檔名>.png（單通道、原圖一半解析度，像素值＝類別 id，255＝不計分）
已存在的 mask 會跳過（可中斷，再執行會接著做）。

用法（在 training 資料夾執行）：
  python seg_autolabel.py --preview 24      # 抽 24 張畫成疊色圖到 data/seg_preview/（只在本機看）
  python seg_autolabel.py                   # 全部圖片
  python seg_autolabel.py --tactile         # 第二步：在已有 mask 上補導盲磚
授權：Mask2Former 程式碼 MIT；Mapillary Vistas 權重的訓練資料是 CC BY-NC-SA（非商業），黑客松展示可用。
隱私：畫面有人臉、車牌，data/ 不上傳。
"""

from __future__ import annotations

import argparse
import json
import random
import sys
import time
from pathlib import Path

import cv2
import numpy as np
import torch
import yaml
from PIL import Image
from torch.utils.data import DataLoader, Dataset

HERE = Path(__file__).resolve().parent
DS = HERE / "data" / "dataset"
SEG = HERE / "data" / "seg"
M2F = "facebook/mask2former-swin-large-mapillary-vistas-semantic"
COLORS = np.array([[0, 0, 0], [0, 200, 0], [200, 0, 200], [255, 255, 255], [0, 128, 255], [0, 255, 255]], np.uint8)


def cfg():
    return yaml.safe_load((HERE / "seg_classes.yaml").read_text(encoding="utf-8"))


def mask_path(img: Path) -> Path:
    return SEG / "masks" / img.parent.name / (img.stem + ".png")


def read_bgr(p) -> np.ndarray:
    return cv2.imdecode(np.fromfile(str(p), dtype=np.uint8), cv2.IMREAD_COLOR)


def write_png(p: Path, m: np.ndarray):
    p.parent.mkdir(parents=True, exist_ok=True)
    cv2.imencode(".png", m)[1].tofile(str(p))


def overlay(bgr: np.ndarray, m: np.ndarray) -> np.ndarray:
    m = cv2.resize(m, (bgr.shape[1], bgr.shape[0]), interpolation=cv2.INTER_NEAREST)
    col = COLORS[np.where(m == 255, 0, m)]
    out = bgr.copy()
    sel = (m > 0) & (m != 255)
    out[sel] = (0.5 * out[sel] + 0.5 * col[sel][:, ::-1]).astype(np.uint8)
    return out


class Imgs(Dataset):
    def __init__(self, paths):
        self.paths = paths

    def __len__(self):
        return len(self.paths)

    def __getitem__(self, i):
        bgr = read_bgr(self.paths[i])
        return Image.fromarray(cv2.cvtColor(bgr, cv2.COLOR_BGR2RGB)), str(self.paths[i])


def collate(batch):  # Windows 的 DataLoader worker 要能 pickle，不能用 lambda
    return list(zip(*batch))


def run_m2f(a, imgs):
    from transformers import AutoImageProcessor, Mask2FormerForUniversalSegmentation
    c = cfg()
    proc = AutoImageProcessor.from_pretrained(M2F)
    model = Mask2FormerForUniversalSegmentation.from_pretrained(M2F).cuda().eval()
    lut = np.zeros(256, np.uint8)  # 預設 0＝其他
    for vid, name in model.config.id2label.items():
        if name in c["vistas"]:
            lut[int(vid)] = c["vistas"][name]
    dl = DataLoader(Imgs(imgs), batch_size=a.batch, num_workers=4, collate_fn=collate)
    t0, done = time.time(), 0
    prev = SEG.parent / "seg_preview"
    for pil, paths in dl:
        inp = proc(images=list(pil), return_tensors="pt").to("cuda")
        with torch.inference_mode(), torch.autocast("cuda", dtype=torch.bfloat16):
            out = model(**inp)
        sizes = [(im.height // 2, im.width // 2) for im in pil]
        segs = proc.post_process_semantic_segmentation(out, target_sizes=sizes)
        for s, p in zip(segs, paths):
            m = lut[s.cpu().numpy().astype(np.uint8)]
            if a.preview:
                prev.mkdir(parents=True, exist_ok=True)
                cv2.imencode(".jpg", overlay(read_bgr(p), m))[1].tofile(str(prev / Path(p).name))
            else:
                write_png(mask_path(Path(p)), m)
        done += len(paths)
        if done % (a.batch * 50) < len(paths) or done == len(imgs):
            r = done / (time.time() - t0)
            print(f"{done}/{len(imgs)}  {r:.1f} 張/秒  剩約 {(len(imgs) - done) / r / 60:.0f} 分鐘", flush=True)


TACT_CAND = SEG / "tactile_cand.jsonl"
TACT_VER = SEG / "tactile_verify.jsonl"
TACT_PROMPT = """The red rectangle marks a region of the ground in a street photo of a sidewalk in Taiwan.
Which option best describes the ground inside the red rectangle? Answer with one letter only.
A. tactile paving for blind people: a strip of tiles with raised dots or raised bars (often yellow or gray)
B. plain sidewalk tiles, bricks or floor without raised dots or bars
C. painted road marking, crosswalk stripes or a drain cover
D. something else, or not clearly visible"""


def jsonl(p: Path) -> list[dict]:
    return [json.loads(l) for l in p.read_text(encoding="utf-8").splitlines() if l.strip()] if p.exists() else []


def tactile_dino(a, imgs):
    """第 1 步：Grounding DINO 找導盲磚候選框（每張圖都記錄，可中斷續跑）。"""
    import autolabel as al
    from transformers import AutoModelForZeroShotObjectDetection, AutoProcessor
    done = {r["image"] for r in jsonl(TACT_CAND)}
    imgs = [i for i in imgs if str(i) not in done]
    print(f"導盲磚候選框：待處理 {len(imgs)} 張", flush=True)
    if not imgs:
        return
    proc = AutoProcessor.from_pretrained("IDEA-Research/grounding-dino-base")
    model = AutoModelForZeroShotObjectDetection.from_pretrained("IDEA-Research/grounding-dino-base").cuda().eval()
    text = " . ".join(x.strip().lower() for x in cfg()["tactile_prompt"].split(".") if x.strip()) + " ."
    tok, heads = proc.tokenizer([text], return_tensors="pt"), al.head_words(text)
    dl = DataLoader(al.Frames(imgs, proc), batch_size=8, num_workers=4, collate_fn=al.collate)
    t0, n = time.time(), 0
    for pv, mask, bgrs, sizes, paths in dl:
        ids = {k: v.repeat(pv.shape[0], 1).cuda() for k, v in tok.items()}
        with torch.inference_mode(), torch.autocast("cuda", dtype=torch.bfloat16):
            out = model(pixel_values=pv.cuda(), pixel_mask=mask.cuda(), **ids)
        out.logits, out.pred_boxes = out.logits.float(), out.pred_boxes.float()
        res = al.dino_boxes(proc, out, ids["input_ids"], sizes, a.tactile_thr, 0.25, heads)
        with TACT_CAND.open("a", encoding="utf-8") as f:
            for (h, w), p, (bx, sc) in zip(sizes, paths, res):
                keep = []
                for (x1, y1, x2, y2), s in zip(bx.tolist(), sc.tolist()):
                    area = (x2 - x1) * (y2 - y1) / (w * h)
                    if 0.001 <= area <= 0.35 and y2 >= 0.5 * h:  # 地面上的東西：框底邊在畫面下半部
                        keep.append([round(x1, 1), round(y1, 1), round(x2, 1), round(y2, 1), round(s, 3)])
                f.write(json.dumps({"image": p, "h": h, "w": w, "boxes": keep}) + "\n")
        n += len(paths)
        if n % 800 < len(paths) or n == len(imgs):
            r = n / (time.time() - t0)
            print(f"{n}/{len(imgs)}  {r:.1f} 張/秒  剩約 {(len(imgs) - n) / r / 60:.0f} 分鐘", flush=True)


def tactile_verify():
    """第 2 步：Qwen2.5-VL 選擇題確認候選框真的是導盲磚（重用 verify_labels.py 的裁圖與提問）。"""
    import verify_labels as vl
    vl.PROMPT, vl.LETTERS, vl.MARGIN = TACT_PROMPT, "ABCD", 0.4
    done = {r["image"] for r in jsonl(TACT_VER)}
    todo = [r for r in jsonl(TACT_CAND) if r["boxes"] and r["image"] not in done]
    print(f"導盲磚複查：{len(todo)} 張、{sum(len(r['boxes']) for r in todo)} 個框", flush=True)
    if not todo:
        return
    proc, model, text, ids = vl.load_model()
    for i in range(0, len(todo), 16):
        chunk = todo[i:i + 16]
        crops = []
        for r in chunk:
            bgr = read_bgr(r["image"])
            crops += [vl.crop(bgr, b[:4]) for b in r["boxes"]]
        probs = torch.cat([vl.ask(proc, model, text, ids, crops[j:j + 32]) for j in range(0, len(crops), 32)])
        k = 0
        with TACT_VER.open("a", encoding="utf-8") as f:
            for r in chunk:
                for b in r["boxes"]:
                    j = int(probs[k].argmax()); k += 1
                    b += ["ABCD"[j], round(float(probs[k - 1][j]), 3)]
                f.write(json.dumps(r) + "\n")


def tactile_apply():
    """第 3 步：確認是導盲磚的框交給 SAM2 切形狀，落在人行道／斑馬線上的像素改成導盲磚（5）。"""
    from transformers import Sam2Model, Sam2Processor
    rows = [r for r in jsonl(TACT_VER) if any(b[5] == "A" and b[6] >= 0.5 for b in r["boxes"])]
    print(f"導盲磚：{len(rows)} 張圖有確認的框", flush=True)
    proc = Sam2Processor.from_pretrained("facebook/sam2.1-hiera-large")
    model = Sam2Model.from_pretrained("facebook/sam2.1-hiera-large").cuda().eval()
    changed = 0
    for r in rows:
        mp = mask_path(Path(r["image"]))
        if not mp.exists():
            continue
        boxes = [b[:4] for b in r["boxes"] if b[5] == "A" and b[6] >= 0.5]
        bgr = read_bgr(r["image"])
        pil = Image.fromarray(cv2.cvtColor(bgr, cv2.COLOR_BGR2RGB))
        inp = proc(images=pil, input_boxes=[boxes], return_tensors="pt").to("cuda")
        with torch.inference_mode():
            out = model(**inp, multimask_output=False)
        ms = proc.post_process_masks(out.pred_masks.cpu(), inp["original_sizes"])[0]  # (框數, 1, H, W)
        sam = ms.any(0)[0].numpy().astype(np.uint8)
        m = cv2.imdecode(np.fromfile(str(mp), dtype=np.uint8), cv2.IMREAD_UNCHANGED)
        sam = cv2.resize(sam, (m.shape[1], m.shape[0]), interpolation=cv2.INTER_NEAREST).astype(bool)
        sel = sam & np.isin(m, (1, 3))
        if sel.any():
            m[sel] = 5
            write_png(mp, m)
            changed += 1
    print(f"已在 {changed} 張 mask 補上導盲磚", flush=True)


def main() -> int:
    p = argparse.ArgumentParser(description="路面分割自動標註")
    p.add_argument("--preview", type=int, default=0)
    p.add_argument("--batch", type=int, default=4)
    p.add_argument("--seed", type=int, default=0)
    p.add_argument("--tactile", action="store_true", help="在已有 mask 上補導盲磚（DINO → Qwen2.5-VL → SAM2）")
    p.add_argument("--tactile-thr", type=float, default=0.30)
    a = p.parse_args()
    imgs = sorted((DS / "images").rglob("*.jpg"))
    if a.tactile:
        tactile_dino(a, imgs)
        tactile_verify()
        tactile_apply()
        return 0
    if a.preview:
        random.seed(a.seed)
        imgs = random.sample(imgs, a.preview)
    else:
        imgs = [i for i in imgs if not mask_path(i).exists()]
    print(f"待處理 {len(imgs)} 張", flush=True)
    if imgs:
        run_m2f(a, imgs)
    return 0


if __name__ == "__main__":
    sys.exit(main())
