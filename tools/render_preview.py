#!/usr/bin/env python3
"""Host-drawn design previews for NemuriLink v1.7.0 (NOT device screenshots).

Mirrors M3.kt layout constants/colors. All body text is wrapped to the
card inner width (like Android TextView in a MATCH_PARENT card), and nav
icons are drawn as shapes (like NavIconView Canvas code) — no icon font,
so no tofu. Run: python3 tools/render_preview.py
"""
from PIL import Image, ImageDraw, ImageFont
import os

W, H = 900, 2000
REG = "/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc"
BOLD = "/usr/share/fonts/opentype/noto/NotoSansCJK-Bold.ttc"
OUT = os.path.join(os.path.dirname(__file__), "..", "preview")

LIGHT = dict(surface=(246, 247, 251), card=(238, 240, 247), hero=(221, 227, 255),
             on=(20, 24, 38), variant=(88, 96, 116), primary=(48, 64, 190),
             onHero=(18, 26, 92), chip=(255, 226, 178), chipOn=(74, 52, 0),
             bar=(139, 150, 214), barLast=(48, 64, 190), avg=(146, 96, 0),
             nav=(238, 240, 247), navSel=(221, 227, 255), track=(226, 229, 240),
             tert=(255, 226, 178), move=(146, 96, 0), moveOff=(228, 231, 242))
DARK = dict(surface=(13, 16, 28), card=(27, 31, 47), hero=(38, 52, 140),
            on=(232, 235, 248), variant=(168, 175, 196), primary=(168, 182, 255),
            onHero=(232, 235, 248), chip=(92, 66, 8), chipOn=(255, 226, 178),
            bar=(112, 122, 168), barLast=(188, 198, 255), avg=(255, 196, 110),
            nav=(27, 31, 47), navSel=(38, 52, 140), track=(44, 49, 68),
            tert=(92, 66, 8), move=(255, 196, 110), moveOff=(44, 49, 68))

# 14 nights chronological: (label, minutes, bedMin18, wakeMin18)
NIGHTS = [("4/25", 214, 429, 648), ("5/6", 367, 279, 651), ("5/8", 162, 472, 639),
          ("5/13", 208, 438, 651), ("5/14", 178, 466, 649), ("5/15", 204, 442, 651),
          ("5/16", 200, 456, 661), ("5/20", 195, 447, 647), ("5/20", 324, 312, 641),
          ("6/3", 251, 421, 677), ("6/4", 253, 415, 673), ("6/5", 240, 432, 677),
          ("6/8", 334, 307, 646), ("6/11", 272, 378, 655)]


def font(size, bold=False):
    return ImageFont.truetype(BOLD if bold else REG, size)


def wrap(d, s, f, max_w):
    """Greedy wrap by pixel width (CJK: break anywhere), like TextView."""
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


def chip(d, x, y, s, t, fill=None, fg=None, size=30, bold=True):
    f = font(size, bold)
    w = int(d.textlength(s, font=f)) + 44
    d.rounded_rectangle([x, y, x + w, y + size + 24], radius=(size + 24) // 2,
                        fill=fill or t["chip"])
    d.text((x + 22, y + 10), s, font=f, fill=fg or t["chipOn"])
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
    elif kind == 2:  # paper grid
        d.rounded_rectangle([cx - r * .75, cy - r, cx + r * .75, cy + r],
                            radius=8, outline=color, width=6)
        for row in range(3):
            for col in range(2):
                px, py = cx - 9 + col * 18, cy - 13 + row * 13
                d.ellipse([px - 5, py - 5, px + 5, py + 5], fill=color)
    else:  # sliders
        for i, kx in enumerate([cx + 9, cx - 9, cx + 9]):
            y = cy - 15 + i * 15
            d.line([(cx - r, y), (cx + r, y)], fill=color, width=6)
            d.ellipse([kx - 10, y - 10, kx + 10, y + 10], fill=bg, outline=color, width=5)


def bottom_nav(d, t, selected):
    y = H - 190
    d.rounded_rectangle([-40, y, W + 40, H + 60], radius=70, fill=t["nav"])
    labels = ["ホーム", "記録", "紙シート", "設定"]
    for i, lab in enumerate(labels):
        cx = int(W * (i + 0.5) / 4)
        if i == selected:
            d.rounded_rectangle([cx - 85, y + 22, cx + 85, y + 92], radius=35,
                                fill=t["navSel"])
        nav_icon(d, i, cx, y + 57, t["primary"] if i == selected else t["variant"],
                 t["navSel"] if i == selected else t["nav"])
        f = font(30, i == selected)
        d.text((cx - d.textlength(lab, font=f) / 2, y + 104), lab, font=f,
               fill=t["on"] if i == selected else t["variant"])


def chart(d, t, x, y, w):
    """Bars + average dashed line + bed/wake trend; returns bottom y."""
    top, base = y + 30, y + 230
    avg = sum(n[1] for n in NIGHTS) / len(NIGHTS)
    ay = base - avg / 720 * (base - top)
    for sx in range(x, x + w, 26):
        d.line([(sx, ay), (min(sx + 15, x + w), ay)], fill=t["avg"], width=4)
    slot = w / len(NIGHTS)
    for i, (lab, mins, bed, wake) in enumerate(NIGHTS):
        bh = max(14, mins / 720 * (base - top))
        bx = x + i * slot + slot * 0.22
        d.rounded_rectangle([bx, base - bh, bx + slot * 0.56, base], radius=16,
                            fill=t["barLast"] if i == len(NIGHTS) - 1 else t["bar"])
        if i % 2 == 0 or i == len(NIGHTS) - 1:
            f = font(26)
            d.text((bx + slot * .28 - d.textlength(lab, font=f) / 2, base + 12),
                   lab, font=f, fill=t["variant"])
    ly = base + 62
    text(d, x, ly, "就床", 26, t["avg"])
    text(d, x + 76, ly, "離床", 26, t["primary"])
    ty0, ty1 = ly + 52, ly + 132
    for idx, col in [(2, t["avg"]), (3, t["primary"])]:
        pts = []
        for i, n in enumerate(NIGHTS):
            px = x + i * slot + slot / 2
            py = ty0 + (n[idx] - 120) / 720 * (ty1 - ty0)  # later = lower, as in SleepChartView.trendY
            pts.append((px, py))
        d.line(pts, fill=col, width=5, joint="curve")
        for px, py in pts:
            d.ellipse([px - 8, py - 8, px + 8, py + 8], fill=col)
    return ty1 + 26


def home(t, name):
    im = Image.new("RGB", (W, H), t["surface"])
    d = ImageDraw.Draw(im)
    moon(d, 86, 84, 34, t["primary"], t["surface"])
    text(d, 142, 38, "ねむりリンク", 58, t["on"], bold=True)
    text(d, 144, 112, "HSL-002C 非公式 ・ サーバ接続なし", 30, t["variant"])
    # hero
    card(d, 44, 176, W - 88, 470, t["hero"], 84)
    text(d, 92, 222, "最新の夜 ・ 2014/6/11", 34, t["onHero"], bold=True)
    text(d, 88, 286, "4時間", 138, t["onHero"], bold=True)
    text(d, 478, 338, "32分", 84, t["onHero"], bold=True)
    chip(d, 92, 452, "前回より −62分", t)
    for i, (lab, val) in enumerate([("就床", "00:18"), ("入眠", "00:23"),
                                    ("起床", "04:22"), ("離床", "04:55")]):
        x = 92 + i * 188
        text(d, x, 536, lab, 30, t["onHero"])
        text(d, x, 576, val, 46, t["onHero"], bold=True)
    # chart
    card(d, 44, 682, W - 88, 590, t["card"], 84)
    text(d, 92, 728, "睡眠時間の推移（直近14晩）", 38, t["on"], bold=True)
    text(d, 92, 788, "平均 4時間3分", 30, t["avg"])
    chart(d, t, 92, 812, W - 184)
    # read card — body wrapped to inner width (W-88-2*48)
    card(d, 44, 1308, W - 88, 392, t["card"], 84)
    text(d, 92, 1352, "本体をかざして読み取る", 42, t["on"], bold=True)
    chip(d, 606, 1348, "NFC待機中", t, fill=t["navSel"], fg=t["on"], size=30)
    y = text(d, 92, 1430,
             "スマホ背面のNFC位置に本体を密着させ、完了まで離さないでください。"
             "通常読み取りは目安20秒ほどです。",
             32, t["variant"], max_w=W - 88 - 96)
    d.rounded_rectangle([92, y + 22, W - 92, y + 38], radius=8, fill=t["track"])
    text(d, 92, y + 62, "待機中：機器をかざしてください", 36, t["primary"], bold=True)
    bottom_nav(d, t, 0)
    im.save(os.path.join(OUT, name))


def records(t, name):
    im = Image.new("RGB", (W, H), t["surface"])
    d = ImageDraw.Draw(im)
    text(d, 48, 52, "睡眠記録", 66, t["on"], bold=True)
    text(d, 50, 140, "14晩 ・ 平均4時間3分 ・ 最終読み取り 2026-12-27 19:43",
         30, t["variant"], max_w=W - 96)
    card(d, 44, 212, W - 88, 560, t["card"], 84)
    text(d, 92, 252, "平均 4時間3分", 30, t["avg"])
    chart(d, t, 92, 282, W - 184)
    rows = [
        ("2014/06/11", "4時間32分", "就床 00:18 → 入眠 00:23 → 起床 04:22 → 離床 04:55",
         "アラーム 04:50 ・ スヌーズ 6回 ・ 入眠まで 5分", [16, 17], t["card"]),
        ("2014/06/08", "5時間34分", "就床 23:07 → 入眠 23:12 → 起床 04:46 → 離床 04:46",
         "アラーム 04:50 ・ スヌーズ 0回 ・ 入眠まで 5分", [2, 3, 4, 12, 14, 18, 20, 31], t["hero"]),
        ("2014/06/05", "4時間0分", "就床 01:12 → 入眠 01:17 → 起床 04:27 → 離床 05:17",
         "アラーム 04:50 ・ スヌーズ 10回 ・ 入眠まで 5分", [16, 17, 18], t["tert"]),
    ]
    y = 812
    for date, dur, line1, line2, moves, fill in rows:
        card(d, 44, y, W - 88, 308, fill, 72)
        text(d, 88, y + 40, date, 40, t["on"], bold=True)
        f = font(34, True)
        cw = int(d.textlength(dur, font=f)) + 44
        chip(d, W - 88 - cw, y + 36, dur, t, fill=t["surface"] if fill == t["hero"] else t["navSel"], fg=t["onHero"], size=34)
        yy = text(d, 88, y + 118, line1, 31, t["on"], max_w=W - 88 - 88)
        yy = text(d, 88, yy + 4, line2, 30, t["variant"], max_w=W - 88 - 88)
        # movement strip inside card padding
        sx, sw = 88, W - 176
        for i in range(33):
            px = sx + i * sw / 33
            col = t["move"] if i in moves else t["moveOff"]
            d.rounded_rectangle([px, yy + 16, px + sw / 33 - 6, yy + 52],
                                radius=8, fill=col)
        y += 340
    bottom_nav(d, t, 1)
    im.save(os.path.join(OUT, name))


if __name__ == "__main__":
    os.makedirs(OUT, exist_ok=True)
    home(LIGHT, "v1.7.0-home-light.png")
    home(DARK, "v1.7.0-home-dark.png")
    records(LIGHT, "v1.7.0-records-light.png")
    print("rendered 3 previews")
