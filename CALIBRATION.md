# HSL-002C calibration notes (from first real session)

Source: `sessions/session-20261227-183755.json` (v1.1.0, real
HSL-002C, 2026-12-27 18:37 JST) + sidecar known answers
(known answers recorded locally).
Everything below is **provisional** until a full dump confirms it.

## Mailbox leftover = prepared memory-read response (strong evidence)

END OK mailbox payload (192 B), offsets decimal:

```
  0: 08 8F 00 00 00 00 00 87 00 00 00 00 00 00 00 00   <- END response + zeros (block 0 overwritten)
 16: 00 00 00 39 95 00 FF FF FF FF FF FF FF FF FF FF
 32: FF FF 01 FF 00 87 0E 05 0F 01 16 0E 05 0F 01 1B
 48: 0E 05 0F 04 33 0E 05 0F 04 14 00 04 32 01 3C 05
 64: 06 1E 00 FF FF FF FF 00 00 30 02 FF FF FF FF FF
 80: FF FF FF FF FF FF FF FF FF FF FF FF FF FF FF FF
 96: FF FF FF FF BB 3C 0E 05 10 01 24 0E 05 10 01 29
112: 0E 05 10 05 01 0E 05 10 04 1A 00 04 32 01 3C 05
128: 07 1E 00 FF FF FF 00 10 00 00 00 00 00 00 00 00
144: 34 E6 25 5E ... (identical in GETPRODUCTINDEX read: stale RAM)
```

- A 128-byte memory-read response frame is 136 bytes
  (6 header + 128 payload + result + BCC). Mailbox byte 134 = `00`
  (result OK at exactly the predicted offset) and byte 135 = `10`
  (candidate BCC; frame head was overwritten by END so it cannot be
  verified). Bytes 144+ are unchanged stale mailbox RAM.
- Conclusion: the device **did** prepare a memory-read response;
  our single read attempt hit TagLost while it was being prepared.
  Original app retries mailbox reads 20x (module.ap.b) and the
  whole exchange 20x/4500 ms (module.aj). Fixed in v1.4.0.
- Which attempt's response this is (addr 0x0, 0x80 or 0x100) is
  ambiguous — each write may have re-prepared it, last writer wins
  is the natural assumption (0x100). With headerSize=6, payload
  starts at mailbox offset 6, so the datetimes at mailbox 38/102
  map to device 0x120/0x160 if addr=0x100 (0xA0/0xE0 if 0x80,
  0x20/0x60 if 0x0). All are round; **record stride 64 bytes** is
  the robust part.

## Record-like pattern (two consecutive nights, 2014-05-15/16)

Relative to first datetime (offset 0 = mailbox 38 / 102):

| rel | rec1 | rec2 | interpretation | confidence |
|---|---|---|---|---|
| 0..4 | `0E 05 0F 01 16` | `0E 05 10 01 24` | binary datetime 2014-05-15 01:22 / 05-16 01:36 — bed-in? | encoding high, semantics medium |
| 5..9 | `0E 05 0F 01 1B` | `0E 05 10 01 29` | +5 min — sleep onset? | medium |
| 10..14 | `0E 05 0F 04 33` | `0E 05 10 05 01` | 04:51 / 05:01 — bed-out? | medium |
| 15..19 | `0E 05 0F 04 14` | `0E 05 10 04 1A` | 04:20 / 04:26 — wakeup? | medium |
| 20 | `00` | `00` | snooze_count = 0? | low-medium |
| 21..22 | `04 32` | `04 32` | alarm 04:50 binary (0x32=50) or 04:32 BCD — see below | medium |
| 23 | `01` | `01` | alarm kind (sukkiri?) | low |
| 24 | `3C` = 60 | `3C` | alarm sound time 60 s? | low-medium |
| 25 | `05` | `05` | snooze interval 5 min? | low-medium |
| 26 | `06` | `07` | increments per night — record sequence / count? | medium (that it increments) |
| 27 | `1E` = 30 | `1E` | sukkiri window 30 min? | medium |
| 28 | `00` | `00` | reserved | low |
| 29.. | `FF...` padding / other data | | erased or movement area elsewhere | low |

Datetime encoding is **binary** (year-2000, month, day, hour,
minute), not BCD: minute bytes 0x16/0x1B/0x33/0x24 are 22/27/51/36
decimal and 0x1B is invalid BCD. Device clock is currently set to
2026, so these are old records from a previous owner/era; they
survived battery replacement (manual-consistent).

### The `04 32` question

- If binary HH MM: alarm **04:50**. Then wakeup 04:20 is exactly
  30 min before alarm (sukkiri window byte 0x1E=30), rec2 wake
  04:26 is 24 min before; bed-out 04:51/05:01 just after alarm.
  This fits the sukkiri-alarm story very well.
- If BCD: **4:32**, matching the currently displayed latest sleep
  duration 4h32m — but these records' onset→wakeup spans are only
  ~2:45-2:53, so 4:32 cannot be *these* records' duration. It
  would have to be alarm 04:32 BCD (wake 12/6 min before, also
  inside a 30-min window) or coincidence with the latest record
  elsewhere in memory.
- Neighbouring bytes 0x3C=60 and 0x1E=30 look binary, favouring
  alarm 04:50 binary. **Not decided** — next dump cribs decide:
  current alarm 05:57 as `05 39` (binary) vs `05 57` (BCD) in the
  setting area, and latest-record duration 4:32 as BCD `04 32` /
  binary `04 20` / minutes 272.

### Field-order hypothesis vs server JSON

Server fields: sleep_datetime, wakeup_datetime, sleeping_time,
snooze_count, bed_in_from_sleeping_time (s),
bed_out_from_awakening_time (s), alarm_hour/min,
changing_sides[144]. The four datetimes plausibly are
bed-in / sleep / bed-out / wakeup in some order; bed_in→sleep gap
is 5 min both nights (bed_in_from_sleeping = 300 s if derived).
changing_sides is not obviously in the 64-byte record (FF padding
after rel 29); it may be a separate data type/area.

## Provisional config candidate

`config/hsl-002c.provisional.json` — record size/stride 64, binary
datetimes at rel 0/5/10/15, alarm bytes at rel 21/22. **Labelled
PROVISIONAL, not used by default.** Address base unknown
(0x20/0xA0/0x120 candidates for the first seen record).

## What the next dump must confirm

1. Full dump succeeds with v1.4.0 retries (chunk 32→128 adaptive).
2. Setting area contains alarm 05:57 (`05 39` or `05 57`) and
   device clock ~2026-12-27 evening (`1A 0C 1B .. ..` binary).
3. Record area base address, stride (64?), count (max 14),
   pointer/unsent bytes, latest record with duration 4:32.
4. Field semantics cross-checked against known answers + Apple
   Watch / Xiaomi Band 7 sleep onset/wake/duration for a new night
   (times only), paper sheet, and dump diff after changing only
   the alarm time.

---

# Full dump calibration (2026-12-27 18:58 JST, v1.4.0) — CALIBRATED

Source: `sessions/session-20261227-185852.dumphex.txt` saved verbatim
from the user-pasted session JSON. **It is 4096 hex chars = 2048
bytes** (not 4096 bytes), all bytes valid, tail `55 AA` at
0x7FE-0x7FF. MD5 of hex text `a5cdfa728a06dac57ec1ec9933825518`,
SHA-256 of decoded bytes
`2bbb764a6a208bab76a446feed28a7c7a084c70689e1410ebc536efe20b40c5a`.
Known answers: latest displayed sleep 4h32m, device clock
Device clock and alarm known answers were recorded locally.

## Memory map (2048 B)

| range | contents | confidence |
|---|---|---|
| 0x000-0x00F | product index (16 B) | high |
| 0x010-0x01F | FF | - |
| 0x020-0x02F | ASCII fragments in 4-byte cells (possible registered name; redacted here) | low |
| 0x030-0x06D | structured int16-like table, sign-symmetric waveform-like values (calibration/template candidate) | low |
| 0x06E-0x06F | `15 EA` (checksum candidate for above) | low |
| 0x070-0x0CF | FF | - |
| 0x0D0-0x0DF | setting block (below) | high for alarm |
| 0x0E0-0x0FF | status block: `[11 96][datetime 2026-12-27 18:58][20][11B random-looking, possible pairing material, redacted][00 01 01 86 C4 00 00]` | medium |
| 0x0F8-0x10F | two template-like entries containing `04 32`, `0E 00 15 04 32/30`, `01 3C 05 1E FF` (schedule/default candidate) | low |
| 0x110-0x11D | FF, then `01 FF` at 0x11C-0x11D (pointer/flag candidate) | low |
| 0x11E-0x49D | 14 record slots x 64 B (ring) | high |
| 0x49E-0x4DD | empty slot: prefix `CA 4D`, rest FF | high |
| 0x4DE-0x7FD | FF | - |
| 0x7FE-0x7FF | `55 AA` tail marker | high |

No obvious pointer/unsent byte: latest slot is 8, oldest 9, next
empty 14, but no 08/09/0E byte stands out near the setting/status
blocks (`01 01` at 0xF4-0xF5 and `01` at 0x11C are candidates only).
Sort records by bed-in datetime; do not trust slot order.

## Setting block 0x0D0

`49 85 | 00 | 05 39 | 1A 0C 1B 12 21 | 00 | 01 | 3C | 05 | 1E | FF`

- `05 39` = alarm **05:57 binary** (0x39=57) — matches known
  answer, and settles record alarm bytes `04 32` = **04:50 binary**.
  Confidence high.
- Datetime 2026-12-27 18:33 = clock-set / last-setting candidate
  (user reported clock set to 18:40 at 18:40; set a few minutes
  earlier is consistent). Status block datetime 18:58 = dump time
  candidate. Confidence medium.
- `01 / 3C=60 / 05 / 1E=30` mirror record tail bytes: alarm kind /
  sound seconds / snooze interval min / sukkiri window min
  candidates. Confidence medium-low.

## Records (14 nights, 2014-04-25..2014-06-11)

Slot layout confirmed as in SleepRecords.kt: 2B unknown prefix,
4 binary datetimes (bed-in / sleep / bed-out / wakeup), `00`,
alarm HH MM binary, kind, 60, 5, snooze count, 30, `00`,
33B movement-candidate area (mostly FF, non-FF cluster at
slot+34..38, occasionally +56/57 on pre-midnight bed-ins).

| bed-in | sleep | wakeup | bed-out | sleep dur (bed-out-sleep) | snooze |
|---|---|---|---|---|---|
| 2014-04-25 01:09 | 01:14 | - (all FF) | 04:48 | 214m | 0 |
| 2014-05-06 22:39 | 22:44 | 05-07 04:50 | 04:51 | 367m | 0 |
| 2014-05-08 01:52 | 01:57 | 04:23 | 04:39 | 162m | 3 |
| 2014-05-13 01:18 | 01:23 | 04:50 | 04:51 | 208m | 0 |
| 2014-05-14 01:46 | 01:51 | 04:49 | 04:49 | 178m | 0 |
| 2014-05-15 01:22 | 01:27 | 04:20 | 04:51 | 204m | 6 |
| 2014-05-16 01:36 | 01:41 | 04:26 | 05:01 | 200m | 7 |
| 2014-05-20 01:27 | 01:32 | 04:32 | 04:47 | 195m | 3 |
| 2014-05-20 23:12 | 23:17 | 05-21 04:21 | 04:41 | 324m | 4 |
| 2014-06-03 01:01 | 01:06 | 04:50 | 05:17 | 251m | 5 |
| 2014-06-04 00:55 | 01:00 | 04:23 | 05:13 | 253m | 10 |
| 2014-06-05 01:12 | 01:17 | 04:27 | 05:17 | 240m | 10 |
| 2014-06-08 23:07 | 23:12 | 06-09 04:46 | 04:46 | 334m | 0 |
| 2014-06-11 00:18 | 00:23 | 04:22 | 04:55 | **272m = 4h32m** | 6 |

All records: alarm 04:50, kind 01, 60, interval 5, sukkiri 30.

### 4:32 verdict — exact match, no forcing

Newest record (2014-06-11): bed-out 04:55 - sleep 00:23 =
**272 min = 4h32m**, exactly the displayed latest sleep. It is the
only 272 among all duration variants (sleep->wakeup,
wakeup->bed-out, bed-in->bed-out, etc.) of all 14 records.
Therefore device "sleeping time" = bed-out - sleep onset
(snooze period included). Confidence high.

### Field semantics evidence

- sleep = bed-in + 5 min in **all 14** records (fixed offset or
  minimum onset latency). High for encoding, medium for semantics.
- wakeup <= alarm 04:50 always; bed-out >= wakeup; wakeup is
  all-FF when measurement ended 04:48 before the alarm
  (2014-04-25). So wakeup = first awakening (sukkiri), bed-out =
  measurement end. Confidence high.
- Byte +28 = snooze count: wakeup->bed-out = count*5 + 0..3 min
  in every record (e.g. 10 snoozes = 50 min twice). Confidence high.
  This corrects the earlier "sequence candidate" guess.
- 2-byte slot prefix: no standard CRC16 (Modbus/CCITT/XMODEM/
  Kermit/X25/ARC/USB over header/slot, FF-as-0 variants) or sum
  matched, and value `42 C5` repeats on two different records, so
  it is not a plain checksum of slot contents. Unknown.
- Movement area: bit semantics unconfirmed. Non-FF cluster at
  slot+34..38 (5 bytes = 40 bits, 10-min-bin candidate =
  changing_sides-like), extra byte at +56/57 only for the three
  pre-midnight bed-ins. Exposed in-app as provisional bits only.

## Config

`config/hsl-002c.calibrated.json` + in-app default (v1.5.0):
status CALIBRATED, records address 286 (0x11E), numOfData 14,
size/stride 64. Provisional/uncalibrated configs kept for history.

## Still to confirm with a new night

1. New record lands in empty slot 14 (or overwrites oldest slot 9)
   and pointer/flag bytes change — dump diff after one night.
2. Bed-in/sleep/wakeup/bed-out semantics vs paper sheet + Apple
   Watch / Xiaomi Band 7 onset/wake/duration (times only).
3. Movement-bit time axis vs wearable movement.
4. Setting-block datetime updates on alarm/clock change (diff).

## Real-device confirmation 2026-12-27 19:43

- v1.5.0 records export confirmed on real device; saved verbatim as
  `sessions/records-20261227-1943.json` (14 records, newest slot 8,
  2014-06-11, sleepingMinutes 272).
- statusDatetimeCandidate updated to 2026-12-27 19:43 (tap time),
  supporting status block = last communication / current clock.
- prefixHex `42C5` duplicated in slot 7 and slot 10.
- v1.6.0 real-device read ~20s on 2026-12-27 19:43 (user report,
  down from ~15min).

## First new (unsent) record — generalized findings

A newly written record overwrote the oldest ring slot (14 records
maintained). Bed-in to sleep-onset was not fixed at 5 minutes in
this record, so sleep onset is movement-based (5-minute granularity
candidate). Wakeup + snoozeCount x snooze interval = bed-out held.
Displayed sleeping time equalled bed-out minus sleep onset.
The provisional movement area remained mostly 0xFF in the unsent
record, weakening the sent-record-erasure hypothesis. Outside the
setting/status blocks and the overwritten/next slots, no independent
pointer/unsent-counter change was observed.
(Personal session details are kept out of this public copy.)
