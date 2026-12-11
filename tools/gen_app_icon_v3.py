#!/usr/bin/env python3
"""
一维相册 1.7.85 App 图标 v3「多彩」：无底板、主体抠出的不规则图标（用户 2026-12-11 从 6 个方案里选定 B 多彩）。

源图：tools/icon-src/icon_v3_colorful.png（透明底，多彩拼块牛头 = 照片方块 + 一对牛角 + 「一」 + 太阳 + 光圈）。
1.7.87 修正：Android 的自适应图标（adaptive-icon）不允许真透明，背景层透明时很多桌面会填成黑底
（用户 2026-12-12 反馈「图标有黑底」）。所以桌面图标改成传统 PNG 图标（mipmap-*dpi/ic_launcher.png，
透明底、主体几乎占满画布），不再提供 mipmap-anydpi-v26 自适应图标：
  - 国产桌面（MIUI/HyperOS、ColorOS、OriginOS 等）直接显示不规则主体，无底板；
  - 强制统一形状的桌面（Pixel、One UI 等）会把它放进白色底板缩小显示，不会再是黑底；
  - 代价：没有 Android 13 主题单色图标（ic_mono 已删除）。
输出：
  app/src/main/res/mipmap-{m,h,xh,xxh,xxxh}dpi/ic_launcher.png   桌面图标 48dp，主体占 46dp
  app/src/main/res/drawable-nodpi/ic_fg.png   启动页图标，432×432（108dp @xxxhdpi），主体整个落在
                                              直径 66dp 的安全圆里，任何形状的遮罩都不会切掉牛角
  启动页（values-v31/themes.xml、splash_window.xml）直接用 ic_fg
用法：python3 tools/gen_app_icon_v3.py   （需要 pillow）
"""
import math, os
from PIL import Image

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "tools", "icon-src", "icon_v3_colorful.png")
OUT = os.path.join(ROOT, "app", "src", "main", "res", "drawable-nodpi", "ic_fg.png")
SIZE = 432                    # 108dp × 4
SAFE_R = 33 / 108 * SIZE      # 安全圆半径（66dp 直径）

im = Image.open(SRC).convert("RGBA")
im = im.crop(im.getbbox())
w, h = im.size
a = im.getchannel("A").load()
# 以外接框中心为圆心，求不透明像素的最远距离，按它缩放到安全圆内
cx, cy = w / 2, h / 2
far = max(math.hypot(x - cx, y - cy) for y in range(0, h, 2) for x in range(0, w, 2) if a[x, y] > 24)
s = SAFE_R * 0.99 / far
im = im.resize((round(w * s), round(h * s)), Image.LANCZOS)
canvas = Image.new("RGBA", (SIZE, SIZE), (0, 0, 0, 0))
canvas.alpha_composite(im, ((SIZE - im.width) // 2, (SIZE - im.height) // 2))
canvas.save(OUT, optimize=True)
print(OUT, im.size, f"scale={s:.3f}")

# 传统桌面图标：透明底，主体按外接框缩放到 46/48 画布，居中
src = Image.open(SRC).convert("RGBA")
src = src.crop(src.getbbox())
for d, px in {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}.items():
    box = px * 46 / 48
    k = box / max(src.size)
    ic = src.resize((max(1, round(src.width * k)), max(1, round(src.height * k))), Image.LANCZOS)
    c = Image.new("RGBA", (px, px), (0, 0, 0, 0))
    c.alpha_composite(ic, ((px - ic.width) // 2, (px - ic.height) // 2))
    o = os.path.join(ROOT, "app", "src", "main", "res", f"mipmap-{d}", "ic_launcher.png")
    os.makedirs(os.path.dirname(o), exist_ok=True)
    c.save(o, optimize=True)
    print(o, c.size)
