#!/usr/bin/env python3
"""Generate a NemuriLink known-answer QR PNG on a PC (offline).

Usage:
  pip install segno
  python3 tools/qr_known_answers.py --date 12/27 --bedtime 23:40 \
      --alarm 6:37 --alarm-type 通常 --wake 6:37 -o qr.png
Then scan it with the app's 「QRコードを読み取る」.
The app shows the values for confirmation before saving.
"""
import argparse
import json
import sys

try:
    import segno
except ImportError:
    sys.exit("segno が必要です: pip install segno")

FIELDS = [
    ("d", "date", "日付（月/日）"), ("dc", "device_clock", "本体表示の現在時刻"),
    ("at", "alarm", "アラーム時刻"), ("aty", "alarm_type", "アラーム種類（通常/スッキリ）"),
    ("lsd", "last_sleep", "前回の睡眠時間"), ("bt", "bedtime", "就床時刻"),
    ("pl", "placement", "置き場所（カンマ区切り）"), ("wt", "wake", "起床・測定終了時刻"),
    ("msd", "morning_sleep", "今回の睡眠時間"), ("sn", "snooze", "スヌーズ回数"),
    ("n", "notes", "メモ"), ("ns", "nights", "記録されている夜の数"),
    ("bd", "battery_date", "電池交換日"),
]


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    for _key, name, help_ in FIELDS:
        ap.add_argument("--" + name.replace("_", "-"), default="", help=help_)
    ap.add_argument(
        "--unknown", action="append", default=[], metavar="KEY",
        help="不明として明示する項目キー（複数可）: date deviceClock "
             "alarmTime alarmType latestSleepDuration bedtime placement "
             "wakeTime morningSleepDuration snoozeCount nightsStored "
             "batteryChangeDate")
    ap.add_argument("-o", "--output", default="nemurilink-qr.png")
    args = ap.parse_args()
    ka = {}
    for key, name, _help in FIELDS:
        v = getattr(args, name).strip()
        if v:
            ka[key] = v
    if args.unknown:
        ka["u"] = args.unknown
    payload = json.dumps({"t": "nemurilink-ka", "v": 1, "ka": ka},
                         ensure_ascii=False, separators=(",", ":"))
    if len(payload) > 1200:
        sys.exit(f"内容が長すぎます（{len(payload)}文字 > 1200）。メモを短くしてください")
    segno.make(payload, error="m").save(args.output, scale=10, border=2)
    print(args.output)
    print(payload)


if __name__ == "__main__":
    main()
