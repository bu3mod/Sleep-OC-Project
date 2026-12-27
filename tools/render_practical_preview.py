#!/usr/bin/env python3
"""Host-drawn design preview for NemuriLink practical v27.0 home.

NOT a device screenshot. Mirrors M3.kt layout constants/colors and
a sample read (14 nights, average
4h8m). Run: python3 tools/render_practical_preview.py
"""
from PIL import Image, ImageDraw, ImageFont
import os

W, H = 900, 2000
REG = "/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc"
BOLD = "/usr/share/fonts/opentype/noto/NotoSansCJK-Bold.ttc"
OUT = os.path.join(os.path.dirname(__file__), "..", "preview")

T = dict(surface=(246, 247, 251), card=(238, 240, 247), hero=(221, 227, 255),
         on=(20, 24, 38), variant=(88, 96, 116), primary=(48, 64, 190),
         onHero=(18, 26, 92), chip=(255, 226, 178), chipOn=(74, 52, 0),
         bar=(139, 150, 214), barLast=(48, 64, 190), avg=(146, 96, 0),
         nav=(238, 240, 247), navSel=(221, 227, 255), track=(226, 229, 240))

# 14 nights chronological: (label, minutes, bedMin18, outMin18)
NIGHTS = [("5/6", 367, 279, 651), ("5/8", 162, 472, 639),
          ("5/13", 208, 438, 651), ("5/14", 178, 466, 649),
          ("5/15", 204, 442, 651), ("5/16", 200, 456, 661),
          ("5/20", 195, 447, 647), ("5/20", 324, 312, 641),
          ("6/3", 251, 421, 677), ("6/4", 253, 415, 673),
          ("6/5", 240, 432, 677), ("6/8", 334, 307, 646),
          ("6/11", 272, 378, 655), ("1/2", 360, 390, 680)]


def font(size, bold=False):
    return ImageFont.truetype(BOLD if bold else REG, size)


def wrap(d, s, f, max_w):
    lines, cur = [], ""
    for ch in s:
        if ch == "\n":
            lines.append(cur); cur = ""; continue
        if d.textlength(cur + ch, font=f) > max_w and cur:
            lines.append(cur); cur = ch
        else:
            cur += ch
    if cur:
        lines.append(cur)
    return lines


def text(d, x, y, s, size, color, bold=False, max_w=None, lh=1.35):
    f = font(size, bold)
    lines = wrap(d, s, f, max_w) if max_w else [s]
    for ln in lines:
        d.text((x, y), ln, font=f, fill=color)
        y += int(size * lh)
    return y


def card(d, x, y, w, h, fill, r=70):
    d.rounded_rectangle([x, y, x + w, y + h], radius=r, fill=fill)


def chip(d, x, y, s, fill=None, fg=None, size=30):
    f = font(size, True)
    w = int(d.textlength(s, font=f)) + 44
    d.rounded_rectangle([x, y, x + w, y + size + 24], radius=(size + 24) // 2,
                        fill=fill or T["chip"])
    d.text((x + 22, y + 10), s, font=f, fill=fg or T["chipOn"])
    return w


def moon(d, cx, cy, r, color, bg):
    d.ellipse([cx - r, cy - r, cx + r, cy + r], fill=color)
    d.ellipse([cx - r * 0.1, cy - r * 1.25, cx + r * 1.5, cy + r * 0.35], fill=bg)


def nav_icon(d, kind, cx, cy, color, bg):
    r = 24
    if kind == 0:  # house
        d.line([(cx - r, cy), (cx, cy - r), (cx + r, cy)], fill=color, width=6, joint="curve")
        d.line([(cx - r * .65, cy - r * .3), (cx - r * .65, cy + r),
                (cx + r * .65, cy + r), (cx + r * .65, cy - r * .3)],
               fill=color, width=6, joint="curve")
    elif kind == 1:  # moon
        moon(d, cx, cy, r, color, bg)
    else:  # sliders
        for i, kx in enumerate([cx + 9, cx - 9, cx + 9]):
            y = cy - 15 + i * 15
            d.line([(cx - r, y), (cx + r, y)], fill=color, width=6)
            d.ellipse([kx - 10, y - 10, kx + 10, y + 10], fill=bg, outline=color, width=5)


def bottom_nav(d, selected):
    y = H - 190
    d.rounded_rectangle([-40, y, W + 40, H + 60], radius=70, fill=T["nav"])
    labels = ["ホーム", "記録", "設定"]
    for i, lab in enumerate(labels):
        cx = int(W * (i + 0.5) / 3)
        if i == selected:
            d.rounded_rectangle([cx - 85, y + 22, cx + 85, y + 92], radius=35,
                                fill=T["navSel"])
        nav_icon(d, i, cx, y + 57, T["primary"] if i == selected else T["variant"],
                 T["navSel"] if i == selected else T["nav"])
        f = font(30, i == selected)
        d.text((cx - d.textlength(lab, font=f) / 2, y + 104), lab, font=f,
               fill=T["on"] if i == selected else T["variant"])


def chart(d, x, y, w):
    top, base = y + 30, y + 230
    avg = sum(n[1] for n in NIGHTS) / len(NIGHTS)
    ay = base - avg / 720 * (base - top)
    for sx in range(x, x + w, 26):
        d.line([(sx, ay), (min(sx + 15, x + w), ay)], fill=T["avg"], width=4)
    slot = w / len(NIGHTS)
    for i, (lab, mins, bed, out) in enumerate(NIGHTS):
        bh = max(14, mins / 720 * (base - top))
        bx = x + i * slot + slot * 0.22
        d.rounded_rectangle([bx, base - bh, bx + slot * 0.56, base], radius=16,
                            fill=T["barLast"] if i == len(NIGHTS) - 1 else T["bar"])
        if (i % 2 == 0 or i == len(NIGHTS) - 1) and i != len(NIGHTS) - 2:
            f = font(26)
            d.text((bx + slot * .28 - d.textlength(lab, font=f) / 2, base + 12),
                   lab, font=f, fill=T["variant"])
    ly = base + 62
    text(d, x, ly, "就床", 26, T["avg"])
    text(d, x + 76, ly, "離床", 26, T["primary"])
    ty0, ty1 = ly + 52, ly + 132
    for idx, col in [(2, T["avg"]), (3, T["primary"])]:
        pts = []
        for i, n in enumerate(NIGHTS):
            px = x + i * slot + slot / 2
            py = ty0 + (n[idx] - 120) / 720 * (ty1 - ty0)
            pts.append((px, py))
        d.line(pts, fill=col, width=5, joint="curve")
        for px, py in pts:
            d.ellipse([px - 8, py - 8, px + 8, py + 8], fill=col)
    return ty1 + 26


def home():
    im = Image.new("RGB", (W, H), T["surface"])
    d = ImageDraw.Draw(im)
    moon(d, 86, 84, 34, T["primary"], T["surface"])
    text(d, 142, 38, "ねむりリンク", 58, T["on"], bold=True)
    text(d, 144, 112, "HSL-002C 非公式（実用） ・ サーバ接続なし", 30, T["variant"])
    # hero: latest sample night
    card(d, 44, 176, W - 88, 520, T["hero"], 84)
    text(d, 92, 222, "最新の夜 ・ 2026/12/28", 34, T["onHero"], bold=True)
    text(d, 88, 286, "4時間", 138, T["onHero"], bold=True)
    text(d, 478, 338, "53分", 84, T["onHero"], bold=True)
    chip(d, 92, 464, "前回より +21分")
    for i, (lab, val) in enumerate([("就床", "23:10"), ("入眠", "23:20"),
                                    ("起床", "06:30"), ("離床", "06:40")]):
        x = 92 + i * 188
        text(d, x, 546, lab, 30, T["onHero"])
        text(d, x, 586, val, 46, T["onHero"], bold=True)
    text(d, 92, 646, "アラーム 05:57 ・ スヌーズ 2回", 30, T["onHero"])
    # chart
    card(d, 44, 732, W - 88, 590, T["card"], 84)
    text(d, 92, 778, "睡眠時間の推移（直近14晩）", 38, T["on"], bold=True)
    text(d, 92, 838, "平均 4時間8分", 30, T["avg"])
    chart(d, 92, 862, W - 184)
    # read card
    card(d, 44, 1358, W - 88, 392, T["card"], 84)
    text(d, 92, 1402, "本体をかざして読み取る", 42, T["on"], bold=True)
    chip(d, 606, 1398, "NFC待機中", fill=T["navSel"], fg=T["on"], size=30)
    y = text(d, 92, 1480,
             "スマホ背面のNFC位置に本体を密着させ、完了まで離さないでください。"
             "通常読み取りは目安20秒ほどです。",
             32, T["variant"], max_w=W - 88 - 96)
    d.rounded_rectangle([92, y + 22, W - 92, y + 38], radius=8, fill=T["track"])
    text(d, 92, y + 62, "待機中：機器をかざしてください", 36, T["primary"], bold=True)
    bottom_nav(d, 0)
    # host-rendered label (not a device screenshot)
    text(d, 48, H - 236, "host-rendered preview (not a device screenshot)",
         22, T["variant"])
    os.makedirs(OUT, exist_ok=True)
    im.save(os.path.join(OUT, "practical-27.0-home.png"))


if __name__ == "__main__":
    home()
    print("rendered preview/practical-27.0-home.png")
