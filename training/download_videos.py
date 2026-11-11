"""
在另一台電腦重新取得訓練影片（經作者同意使用，見 CREDITS.md）。

影片與抽出的畫面有人臉、車牌，而且檔案很大（影片約 9 GB），
所以不放進 GitHub；在訓練用的電腦上用這支程式重新下載，再跑 extract_frames.py。

用法（在 training 資料夾執行）：
  pip install yt-dlp opencv-python numpy
  python download_videos.py                  # 下載全部（已下載的會跳過）
  python download_videos.py ZnYsvjvxyP8      # 只下載指定的影片 id

新增影片：先取得作者同意、記進 CREDITS.md，再加到下面的 VIDEOS。
"""

import subprocess
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent

# (影片 id, 檔名前綴)。授權與標註條件見 CREDITS.md
VIDEOS = [
    # Taiwan Wanderer 台灣亂流散步（企畫書最後要標註頻道）
    ("hUljEp2hprA", "magong"),   # 深入澎湖馬公中央老街、天后宮
    ("-hvcF2OB_MA", "magong"),   # 澎湖馬公市區現況，從中正路商圈出發
    ("ZnYsvjvxyP8", "taipei"),   # 台北西門町
    ("XwNGQNQUF4E", "taipei"),   # 台北車站前商圈
    # Taiwan Walker（企畫書最後要標註頻道）
    ("1Q6Kpw70pcU", "taipei"),   # 台北東區小巷
]


def main() -> int:
    out = HERE / "videos"
    out.mkdir(exist_ok=True)
    only = set(sys.argv[1:])
    rc = 0
    for vid, prefix in VIDEOS:
        if only and vid not in only:
            continue
        cmd = [
            sys.executable, "-m", "yt_dlp",
            # 1080p、H.264、只要畫面（訓練用不到聲音，也不用另外裝 ffmpeg 合併）
            "-f", "299/137/bv*[height<=1080][vcodec^=avc1]",
            "--no-playlist", "--restrict-filenames",
            # 多段同時下載：單線常被限速到 0.5 MB/s 左右
            "--concurrent-fragments", "8",
            "-o", str(out / f"{prefix}_%(id)s.%(ext)s"),
            f"https://www.youtube.com/watch?v={vid}",
        ]
        print(f"下載 {prefix}_{vid} …", flush=True)
        rc = subprocess.call(cmd) or rc
    return rc


if __name__ == "__main__":
    sys.exit(main())
