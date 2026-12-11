#!/usr/bin/env python3
"""
一维相册 1.7.85 App 图标 v3「多彩」：无底板、主体抠出的不规则图标（用户 2026-12-11 从 6 个方案里选定 B 多彩）。

源图：tools/icon-src/icon_v3_colorful.png（透明底，多彩拼块牛头 = 照片方块 + 一对牛角 + 「一」 + 太阳 + 光圈）。
输出：
  app/src/main/res/drawable-nodpi/ic_fg.png   自适应图标前景，432×432（108dp @xxxhdpi），主体整个落在
                                              直径 66dp 的安全圆里，任何形状的遮罩都不会切掉牛角
  背景 ic_bg.xml 是透明，所以桌面上看到的是主体本身（不规则形状），不是圆角方块
  单色图标 ic_mono.xml 不变（同一身份：方块、「一」、牛角）；启动页直接用 ic_fg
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
