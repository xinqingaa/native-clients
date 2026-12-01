#!/usr/bin/env python3
"""Generate the local Harbor media corpus from reproducible artwork."""
import argparse
import math
import os
import subprocess
from functools import lru_cache
from pathlib import Path
from tempfile import TemporaryDirectory

from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parents[1] / ".data/media"
FONT = next((path for path in [
    os.environ.get("HARBOR_MEDIA_FONT", ""),
    "/System/Library/Fonts/Hiragino Sans GB.ttc",
    "/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc",
] if path and Path(path).is_file()), None)
TITLES = ("分部营收增速", "毛利率变化", "南向资金净买入", "估值分位", "成交额趋势",
          "资金流向热力图", "持仓收益分布", "盘口深度", "板块轮动")
VIDEOS = (
    ("腾讯控股", "00700", "#3989FF", 12, 850),
    ("小米集团", "01810", "#EB7E39", 14, 1400),
    ("阿里巴巴", "09988", "#37B89A", 16, 1800),
    ("比亚迪股份", "01211", "#AA7AF8", 18, 1100),
    ("美团", "03690", "#E9B949", 11, 1000),
    ("香港交易所", "00388", "#D95A62", 15, 1250),
    ("京东集团", "09618", "#F07291", 13, 1500),
    ("网易", "09999", "#6575D8", 17, 1650),
    ("中国海洋石油", "00883", "#2098A1", 10, 800),
    ("中国移动", "00941", "#79AB54", 14, 950),
    ("汇丰控股", "00005", "#B94665", 12, 1050),
    ("腾讯 · 游戏出海", "00700", "#23C7D6", 15, 1550),
    ("阿里 · 云业务", "09988", "#CE975B", 13, 1300),
    ("小米 · 端侧 AI", "01810", "#4BAE84", 11, 1150),
    ("比亚迪 · 海外工厂", "01211", "#CF72C2", 17, 1750),
)


@lru_cache(maxsize=96)
def font(size):
    if FONT is None:
        raise SystemExit("未找到 CJK 字体，请用 HARBOR_MEDIA_FONT 指定字体文件。")
    return ImageFont.truetype(FONT, size)


def chart(index, height, dark):
    width = round(height * 16 / 9)
    bg, ink, muted, grid = ("#141923", "#E2E8F0", "#94A3B8", "#273247") if dark else (
        "#EEF2F8", "#1E293B", "#64748B", "#D7E1EF")
    image = Image.new("RGB", (width, height), bg)
    draw = ImageDraw.Draw(image)
    draw.text((width * .07, height * .065), TITLES[index % len(TITLES)], fill=ink, font=font(round(height * .105)))
    draw.text((width * .07, height * .205), "海港模拟投研  ·  港股市场", fill=muted, font=font(round(height * .062)))
    left, right = width * .085, width * .91
    top, base = height * .37, height * .86
    for line in range(5):
        y = top + (base - top) * line / 4
        draw.line((left, y, right, y), fill=grid, width=max(1, height // 360))
    values = [.18 + .48 * step / 11 + .21 * math.sin(step * .9 + index) for step in range(12)]
    points = [(left + (right - left) * step / 11, base - value * (base - top)) for step, value in enumerate(values)]
    style = (0, 1, 2, 3, 0, 4, 5, 0, 4)[index % len(TITLES)]
    if style == 0:
        for step, (x, y) in enumerate(points[:-1]):
            draw.rounded_rectangle((x, y, x + width * .043, base), height * .014,
                                   fill="#1F6FEB" if step < 8 else "#D93848")
    elif style == 4:
        for row in range(3):
            for column in range(6):
                x, y = left + column * width * .137, top + row * height * .16
                palette = ("#2863A5", "#1F6FEB", "#0FA968", "#D93848")
                draw.rounded_rectangle((x, y, x + width * .127, y + height * .145),
                                       height * .015, fill=palette[(row + column * 3 + index) % 4])
    elif style == 5:
        draw.rounded_rectangle((left, top, right, base), height * .035, fill="#174D48" if dark else "#D6EAE5")
        draw.text((left + width * .04, top + height * .05), "+14,820.00 HKD", fill="#0FA968",
                  font=font(round(height * .138)))
        draw.text((left + width * .04, top + height * .27), "当日模拟收益  +2.41%", fill=ink,
                  font=font(round(height * .072)))
    elif style == 3:
        for step, (x, y) in enumerate(points):
            radius = height * .021
            draw.ellipse((x - radius, y - radius, x + radius, y + radius),
                         fill="#1F6FEB" if step % 2 else "#D93848")
    else:
        if style == 2:
            draw.polygon([*points, (right, base), (left, base)], fill="#7D354F" if dark else "#EDC9D5")
        draw.line(points, fill="#D93848" if style == 2 else "#1F6FEB", width=max(2, height // 65), joint="curve")
    return image


def studio_background(accent):
    width, height = 540, 960
    rgb = tuple(int(accent[index:index + 2], 16) for index in (1, 3, 5))
    image = Image.new("RGB", (width, height))
    draw = ImageDraw.Draw(image)
    for y in range(height):
        mix = max(0, 1 - abs(y / height - .55) * 2.4) * .27
        draw.line((0, y, width, y), fill=tuple(round(a * (1 - mix) + b * mix) for a, b in zip((9, 13, 23), rgb)))
    for y in range(115, 765, 52):
        draw.line((0, y, width, y), fill="#232D41")
    return image


def studio_frame(background, name, code, accent, phase):
    image = background.copy()
    draw = ImageDraw.Draw(image)
    draw.rounded_rectangle((35, 191, 418, 290), radius=7, fill="#101827")
    draw.rectangle((35, 191, 40, 290), fill=accent)
    draw.text((55, 210), "HARBOR 财经路演 · 深度短视频", fill="white", font=font(20))
    draw.text((55, 248), f"标的  {name}  (HK.{code})", fill="#CBD5E1", font=font(17))
    points = [(x, 412 + math.sin(x * .027 + phase) * 34 + math.cos(x * .052 - phase * 2) * 14)
              for x in range(34, 456, 5)]
    draw.line(points, fill="#60A5FA", width=3, joint="curve")
    for index in range(24):
        x = 39 + index * 15
        half = 5 + abs(math.sin(phase * 2 + index * .43)) * 25
        draw.rounded_rectangle((x, 544 - half, x + 7, 544 + half), 2, fill="#73839D")
    return image


def needs_generation(path, force):
    return force or not path.is_file() or path.stat().st_size == 0


def save_jpeg(image, output, **options):
    staging = output.with_suffix(".building.jpg")
    image.save(staging, **options)
    staging.replace(output)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--force", action="store_true", help="Regenerate all media files.")
    force = parser.parse_args().force
    images = ROOT / "images"
    videos = ROOT / "videos"
    images.mkdir(parents=True, exist_ok=True)
    videos.mkdir(parents=True, exist_ok=True)
    for index in range(36):
        for dark in (False, True):
            suffix = "-dark" if dark else ""
            original = images / f"chart-{index}-full{suffix}.jpg"
            thumbnail = images / f"chart-{index}-thumb{suffix}.jpg"
            make_original = needs_generation(original, force)
            make_thumbnail = needs_generation(thumbnail, force)
            if not (make_original or make_thumbnail):
                continue
            height = (720, 1080, 2160)[index % 3]
            full = chart(index, height, dark)
            if make_original:
                save_jpeg(full, original, quality=88, optimize=True)
            if make_thumbnail:
                full.thumbnail((640, 360), Image.Resampling.LANCZOS)
                save_jpeg(full, thumbnail, quality=86, optimize=True)

    for index, (name, code, accent, seconds, bitrate) in enumerate(VIDEOS, start=1):
        cover = images / f"video-{index}.jpg"
        output = videos / f"roadshow-{index}.mp4"
        make_cover = needs_generation(cover, force)
        make_video = needs_generation(output, force)
        if not (make_cover or make_video):
            continue
        background = studio_background(accent)
        if make_cover:
            save_jpeg(studio_frame(background, name, code, accent, 0), cover, quality=90)
        if not make_video:
            continue
        with TemporaryDirectory(dir=videos) as temp:
            for frame in range(48):
                phase = frame / 48 * math.tau
                studio_frame(background, name, code, accent, phase).save(Path(temp) / f"{frame:03}.png")
            staging = Path(temp) / output.name
            subprocess.run([
                "ffmpeg", "-v", "error", "-y", "-stream_loop", "-1", "-framerate", "12",
                "-i", f"{temp}/%03d.png", "-f", "lavfi", "-i", "anullsrc=r=44100:cl=mono",
                "-t", str(seconds), "-c:v", "libx264", "-pix_fmt", "yuv420p", "-preset", "fast",
                "-b:v", f"{bitrate}k", "-minrate", f"{bitrate}k", "-maxrate", f"{bitrate}k",
                "-bufsize", f"{bitrate * 2}k", "-x264-params", "nal-hrd=cbr", "-g", "24",
                "-c:a", "aac", "-b:a", "48k", "-movflags", "+faststart", str(staging),
            ], check=True)
            staging.replace(output)
    print(f"Harbor media ready in {ROOT}")


if __name__ == "__main__":
    main()
