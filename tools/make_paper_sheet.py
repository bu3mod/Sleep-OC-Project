#!/usr/bin/env python3
"""Generate the NemuriLink OMR paper known-answer sheet (A4, Japanese).

OpticalKeyboard-style sheet: a QR code at each of the four corners
(orientation + perspective reference) and large fill-in cells.
For each digit there is a 5x2 block of cells labelled 0-9; the user
fills the whole cell of the digit with pen/pencil before sleep
(no phone). Next day the app photographs the sheet, detects the four
corner QRs, perspective-warps to canonical coordinates and reads the
filled cells (OMR). Manual transcription in the app (same field
order) is the fallback; the handwritten memo/date line also helps.

Sheet v2 (v1.3.0): every field also has a 「不明」cell in a uniform
right-hand column (x=184mm, 14mm wide), so deliberately-unknown is
distinct from blank (forgotten). Digit blocks shift left to make room;
cells stay 7mm. Corner QRs encode nemurilink-sheet:v2:<corner>;
the app still decodes v1 sheets.

Canonical layout (mm, origin top-left, A4 210x297) is mirrored in
app SheetOmr.kt (SheetLayout.V2) and emitted to
paper/sheet_layout_v2.json. Keep all three in sync.

Outputs (paper/):
  NemuriLink-paper-sheet-A4-1night.pdf   1 page
  NemuriLink-paper-sheet-A4-7nights.pdf  7 pages, numbered 1/7..7/7
  sheet_layout_v2.json                   canonical cell coordinates
Also copies the 1-night PDF to app assets (in-app print/share).

Requirements: reportlab, segno, Japanese TTF (NEMURILINK_FONT /
NEMURILINK_FONT_BOLD env vars) or ReportLab CID font fallback.
Embedded TTF is preferred so the sheet prints anywhere.
Print A4 at actual size 100%.
"""
import io
import json
import os
import sys

import segno
from reportlab.lib.pagesizes import A4
from reportlab.lib.units import mm
from reportlab.lib.utils import ImageReader
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.ttfonts import TTFont
from reportlab.pdfgen import canvas

W, H = A4
LAYOUT_ID = "NL-SHEET-v2"

# ---- canonical layout (mm) -------------------------------------------
QR_SIZE = 22.0
QR_CENTERS = {  # corner id -> (cx, cy) mm from top-left
    "TL": (16.0, 16.0), "TR": (194.0, 16.0),
    "BR": (194.0, 281.0), "BL": (16.0, 281.0),
}
CELL = 7.0            # digit cell size mm
DIGIT_W = 5 * CELL    # 35
DIGIT_H = 2 * CELL    # 14
DIGIT_GAP = 1.0
DIGITS_X = 38.0
LABEL_X = 6.0
UNKNOWN_X = 184.0    # 「不明」column (14mm wide) at the right edge
UNKNOWN_W = 14.0
ROW_PITCH = 19.0
FIRST_ROW_Y = 50.0    # top of first digit row

# field key, label lines, digit count, format hint
DIGIT_FIELDS = [
    ("date", ["1 日付", "月 / 日"], 4),
    ("deviceClock", ["2 本体表示の", "現在時刻"], 4),
    ("alarmTime", ["3 アラーム時刻"], 4),
    ("latestSleepDuration", ["5 前回の睡眠", "時間（本体表示）"], 4),
    ("bedtime", ["6 就床時刻", "SLEEP表示"], 4),
    ("wakeTime", ["8 起床・測定", "終了時刻"], 4),
    ("morningSleepDuration", ["9 今回の睡眠", "時間（本体表示）"], 4),
    ("snoozeCount", ["10 スヌーズ回数"], 1),
]
# Short rows inserted between digit rows: (after digit-field index, key, label, options)
CHOICE_ROWS = [
    (2, "alarmType", "4 アラーム種類", ["通常", "スッキリ"]),
    (4, "placement", "7 置き場所", ["50cm以内", "枕の下に入れない", "扇風機OFF"]),
]
CHOICE_H = 11.0
CHOICE_PITCH = 15.0


def layout_rows():
    """Return list of row dicts with canonical mm coordinates."""
    rows = []
    y = FIRST_ROW_Y
    for i, (key, label, ndigits) in enumerate(DIGIT_FIELDS):
        rows.append({"kind": "digits", "key": key, "label": label,
                     "ndigits": ndigits, "y": y})
        y += ROW_PITCH
        for after, ckey, clabel, options in CHOICE_ROWS:
            if after == i:
                rows.append({"kind": "choice", "key": ckey, "label": [clabel],
                             "options": options, "y": y})
                y += CHOICE_PITCH
    return rows, y


ROWS, ROWS_END_Y = layout_rows()


def digit_block_x(digit_index):
    return DIGITS_X + digit_index * (DIGIT_W + DIGIT_GAP)


def cell_rect(row_y, digit_index, value):
    """(x, y, w, h) mm top-left of the cell for digit value 0-9."""
    col = value % 5
    r = 0 if value < 5 else 1
    return (digit_block_x(digit_index) + col * CELL, row_y + r * CELL, CELL, CELL)


def choice_area(row_y, option_index, option_count):
    w = 34.0 if option_count == 2 else 44.0
    gap = 4.0
    return (DIGITS_X + option_index * (w + gap), row_y, w, CHOICE_H)


def choice_rect(row_y, option_index, option_count):
    # Machine-read fill box: 11x11mm square at the left of the option
    # area (filling the whole wide option cell would waste ink).
    ax, ay, _w, _h = choice_area(row_y, option_index, option_count)
    return (ax, ay, CHOICE_H, CHOICE_H)


def unknown_rect(row):
    """(x, y, w, h) mm of the 「不明」cell for a row."""
    h = DIGIT_H if row["kind"] == "digits" else CHOICE_H
    return (UNKNOWN_X, row["y"], UNKNOWN_W, h)


def layout_json():
    fields = []
    for row in ROWS:
        if row["kind"] == "digits":
            digits = []
            for d in range(row["ndigits"]):
                cells = [cell_rect(row["y"], d, v) for v in range(10)]
                digits.append({"cells": [list(c) for c in cells]})
            fields.append({"key": row["key"], "kind": "digits", "digits": digits,
                           "unknownCell": list(unknown_rect(row))})
        else:
            cells = [choice_rect(row["y"], i, len(row["options"]))
                     for i in range(len(row["options"]))]
            fields.append({"key": row["key"], "kind": "choice",
                           "options": row["options"],
                           "cells": [list(c) for c in cells],
                           "unknownCell": list(unknown_rect(row))})
    return {
        "layout": LAYOUT_ID, "pageMm": [210, 297],
        "qrSizeMm": QR_SIZE, "qrCentersMm": QR_CENTERS,
        "qrPayloadPrefix": "nemurilink-sheet:v2:",
        "fields": fields,
    }


# ---- fonts ------------------------------------------------------------
def register_fonts():
    regular = bold = None
    candidates = [
        (os.environ.get("NEMURILINK_FONT", ""), 0),
        ("/usr/share/fonts/truetype/fonts-japanese-gothic.ttf", 0),
        ("/usr/share/fonts/truetype/ipafont/ipag.ttf", 0),
    ]
    for path, idx in candidates:
        if path and os.path.exists(path):
            try:
                pdfmetrics.registerFont(TTFont("JP", path, subfontIndex=idx))
                regular = "JP"
                break
            except Exception as e:  # noqa: BLE001
                print(f"font {path} failed: {e}", file=sys.stderr)
    bold_path = os.environ.get("NEMURILINK_FONT_BOLD", "")
    if regular is not None and bold_path and os.path.exists(bold_path):
        try:
            pdfmetrics.registerFont(TTFont("JP-Bold", bold_path))
            bold = "JP-Bold"
        except Exception as e:  # noqa: BLE001
            print(f"bold font {bold_path} failed: {e}", file=sys.stderr)
    if regular is None:
        from reportlab.pdfbase.cidfonts import UnicodeCIDFont
        pdfmetrics.registerFont(UnicodeCIDFont("HeiseiKakuGo-W5"))
        regular = "HeiseiKakuGo-W5"
    return regular, bold or regular


FONT, FONTB = register_fonts()


def X(x_mm):
    return x_mm * mm


def Y(y_mm):
    """mm from top -> PDF points from bottom."""
    return H - y_mm * mm


def text(c, x_mm, y_mm, s, size=11, bold=False, color=(0, 0, 0)):
    c.setFont(FONTB if bold else FONT, size)
    c.setFillColorRGB(*color)
    c.drawString(X(x_mm), Y(y_mm), s)


def text_center(c, cx_mm, y_mm, s, size=11, bold=False, color=(0, 0, 0)):
    c.setFont(FONTB if bold else FONT, size)
    c.setFillColorRGB(*color)
    c.drawCentredString(X(cx_mm), Y(y_mm), s)


def draw_qr(c, corner):
    cx, cy = QR_CENTERS[corner]
    payload = f"nemurilink-sheet:v2:{corner}"
    qr = segno.make(payload, error="m")
    buf = io.BytesIO()
    qr.save(buf, kind="png", scale=12, border=2)
    buf.seek(0)
    x = cx - QR_SIZE / 2
    y_top = cy - QR_SIZE / 2
    c.drawImage(ImageReader(buf), X(x), Y(y_top + QR_SIZE),
                QR_SIZE * mm, QR_SIZE * mm, mask="auto")


def draw_sheet(c, sheet_label):
    for corner in QR_CENTERS:
        draw_qr(c, corner)

    # Header between the top QRs.
    text_center(c, 105, 13, "ねむりリンク 紙シート", 19, bold=True)
    text_center(c, 105, 19.5,
                "数字のマスをペンで塗りつぶすだけ（寝る前スマホなし）", 10.5)
    text_center(c, 105, 25,
                f"{LAYOUT_ID} / {sheet_label} / A4・100%印刷", 9)
    # Filled-cell example.
    ex_x, ex_y = 62, 30
    text(c, ex_x, ex_y + 5.2, "例： 7 なら", 10)
    for v in range(10):
        col, r = v % 5, 0 if v < 5 else 1
        x = ex_x + 24 + col * 5.2
        y = ex_y + r * 5.2
        c.setStrokeColorRGB(0, 0, 0)
        c.setLineWidth(1.1)
        if v == 7:
            c.setFillColorRGB(0, 0, 0)
            c.rect(X(x), Y(y + 5.2), 5.2 * mm, 5.2 * mm, stroke=1, fill=1)
            c.setFillColorRGB(1, 1, 1)
        else:
            c.rect(X(x), Y(y + 5.2), 5.2 * mm, 5.2 * mm, stroke=1, fill=0)
            c.setFillColorRGB(0.35, 0.35, 0.35)
        c.setFont(FONT, 6)
        c.drawString(X(x + 0.7), Y(y + 3.4), str(v))
    text(c, ex_x + 24 + 5 * 5.2 + 3, ex_y + 5.2, "を真っ黒に塗る", 10)
    text_center(c, 105, ex_y + 15.5,
                "わからない項目は右端の「不明」マスを塗る（空欄＝書き忘れと区別）",
                10, bold=True)

    # 「不明」column header above the first row.
    text_center(c, UNKNOWN_X + UNKNOWN_W / 2, FIRST_ROW_Y - 2.5, "不明", 10,
                bold=True)
    for row in ROWS:
        y = row["y"]
        # Label (up to 2 lines), vertically centred on the row.
        lines = row["label"]
        base = y + (DIGIT_H / 2 if row["kind"] == "digits" else CHOICE_H / 2)
        for i, line in enumerate(lines):
            ly = base - (len(lines) - 1) * 2.2 + i * 4.4 + 1.6
            text(c, LABEL_X, ly, line, 10.5, bold=True)
        # 「不明」cell (right column, every field)
        ux, uy, uw, uh = unknown_rect(row)
        c.setStrokeColorRGB(0, 0, 0)
        c.setLineWidth(1.8)
        c.rect(X(ux), Y(uy + uh), uw * mm, uh * mm, stroke=1, fill=0)
        text_center(c, ux + uw / 2, uy + 3.6, "不明", 8,
                    color=(0.35, 0.35, 0.35))
        if row["kind"] == "digits":
            for d in range(row["ndigits"]):
                # (v2: 1mm digit gap is too narrow for a ":" separator;
                #  the 2+2 grouping is clear without it)
                for v in range(10):
                    cx, cy, cw, ch = cell_rect(y, d, v)
                    c.setStrokeColorRGB(0, 0, 0)
                    c.setLineWidth(1.3)
                    c.rect(X(cx), Y(cy + ch), cw * mm, ch * mm, stroke=1, fill=0)
                    # small numeral in the corner (centre stays clean
                    # for the darkness sampling)
                    text(c, cx + 0.8, cy + 2.9, str(v), 6.5,
                         color=(0.35, 0.35, 0.35))
        else:
            for i, opt in enumerate(row["options"]):
                ax, ay, aw, ah = choice_area(y, i, len(row["options"]))
                c.setStrokeColorRGB(0, 0, 0)
                c.setLineWidth(1.0)
                c.roundRect(X(ax), Y(ay + ah), aw * mm, ah * mm, 2 * mm,
                            stroke=1, fill=0)
                # thick fill box at the left (this is what OMR reads)
                c.setLineWidth(1.8)
                c.rect(X(ax), Y(ay + ah), ah * mm, ah * mm, stroke=1, fill=0)
                text(c, ax + ah + 2.5, ay + ah / 2 + 1.7, opt, 10.5,
                     bold=True)

    # Handwritten memo / date (manual fallback + free notes).
    y = ROWS_END_Y + 4
    text(c, LABEL_X, y + 4, "11 メモ（手書き）", 10.5, bold=True)
    c.setStrokeColorRGB(0, 0, 0)
    c.setLineWidth(1.0)
    c.line(X(38), Y(y + 5), X(198), Y(y + 5))
    y += 11
    text(c, LABEL_X, y + 4, "日付（手書き）", 10.5, bold=True)
    c.line(X(38), Y(y + 5), X(110), Y(y + 5))
    text(c, 114, y + 4, "年　　月　　日", 10)
    y += 10
    text(c, LABEL_X, y + 4,
         "翌日： アプリ「紙シートを読み取る」で4隅QRが全部入るよう撮影。読めなければ「紙シートから入力」で手入力。",
         9.5)
    text(c, LABEL_X, y + 9.5,
         "影を避け、シート全体をまっすぐ写す。書いたシートを写真でClaudeへ送ってもOK。",
         9.5)


def main():
    repo = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    out_dir = os.path.join(repo, "paper")
    os.makedirs(out_dir, exist_ok=True)

    one = os.path.join(out_dir, "NemuriLink-paper-sheet-A4-1night.pdf")
    c = canvas.Canvas(one, pagesize=A4)
    c.setTitle("ねむりリンク 紙シート（1晩分・A4・塗りつぶし式）")
    draw_sheet(c, "1晩分")
    c.showPage()
    c.save()

    seven = os.path.join(out_dir, "NemuriLink-paper-sheet-A4-7nights.pdf")
    c = canvas.Canvas(seven, pagesize=A4)
    c.setTitle("ねむりリンク 紙シート（7晩分・A4・塗りつぶし式）")
    for i in range(1, 8):
        draw_sheet(c, f"{i} / 7")
        c.showPage()
    c.save()

    with open(os.path.join(out_dir, "sheet_layout_v2.json"), "w") as f:
        json.dump(layout_json(), f, ensure_ascii=False, indent=1)

    asset_dir = os.path.join(repo, "app", "src", "main", "assets")
    os.makedirs(asset_dir, exist_ok=True)
    with open(one, "rb") as f:
        data = f.read()
    with open(os.path.join(asset_dir, "paper_sheet.pdf"), "wb") as f:
        f.write(data)

    print("rows end y(mm) =", ROWS_END_Y)
    for p in (one, seven):
        print(p, os.path.getsize(p), "bytes")


if __name__ == "__main__":
    main()
