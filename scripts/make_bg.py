#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""生成 4 张离线渐变壁纸（800x1280 竖屏，平板物理分辨率）"""
from PIL import Image, ImageDraw, ImageFilter
import math, os, random

BASE = os.path.dirname(os.path.abspath(__file__))
W, H = 800, 1280


def gradient(stops):
    img = Image.new('RGB', (W, H))
    px = img.load()
    n = len(stops) - 1
    for y in range(H):
        f = y / (H - 1) * n
        i = min(int(f), n - 1)
        t = f - i
        c = tuple(int(stops[i][k] * (1 - t) + stops[i + 1][k] * t) for k in range(3))
        for x in range(W):
            px[x, y] = c
    return img


def add_blobs(img, colors, seed):
    random.seed(seed)
    layer = Image.new('RGBA', (W, H), (0, 0, 0, 0))
    dr = ImageDraw.Draw(layer)
    for k, col in enumerate(colors):
        cx = random.randint(-100, W + 100)
        cy = random.randint(0, H)
        r = random.randint(180, 420)
        dr.ellipse([cx - r, cy - r, cx + r, cy + r], fill=col + (70,))
    layer = layer.filter(ImageFilter.GaussianBlur(110))
    return Image.alpha_composite(img.convert('RGBA'), layer).convert('RGB')


def add_mountains(img, color, base_y, seed):
    random.seed(seed)
    dr = ImageDraw.Draw(img, 'RGBA')
    pts = [(0, H)]
    x = 0
    while x <= W:
        y = base_y + int(90 * math.sin(x / 130.0 + seed) + 40 * math.sin(x / 47.0))
        pts.append((x, y))
        x += 8
    pts.append((W, H))
    dr.polygon(pts, fill=color)


def noise(img, amount=8):
    px = img.load()
    import random as rnd
    rnd.seed(7)
    for y in range(0, H, 2):
        for x in range(0, W, 2):
            d = rnd.randint(-amount, amount)
            c = px[x, y]
            px[x, y] = tuple(max(0, min(255, v + d)) for v in c)


def main():
    sets = [
        # (渐变色, 光斑色, 山色, 山基线)
        ([(10, 18, 42), (26, 54, 92), (58, 96, 138), (120, 150, 180)],
         [(255, 180, 120), (90, 160, 255)], (8, 14, 28, 200), 900),
        ([(24, 12, 48), (58, 28, 82), (122, 62, 110), (214, 126, 110)],
         [(255, 200, 130), (255, 120, 150)], (26, 12, 42, 200), 950),
        ([(6, 30, 34), (12, 62, 62), (32, 100, 92), (96, 150, 130)],
         [(180, 255, 200), (255, 220, 140)], (6, 26, 28, 200), 920),
        ([(8, 14, 30), (22, 34, 62), (56, 72, 112), (140, 148, 190)],
         [(200, 210, 255), (255, 190, 160)], (10, 16, 34, 210), 880),
    ]
    for i, (stops, blobs, mcolor, base) in enumerate(sets, 1):
        img = gradient(stops)
        img = add_blobs(img, blobs, i * 13)
        # 无山脉：留给照片墙，纯渐变背景
        noise(img)
        p = os.path.join(BASE, 'bg%d.jpg' % i)
        img.save(p, quality=86, optimize=True)
        print(p, os.path.getsize(p))


if __name__ == '__main__':
    main()
