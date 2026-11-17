"""
v2 樓梯、斜坡標註的第二道確認，並寫進偵測標註。

第一道（verify_labels.py --set stairs）是選擇題：往上樓梯／往下樓梯／高低差／斜坡／平地…
抽查第一道的結果（每種答案 48 框，人看過）：
  - 答「往上樓梯」：約 85% 真的是樓梯 → 可用
  - 答「往下樓梯」：約一半根本不是樓梯（車站入口、路面、店面），上下方向也不可靠
  - 答「高低差」：幾乎什麼長條都答（平的人行道、自行車道塗裝、黃線、牆），約 4 成正確 → 不採用
  - 答「斜坡」：金屬斜坡、有扶手的坡道多數正確，但綠色自行車道常被當成斜坡，約 55～60%
所以 v2 決定（第二道確認後再抽查：樓梯約 80% 正確、斜坡仍只有約一半 → 斜坡也先不放）：
  - 往上、往下合併成一類「樓梯」（stairs）：方向現有影片判斷不了，硬分兩類只會學到錯的標註
  - 高低差（curb）不放進偵測模型：路緣由路面分割模型負責；騎樓單階高低差要等自己拍的影片
  - 樓梯、斜坡再問一次「是／否」（第二道），只留有把握的

用法（在 training 資料夾執行）：
  python stairs_labels.py confirm   # 第二道確認，結果寫進 data/verify_stairs_confirm.jsonl
  python stairs_labels.py audit     # 抽樣畫出保留的框（data/verify_audit_stairs/，只在本機看）
  python stairs_labels.py apply     # 寫進標註（先把原標註備份到 data/dataset/labels_v1/）
"""

from __future__ import annotations

import argparse
import json
import random
import shutil
import sys
from collections import Counter
from pathlib import Path

import cv2
import numpy as np
import torch
from torchvision.ops import nms

import verify_labels as vl

HERE = Path(__file__).resolve().parent
DS = HERE / "data" / "dataset"
FIRST = HERE / "data" / "verify_stairs.jsonl"
OUT = HERE / "data" / "verify_stairs_confirm.jsonl"
STAIRS, RAMP = 10, 11  # 新的類別 id（classes.yaml v2）
FIRST_MAP = {"A": STAIRS, "B": STAIRS, "D": RAMP}  # 第一道的答案 → 新類別
FIRST_MIN = 0.5
KEEP_MIN = 0.6  # 第二道「是」的機率至少這麼多才保留
APPLY = {STAIRS}  # 寫進標註的類別（斜坡第二道確認後仍只有約一半正確，先不放）
QUESTIONS = {
    STAIRS: """Look at the red rectangle in this street photo.
Does the red rectangle contain a staircase with at least two steps (going up or going down)?
Answer with one letter only.
A. yes
B. no""",
    RAMP: """Look at the red rectangle in this street photo.
Does the red rectangle contain a ramp: an inclined walking or wheelchair surface that slopes up or down?
A flat sidewalk, a painted bike lane, or a flat floor is NOT a ramp.
Answer with one letter only.
A. yes
B. no""",
}


def jsonl(p: Path) -> list[dict]:
    return [json.loads(l) for l in p.read_text(encoding="utf-8").splitlines() if l.strip()] if p.exists() else []


def first_pass_boxes() -> list[dict]:
    """第一道答成樓梯／斜坡的框，同一張圖同類別重疊（IoU>0.5）的只留機率最高的。"""
    items = []
    for r in jsonl(FIRST):
        cand = [(FIRST_MAP[b["answer"]], b["box"], b["prob"]) for b in r["boxes"]
                if b.get("answer") in FIRST_MAP and b["prob"] >= FIRST_MIN]
        boxes = []
        for c in (STAIRS, RAMP):
            cc = [x for x in cand if x[0] == c]
            if cc:
                keep = nms(torch.tensor([x[1] for x in cc]), torch.tensor([x[2] for x in cc]), 0.5).tolist()
                boxes += [dict(cls=c, box=cc[k][1], first=round(cc[k][2], 3)) for k in keep]
        if boxes:
            items.append(dict(image=r["image"], h=r["h"], w=r["w"], boxes=boxes))
    return items


def cmd_confirm(a) -> int:
    items = first_pass_boxes()
    done = {r["image"] for r in jsonl(OUT)}
    todo = [it for it in items if it["image"] not in done]
    print(f"第一道保留 {len(items)} 張圖 {sum(len(i['boxes']) for i in items)} 框；待確認 {len(todo)} 張", flush=True)
    if not todo:
        return 0
    vl.MARGIN, vl.LETTERS = 0.6, "AB"
    loaded = {}
    for c, q in QUESTIONS.items():
        vl.PROMPT = q
        if not loaded:
            proc, model, text, ids = vl.load_model()
            loaded["m"] = (proc, model, ids)
        proc, model, ids = loaded["m"]
        msgs = [{"role": "user", "content": [{"type": "image"}, {"type": "text", "text": q}]}]
        loaded[c] = proc.apply_chat_template(msgs, tokenize=False, add_generation_prompt=True)
    proc, model, ids = loaded["m"]
    for i in range(0, len(todo), 16):
        chunk = todo[i:i + 16]
        for c in (STAIRS, RAMP):
            crops, refs = [], []
            for it in chunk:
                bgr = None
                for b in it["boxes"]:
                    if b["cls"] == c:
                        bgr = bgr if bgr is not None else cv2.imdecode(np.fromfile(it["image"], np.uint8), 1)
                        crops.append(vl.crop(bgr, b["box"])); refs.append(b)
            for j in range(0, len(crops), 32):
                p = vl.ask(proc, model, loaded[c], ids, crops[j:j + 32])
                for b, q in zip(refs[j:j + 32], p):
                    b["yes"] = round(float(q[0]), 3)
        with OUT.open("a", encoding="utf-8") as f:
            for it in chunk:
                f.write(json.dumps(it) + "\n")
        if (i // 16) % 20 == 0:
            print(f"{min(i + 16, len(todo))}/{len(todo)} 張", flush=True)
    return 0


def kept(r: dict) -> list[dict]:
    return [b for b in r["boxes"] if b.get("yes", 0) >= KEEP_MIN]


def cmd_audit(a) -> int:
    rows = jsonl(OUT)
    out = HERE / "data" / "verify_audit_stairs"
    out.mkdir(parents=True, exist_ok=True)
    vl.MARGIN = 0.6
    random.seed(a.seed)
    for c, name in ((STAIRS, "stairs"), (RAMP, "ramp")):
        for tag, sel in (("kept", lambda b: b.get("yes", 0) >= KEEP_MIN), ("dropped", lambda b: b.get("yes", 0) < KEEP_MIN)):
            pool = [(r["image"], b) for r in rows for b in r["boxes"] if b["cls"] == c and sel(b)]
            pick = random.sample(pool, min(48, len(pool)))
            tiles = []
            for img, b in pick:
                bgr = cv2.imdecode(np.fromfile(img, np.uint8), 1)
                t = cv2.cvtColor(np.array(vl.crop(bgr, b["box"])), cv2.COLOR_RGB2BGR)
                s = 200 / max(t.shape[:2]); t = cv2.resize(t, (round(t.shape[1] * s), round(t.shape[0] * s)))
                tile = np.full((200, 200, 3), 40, np.uint8); tile[: t.shape[0], : t.shape[1]] = t
                cv2.putText(tile, f"{len(tiles)} {b['yes']:.2f}", (3, 18), cv2.FONT_HERSHEY_SIMPLEX, 0.55, (0, 255, 255), 2)
                tiles.append(tile)
            while len(tiles) % 8:
                tiles.append(np.zeros((200, 200, 3), np.uint8))
            if tiles:
                cv2.imencode(".jpg", np.vstack([np.hstack(tiles[i:i + 8]) for i in range(0, len(tiles), 8)]))[1].tofile(
                    str(out / f"confirm_{name}_{tag}.jpg"))
            print(f"{name} {tag}：{len(pool)} 框")
    return 0


def cmd_apply(a) -> int:
    first_imgs = {r["image"] for r in first_pass_boxes()}
    done = {r["image"] for r in jsonl(OUT)}
    if first_imgs - done:
        raise SystemExit(f"還有 {len(first_imgs - done)} 張圖沒做第二道確認，先跑 confirm")
    backup = DS / "labels_v1"
    if not backup.exists():
        shutil.copytree(DS / "labels", backup)
        print(f"原標註已備份到 {backup}")
    res = {r["image"]: r for r in jsonl(OUT)}
    cnt = Counter()
    for img in sorted((DS / "images").rglob("*.jpg")):
        f = DS / "labels" / img.parent.name / (img.stem + ".txt")
        old = f.read_text(encoding="utf-8").splitlines() if f.exists() else []
        lines = [l for l in old if l.split() and int(l.split()[0]) < STAIRS]
        r = res.get(str(img))
        if r:
            h, w = r["h"], r["w"]
            for b in kept(r):
                if b["cls"] not in APPLY:
                    continue
                x1, y1, x2, y2 = b["box"]
                lines.append(f"{b['cls']} {(x1 + x2) / 2 / w:.6f} {(y1 + y2) / 2 / h:.6f} {(x2 - x1) / w:.6f} {(y2 - y1) / h:.6f}")
                cnt[(img.parent.name, b["cls"])] += 1
        f.write_text("\n".join(lines) + ("\n" if lines else ""), encoding="utf-8")
    for cache in (DS / "labels").glob("*.cache"):
        cache.unlink()
    summary = {f"{s}/{'stairs' if c == STAIRS else 'ramp'}": n for (s, c), n in sorted(cnt.items())}
    summary.update(first_min=FIRST_MIN, keep_min=KEEP_MIN)
    (HERE / "runs" / "stairs_labels_summary.json").write_text(json.dumps(summary, indent=2), encoding="utf-8")
    print(json.dumps(summary, indent=2))
    return 0


def main() -> int:
    p = argparse.ArgumentParser(description="v2 樓梯、斜坡標註")
    p.add_argument("cmd", choices=["confirm", "audit", "apply"])
    p.add_argument("--seed", type=int, default=0)
    a = p.parse_args()
    return {"confirm": cmd_confirm, "audit": cmd_audit, "apply": cmd_apply}[a.cmd](a)


if __name__ == "__main__":
    sys.exit(main())
