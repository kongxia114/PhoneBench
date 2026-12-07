"""生成 CPU 压力测试的应用图标（各密度 PNG + 圆角/圆形版本 + docs 预览图）。

设计：深色底 + 微弱网格；中心一枚青色 CPU 芯片（引脚 + 内框），芯片里一条上升折线。
自适应图标的前景/背景用矢量另写，见 res/drawable/ic_launcher_*.xml。
"""
import os
from PIL import Image, ImageDraw

ROOT = r"D:\开发工程\CPU stress test"
RES = os.path.join(ROOT, "app", "src", "main", "res")
DOCS = os.path.join(ROOT, "docs")

BG_TOP = (14, 17, 22)
BG_BOTTOM = (22, 30, 40)
ACCENT = (76, 194, 255)
ACCENT_DIM = (76, 194, 255, 60)
LINE = (123, 216, 143)
GRID = (255, 255, 255, 16)


def lerp(a, b, t):
    return tuple(round(a[i] + (b[i] - a[i]) * t) for i in range(3))


def draw_icon(size, round_mask=False, supersample=4):
    s = size * supersample
    img = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    d = ImageDraw.Draw(img, "RGBA")

    for y in range(s):
        d.line([(0, y), (s, y)], fill=lerp(BG_TOP, BG_BOTTOM, y / max(1, s - 1)))

    step = s / 9.0
    for i in range(1, 9):
        x = round(i * step)
        d.line([(x, 0), (x, s)], fill=GRID, width=max(1, s // 512))
        d.line([(0, x), (s, x)], fill=GRID, width=max(1, s // 512))

    unit = s / 108.0
    cx = 54 * unit
    cy = 54 * unit
    half = 20 * unit
    radius = 7 * unit
    stroke = 3.2 * unit
    box = [cx - half, cy - half, cx + half, cy + half]

    pin_len = 6 * unit
    pin_w = 2.6 * unit
    for off in (-11 * unit, 0, 11 * unit):
        d.rounded_rectangle([cx + off - pin_w / 2, box[1] - pin_len,
                             cx + off + pin_w / 2, box[1]], radius=pin_w / 2, fill=ACCENT)
        d.rounded_rectangle([cx + off - pin_w / 2, box[3],
                             cx + off + pin_w / 2, box[3] + pin_len], radius=pin_w / 2, fill=ACCENT)
        d.rounded_rectangle([box[0] - pin_len, cy + off - pin_w / 2,
                             box[0], cy + off + pin_w / 2], radius=pin_w / 2, fill=ACCENT)
        d.rounded_rectangle([box[2], cy + off - pin_w / 2,
                             box[2] + pin_len, cy + off + pin_w / 2], radius=pin_w / 2, fill=ACCENT)

    d.rounded_rectangle(box, radius=radius, fill=ACCENT_DIM, outline=ACCENT,
                        width=max(1, round(stroke)))

    pts = [
        (cx - 12 * unit, cy + 8 * unit),
        (cx - 5 * unit, cy - 2 * unit),
        (cx + 1 * unit, cy + 4 * unit),
        (cx + 8 * unit, cy - 9 * unit),
        (cx + 13 * unit, cy - 12 * unit),
    ]
    d.line(pts, fill=LINE, width=max(1, round(3 * unit)), joint="curve")
    d.ellipse([pts[-1][0] - 2.4 * unit, pts[-1][1] - 2.4 * unit,
               pts[-1][0] + 2.4 * unit, pts[-1][1] + 2.4 * unit], fill=LINE)

    img = img.resize((size, size), Image.LANCZOS)

    mask = Image.new("L", (size, size), 0)
    md = ImageDraw.Draw(mask)
    if round_mask:
        md.ellipse([0, 0, size - 1, size - 1], fill=255)
    else:
        md.rounded_rectangle([0, 0, size - 1, size - 1], radius=round(size * 0.22), fill=255)

    out = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    out.paste(img, (0, 0), mask)
    return out


DENSITIES = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}

for name, size in DENSITIES.items():
    folder = os.path.join(RES, "mipmap-" + name)
    os.makedirs(folder, exist_ok=True)
    draw_icon(size).save(os.path.join(folder, "ic_launcher.png"))
    draw_icon(size, round_mask=True).save(os.path.join(folder, "ic_launcher_round.png"))

os.makedirs(DOCS, exist_ok=True)
draw_icon(512).save(os.path.join(DOCS, "icon.png"))
print("generated:", ", ".join(f"{k}={v}px" for k, v in DENSITIES.items()), "+ docs/icon.png 512px")
