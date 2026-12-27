# HSL-002C protocol findings (from original APK analysis)

Analysis target (on yuta, i7 PC): `/home/muse/Sleep-OC-Project/nemuri.apk`
(28,201,788 bytes, not modified). Decompiled with jadx 1.5.2 + baksmali
for the two large state-machine classes. Class names below are the
obfuscated names in that APK; they are cited as evidence only. This
project is a clean-room implementation of the wire protocol facts; no
original code or assets are copied.

## Original app identity

- Package `jp.co.omron.healthcare.wl.android.nemuri1`, versionName 4.1,
  versionCode 19, minSdk 10, targetSdk 13, label 「ねむり体内時計」.
- Permissions include INTERNET, NFC, `com.felicanetworks.mfc.permission.MFC_ACCESS`.
  **No Bluetooth permission and no Bluetooth/GATT code at all.**
  Conclusion: on Android the official app talks to HSL-001/HSL-002C over
  NFC-F (FeliCa) only. HSL-002C's Bluetooth 4.0 LE is for the iOS app
  (consistent with contemporary product reporting: HSL-001 NFC only,
  HSL-002C added Bluetooth so iPhone could sync).
- Model strings in code: `HSL-001`, `HSL-002C`
  (`nemuri1/hw.java`, `nemuri1/SleepTypeActivity.java`); resource string
  also mentions `HSL-003T/HSL-004T`.

## The decisive limitation: product config is server-side

The device protocol engine (`module.aj`, `module.ao`, `module.aq`,
`module.g`) is generic across Omron WellnessLink devices. Everything
model-specific is **downloaded from the server**, not bundled:

- `module.g.a(String)` sends `req_product_ver` to `repv.php` and
  receives `product_info` (per-model config) and `protocol_conf`.
- Configs are stored AES-CBC encrypted (key/IV `"OmronHealthcare0"`,
  `module.af`) and parsed by `module.ao.a(byte[])` /
  `module.aq.a(byte[])`.
- Config keys (`module.ao` constructor) include:
  `model_id`, `index_num_of_datatypes`, `word_size_in_bytes`,
  `data_response_header_size`, `data_response_check_size`,
  `index_setting_read_address/size`, `index_setting_write_address/size`,
  `index_#_data_pointer_byte_offset_in_read/write`,
  `index_#_data_pointer_bit_layout`, `..._latest_pos_correction`,
  `..._min/max/clear_value`, `index_#_num_of_unsend_*`,
  `index_setting_info_read/write_address`, `index_setting_info_block_#_*`,
  `data_#_address`, `data_#_num_of_data`, `data_#_size`,
  `data_#_address_step`.
- Command definitions (`module.aq`): `GETPRODUCTINDEX`,
  `READMEMORYAREA`, `WRITEMEMORYAREA`, `ENDOK`, `ENDERR` — but the
  actual frame bytes for these are hardcoded in `module.ac` (below);
  the downloaded `protocol_conf` appears to be largely descriptive in
  this build (`module.ar` only stores it).
- Sleep-record parsing is also server-side: the app uploads raw bytes
  (`req_vital_upload`, `revu.php`) and later receives parsed JSON.
  Server JSON fields (`nemuri1/model/SleepDataOfAll.java`,
  `SleepData.java`): `measuredate`, `data_type`, `sleep_datetime`,
  `wakeup_datetime`, `sleeping_time` (min), `snooze_count`,
  `bed_in_from_sleeping_time`, `bed_out_from_awakening_time`,
  `alarm_hour`, `alarm_min`, `changing_sides[144]`
  (144 slots ⇒ 10-minute intervals over 24 h), device id 16.

**Therefore the HSL-002C memory map (setting-info address, data area
address, record size/count, pointer/unsent bit layouts, word size) and
the raw sleep-record byte layout are NOT recoverable from this APK.**
Any app claiming exact record parsing from this APK alone would be
guessing. NemuriLink instead implements the proven transport/framing,
dumps device memory read-only, and labels record extraction as
heuristic/estimated until a real dump pins the layout down.

## Transport: NFC-F mailbox (proven)

Two transports exist, selected in `module.m.h()`:

1. `p=1`: FeliCa Networks MFC service (`module.ak`/`module.al`) when
   `com.felicanetworks.mfc` versionCode > 102 is present.
2. `p=2`: direct Android `NfcF` (`module.ap`) otherwise — the path a
   modern phone takes, and the one NemuriLink implements.

Polling (`module.aj.a()`, `module.ap.a(int)`): system codes alternate
between **0x88B4** (FeliCa Lite, tried first; "caomei" in log strings)
and **0xFEE1** ("felica"). Polling command `06 00 <SC BE> 00 00`,
response 18 bytes `[len=18][01][IDm 8][PMm 8]`.

- After 0x88B4 polling, original reads service **0x000B**, block
  **0x82** and requires block bytes `[8]=0x00, [9]=0x53`
  (`module.ap.c()`, error "Caomei failed to match (polling)").
  NemuriLink logs a mismatch as a warning instead of aborting, so a
  first real-device session still produces a full log.
- After 0xFEE1 polling, original checks PMm pattern
  `?? E0 00 00 00 FF FF 00` (from byte 2) and IDm prefix
  `03 FE 00 1A` (`module.ap` fields `b`, `f297a`). NemuriLink logs
  the IDm-prefix result only.

Mailbox (`module.ap.a(byte[])` write, `module.ap.b(int)` read;
`module.ak` Block(9, i+176) on MFC path):

- Service code **0x0009** (little-endian on wire: `09 00`),
  blocks **0xB0, 0xB1, …**, block-list entries `80 <block>`.
- Write: FeliCa Write Without Encryption (0x08), frame split into
  16-byte blocks, zero-padded. Response 0x09, status flags at
  bytes 10/11 (`FF A1` = invalid service, `FF A2` = invalid block).
- Read: FeliCa Read Without Encryption (0x06), always 12 blocks
  (192 bytes). Response 0x07, status flags, block count at byte 12,
  data from byte 13; first data byte is the application frame length.
- 50 ms sleep before each transceive in the original.

## Application frames (proven, `module.ac` / `module.as` / `module.ad`)

All frames: `[totalLen][opcode][...][BCC]`, BCC = XOR of all preceding
bytes.

| Command | Frame |
|---|---|
| GETPRODUCTINDEX (op 0x00) | `08 00 00 00 00 10 00 18` |
| Memory access (op 0x01) | see below |
| END OK (op 0x0F) | `08 0F 00 00 00 00 00 07` |
| END ERR (op 0x0F) | `08 0F FF FF FF 00 00 F8` |

Memory access entries (`module.ad`): 3-byte big-endian 18-bit address
(top 2 bits are flags: `00` = read, `11` = write) + 1 size byte.
Frame layout (`module.ac.a(int)`): `[len][01][entries...][write
payloads...][00 terminator][BCC]`. Up to 2 entries per frame in the
original. Read size is a single byte.

Responses (`module.as.a(byte, byte[])`):
`[len][opcode|0x80][header (config size)][payload][result][BCC]`.
`0xFF` as response code = error frame. Result byte 0 = OK;
0xE0–0xE5 = retryable class, 0x50/51/52/70/71/72/79/7A/7C/7D/7E/7F =
fatal class (original exception mapping). Header size and check size
(result+BCC) are product config; max frame size is hardcoded 190
(`module.ao.b(8,0)`), so read chunk = 190 − header − check.

GETPRODUCTINDEX response is fully hardcoded (`module.as.a(byte[])`,
`module.aj.c()`): exactly 24 bytes, code 0x80, bytes 2–4 zero,
byte 5 = 0x10, **16-byte product index at bytes 6–21**, result
byte 22 = 0, BCC byte 23. This proves header size 6 and check size 2
for this command, and strongly suggests the same for memory reads
(header likely echoes address+size); NemuriLink defaults header=6,
logs the header bytes and address-echo check on every read, and makes
header size configurable.

## Original session flow (for reference; server steps omitted in our app)

Upload (`module.v`): load product configs → poll → GETPRODUCTINDEX →
server `req_complex` returns `model_id` + `member_mask` → read
setting-info (`ah.a(ah.d())`) → set data-type mask (`ah.b(mask)`) →
download unsent records (`ah.e()`/`ah.f()`, pointer/unsent logic in
`module.aj.g()`) → upload to server → validation read → clear unsent
(`ah.c(mask)`) → server setting-index exchange → write setting-info
(`ah.a(mask, bytes)`) → END OK (`ah.d(0)`).

Register (`module.r`): poll → GETPRODUCTINDEX → server identifies
model → read setting-info → server `req_save_setting` → END OK.
Cancel (`module.p`): END ERR.

User instruction evidence: resource strings say
「再度機器を端末にかざしてください」 (hold the device to the phone
again) and warn to check the device screen does not show `Err`.
No button sequence for entering communication mode was found in the
APK. FeliCa Plug style devices wake on RF field.

## What NemuriLink implements vs. not

Implemented (evidence-based):
- NFC-F polling 0x88B4 → 0xFEE1, identity check block (warning-only),
  mailbox write/read exactly as above, raw hex logging of every frame.
- GETPRODUCTINDEX with strict validation; product index displayed.
- Read-only memory dump via opcode 0x01 read entries over a
  configurable range (default addr 0, 4096 bytes, 128-byte chunks),
  gap recording, consecutive-error stop, chunk fallback to 16.
- END OK at session end (configurable, default on).
- Local persistence, history/detail, heuristic candidate extraction
  (BCD/binary/ASCII datetimes, small-value runs), CSV/JSON/log export
  via share/copy. No INTERNET permission; no vendor server contact.
- Synthetic sample session for UI/parser verification.

Not implemented (insufficient evidence; would be guessing):
- Exact sleep-record parsing (bedtime/onset/wake/duration/toss-turn
  counts as authoritative values). Candidates are labelled 推定.
- Time sync, alarm read/write, setting-info write, unsent-flag clear:
  all need the server-side setting-info layout. Writing blind could
  corrupt device settings, so v1.0.0 never writes device memory.
  (The write-frame builder exists in `Protocol.kt` for tests/future
  use and is not invoked by the UI.)
- Bluetooth LE: not present in the Android original; iOS-only path.
  No BLE UUIDs exist in this APK to implement from.
- Battery level: no evidence in APK.

## Next step to exact parsing

One real session log + dump from an HSL-002C with known sleep records
(e.g. note the device-displayed sleep duration/alarm for the last
night) should pin down: which system code answers, product index
contents, valid address range, header echo behaviour, record stride,
and datetime encoding. Dump range/chunk/word-size/header are
adjustable in-app so iteration may not even need a rebuild.

## v1.1.0 additions (2026-12-27, local parsing decision)

User decision: 「サーバーはローカル解析で進めて」 — replace the vendor
server logic in-app; no vendor connection, no self-hosted server, no
compat mock. Server-side schema archaeology (endpoints, product_info /
protocol_conf fields, revu.php upload/response) is in SERVER_PROTOCOL.md.
Public-source findings that amend the above:

- WellnessLink service terminated: smartphone apps (incl. ねむり体内時計)
  ended 2017-12-06, PC service 2018-03-13; successor WM app ended
  2022-03-31. No official server path exists anymore (endpoints were not
  probed). Sources in SERVER_PROTOCOL.md.
- Transfer-mode state: the device remembers NFC-family (Android/PC tray)
  vs BLE-family (iPhone) setup; an iPhone-configured unit may not respond
  to Android NFC until the mode is changed (front button to wake display,
  then hold rear [SET]). This qualifies the earlier "just tap" note.
- Err has two meanings: transfer failure (retry transfer) vs malfunction
  (reseat batteries; records/settings survive battery removal).
- Max 14 records confirmed by official manual; untransferred-mark blinks
  at >=10, solid at 14 (oldest deleted first).
- No public reverse-engineering of HSL-002C NFC-F/BLE protocol was found.

App-side: config-driven local parser (`LocalParser.kt`, schema v1,
HSL-002C config UNCALIBRATED with null placeholders — extracts nothing
until calibrated), known-answer capture attached to dump JSON, dump diff
(in-app + tools/dump_diff.py). Real-device communication still UNVERIFIED.
