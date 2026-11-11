"""
訓練第一步：從街景影片抽出畫面（給之後標註、訓練用）。

做的事：
  - 每隔 N 秒取一張（預設 1 秒）
  - 跳過太模糊的畫面（拉普拉斯變異數太低）
  - 跳過跟上一張幾乎一樣的畫面（停下來不動、等紅燈時）
  - 最長邊縮到 1280 像素，存成 JPG
  - 產生 summary.csv：每支影片抽了幾張、跳過幾張

用法（在 training 資料夾執行）：
  python extract_frames.py                    # 處理 videos/ 裡的所有影片
  python extract_frames.py --every 0.5        # 每 0.5 秒一張
  python extract_frames.py --blur 40          # 模糊門檻放寬（夜間影片可調低）

輸出：data/frames/<影片名稱>/<影片名稱>_000012.3s.jpg
隱私：影片與畫面可能拍到人臉、車牌，只放在這台電腦（已列入 .gitignore），不要上傳。
"""

from __future__ import annotations

import argparse
import csv
import os
import shutil
import sys
import tempfile
from pathlib import Path

import cv2
import numpy as np

HERE = Path(__file__).resolve().parent
VIDEO_EXT = {".mp4", ".mov", ".avi", ".mkv", ".3gp", ".webm", ".m4v"}


def open_video(path: Path) -> tuple[cv2.VideoCapture, Path | None]:
    """Windows 上 OpenCV 讀不了含中文的路徑：讀不到時先複製到純英文的暫存路徑。"""
    cap = cv2.VideoCapture(str(path))
    if cap.isOpened():
        return cap, None
    cap.release()
    tmp_dir = Path(tempfile.mkdtemp(prefix="wuai_vid_"))
    tmp = tmp_dir / ("video" + path.suffix.lower())
    shutil.copyfile(path, tmp)
    cap = cv2.VideoCapture(str(tmp))
    return cap, tmp_dir


def save_jpg(img: np.ndarray, out: Path, quality: int = 92) -> None:
    """cv2.imwrite 也不支援中文路徑，改用 imencode＋寫檔。"""
    ok, buf = cv2.imencode(".jpg", img, [cv2.IMWRITE_JPEG_QUALITY, quality])
    if not ok:
        raise RuntimeError(f"無法編碼 {out}")
    out.parent.mkdir(parents=True, exist_ok=True)
    buf.tofile(str(out))


def sharpness(gray: np.ndarray) -> float:
    return float(cv2.Laplacian(gray, cv2.CV_64F).var())


def thumb(gray: np.ndarray) -> np.ndarray:
    return cv2.resize(gray, (64, 48), interpolation=cv2.INTER_AREA).astype(np.int16)


def resize_max(img: np.ndarray, max_side: int) -> np.ndarray:
    h, w = img.shape[:2]
    m = max(h, w)
    if m <= max_side:
        return img
    s = max_side / m
    return cv2.resize(img, (round(w * s), round(h * s)), interpolation=cv2.INTER_AREA)


def extract(video: Path, out_dir: Path, every: float, blur: float, dup: float, max_side: int) -> dict:
    cap, tmp_dir = open_video(video)
    stats = {"video": video.name, "duration_s": 0.0, "kept": 0, "blurry": 0, "duplicate": 0, "error": ""}
    try:
        if not cap.isOpened():
            stats["error"] = "無法開啟（格式不支援？）"
            return stats
        fps = cap.get(cv2.CAP_PROP_FPS) or 30.0
        n = int(cap.get(cv2.CAP_PROP_FRAME_COUNT) or 0)
        stats["duration_s"] = round(n / fps, 1) if n else 0.0
        step = max(1, round(fps * every))
        last = None
        idx = 0
        while True:
            ok = cap.grab()
            if not ok:
                break
            if idx % step == 0:
                ok, frame = cap.retrieve()
                if not ok:
                    break
                frame = resize_max(frame, max_side)
                gray = cv2.cvtColor(frame, cv2.COLOR_BGR2GRAY)
                if sharpness(gray) < blur:
                    stats["blurry"] += 1
                else:
                    t = thumb(gray)
                    # 有明顯變化（灰階差 > 20）的區域不到 dup% 才算重複：畫面靜止但有機車經過仍會保留
                    if last is not None and float((np.abs(t - last) > 20).mean() * 100) < dup:
                        stats["duplicate"] += 1
                    else:
                        last = t
                        sec = idx / fps
                        save_jpg(frame, out_dir / f"{video.stem}_{sec:07.1f}s.jpg")
                        stats["kept"] += 1
            idx += 1
        return stats
    finally:
        cap.release()
        if tmp_dir:
            shutil.rmtree(tmp_dir, ignore_errors=True)


def main() -> int:
    p = argparse.ArgumentParser(description="從街景影片抽出畫面")
    p.add_argument("--videos", default=str(HERE / "videos"), help="影片資料夾（預設 training/videos）")
    p.add_argument("--out", default=str(HERE / "data" / "frames"), help="輸出資料夾")
    p.add_argument("--every", type=float, default=1.0, help="每幾秒取一張（預設 1）")
    p.add_argument("--blur", type=float, default=60.0, help="模糊門檻，越低越寬鬆（預設 60）")
    p.add_argument("--dup", type=float, default=2.0, help="重複門檻：畫面變化不到幾 %% 算重複，越低越寬鬆（預設 2）")
    p.add_argument("--max-side", type=int, default=1280, help="最長邊縮到幾像素（預設 1280）")
    p.add_argument("--skip-existing", action="store_true", help="已經抽過的影片（輸出資料夾有圖）跳過，新增影片時用")
    a = p.parse_args()

    vdir = Path(a.videos)
    videos = sorted(f for f in vdir.rglob("*") if f.suffix.lower() in VIDEO_EXT) if vdir.exists() else []
    if not videos:
        print(f"找不到影片。請把影片放進：{vdir}")
        return 1
    out = Path(a.out)
    rows = []
    old_rows = []
    summary = out / "summary.csv"
    if a.skip_existing:
        if summary.exists():
            with open(summary, newline="", encoding="utf-8-sig") as f:
                old_rows = list(csv.DictReader(f))
        done = {r["video"] for r in old_rows}
        videos = [v for v in videos if not (v.name in done and any((out / v.stem).glob("*.jpg")))]
        old_rows = [r for r in old_rows if r["video"] not in {v.name for v in videos}]
        if not videos:
            print("全部影片都已抽過。")
            return 0
    for v in videos:
        print(f"處理 {v.name} …", flush=True)
        s = extract(v, out / v.stem, a.every, a.blur, a.dup, a.max_side)
        rows.append(s)
        msg = s["error"] or f"{s['duration_s']} 秒影片 → 保留 {s['kept']} 張（模糊 {s['blurry']}、重複 {s['duplicate']}）"
        print("  " + msg, flush=True)
    out.mkdir(parents=True, exist_ok=True)
    rows = old_rows + rows
    with open(summary, "w", newline="", encoding="utf-8-sig") as f:
        w = csv.DictWriter(f, fieldnames=list(rows[0].keys()))
        w.writeheader()
        w.writerows(rows)
    total = sum(int(r["kept"]) for r in rows)
    print(f"\n完成：共 {len(rows)} 支影片、{total} 張，存在 {out}")
    print("下一步：python autolabel.py（自動預先標註），再用標註工具人工檢查。")
    return 0


if __name__ == "__main__":
    sys.exit(main())
