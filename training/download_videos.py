"""
在另一台電腦重新取得訓練影片（經作者同意使用，見 CREDITS.md）。

影片與抽出的畫面有人臉、車牌，而且檔案很大（影片約 3 GB、畫面約 1 GB），
所以不放進 GitHub；在訓練用的電腦上用這支程式重新下載，再跑 extract_frames.py，
就會得到跟原本一樣的 4552 張畫面。

用法（在 training 資料夾執行）：
  pip install yt-dlp opencv-python numpy
  python download_videos.py
  python extract_frames.py
"""

import subprocess
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent

# 經作者「Taiwan Wanderer 台灣亂流散步」同意；企畫書最後要標註頻道（見 CREDITS.md）
VIDEOS = [
    "https://www.youtube.com/watch?v=hUljEp2hprA",  # 深入澎湖馬公中央老街、天后宮
    "https://www.youtube.com/watch?v=-hvcF2OB_MA",  # 澎湖馬公市區現況，從中正路商圈出發
]


def main() -> int:
    out = HERE / "videos"
    out.mkdir(exist_ok=True)
    cmd = [
        sys.executable, "-m", "yt_dlp",
        # 1080p、H.264、只要畫面（訓練用不到聲音，也不用另外裝 ffmpeg 合併）
        "-f", "299/bv*[height<=1080][vcodec^=avc1]",
        "--no-playlist", "--restrict-filenames",
        "-o", str(out / "magong_%(id)s.%(ext)s"),
        *VIDEOS,
    ]
    print("下載中（約 3 GB）…")
    return subprocess.call(cmd)


if __name__ == "__main__":
    sys.exit(main())
