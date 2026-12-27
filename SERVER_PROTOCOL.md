# HSL-002C 元アプリ サーバー側プロトコル考古学（APKのみから）

対象: `jp.co.omron.healthcare.wl.android.nemuri1` v4.1（versionCode 19）の
`nemuri.apk`（yuta `/home/muse/Sleep-OC-Project/nemuri.apk`、未変更）。
証拠は yuta 上の jadx デコンパイル
`~/Sleep-OC-Project/work/decompiled/sources/`（+ `smali/`、`unzip/`）のみ。
**Omron / watashi-move / nemuri-lab のいずれのエンドポイントへも HTTP
リクエストは送っていない。** 資格情報の取得・使用もしていない。
補助AI（gemma4:26b）は**使用していない**。

表記: クラス名は難読化名のまま証拠として引用する。パッケージは原則
`jp.co.omron.healthcare.wl.android` 配下で、`module.*`（WLAccessLib 相当）、
`nemuri1.a.*`（watashi-move API リクエスト）、`nemuri1.model.*`、
`base.*` と略す。推論は「（推論）」と明記する。ハードコードされた
OAuth consumer key/secret、`hd` の値、PBE salt の値は、存在と用途だけを
記し値は転記しない（AES キーは既存 `PROTOCOL.md` に記載済みのもの）。

## 0. 全体像 — サーバーは2系統ある

元アプリは独立した2つのサーバー系を使う。

1. **WellnessLink 機器系**（`module.*`）: 機器設定（product_info /
   protocol_conf）の配布、機器登録、未送信データの生バイトアップロード、
   設定情報（setting_index）の交換。ホストは assets の
   `wlapp.properties` から復号され、パスは `/cs/*.php`。
   認証は `auth_key` / `access_key`（§4.1）。Cookie は使わない
   （`jp/co/omron` 配下に Cookie 処理なし）。
2. **watashi-move 系**（`nemuri1.a.*`）: ユーザーアカウント、解析済み
   睡眠データの取得、手入力データ、アラーム設定、機器登録の紐付け。
   `https://www.watashi-move.jp/api/*.php` 等。認証は OAuth 1.0a
   xAuth + HMAC-SHA1 署名（§4.2）。Cookie は使わない。

**睡眠レコードの解析はどちらのクライアント側にも無い。** 機器系へ
生バイト列（`vital_data`）を送り、解析結果は watashi-move 系の
`measuredata.php` から JSON で戻ってくる。両系の紐付けは
`access_key`（機器系）→ 登録用 URL → `accesskey`（watashi-move 系
`equipment.php` / `eqbodyinfo.php`）という流れと推定される（推論、
§6.4）。

## 1. エンドポイント一覧

### 1.1 機器系（module.g → module.am）

ベース URL は `module.am` コンストラクタが
`scheme + servername + "/cs/"` で組み立てる。scheme は
`serverport` が `"80"` なら `http://`、`"443"` なら `https://`、
それ以外は `IllegalArgumentException("invalid assets")`。
`servername` / `serverport` / `version` / `hd` は assets
`wlapp.properties` の値（16進文字列）を AES-128-CBC/PKCS5Padding
（キー=IV=`"OmronHealthcare0"`、`module.m.a(String)`）で復号したもの。

有効値（後勝ちで上書きされる2組とも同一）:

- `servername = vdu.wellnesslink.jp`、`serverport = 443`
  → ベースは `https://vdu.wellnesslink.jp/cs/`
- `version = a.2.2.0`（`sw_ver` として送られる。`module.m.k`）
- `hd` = 32文字の文字列（値は転記しない。§4.1 の MD5 材料）
- `usefelicastub = 0`（平文。コードから参照箇所なし）

コメントアウトされた代替ホスト（無効。復号して確認）:

| ラベル | host | port |
|---|---|---|
| vdu | `vdu.wellnesslink.jp` | 443 |
| omron | `omron.wellnesslink.jp` | 443 |
| demo | `demo.wellnesslink.jp` | 80 |
| wltest | `wltest.adonis-grp.co.jp` | 80 |
| navilink | `navilink.adonis-grp.co.jp` | 80 |
| pc1〜pc7, pc9 | `pc{1..7,9}.wltest-ohq.biz` | 80 |
| pc110b | `pc110b.inptest-ohq.biz` | 80 |

コメントには `pc109b.inptest-ohq.biz` の URL もあるが、そのブロックの
有効値は上記のとおり本番ホストに差し替えられている。旧 `version`
（a.1.0.0 / a.2.0.0）と旧 `hd` もコメントで残っている。

全リクエストは POST、本文はフォーム項目 `json` 1個（§3）。
`module.g` の各メソッドが `req` 値とパスを決める:

| パス | req | module.g メソッド | 用途 |
|---|---|---|---|
| `rech.php` | `req_challenge` | `a(int,String,String,String,String)` | 認証チャレンジ取得 |
| `reah.php` | `req_auth_key` | `a(String,String)` | auth_key 発行 |
| `repv.php` | `req_product_ver` | `a(String)` | product_info / protocol_conf 取得 |
| `reqx.php` | `req_complex` | `a(boolean,byte[],String)` | product_index → access_key / model_id / member_mask |
| `revu.php` | `req_vital_upload` | `a(String,byte[],String,byte[])` / `a(...,int)` | 生データアップロード |
| `revd.php` | `req_validation` | `a(String,byte[])` | サーバー指定範囲の再読データ検証 |
| `rese.php` | `req_setting_index` | `a(String,byte[],String)` | 設定情報の交換（書くべきブロック取得） |
| `ress.php` | `req_save_setting` | `b(String,byte[],String)` | 設定情報の保存（機器登録時） |
| `rewv.php` | `req_write_complete` | `a(String,String,String)` | 書き込み完了通知、登録URL取得 |

### 1.2 watashi-move 系（nemuri1.a.*）

実行基盤は `base.a.b`（HttpURLConnection）。GET/DELETE はパラメータを
クエリ文字列に、POST/PUT は本文に、どちらも
`application/x-www-form-urlencoded` 形式（キー昇順ソート、
`nemuri1.a.a.a(List)` + `base.b.c.a` の percent-encode）で送る。
ヘッダは `Content-Type: application/x-www-form-urlencoded`、
`Charset: utf-8`、`Connection: Keep-Alive`、および OAuth
`Authorization`（§4.2）。接続/読取タイムアウト各60秒。
応答は HTTP 200〜499 の範囲で本文を JSON として解釈し、`errinfo`
キーがあれば失敗扱い（`nemuri1.a.d` / `a.f` の `a(Object)`）。
503 は別扱いの通信エラー。日付形式は `base.b.a`:
`d(Calendar)`=`yyyyMMddHHmmss`、`f(Calendar)`=`yyyyMMdd`、
`e(Calendar)`=`yyyy-MM-dd'T'HH:mm:ssZZ`（GMT+9 前提の Calendar 変換
`a(Calendar)` を併用）。

| メソッド | パス | クラス | パラメータ |
|---|---|---|---|
| GET | `/oauth/get_access_token.php` | `a.o` | xAuth ログイン（§4.2） |
| GET | `/oauth/get_access_token.php` | `a.am` | トークン更新（session_handle） |
| GET | `/api/version_check.php` | `a.ab` | `app_version`, `original_app_version` |
| GET | `/app_info/api/wl_application_info.php` | `a.ac` | `wl_application_no=6` |
| POST | `/api/useradd.php` | `a.g` | `format=json`, `data`=ユーザー登録JSON |
| GET | `/api/userinfo.php` | `a.aa` | （なし。OAuthのみ） |
| PUT | `/api/userinfo.php` | `a.ak` | `format=json`, `data`=ユーザー情報JSON |
| GET | `/api/sessioninfo.php` | `a.x` | （なし）→ `session_key` |
| POST | `/api/equipment.php` | `a.al` | `data`=`{accesskey, number}` |
| GET | `/api/eqbodyinfo.php` | `a.s` | `accesskey` |
| GET | `/api/eqsetting.php` | `a.t` | `device=16` |
| PUT | `/api/eqsetting.php` | `a.ae` | `data`=アラーム設定JSON（§7.3） |
| GET | `/api/measuredata.php` | `a.y` | 睡眠データ取得（§7.1） |
| GET | `/api/measuredata.php` | `a.u` | `index=500,1000`, `data_unit=2`, 期間 |
| GET | `/api/measuredata.php` | `a.p` | `index=413,414`, 期間 |
| PUT | `/api/measuredata.php` | `a.ai`/`a.ah`/`a.aj`/`a.af` | 手入力（§7.2） |
| DELETE | `/api/measuredata.php` | `a.i` | `data`=`{datas:[{device,vitals:[{measuredate}]}]}` |
| GET | `/api/insidewatch.php` | `a.r` | `get_type=2`, `data_type=3`, 期間 |
| GET | `/api/activity_meal_time.php` | `a.q` | `activity_id=1,2`（または単一）, `sort=1`, 期間 |
| PUT | `/api/activity_meal_time.php` | `a.ad` | `data`=活動/食事JSON |
| DELETE | `/api/activity_meal_time.php` | `a.h` | `data`=`{datas:[{activity_id,vitals:[{measuredate}]}]}` |
| GET | `/api/sleep_type_judge.php` | `a.z` | `start_date`, `end_date`（yyyyMMdd） |
| GET | `/api/reception_list.php` | `a.w` | `message_type`, `last_update_datetime` |
| POST | `/api/service_info.php` | `a.ag` | `data`=`{service_id}` |
| GET | `http://nemuri-lab.jp/recipe/app.json` | `a.v` | （なし。ただし OAuth ヘッダは付く） |

`a.v` は `nemuri1.a.d` 継承のため、平文 HTTP でも OAuth
Authorization ヘッダ（oauth_token 含む）が送られる。実行タスクは
`a.l`（HttpHost `nemuri-lab.jp:80`）で、他は `a.e`
（`www.watashi-move.jp:443`）。ただし HttpHost は DNS 失敗時の
再解決にしか使われず、実接続は URL 文字列から行われる（`base.a.b.b()`）。

### 1.3 WebView / ブラウザ用 URL（resources.arsc 文字列）

API ではなく画面遷移用。`ga_ref=serv_005` 等の計測パラメータ付き。

- `https://www.watashi-move.jp/mb/login.php`
  （`?wllink=1&utm_source=splocal&utm_medium=androidapp&utm_campaign=serv_005` 版もあり）
- `https://www.watashi-move.jp/mb/regist/top.php?aid=5&sid=0&utm_source=splocal&utm_medium=androidapp&utm_campaign=serv_005`
- `https://www.watashi-move.jp/mb/regist/id_forget.php?ga_ref=serv_005`
- `https://www.watashi-move.jp/mb/regist/reset_password.php?ga_ref=serv_005`
- `https://www.watashi-move.jp/m_member/home/index.php?ga_ref=serv_005`
- `http(s)://www.watashi-move.jp/sp/wm/_sys/nemuri3/{app,about,help,info,me,convenient}.html?ga_ref=serv_005`
  （convenient のみ `.htm`、info/me はパラメータなし）
- `http://www.watashi-move.jp/sp/wm/{wl_about.html,legal.html,magazine_policy.html,support/index.html}?ga_ref=serv_005`
- `http://www.watashi-move.jp/mb/support/terms.php?ga_ref=serv_005`
- `http://www.d-healthcare.co.jp/sp/privacy_policy.html`
- `http://www.wellnesslink.jp/p/about/app06.html`
- `http://nemuri-lab.jp/`、`http://nemuri-lab.jp/recipe/`

Facebook / Twitter / Google Analytics 等サードパーティ SDK の
エンドポイントは本書の対象外（dex 内に存在はする）。

## 2. 機器系の直列化形式（module.k）

リクエスト/レスポンスとも「JSON に似た」独自形式で、実 JSON パーサは
使わない。`module.k` が型タグ付きで保持する:

| 型 | 意味 | 直列化 |
|---|---|---|
| 1 | Integer | 数値そのまま |
| 2 | String | `"..."`（エスケープなし） |
| 3 | byte[] | Base64 文字列（`Base64.encodeToString(...,0)` = DEFAULT、76文字改行あり） |
| 4 | String[] | `["...","..."]` |
| 5 | byte[][] | Base64 文字列の配列 |
| 6 | URL 文字列（受信専用） | バックスラッシュ除去して返す |

送信（`k.a()`）は Hashtable の列挙順（順序不定）で
`{"key":value,...}` を組み立てる。文字列値のエスケープは一切しない。
受信（`k.a(String)`）は手書きパーサで、制約が多い:

- 先頭 `{` 末尾 `}` でなければ無視（空のまま）。
- 値は文字列 / 整数 / 文字列配列のみ。入れ子オブジェクト・浮動小数・
  真偽値・null は解釈できない（整数化失敗でパース全体を打ち切る）。
- 空文字列 `""` の値はキーごと捨てられる。
- 型3/5 の取得時（`k.a(String,int)`）はバックスラッシュを除去してから
  Base64 デコードする（サーバーが `\/` 等でエスケープしてくる前提と
  推定）。
- 型6（`url`）の取得はバックスラッシュ除去のみ。`#`→`:` 変換の
  分岐があるが到達不能なバグ（`k.c(String)`）。

転送（`module.am`）:

- HTTP（port 80）: Apache HttpClient、`UrlEncodedFormEntity` で
  `json=<本文>` を percent-encode して POST。プロキシ設定があれば
  失敗時に1回だけプロキシ経由で再送する。
- HTTPS（port 443）: HttpsURLConnection で `"json=" + 本文` を
  **エンコードせず**そのまま POST する（smali `am.c` で確認）。
  Base64 中の `+` や改行がそのまま送られるため、サーバー側は
  フォームデコードの揺れを吸収しているはずである（推論）。
  カスタム HostnameVerifier / TrustManager は設定しない。
- タイムアウトは接続・読取とも60秒。成功は HTTP 200 のみ。
  それ以外は `am.a(int)`: 400→`q` type1、503→type4、その他
  （2xx/3xx/401/404/500 等すべて）→type10 `com error(<code>)`。
- 応答本文は文字列化して `module.k` に渡す。文字コード指定は
  実質プラットフォーム既定（UTF-8 前提）。

## 3. 認証・セッション

### 3.1 機器系: auth_key / access_key / member_mask

- **ログイン**（`module.m.a(String id, String pw)` → `module.o`）:
  id は4〜16文字 `[0-9a-zA-Z_\-@.]+`、pw は8〜20文字 `[0-9a-zA-Z]+`。
  手順は (1) `rech.php` `req_challenge`（type=1: `id`, `pw`, `sw_ver`）
  → `challenge_key`, `identifier_key`, `sw_ver` を受領、
  (2) `reah.php` `req_auth_key` で
  `sw_hash` = MD5( `ae.b(hd)` ‖ challenge_key のバイト列 ) を
  Base64（型3）で送り、`identifier_key` を添える → `auth_key` 受領、
  (3) `repv.php` で製品設定を更新。
  `ae.b(String)` は16進文字列をバイト列化し、16バイトに左ゼロ詰め
  （超過は先頭16バイト）する。`hd` は32文字なので16バイトちょうど。
- **auth_key の保持**: `module.g.f`。永続化は SharedPreferences では
  なく内部ファイル `files/sp0` のオフセット32・37バイト固定長
  （`module.b` スロット2、`module.a` の RandomAccessFile 方式）。
  全ゼロ37バイトは「未保持」扱い（`g` コンストラクタ、`g.a()`）。
  37バイトで切り詰め/ゼロ詰めされるので、auth_key は最大37文字想定。
- **auth_key 更新**: 各リクエストで `status="100"` が返ると
  `g.f()` が `rech.php`（type=3: `auth_key`, `sw_ver`）→
  `reah.php` で再発行し sp0 に保存する。ただし**元のリクエストは
  再送されない**。`revu`/`revd` は成功として返り、`repv`/`reqx`/
  `rese`/`ress`/`rewv` は元の応答の解析を続行する。
- **challenge の type**（`g.a(int,...)`、`g.f303a=0,b=1,c=2,d=3`）:
  0=`session_key` のみ、1/2=`id`+`pw`、3=`auth_key` のみ。
  このアプリで使われるのは 1（ログイン）と 3（更新）のみ。
  0 の `session_key` は watashi-move の `sessioninfo.php` が返す
  `session_key`（`nemuri1.model.ag`）と同名だが、接続箇所は
  APK 内に無い（ライブラリ側の汎用機能と推定）。
- **ダミー auth_key**: `repv.php` と `reqx.php` は本物の auth_key で
  なく `"aaaaaaaa0000000000000000000000" + version`
  （= `aaaaaaaa0000000000000000000000a.2.2.0`）を送る。つまり
  製品設定取得と機器識別は未ログインでも通る設計。
- **access_key / model_id / member_mask**: `reqx.php`
  `req_complex` に `product_index`（GETPRODUCTINDEX の16バイト、
  Base64）と `last_modified` を送ると、`access_key`（文字列）、
  `model_id`（文字列、例 `HSL-002C`）、`member_mask`（整数）が返る。
  `access_key` は以降 `revu`/`revd`/`rese`/`ress`/`rewv` の全てに
  添えられる機器個体（+会員）の識別子。`member_mask` は
  データ種別（datatype）のビットマスクで、bit i が立った種別だけ
  未送信データを読み出す（`module.aj.g()`、`ah.b(mask)`）。
  mask=0 のときは全種別（255）扱いになる（`aj.g()` の `k==0?255:k`）。
- **会員ID**: 機器系 JSON に member_id 相当の明示フィールドは無い。
  会員との紐付けは auth_key / access_key の内部に閉じている（推論）。

### 3.2 watashi-move 系: OAuth 1.0a xAuth

- ログインは `a.o`: GET `/oauth/get_access_token.php` に
  `oauth_consumer_key`（ハードコード、41文字）、`oauth_timestamp`
  （秒）、`oauth_nonce`（UUID）、`oauth_signature_method=HMAC-SHA1`、
  `oauth_version=1.0`、`x_auth_username`、`x_auth_password`、
  `x_auth_mode=client_auth`、`oauth_signature` をクエリで送り、
  同じパラメータ集合を `Authorization: k="v", ...` ヘッダにも入れる
  （`nemuri1.a.a.b(List)`。`OAuth` プレフィックスや realm は無い。
  oauth_signature だけ percent-encode しない）。
- 署名（`nemuri1.b.f`）: 署名対象 =
  `METHOD & percent-encode(URL) & percent-encode(キー昇順の
  k=v&... )`、鍵 = `percent-encode(consumer_secret) &
  percent-encode(token_secret or "")`、HMAC-SHA1 → Base64 →
  percent-encode。consumer_secret はハードコード（32文字）。
  percent-encode は `URLEncoder.encode` + `+`→`%20`, `*`→`%2A`,
  `%7E`→`~`（`base.b.c.a`）。
- 通常 API（`a.d` / `a.f` の `c()`）: パラメータ本体（`data` 等）と
  OAuth パラメータ（consumer_key, oauth_token, timestamp, nonce,
  signature_method, version）を合わせて署名し、OAuth 分だけを
  Authorization ヘッダに入れる。本体パラメータはクエリ/本文へ。
- トークン応答はフォーム形式文字列で、`AccessToken` が
  `oauth_token`, `oauth_token_secret`, `oauth_expires_in`
  （既定3600秒）, `oauth_session_handle`,
  `oauth_authorization_expires_in`（既定15552000秒=180日）を拾う。
  更新は `a.am`（`oauth_token` + `oauth_session_handle` で署名鍵に
  token_secret 使用）。`Token Expired` エラー時は更新して
  元リクエストを再試行する仕組みが `base.ActivityBase` にある。
- 永続化: 応答文字列そのままを SharedPreferences キー `AccessToken`
  に平文保存（`nemuri1.ey`、`SplashActivity`）。ログインIDは
  `LoginIdEnc` に PBEWithSHAAnd256BitAES-CBC（salt は
  `base.ActivityBase.f241a` の固定16バイト、反復1024、鍵256bit、
  パスワード=パッケージ名、IV=パッケージ名末尾16文字）で暗号化して
  Base64 保存（`base.b.b`）。旧 `LoginId` / `Password` /
  `PasswordEnc` キーは起動時に移行・削除される。`UserId`（int）も
  保存され、ユーザー別キー・DB名の接尾辞になる（§8）。

### 3.3 暗号の使い分けまとめ

| 対象 | 方式 | 鍵材料 | 証拠 |
|---|---|---|---|
| wlapp.properties 値 | AES-128-CBC/PKCS5、値=16進 | キー=IV=`OmronHealthcare0` | `module.m.a` |
| product_info / protocol_conf の保存 | AES-128-CBC/PKCS5 | 同上 | `module.af.a/b` |
| sw_hash | MD5 | `hd`（16進→16B）‖ challenge_key | `module.g.a(String,String)` |
| OAuth 署名 | HMAC-SHA1 | consumer_secret & token_secret | `nemuri1.b.f` |
| LoginIdEnc | PBE-SHA-256bitAES-CBC | パッケージ名 + 固定salt | `base.b.b` |

いずれも鍵が APK 内にあり、秘匿性は無い。ローカル解析への置換では
互換性のためだけに意味を持つ。


## 4. product_info / protocol_conf スキーマ

### 4.1 取得と保存

`repv.php` `req_product_ver`（`module.g.a(String lastModified)`）:

- 送信: `req`, `auth_key`=ダミー（§3.1）, `last_modified`
  （前回値。初回は空文字列 `""`。`module.v` / `module.r` は
  キャッシュがあれば保存値、無ければ `""` を渡す。ただし
  `module.k` は空文字列値を送れる（受信側で捨てるのは自前パーサ））。
- 受信: `status`, `last_modified`（文字列）, `product_info`
  （型5: Base64 文字列の配列）, `protocol_conf`（同）。
  `product_info` が null でなければ保存し、`last_modified` を更新。
  null のときは何もしない（更新なし、と推定）。
- 各 `product_info[i]` の復号後（Base64 デコード後）は
  **JSON ではなく `key=value` 行形式の UTF-8 テキスト**
  （`module.ao.a(byte[])`: 行長3未満と `=` の無い行を捨て、
  最初の `=` で分割、key/value を trim）。機種ごとに1要素。
- `protocol_conf` は先頭要素 `[0]` だけが使われ、INI 形式
  （§4.4）。2要素目以降は無視される。

保存形式（`module.g.a(byte[][],byte[][])` + `module.d` + `module.a`）:
内部ファイル `files/sp1` に、AES 暗号化した protocol_conf、
続けて各 product_info の暗号文を連結。`files/sp2` に索引:
オフセット0に件数（4B BE）、4に protocol_conf 暗号文長（4B BE）、
32に `last_modified`（19バイト固定長。19文字なので
`yyyy/MM/dd HH:mm:ss` 形式と推定）、64以降に機種ごとの
（オフセット4B, 長さ4B）ペアを8バイト刻みで置く。
読み出しは `g.c()`（全機種を `model_id` → `ao` の Hashtable 化）と
`g.d()`（protocol_conf → `aq`）。復号失敗は `C` type2
"decrypt failed"。キャッシュ有無は sp1/sp2 両ファイルの存在
（`g.b()`）。アップロード/登録のたびに、キャッシュが無ければ
`last_modified=""` で、あれば保存値で `repv.php` を叩いてから
読み直す（`module.v` / `module.r` の smali 呼び出し列）。

### 4.2 product_info 全フィールド（module.ao コンストラクタの表）

型コード: `S`=文字列そのまま、`D`=10進整数、`H`=16進整数、
`B`=真偽（文字列 `"true"` のときだけ1、それ以外0）。
パース失敗・欠落は0（文字列は null）。`#` は1始まりの番号に置換され、
`index_setting_info_block_#_*` はブロック数、それ以外は
データ種別数だけ繰り返される。番号は表の行インデックスで、
`ao.b(番号, 種別index)` / `ao.a(番号, 種別index)` で引く。
行10〜19と43〜49は空スロット（予約）で、対応するキーは無い。

| # | キー | 型 | NFC 読み書きでの使われ方（証拠） |
|---|---|---|---|
| 0 | `model_id` | S | Hashtable のキー。`req_complex` の model_id で引く（`aj.a(String)`）。無ければ "product conf is not found" |
| 1 | `hid_vender_id` | S | **未使用**（綴りは vender。USB HID 用と推定） |
| 2 | `hid_product_id` | S | **未使用** |
| 3 | `index_num_of_datatypes` | D | データ種別数。各種別配列の長さ、走査範囲（`aj.g/c/f`） |
| 4 | `word_size_in_bytes` | D | アドレス単位。汎用読み `aj.a(addr,size)` でチャンクごとにアドレスを `size/word_size` 進める |
| 5 | `data_response_header_size` | D | 応答フレームのヘッダ長。ペイロード切り出し開始位置、チャンク上限計算（`as` コンストラクタ、`aj.g/a`） |
| 6 | `data_response_check_size` | D | 応答末尾の検査部長（result+BCC）。result バイトは `frame[len-check]`、BCC は XOR を `len-check` まで（`as.a(byte,byte[])`） |
| 7 | `data_response_result_byte_offset` | D | 格納のみ。**呼び出し箇所なし**（result 位置は check_size から決まる） |
| 8 | `data_response_max_frame_size` | D | **値は捨てられ**、`ao.b(8,0)` は常に190を返す。読みチャンク上限 = 190 − header − check |
| 9 | `sound` | D | 格納のみ。**未使用** |
| 20 | `index_clear_each_data` | B | 未送信クリア方式の切替（`aj.c(mask)`、§4.3） |
| 21 | `index_setting_read_address` | H | ポインタ/未送信数エリアの読み出しアドレス（`aj.g/c`） |
| 22 | `index_setting_read_size` | D | **未使用**（読みサイズは #25 を使う） |
| 23 | `index_setting_write_address` | H | 未送信クリアの書き込み先ベース（`aj.c`） |
| 24 | `index_setting_write_size` | D | **未使用** |
| 25 | `index_setting_pointer_unsend_size` | D | ポインタ/未送信数エリアのバイト数。読み出しサイズと一括書き戻しサイズ |
| 26 | `index_#_data_pointer_byte_offset_in_read` | D | 読んだエリア内でのポインタのバイトオフセット |
| 27 | `index_#_data_pointer_byte_offset_in_write` | D | **未使用**（ポインタは書き戻さない） |
| 28 | `index_#_data_pointer_bit_layout` | S | ポインタのビットレイアウト（§4.3） |
| 29 | `index_#_data_pointer_latest_pos_correction` | D | ポインタ値への加算補正（最新位置補正） |
| 30 | `index_#_data_pointer_min` | D | ポインタの最小値（リングバッファ下限） |
| 31 | `index_#_data_pointer_max` | D | ポインタの最大値（上限。未送信数の上限は max+1 として流用） |
| 32 | `index_#_data_pointer_clear_value` | H | **未使用** |
| 33 | `index_#_num_of_unsend_byte_offset_in_read` | D | 未送信数のバイトオフセット（読み） |
| 34 | `index_#_num_of_unsend_byte_offset_in_write` | D | 未送信数クリア値の書き込みオフセット |
| 35 | `index_#_num_of_unsend_bit_layout` | S | 未送信数のビットレイアウト。長さ/8 がクリア書き込みバイト数にもなる |
| 36 | `index_#_num_of_unsend_min` | D | 未送信数の最小値（通常0と推定） |
| 37 | `index_#_num_of_unsend_clear_value` | H | クリア時に書く値（BE、幅は #35 の長さ/8 バイト） |
| 38 | `index_setting_info_read_address` | H | 設定情報（setting_index）の読み出しアドレス（`aj.a(size)`） |
| 39 | `index_setting_info_write_address` | H | 設定情報書き込みのベースアドレス（`aj.a(mask,bytes)`） |
| 40 | `index_setting_info_num_of_blocks` | D | 設定情報ブロック数 |
| 41 | `index_setting_info_block_#_address_offset` | D | ブロックの書き込みアドレスオフセット（#39 に加算） |
| 42 | `index_setting_info_block_#_size` | D | ブロックのバイト数。合計が読み出しサイズ（`aj.d()`） |
| 50 | `data_#_address` | H | データエリア先頭アドレス |
| 51 | `data_#_num_of_data` | D | 格納のみ（欠落時 `ao.b(51)` は1）。**呼び出し箇所なし** |
| 52 | `data_#_size` | D | 1レコードのバイト数。vital_data への詰め直し単位（`aj.e()`） |
| 53 | `data_#_address_step` | D | レコード1件あたりのアドレス進み（`aj.a(pointer,unsent,max,chunk,type)` の換算） |

未使用フィールドの判定は `ao.b/a` 呼び出しの全検索（jadx + smali）
による。つまり HSL-002C の実値が分かっても、#1,2,7,8,9,22,24,27,32,51
はこのアプリの動作に影響しない。逆に、実値が無いと決まらないのは
アドレス系（#21,23,38,39,41,50）、サイズ系（#4,5,6,25,42,52,53）、
ポインタ/未送信のオフセットとレイアウト（#26,28,29,30,31,33,35,36,37）、
種別数（#3）である。

### 4.3 ビットレイアウトとポインタ/未送信数の解釈（module.aj）

`aj.a(byte[] area, int offset, String layout, int correction,
int min, int max, int mode)` が唯一の解釈器:

- `layout` はビット列を表す文字列。右端が最下位ビット。
  `'1'` の位置が値のマスク、`'0'` と `'F'` は無視、
  `'E'` は偶数パリティビット、`'O'` は奇数パリティビット
  （パリティ不一致は `n` type16 "even/odd parity check err"）。
- 読むバイト数 = ceil(layout長/8)。`area[offset..]` を
  ビッグエンディアン整数として読み、マスクして `correction` を加える。
  レイアウトが8の倍数長でない場合の上位ビットの扱いは上記の通り
  （バイト列全体を整数化してからマスクする）。
- 範囲補正: 値 > max なら `min + (値 - max)`（1回だけ）。
  値 < min なら、mode=0（ポインタ）では max を返し、
  mode=1（未送信数）では値<0 のとき0、それ以外はそのまま返す。

ダウンロード計画（`aj.g()`）:

1. `index_setting_read_address` から
   `index_setting_pointer_unsend_size` バイトを読む。
2. member_mask のビットが立った種別ごとに、ポインタ
   （#26/#28/#29/#30/#31、mode=0）と未送信数
   （#33/#35、補正0、min=#36、max=ポインタmax+1、mode=1）を解釈。
   `aj.l==1` のときは未送信数を全件（max-min+1）とする分岐があるが、
   `l` を1にする箇所が無く到達不能（全件取得モードの残骸と推定）。
3. `WMB-02C` だけ特殊処理（種別1のポインタ/未送信数を
   種別0から24倍換算）。HSL 系には関係しない。
4. レコード範囲をアドレスに換算（`aj.a(pointer,unsent,max,chunk,type)`）:
   データエリアは `data_#_address` 起点、`data_#_address_step` 刻みの
   リングバッファで、ポインタが最新レコード位置、そこから
   未送信数件を遡る。エリア先頭を跨ぐ場合は2区間に分ける。
   読みは最大チャンク（190−header−check）ごとに、アドレス降順で
   積まれる。1アドレス単位あたりのレコード換算には
   `data_#_size / data_#_address_step` が使われる。

実データ取得（`aj.e()` / `aj.f()`）:

- 積まれた読みコマンドを順に実行し、応答ペイロードを逆順に連結して
  時系列順に戻す（推論: 古い順）。
- レコードごとに先頭へ1バイトの種別番号（1始まり）を付け、
  `[種別][data_#_size バイト]` の繰り返しに詰め直す。
- 種別番号の昇順に連結したものが `vital_data` の中身になる。
  未送信が0件の種別は含まれず、全種別0件なら null。

未送信クリア（`aj.c(mask)`）:

- `index_clear_each_data=true`: 種別ごとに
  `index_#_num_of_unsend_clear_value` を
  （bit_layout長/8）バイト BE で
  `index_setting_write_address + index_#_num_of_unsend_byte_offset_in_write`
  へ個別に書く。
- false: ポインタ/未送信エリアを読み直し、バッファ内の
  書き込みオフセット位置へクリア値を上書きして、
  `index_setting_pointer_unsend_size` バイトを
  `index_setting_write_address` へ一括で書き戻す。
- どちらもビットレイアウトのマスクは適用されず、対象バイト全体が
  クリア値で置換される。同じバイトに他フィールドが同居する機種では
  クリア値自体がそれを保持する前提と推定される。

設定情報（setting_index）:

- 読み: `index_setting_info_read_address` から、ブロックサイズ合計
  （`aj.d()`）バイトを1回で読む（`aj.a(size)`。チャンク分割なし。
  応答フレーム上限190に収まる前提）。
- 書き: `aj.a(mask, bytes)`。ブロックごとに mask ビットが立っていれば
  `index_setting_info_write_address + block_#_address_offset` へ
  そのブロック分を書き、立っていなければ読み飛ばす。
  入力バイト列は全ブロック分の連結で、mask は「書くブロック」の選択。

### 4.4 protocol_conf スキーマ（module.aq / module.ar）

INI 形式テキスト。`;` 始まりはコメント、`[section]` と
`key=value`（key 長2以上）で構成される。解釈されるのは
セクション名 `func_<CMD>_<command|response>` の10個だけ:

- CMD ∈ {`GETPRODUCTINDEX`, `READMEMORYAREA`, `WRITEMEMORYAREA`,
  `ENDOK`, `ENDERR`}
- 各セクションの各行は `key=token[:value],token[:value],...` と
  解釈され、`ar`（command=1 / response=2 の種別付き入れ子
  Hashtable）に格納される。

ただし `ar` には getter が無く、`aq` を保持する `aj.f` も代入される
だけで参照されない。`aq` の `{"attr","command"}` / `{"wait"}` 配列も
未使用。**protocol_conf はこのビルドでは完全に記述的で、フレーム
生成は `module.ac` 等のハードコードが担う**（既存 PROTOCOL.md の
結論どおり）。ローカル置換では無視してよい。


## 5. アップロードと機器登録の手順（module.v / module.r）

jadx で復元できない `v.run()` / `r.run()` は smali の呼び出し列で
確認した。状態機械の細部（リトライ条件等）は省略し、サーバー通信の
順序と引数だけを記す。

### 5.1 アップロード（module.v、m.a(playSound) から起動）

1. auth_key 未保持ならエラー。製品設定キャッシュ確認 →
   `repv.php`（`last_modified` は保存値 or `""`）→ 設定読み直し。
2. ポーリング → GETPRODUCTINDEX（16バイト product_index）。
3. `reqx.php` `req_complex`（z=true, product_index, last_modified）
   → `access_key`, `model_id`, `member_mask`。
   model_id がローカル設定に無ければ再度 `repv.php` して読み直す
   （status 210 で model_id=null の経路を含む）。
4. `ah.a(model_id)` で機種設定を選び、設定情報を読む
   （`ah.a(ah.d())`）→ これが以降の `setting_index` パラメータになる。
5. `ah.b(member_mask)` → 未送信データをダウンロード（`ah.e()`）→
   `vital_data`（`ah.f()`、§4.3 の詰め直し済みバイト列）。
   0件ならキャッシュ再送（手順7）へ。
6. `vital_data` があれば、まず内部ファイル
   `VITAL_CACHE_yyyyMMddHHmmssSSS.DAT` に
   `[product_index 16バイト][vital_data]` を保存する
   （`module.y.a(byte[],byte[])`。既存キャッシュが13件を超えていると
   `n` type19 "over the limit of cache"）。
7. キャッシュを古い順に1件ずつ `revu.php` へ送る（§5.3）。
   先頭16バイトは読み捨てられ（product_index の控えと推定）、
   残りが `vital_data`、`access_key` と `setting_index` は
   今回セッションのものを使う。成功したキャッシュは削除。
   全件送り終えるまで繰り返す。
8. `revu` 応答が検証要求（6文字 status、§5.3）なら、サーバー指定の
   アドレス/サイズで機器メモリを読み（`ah.a(addr,size)`）、
   そのバイト列を `revd.php` `req_validation` へ送る。
9. 未送信クリア（`ah.c(member_mask)`）。
10. `rese.php` `req_setting_index`（access_key, setting_index,
    sw_ver）→ `write_mask` と新しい `setting_index` を受け取り、
    `ah.a(write_mask, setting_index)` で機器へ書き戻す。
11. `rewv.php` `req_write_complete`（access_key, status=`"000"`,
    sw_ver）→ `url` を受け取りコールバックで上位へ渡す。
    END OK（`ah.d(0)`）。
12. 失敗時は END ERR 相当の後始末と、`rewv.php` に status=`"900"` を
    送る経路が複数ある（例外種別ごと）。キャッシュは残るので
    次回アップロードで再送される。

### 5.2 機器登録（module.r、m.b(playSound) から起動）

1. 製品設定取得（5.1 手順1と同じ）→ ポーリング → GETPRODUCTINDEX。
2. `reqx.php` `req_complex`（z=false。未登録でも 400 で落ちない）。
3. 設定情報を読む → `ress.php` `req_save_setting`
   （access_key, setting_index, sw_ver）→ `url` を受け取る。
4. END OK。キャンセル（`module.p`）は END ERR のみでサーバー通信なし。

`url` は上位（UploadActivity / RegisterEquipmentActivity 系）へ
コールバック `module.w.a(int,int,String)` の第3引数で渡る。
登録完了画面の WebView 先で、クエリに accesskey 等を含むと
推定される（推論。URL の組み立てはサーバー側）。

### 5.3 revu.php アップロード形式と応答（module.g）

送信 JSON（型は §2）:

| キー | 型 | 値 |
|---|---|---|
| `vital_data` | 3 (Base64) | §4.3 の詰め直し済み生レコード列。**hex ではなく Base64** |
| `req` | 2 | `"req_vital_upload"` |
| `auth_key` | 2 | 保持中の auth_key |
| `access_key` | 2 | `req_complex` の戻り値 |
| `equipment_type_id` | 2 | `"0"` 固定 |
| `sw_ver` | 2 | `"a.2.2.0"` |
| `setting_index` | 3 (Base64) | 設定情報の生バイト列（読み出しそのまま） |
| `application_id` | 1 | `0`（`module.v.d` は初期値0で変更箇所なし）。5引数版のみ |

4引数版（application_id なし）は現行フローでは使われず、
5引数版が使われる。応答は `status` のみ解釈する:

- `"000"` / `"901"`: 成功。
- `"100"`: auth_key 更新のみ行い成功扱い（再送なし）。
- `"400"`: 未登録機器エラー（`q` type12）。
- `"900"`: サーバーエラー（`q` type11）。
- **6文字の status**: 検証要求。status を16進数として読んだ値が
  機器メモリアドレス、別キー `size`（10進文字列）がバイト数で、
  その範囲を読んで `revd.php` へ送る（手順5.1-8）。
  6文字でなければ type11 エラー。つまり status 空間は
  3文字コードと6桁16進アドレスが同居する。

`revd.php` `req_validation` 送信: `req`, `auth_key`, `access_key`,
`validation`（型3、読んだ生バイト）。応答 `000` 成功、`100`
auth 更新のみ、`900`/その他 type11。

### 5.4 その他の req_* 応答フィールド

| req | 応答キー（型） | 備考 |
|---|---|---|
| `req_challenge` | `status`, `challenge_key`(2), `identifier_key`(2), `sw_ver`(2) | sw_ver は使われない |
| `req_auth_key` | `status`, `auth_key`(2) | |
| `req_product_ver` | `status`, `last_modified`(2), `product_info`(5), `protocol_conf`(5) | §4.1 |
| `req_complex` | `status`, `access_key`(2), `model_id`(2), `member_mask`(1) | member_mask 欠落時は NPE |
| `req_setting_index` | `status`, `write_mask`(1), `setting_index`(3) | write_mask>0 のときだけ setting_index を読む |
| `req_save_setting` | `status`, `url`(6) | |
| `req_write_complete` | `status`, `sw_ver`(2), `url`(6) | status=`001` かつ送信status=`000` のとき sw_ver を sp0 スロット1（オフセット16、15バイト）に保存し、戻り値フラグ `"1"`。それ以外 `"0"` |

## 6. 解析済み睡眠データ JSON（watashi-move measuredata）

### 6.1 睡眠データ取得（a.y → SleepDataOfAll.d）

GET `/api/measuredata.php` パラメータ:
`index=900,901,902,903,904,905,906,907,908`, `sum_flag=1`,
`data_unit=1`, `data_type=3`, `sort=1`、任意で
`start_date` / `end_date` / `last_update_datetime`
（いずれも `yyyyMMddHHmmss`）。index の各番号がどの項目に対応するかは
APK 内に表が無く不明（900番台が睡眠系、と推定）。

応答スキーマ（`SleepDataOfAll.d(JSONObject)` が読む範囲）:

```json
{ "datas": [ { "device": 16, "vitals": [ {
    "measuredate": "yyyy-MM-dd'T'HH:mm:ssZZ",
    "data_type": 1,
    "measuredatas": {
      "sleep_datetime": "...", "wakeup_datetime": "...",
      "sleeping_time": 0, "snooze_count": 0,
      "bed_in_from_sleeping_time": 0,
      "bed_out_from_awakening_time": 0,
      "alarm_hour": 0, "alarm_min": 0,
      "changing_sides": [0, ...]
    } } ] } ] }
```

| フィールド | 型 | 単位・意味 | 欠落/null 時 |
|---|---|---|---|
| `datas[].device` | int | 16 のものだけ睡眠として読む（1024=メモ、2048=スッキリ値、§6.2） | 必須（例外で全体中断） |
| `vitals[].measuredate` | string 日時 | 測定日（正午区切りの日付として扱う） | 必須 |
| `vitals[].data_type` | int | 1=機器データ、2=手入力（`SleepData` の mDataKind。既定2） | 必須 |
| `measuredatas.sleep_datetime` | string 日時 | 就寝（入眠）日時 | null 可 |
| `measuredatas.wakeup_datetime` | string 日時 | 起床日時 | null 可 |
| `measuredatas.sleeping_time` | int | 睡眠時間**分**（表示で /60 時間・%60 分、`DailyGraphActivity`） | 前レコードの値を引き継ぐ（初期 `Integer.MIN_VALUE`） |
| `measuredatas.snooze_count` | int | スヌーズ回数 | 同上 |
| `measuredatas.bed_in_from_sleeping_time` | long | 入床から入眠まで**秒**（`SleepData.g()` が /60 して分表示） | 同上（long） |
| `measuredatas.bed_out_from_awakening_time` | long | 覚醒から離床まで**秒**（`SleepData.i()`） | 同上 |
| `measuredatas.alarm_hour` / `alarm_min` | int | アラーム時刻 | `Integer.MIN_VALUE`（`SleepData.a` は負値を無視） |
| `measuredatas.changing_sides` | int[] | 寝返り。最大144要素を取り込み、不足分は0、null 要素は0 | null 可（配列自体が null になる） |

`changing_sides` の解釈: 144 = 24時間×6 で10分刻み。グラフ描画
（`nemuri1.view.graph.g.a/b(int,int,int[],Canvas)`）は就寝時刻を
10分単位に切り捨てた位置から10分ごとに要素を1つ進め、**0でない
要素の位置に目盛り線を引く**。値の大きさは描画に使われない。
したがって各要素は「その10分間に寝返りがあったか（回数かもしれないが
APK からは判別不能）」であり、要素0の絶対時刻（就寝基準か
measuredate の正午基準か）も描画コードからは一意に決まらない。
ローカル解析で生成する場合はこの曖昧さを仕様として決める必要がある。

`data_type=1`（機器）のときだけ `sleeping_time` / `snooze_count` /
bed_in/out が有効値として返され（`SleepData.f/h/j/k`）、
手入力（2）では睡眠時間は wakeup−sleep から分単位で計算される。
就寝が18:00〜翌6:00 の範囲かどうかの判定（`SleepData.e()`）もある。

### 6.2 関連データ

- **メモ/スッキリ値**（`a.u`: `index=500,1000`, `data_unit=2` →
  `SleepDataOfAll.e`）: `device=1024` の `measuredatas.memo`
  （文字列）、`device=2048` の `measuredatas.sukkiri_value`（int、
  1〜5の星評価と推定）。構造は §6.1 と同じ datas/vitals/measuredatas。
- **手入力 PUT**（`a.ai` 睡眠のみ、`a.ah` 睡眠+スッキリ、
  `a.aj` スッキリのみ、`a.af` メモ）: `format=json`,
  `data={"datas":[{"device":16,"vitals":[{"measuredate":...,
  "data_type":2,"measuredatas":{sleep_datetime,wakeup_datetime,
  alarm_hour?,alarm_min?}}]}, {"device":2048,...sukkiri_value},
  {"device":1024,...memo}]}`。日時は `yyyy-MM-dd'T'HH:mm:ssZZ`。
- **体内時計集計**（`a.r` insidewatch → `SleepDataOfAll.f`）:
  `datas[].start_date`, `datas[].vitals[].sleep_datetime /
  wakeup_datetime` に加え、`avg_sleep_datetime_hour/min`,
  `avg_wake_datetime_hour/min`, `recommend_sleep_start_hour/min`,
  `recommend_sleep_end_hour/min`, `recommend_wake_start_hour/min`,
  `recommend_wake_end_hour/min`, `refreshed_star`,
  `avg_sleeping_hour`, `alarm_hour`, `alarm_min`（すべて int、
  欠落時 `Integer.MIN_VALUE`）。サーバー側集計であり、
  ローカル置換では再計算が必要。
- **活動量**（`a.p`: `index=413,414` → `SleepDataOfAll.i`）:
  `measuredatas.mets`（double[144]）、`step_ex_hour`（int[144]）。
  こちらも10分刻み144要素。
- **活動/食事**（`a.q` / `a.ad` / `a.h` activity_meal_time）:
  `datas[].activity_id`（int）、`vitals[].measuredate`,
  `data_type`, `measuredatas.activity_minute`（文字列で送る）、
  `activity_start_datetime`, `meal_type`（文字列）,
  `eat_end_datetime`。
- **睡眠タイプ判定**（`a.z` sleep_type_judge）: 応答は
  `SleepDataOfAll.h` が処理するが、キー詳細は未抽出（未確認）。
- **アラーム設定**（`a.t` GET / `a.ae` PUT eqsetting）:
  `datas[].device=16`, `use_number`, `numberinfo[].number`（1〜3）,
  `currentinfo[].settinginfo` / `numberinfo[].settinginfo` の
  `alarm_kind`, `alarm_hour`, `alarm_min`, `alarm_sound_volume`,
  `alarm_sound_time`, `snooze_interval`, `alarm_start_time_width`
  （すべて int）、`alarm_setting_update_datetime`（日時文字列）。
  PUT は `data={"datas":[{"device":16,"use_number":n,
  "numberinfo":[{"number":n,"settinginfo":{...}}]}]}`。
  この設定が機器へどう反映されるかは setting_index 経由と推定され、
  APK 内に直接の対応表は無い。
- **ユーザー情報**（`a.aa` GET / `a.ak` PUT / `a.g` POST useradd）:
  `userinfo{profile{nickname,prefecture,first_mail,first_mail_type,
  login_id,password(useraddのみ),first_mail_dummy_flag,
  prefecture_dummy_flag}, bodyinfo{birthday(yyyyMMdd),sex,height(double),
  birthday_dummy_flag,sex_dummy_flag,height_dummy_flag},
  goalinfo{goal_sleep_datetime{hour,min}},
  equipmentinfo{deviceinfo[{device_id,device_type,number,part_number}]},
  otherinfo{user_id,user_type,admission_day}}`、
  useradd では加えて `mailinfo{first_mailinfo{mail_magazine}}`
  （1=受信、2=しない）。`device_id=16` が HSL 系、`32` も
  睡眠機器として扱われる（`UserInfo.A/B`）。`device_type=1` が
  登録済み、`part_number` に `HSL-002C` 等が入る
  （`SleepTypeActivity`、`nemuri1.hw`）。
- **その他応答**: `sessioninfo` → `session_key`（文字列）。
  `wl_application_info` → `application_status`（文字列または int）、
  `url`。`reception_list` → `homes[]/widgets[]` の
  `id/title/message`、`all_last_update_datetime`。
  `service_info` → `add_count`（int）。`version_check` の応答キーは
  未抽出（未確認）。`nemuri-lab app.json` →
  `datas[].name/type/URL/last_update_datetime/last_update_no`。
  `eqbodyinfo` / `equipment` の応答キーは未抽出（未確認）。

### 6.3 機器登録の紐付け（推論を含む）

`equipment.php` POST は `data={"accesskey":..., "number":...}`、
`eqbodyinfo.php` GET は `accesskey` クエリ。呼び出し元
（`base.ActivityBase.c(String)`、ApiPurpose.ADD_EQUIPMENT）は
文字列を1つ受け取るだけで、その出所は module の `url` コールバック
経由と推定される。つまり機器系が発行した access_key を含む URL を
開くか、その値を watashi-move へ渡すことで、機器と会員が紐付く。
APK 内で access_key と accesskey を直接変換するコードは無い。

## 7. エラーコード

### 7.1 機器系 status（3文字）

| status | 意味（コード上の扱い） | 主な出現先 |
|---|---|---|
| `000` | 成功 | 全て |
| `001` | 書き込み完了の特殊応答（sw_ver 保存） | rewv |
| `100` | auth_key 失効 → 再発行（元リクエスト再送なし） | revu/revd/repv/reqx/rese/ress/rewv |
| `110` | チャレンジ失敗（type11） | rech |
| `111` | チャレンジ失敗（type16。ID/PW 不一致と推定） | rech |
| `112` | 不正な auth_key（reqx では type18 "invalid authkey"、rech では type11） | rech/reqx |
| `210` | model_id 不明（model_id=null で続行し設定再取得） | reqx |
| `211` | エラー（type11） | reqx |
| `400` | 未登録機器（type12。登録フローでは許容） | revu/reqx |
| `900` | サーバーエラー（type11） | 全て |
| `901` | 成功扱い（reqx では type15 "checksum error"） | revu/rese/ress/reqx |
| 6桁16進 | 検証要求アドレス（§5.3） | revu |

例外 `module.q` の type: 0=汎用, 1=HTTP400, 2,3=未使用系,
4=HTTP503, 5=ネットワーク不通, 6=汎用IO, 7,8,9=未使用系,
10=HTTPその他, 11=サーバーstatus異常, 12=未登録機器,
13=機内モード, 14=SSL, 15=チェックサム, 16=認証失敗（推定）,
17=プロトコル, 18=不正auth_key, 19=未使用。
上位コールバックへの変換は `module.o` の例で
type4→1, 5→2, 13→3, 7→4, 8→5, 16→8, 14→34, その他→16。
設定ファイル系例外 `module.C` は type2=復号失敗、type3=ファイル操作。
機器系例外 `module.n`（type は §4.3 のパリティ16、キャッシュ19/20/29/30
等）と、エラー文字列生成 `module.ai.a(Throwable)` は
「クラス番号2桁+行番号4桁」の内部エラーコードを作る。

HTTP レベルは §2 の通り（200のみ成功、400/503/その他）。
watashi-move 系は HTTP 200〜499 で本文を解釈し、`errinfo`
（`[{message, code}]` 配列）があれば失敗。非JSON応答の文字列から
`Invalid timestamp` / `user suspension` / `Invalid user status` /
`Token Expired` / `Permission Denied` / `Token Rejected` /
`Unagreed` を検出して errinfo に変換する（`nemuri1.b.i.a(Context,String)`）。
Token Expired はトークン更新+再試行、Permission Denied /
Token Rejected はログアウト扱い（`base.ActivityBase.b2`）。

## 8. 永続化・キャッシュ・既定値

### 8.1 機器系（SharedPreferences ではない）

| 保存先 | 内容 |
|---|---|
| `files/sp0` | auth_key（offset32, 37B）、sw_ver 控え（offset16, 15B）。他スロット（0:1B, 160:1B, 176:1B, 192:1B）は未使用 |
| `files/sp1` | protocol_conf + product_info 群（AES暗号文の連結） |
| `files/sp2` | 件数、protocol長、last_modified(19B)、機種ごとの offset/length |
| `VITAL_CACHE_*.DAT` | 未送信アップロードの控え（§5.1）。最大で既存13件超を拒否 |
| assets `wlapp.properties` | ホスト/バージョン/hd（AES暗号化16進、§1.1） |

### 8.2 watashi-move 系

SharedPreferences（既定、 `base.b.f` 経由）の主なキー:
`AccessToken`（応答文字列平文）、`LoginIdEnc`、`IsShowLoginID`、
`UserId`、`RegistURLSchemeToken`、`appinfo_has_run`、
`app_width`（既定480）/`app_height`（既定762）、
`weekGraphDrawType`（既定2）、`weekGraphFoodShowFlag` /
`weekGraphExerciseShowFlag`（既定true）、`widget_input_used`、
`current_tab_tag_flag`、`key_timestamp`。
ユーザー別キーは `<名前>_<userId>` 形式（`nemuri1.b.i.a(String,int)`）:
`FirstLogin`, `SecondLogin`, `FreeServiceRegistKey`,
`lastGetSleepTypeDate`, `lastGetSleepType`, `IsCall`,
`guideDailyGraph`, `guideBodyClock`, `newMarkDisplay`,
`SelectedFacebook`, `SelectedTwitter`, `PostImageFlag`,
`key_in_sleeping`, `IsRegistered`, `key_timestamp_Lab` 等。

解析済みデータのキャッシュは SQLite DB `nemuri1_<userId>`
（`nemuri1.model.v`）の `saved_instances` テーブル
（`object_key`, `serialized_data`, `saved_date`）に、
`SleepData` / `MemoData` / `InsideWatch` / `ActiveMeal` /
`ActiveData` 等のキーで応答 JSON 文字列が保存される。

### 8.3 ハードコード既定値・サンプル

- アラーム既定値（`AlarmInfo`）: kind=1, 7:00, 音量=2,
  鳴動時間=6, スヌーズ間隔=2, アラーム幅=3。
- 機器既定値（`EquipmentInfo(byte)`）: device_id=16, device_type=2。
- AccessToken 既定期限: 3600秒 / 認可180日。
- SleepData 欠落値: `Integer.MIN_VALUE` / `Long.MIN_VALUE`、
  data_type 既定2。
- UserInfo dummy フラグ既定1（未入力）、応答に無ければ2。
- ダミー auth_key、equipment_type_id=`"0"`、application_id=0、
  wl_application_no=6、device=16/1024/2048、index 群（§6）。
- **サンプル/テスト用の睡眠データや product_info の実例は
  APK 内に無い。** テスト用ホスト名が wlapp.properties の
  コメントに残るのみ（§1.1）。FeliCa スタブ用フラグ
  `usefelicastub=0` も未参照。

## 9. 未解決・APK からは決まらないこと

1. HSL-002C の product_info 実値（アドレス、レコードサイズ、
   ポインタ/未送信レイアウト、種別数、設定ブロック構成）。
   サーバー配布であり APK に含まれない。
2. 生レコード（vital_data 内の1件）のバイトレイアウトと、
   睡眠解析（入眠/覚醒判定、寝返り集計、スヌーズ数）のアルゴリズム。
3. `changing_sides` 要素の値の意味（有無か回数か）と要素0の基準時刻。
4. measuredata の `index` 番号（900〜908, 500, 1000, 413, 414）と
   項目の対応、`data_unit` / `sum_flag` / `sort` / `get_type` の
   正確な意味。
5. setting_index の中身と eqsetting（アラーム設定）の対応、
   機器へ書き戻す値の生成規則（rese 応答の作り方）。
6. `url`（rewv/ress 応答）の形式と accesskey の受け渡し手順。
7. `sleep_type_judge` / `version_check` / `eqbodyinfo` /
   `equipment` の応答スキーマ詳細（未抽出）。
8. サーバー側の status コード全表（APK が解釈する範囲のみ §7.1）。
9. `last_modified` の正確な書式（19バイト固定長であることのみ確定）。

### 公開情報による裏付け（2026-12-27 調査）

- ウェルネスリンク／ねむり体内時計は終了済み: スマホアプリは
  2017-12-06、PC向けサービスは 2018-03-13 に終了。後継の WM アプリも
  2022-03-31 終了し、HSL-001/HSL-002C は「代替機種なし」とされた。
  - https://www.faq.healthcare.omron.co.jp/faq/show/12142?site_domain=wellness
  - https://kyodonewsprwire.jp/release/201610034936
  - https://www.itmedia.co.jp/news/article/2104/20/1210420102/
- 公式マニュアル（現在も公開）:
  - 取扱説明書: https://store.healthcare.omron.co.jp/support/download/manual/pdf/etc/HSL-002C_A_m.pdf
  - クイックガイド: https://store.healthcare.omron.co.jp/support/download/manual/pdf/etc/HSL-002C_A_qg.pdf
  - 本体記録メモリ最大14回分、表示メモリ1回分。未転送10回分以上で
    マーク点滅、14回分で点灯（古い順削除）。
  - 転送方式（NFC系/BLE系）の設定状態が本体にあり、iPhoneで設定した
    個体は Android NFC で転送できない場合がある。方式変更は表面ボタンで
    画面表示→裏面[SET]長押し（→転送して OK）。
  - Err: 転送失敗（再転送）と動作異常（電池入れ直し。記録・設定は
    電池を抜いても消えない）の二義。
  - 転送時にサーバー時刻へ本体時刻補正、アラームは本体/サービスで
    新しい方優先、細目設定（音量・鳴動時間・スヌーズ間隔・スッキリ
    開始幅）は本体では変更不可だった。
- HSL-002C の NFC-F/BLE プロトコルを解析した公開プロジェクト・記事は
  検索範囲では見つからなかった（オムロン血圧計系の BLE 解析は別系統で、
  HSL-002C に当てはめる根拠なし）。

## サーバー側の選択肢

ユーザー決定（2026-12-27）: **(A) アプリ内ローカル解析で進める**。
以下は決定の記録と比較であり、B/C/D は実装しない。

| 案 | 内容 | 必要なもの | 評価 |
|---|---|---|---|
| A. アプリ内ローカル解析（採用） | product_info/protocol_conf 相当を設定駆動パーサ（`LocalParser`）としてアプリ内に持ち、revu.php 相当の解析も端末内で行う | 実機ダンプによる設定校正のみ | サーバ不要・INTERNET権限なし維持・睡眠データが端末外に出ない。サービス終了の影響なし |
| B. yuta/LAN 自前サーバ | yuta 上にパーサ＋履歴同期サーバを立て、アプリが LAN 接続 | INTERNET権限追加、サーバ常時稼働、認証・バックアップ設計 | 複数端末同期や大画面表示が欲しくなったら将来追加可能。現時点では過剰 |
| C. 本家互換モックサーバ | 元APKを騙して復活させる（repv/revu 互換応答） | 元APKの接続先差し替え（APK改変 or DNS/TLS 中間者）、証明書問題、アカウント認証の再現 | 元APKは古く（targetSdk 13）、改変配布も筋が悪い。解析結果は A に活かす方が健全 |
| D. 本家サーバへ接続 | ウェルネスリンクへ実接続 | アカウント、稼働中のサービス | サービスは2017-2018年に終了済みで不可能。そもそも非公式アプリの方針（本家接続なし）にも反する |
