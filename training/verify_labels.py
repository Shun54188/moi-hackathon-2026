"""
v1 弱類別標註複查：用視覺語言模型（Qwen2.5-VL-7B）逐框判斷，剔除 Grounding DINO 的誤判。

為什麼：v0 抽查（每類隨機 48 個框）發現 DINO 只看外形與文字：
  - 圍籬：約 7 成其實是店家鐵捲門、窗戶鐵窗、廟門、牆
  - 垃圾桶：配電箱、郵筒、腳踏車架、石墩
  - 雜物：店內展示櫃、花台、配電箱
  - 攤販桌椅：大致正確（約 75%）
做法：每個候選框裁成小圖（保留周圍環境、畫紅框），問模型一題選擇題（A～I），
只看第一個字的機率（不生成文字，比較快）。答案是 A～D 就改標成對應類別，其他（鐵捲門、配電箱、植物…）丟掉。

候選框 = v0 標註裡的弱類別框 ∪ autolabel.py --candidates 的新候選框（門檻較低、提示詞較多）。

用法（在 training 資料夾執行）：
  python verify_labels.py run      # 對所有候選框問模型，結果寫進 data/verify.jsonl（可中斷，再執行會接著做）
  python verify_labels.py audit    # 抽樣畫出模型的答案（data/verify_audit/，只在本機看，有人臉不要上傳）
  python verify_labels.py apply    # 依結果改寫標註（先把原標註備份到 data/dataset/labels_v0/）
  python verify_labels.py run --set stairs   # v2：樓梯、高低差、斜坡（候選框 data/candidates_stairs.jsonl）

授權：Qwen2.5-VL-7B-Instruct 是 Apache-2.0。
"""

from __future__ import annotations

import argparse
import json
import random
import shutil
import sys
import time
from collections import Counter, defaultdict
from pathlib import Path

import cv2
import numpy as np
import torch
from PIL import Image
from torch.utils.data import DataLoader, Dataset
from torchvision.ops import box_iou, nms

HERE = Path(__file__).resolve().parent
DS = HERE / "data" / "dataset"
CAND = HERE / "data" / "candidates.jsonl"
OUT = HERE / "data" / "verify.jsonl"
WEAK = (5, 7, 8, 9)  # goods, trash_bin, barrier, stall
SIGN = 4
MODEL = "Qwen/Qwen2.5-VL-7B-Instruct"
CROP = 448

PROMPT = """The red rectangle marks one object in a street photo of a sidewalk or shop arcade in Taiwan.
Which option best describes the object inside the red rectangle? Answer with one letter only.
A. cardboard boxes, crates, sacks, bags, piled goods or clutter
B. trash can, garbage bin or recycling bin
C. construction fence, barricade, traffic barrier, or a railing/fence along a road or sidewalk
D. table, chair, stool, shelf, display rack or street-vendor stall
E. rolling shutter door, window grille, gate, door, pillar or wall
F. electrical or utility cabinet, mailbox, vending machine or other machine
G. plant, planter or flower pot
H. vehicle, scooter, bicycle or person
I. something else, or not clearly visible"""
LETTERS = "ABCDEFGHI"
LETTER_CLASS = {"A": 5, "B": 7, "C": 8, "D": 9}
MIN_PROB = 0.5
# 改成別的類別風險較高，要更有把握才改；抽查發現疊起來的塑膠凳常被答成 B（垃圾桶）→ 桌椅不改成垃圾桶
RELABEL_PROB = 0.8
NO_RELABEL = {(9, 7)}
MARGIN = 0.3  # 裁圖時框外保留的環境（框長邊的比例）
SIGN_RULE = True  # 和既有招牌框重疊一半以上的丟掉
BACKUP = "labels_v0"
SUMMARY = "verify_summary.json"
AUDIT = "verify_audit"

# v2（11-17）：樓梯、高低差、斜坡。DINO 分不出上下樓梯，由模型看周圍環境判斷方向，
# 所以裁圖保留較多環境；四類之間互相改類別是預期中的事（例如往上↔往下），門檻放寬。
SETS = {
    "weak": {},
    "stairs": dict(
        CAND=HERE / "data" / "candidates_stairs.jsonl",
        OUT=HERE / "data" / "verify_stairs.jsonl",
        WEAK=(10, 11, 12, 13),
        PROMPT="""The red rectangle marks a region in a street photo of a sidewalk or shop arcade in Taiwan, taken by a person walking forward.
Which option best describes what is inside the red rectangle? Answer with one letter only.
A. stairs going up: two or more steps rising away from the camera
B. stairs going down: two or more steps descending away from the camera, seen from above
C. a single step, a curb, or a raised edge where the ground level changes
D. a ramp or sloped walkway
E. flat ground, floor, road or crosswalk with no level change
F. a wall, door, shop front, railing, escalator or furniture
G. a vehicle, person or other object
H. something else, or not clearly visible""",
        LETTERS="ABCDEFGH",
        LETTER_CLASS={"A": 10, "B": 11, "C": 12, "D": 13},
        RELABEL_PROB=0.6,
        NO_RELABEL=set(),
        MARGIN=0.6,
        SIGN_RULE=False,
        BACKUP="labels_v1",
        SUMMARY="verify_stairs_summary.json",
        AUDIT="verify_audit_stairs",
    ),
}


def label_file(img: Path) -> Path:
    return DS / "labels" / img.parent.name / (img.stem + ".txt")


def read_labels(img: Path, h: int, w: int):
    f = label_file(img)
    rows = []
    if f.exists():
        for line in f.read_text(encoding="utf-8").splitlines():
            p = line.split()
            if p:
                c, cx, cy, bw, bh = int(p[0]), *map(float, p[1:5])
                rows.append((c, (cx - bw / 2) * w, (cy - bh / 2) * h, (cx + bw / 2) * w, (cy + bh / 2) * h))
    return rows


def gather() -> list[dict]:
    """每張圖的候選框：v0 弱類別標註（src=v0）＋新候選框（src=dino），同類別 IoU>0.6 的只留一個。"""
    items = []
    for line in CAND.read_text(encoding="utf-8").splitlines():
        if not line.strip():
            continue
        r = json.loads(line)
        img, h, w = Path(r["image"]), r["h"], r["w"]
        boxes = [dict(cls=c, box=[x1, y1, x2, y2], src="v0", score=1.0)
                 for c, x1, y1, x2, y2 in read_labels(img, h, w) if c in WEAK]
        for c, x1, y1, x2, y2, s in r["boxes"]:
            nb = [x1, y1, x2, y2]
            same = [b["box"] for b in boxes if b["cls"] == c]
            if same and float(box_iou(torch.tensor([nb]), torch.tensor(same)).max()) > 0.6:
                continue
            boxes.append(dict(cls=c, box=nb, src="dino", score=s))
        if boxes:
            items.append(dict(image=str(img), h=h, w=w, boxes=boxes))
    return items


def crop(bgr: np.ndarray, box) -> Image.Image:
    H, W = bgr.shape[:2]
    x1, y1, x2, y2 = box
    m = max(MARGIN * max(x2 - x1, y2 - y1), 24)
    X1, Y1, X2, Y2 = int(max(0, x1 - m)), int(max(0, y1 - m)), int(min(W, x2 + m)), int(min(H, y2 + m))
    c = bgr[Y1:Y2, X1:X2].copy()
    s = CROP / max(c.shape[:2])
    c = cv2.resize(c, (max(28, round(c.shape[1] * s)), max(28, round(c.shape[0] * s))))
    t = max(2, round(3 * CROP / 448))
    cv2.rectangle(c, (round((x1 - X1) * s), round((y1 - Y1) * s)), (round((x2 - X1) * s), round((y2 - Y1) * s)),
                  (0, 0, 255), t)
    return Image.fromarray(cv2.cvtColor(c, cv2.COLOR_BGR2RGB))


class Crops(Dataset):
    def __init__(self, items):
        self.items = items

    def __len__(self):
        return len(self.items)

    def __getitem__(self, i):
        it = self.items[i]
        bgr = cv2.imdecode(np.fromfile(it["image"], dtype=np.uint8), cv2.IMREAD_COLOR)
        return it, [crop(bgr, b["box"]) for b in it["boxes"]]


def load_model():
    from transformers import AutoModelForImageTextToText, AutoProcessor
    proc = AutoProcessor.from_pretrained(MODEL, min_pixels=128 * 28 * 28, max_pixels=CROP * CROP)
    proc.tokenizer.padding_side = "left"
    model = AutoModelForImageTextToText.from_pretrained(MODEL, dtype=torch.bfloat16).to("cuda").eval()
    msgs = [{"role": "user", "content": [{"type": "image"}, {"type": "text", "text": PROMPT}]}]
    text = proc.apply_chat_template(msgs, tokenize=False, add_generation_prompt=True)
    ids = [proc.tokenizer.encode(L, add_special_tokens=False) for L in LETTERS]
    assert all(len(x) == 1 for x in ids), ids
    return proc, model, text, torch.tensor([x[0] for x in ids], device="cuda")


@torch.inference_mode()
def ask(proc, model, text, letter_ids, imgs: list[Image.Image]):
    inp = proc(text=[text] * len(imgs), images=imgs, return_tensors="pt", padding=True).to("cuda")
    logits = model(**inp, logits_to_keep=1).logits[:, -1, :]
    return torch.softmax(logits[:, letter_ids].float(), -1).cpu()


def cmd_run(a) -> int:
    items = gather()
    done = set()
    if OUT.exists():
        done = {json.loads(l)["image"] for l in OUT.read_text(encoding="utf-8").splitlines() if l.strip()}
    todo = [it for it in items if it["image"] not in done]
    nbox = sum(len(it["boxes"]) for it in todo)
    print(f"候選框：{len(items)} 張圖、待複查 {len(todo)} 張 {nbox} 個框（已完成 {len(done)} 張）", flush=True)
    if not todo:
        return 0
    proc, model, text, letter_ids = load_model()
    dl = DataLoader(Crops(todo), batch_size=None, num_workers=a.workers, prefetch_factor=8 if a.workers else None)
    buf_items, buf_imgs, t0, nb = [], [], time.time(), 0

    def flush():
        nonlocal nb
        if not buf_imgs:
            return
        probs = torch.cat([ask(proc, model, text, letter_ids, buf_imgs[i:i + a.batch])
                           for i in range(0, len(buf_imgs), a.batch)])
        k = 0
        with OUT.open("a", encoding="utf-8") as f:
            for it in buf_items:
                for b in it["boxes"]:
                    p = probs[k]; k += 1
                    j = int(p.argmax())
                    b["answer"], b["prob"] = LETTERS[j], round(float(p[j]), 3)
                f.write(json.dumps(it) + "\n")
        nb += len(buf_imgs)
        buf_items.clear(); buf_imgs.clear()
        el = time.time() - t0
        print(f"{nb}/{nbox} 框  {nb / el:.1f} 框/秒  剩約 {(nbox - nb) / (nb / el) / 60:.0f} 分鐘", flush=True)

    for it, crops in dl:
        buf_items.append(it); buf_imgs.extend(crops)
        if len(buf_imgs) >= a.batch * 8:
            flush()
    flush()
    return 0


def results() -> list[dict]:
    return [json.loads(l) for l in OUT.read_text(encoding="utf-8").splitlines() if l.strip()]


def cmd_audit(a) -> int:
    """每個「原本類別」抽 48 框畫成總覽圖，左上角寫模型答案與機率，給人判斷模型答得對不對。"""
    res = results()
    by = defaultdict(list)
    for it in res:
        for b in it["boxes"]:
            if a.src in ("all", b["src"]):
                by[b["cls"]].append((it["image"], b))
    out = HERE / "data" / AUDIT
    out.mkdir(parents=True, exist_ok=True)
    random.seed(a.seed)
    for c in WEAK:
        pick = random.sample(by[c], min(48, len(by[c])))
        tiles = []
        for img, b in pick:
            bgr = cv2.imdecode(np.fromfile(img, dtype=np.uint8), cv2.IMREAD_COLOR)
            t = cv2.cvtColor(np.array(crop(bgr, b["box"])), cv2.COLOR_RGB2BGR)
            s = 200 / max(t.shape[:2]); t = cv2.resize(t, (round(t.shape[1] * s), round(t.shape[0] * s)))
            tile = np.full((200, 200, 3), 40, np.uint8); tile[: t.shape[0], : t.shape[1]] = t
            col = (0, 255, 0) if LETTER_CLASS.get(b["answer"]) == c else (0, 255, 255) if b["answer"] in LETTER_CLASS else (0, 0, 255)
            cv2.putText(tile, f"{len(tiles)} {b['answer']} {b['prob']:.2f}", (3, 18), cv2.FONT_HERSHEY_SIMPLEX, 0.55, col, 2)
            tiles.append(tile)
        while len(tiles) % 8:
            tiles.append(np.zeros((200, 200, 3), np.uint8))
        sheet = np.vstack([np.hstack(tiles[i:i + 8]) for i in range(0, len(tiles), 8)])
        cv2.imwrite(str(out / f"class{c}_{a.src}.jpg"), sheet, [cv2.IMWRITE_JPEG_QUALITY, 80])
        cnt = Counter(b["answer"] for _, b in by[c])
        print(f"類別 {c}（{a.src}）共 {len(by[c])} 框，答案分布：" + " ".join(f"{k}:{cnt[k]}" for k in LETTERS))
    print(f"總覽圖在 {out}")
    return 0


def cmd_apply(a) -> int:
    res = {it["image"]: it for it in results()}
    cand_imgs = {json.loads(l)["image"] for l in CAND.read_text(encoding="utf-8").splitlines() if l.strip()}
    imgs = sorted((DS / "images").rglob("*.jpg"))
    missing = [i for i in imgs if str(i) not in cand_imgs]
    if missing:
        raise SystemExit(f"有 {len(missing)} 張圖還沒產生候選框，先跑完 autolabel.py --candidates")
    unverified = [i for i, it in res.items() if any("answer" not in b for b in it["boxes"])]
    if unverified:
        raise SystemExit(f"有 {len(unverified)} 張圖還沒複查完，先跑完 verify_labels.py run")
    backup = DS / BACKUP
    if not backup.exists():
        shutil.copytree(DS / "labels", backup)
        print(f"原標註已備份到 {backup}")
    before, after, stat = Counter(), Counter(), Counter()
    for img in imgs:
        it = res.get(str(img))
        f = label_file(img)
        bgr_hw = (it["h"], it["w"]) if it else None
        old = f.read_text(encoding="utf-8").splitlines() if f.exists() else []
        keep = [l for l in old if l.split() and int(l.split()[0]) not in WEAK]
        for l in old:
            if l.split() and int(l.split()[0]) in WEAK:
                before[int(l.split()[0])] += 1
        new = []
        if it:
            h, w = bgr_hw
            cand = []
            for b in it["boxes"]:
                c = LETTER_CLASS.get(b["answer"])
                if c is None or b["prob"] < MIN_PROB:
                    kind = "drop"
                elif c == b["cls"]:
                    kind = "keep"
                elif b["prob"] >= RELABEL_PROB and (b["cls"], c) not in NO_RELABEL:
                    kind = "relabel"
                else:
                    kind = "drop"
                stat[(b["src"], kind)] += 1
                if kind != "drop":
                    cand.append((c, b["box"], b["prob"]))
            # 抽查發現 A 字立牌偶爾被答成 D（桌椅、貨架）：和既有「招牌」框重疊一半以上的丟掉
            signs = [r[1:] for r in read_labels(img, h, w) if r[0] == SIGN]
            if cand and signs and SIGN_RULE:
                ov = box_iou(torch.tensor([x[1] for x in cand]), torch.tensor(signs)).max(1).values
                for x, o in zip(cand, ov.tolist()):
                    if o > 0.5:
                        stat[("sign_overlap", "drop")] += 1
                cand = [x for x, o in zip(cand, ov.tolist()) if o <= 0.5]
            if cand:
                bt = torch.tensor([x[1] for x in cand]); st = torch.tensor([x[2] for x in cand])
                for j in nms(bt, st, 0.6).tolist():  # 不分類別：同一個物體只留一個框
                    c, (x1, y1, x2, y2), _ = cand[j]
                    after[c] += 1
                    new.append(f"{c} {(x1 + x2) / 2 / w:.6f} {(y1 + y2) / 2 / h:.6f} {(x2 - x1) / w:.6f} {(y2 - y1) / h:.6f}")
        f.parent.mkdir(parents=True, exist_ok=True)
        f.write_text("\n".join(keep + new) + ("\n" if keep or new else ""), encoding="utf-8")
    for cache in (DS / "labels").glob("*.cache"):
        cache.unlink()
    import yaml
    names = {int(k): v for k, v in yaml.safe_load((HERE / "classes.yaml").read_text(encoding="utf-8"))["names"].items()}
    print("框數（全部 split）：" + "、".join(f"{names[c]} {before[c]}→{after[c]}" for c in WEAK))
    print("候選框處理：" + "、".join(f"{s}/{k} {n}" for (s, k), n in sorted(stat.items())))
    summary = {"before": {names[c]: before[c] for c in WEAK}, "after": {names[c]: after[c] for c in WEAK},
               "decisions": {f"{s}/{k}": n for (s, k), n in sorted(stat.items())}, "min_prob": MIN_PROB, "relabel_prob": RELABEL_PROB, "model": MODEL}
    (HERE / "runs" / SUMMARY).write_text(json.dumps(summary, ensure_ascii=False, indent=2), encoding="utf-8")
    return 0


def main() -> int:
    p = argparse.ArgumentParser(description="弱類別標註複查（Qwen2.5-VL）")
    p.add_argument("cmd", choices=["run", "audit", "apply"])
    p.add_argument("--set", default="weak", choices=list(SETS), help="weak：v1 弱類別；stairs：v2 樓梯、高低差、斜坡")
    p.add_argument("--batch", type=int, default=32)
    p.add_argument("--workers", type=int, default=4)
    p.add_argument("--src", default="v0", choices=["v0", "dino", "all"], help="audit 抽樣的來源")
    p.add_argument("--seed", type=int, default=1)
    a = p.parse_args()
    # 依 --set 換掉上方的模組層級設定（題目、類別、檔名）
    globals().update(SETS[a.set])
    return {"run": cmd_run, "audit": cmd_audit, "apply": cmd_apply}[a.cmd](a)


if __name__ == "__main__":
    sys.exit(main())
