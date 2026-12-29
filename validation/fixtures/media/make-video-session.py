"""文件名：make-video-session.py
模块：视频设备回归。职责：在 build 下重建双音轨、长片、画幅和字幕夹具，不接触设备。

从项目根目录运行 python validation/fixtures/media/make-video-session.py。
仅验证机需要 Pillow 和 ffmpeg（或 imageio-ffmpeg）。将输出目录中的文件推送到
隔离 QA 包外部 files/qa-fixtures/video-b/，供 VideoSessionInstrumentation 使用。
"""
import hashlib
from pathlib import Path
import shutil
import subprocess

from PIL import Image, ImageDraw, ImageFont


def make_video(folder, ffmpeg, name, width, height):
    """四角用于检查裁切，圆环用于辨认拉伸；宽片两条静音轨只用语言区分。"""
    color = {"white": "white", "dark": "black"}.get(name, "#205A6A")
    image = Image.new("RGB", (width, height), color)
    draw = ImageDraw.Draw(image)
    if name == "bars":
        for y in (0, height - 44):
            draw.rectangle((0, y, width, y + 44), "black")
    for x in (0, width - 24):
        for y in (0, height - 24):
            draw.rectangle((x, y, x + 23, y + 23), "#FF7040")
    if name not in ("white", "dark"):
        x, y = width // 2, height // 2
        draw.ellipse((x - 40, y - 40, x + 40, y + 40), outline="#EED399", width=4)
        try:
            font = ImageFont.truetype("arial.ttf", 18)
        except OSError:
            font = ImageFont.load_default()
        draw.text((x, height - 58), f"OpenLeaf    {width} x {height}", fill="white", anchor="mm", font=font)
    frame = folder / (name + ".png")
    image.save(frame)
    audio = []
    if name == "wide":
        audio = ["-f", "lavfi", "-i", "anullsrc=r=24000:cl=mono", "-map", "0:v", "-map", "1:a",
                 "-map", "1:a", "-metadata:s:a:0", "language=eng", "-metadata:s:a:1", "language=zho",
                 "-c:a", "aac"]
    subprocess.run([ffmpeg, "-loglevel", "error", "-y", "-loop", "1", "-framerate",
                    "1" if name == "long" else "10", "-i", str(frame), *audio, "-pix_fmt", "yuv420p",
                    "-c:v", "libx264", "-preset", "ultrafast", "-g", "10", "-t",
                    "7205" if name == "long" else "95", "-movflags", "faststart",
                    str(frame.with_suffix(".mp4"))], check=True)


def main():
    folder = Path(__file__).resolve().parents[3] / "build" / "video-session" / "fixtures"
    folder.mkdir(parents=True, exist_ok=True)
    ffmpeg = shutil.which("ffmpeg")
    if not ffmpeg:
        from imageio_ffmpeg import get_ffmpeg_exe
        ffmpeg = get_ffmpeg_exe()
    for name, width, height in [
        ("wide", 640, 360), ("portrait", 360, 640), ("std", 480, 360), ("scope", 956, 400),
        ("bars", 640, 360), ("white", 640, 360), ("dark", 640, 360), ("long", 320, 180),
    ]:
        make_video(folder, ffmpeg, name, width, height)
    make_player_color(folder, ffmpeg)
    (folder / "b.vtt").write_text("WEBVTT\n\n00:00:00.000 --> 00:01:20.000\nOpenLeaf VTT\n", encoding="utf8")
    (folder / "b.srt").write_text("1\n00:00:00,000 --> 00:01:20,000\nOpenLeaf SRT\n", encoding="utf8")
    for path in sorted(folder.iterdir()):
        if path.suffix in {".mp4", ".vtt", ".srt"}:
            print(path.name, hashlib.sha256(path.read_bytes()).hexdigest())


def make_player_color(folder, ffmpeg):
    """同一片源在两秒处由暖红切为蓝色，供 frameColor 验证连续播放与暂停定位。"""
    subprocess.run([ffmpeg, "-loglevel", "error", "-y",
                    "-f", "lavfi", "-i", "color=c=0xc63c24:s=640x360:r=10:d=2",
                    "-f", "lavfi", "-i", "color=c=0x245edd:s=640x360:r=10:d=12",
                    "-filter_complex", "[0:v][1:v]concat=n=2:v=1:a=0", "-c:v", "libx264",
                    "-g", "10", "-pix_fmt", "yuv420p", str(folder / "player-color.mp4")], check=True)


if __name__ == "__main__":
    main()
