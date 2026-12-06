# Протоколы

## 1. wire.Frame

Фиксированный заголовок 12 байт, big-endian.

```
offset size  field
0      2     magic 0x55 0x4E ('UN')
2      1     version = 1
3      1     type: 1=data, 2=control, 3=ping, 4=pong
4      4     seq
8      1     fragIndex
9      1     fragTotal   (1 = без фрагментации)
10     2     payloadLen
12     N     payload
```

MTU кадра по умолчанию 1200 байт payload (1272 для TURN — как в MRTT).
Сборщик: таблица на 512 пакетов, таймаут 300 мс, маска дублей.
Максимальный исходный пакет — 2048 байт.

Control-payload — UTF-8 строка (`AUTH:...`, `CONF:...`).
Ping/pong — пустой payload.

## 2. RTP-obfs (по умолчанию)

Формат пакета:

```
[RTP header 12B или 24B][AEAD ciphertext + 16B tag][random padding 0..N][padLen 1B]
```

RTP:

```
0: 0x80 | paddingBit<<5 | extBit<<4   V=2, P, X
1: 0x80(marker) | PT                  PT=111 (audio) / 96 (video)
2-3: seq
4-7: timestamp (+960 за пакет; после переговоров — по медиачасам 48/90 кГц)
8-11: ssrc (случайный на сессию; у видео — PartnerSSRC из ключа)
```

Расширения (24-байтный заголовок, RFC 8285): `0xBEDE`, две записи —
abs-send-time (0x32) и transport-wide-cc (0x51). Клиент помечает первые 10
пакетов битом marker; сервер, увидев это, отвечает расширениями и
объявляет пару потоков. Пока собеседник не ответил, формат остаётся
12-байтным, поэтому старые серверы и клиенты работают без изменений.

Режим `rtp-unified` («голос + видео»): мелкие пакеты идут как Opus (PT 111,
шаг 20 мс), крупные — вторым потоком как H.264 (PT 96, часы 90 кГц). SSRC
второго потока выводится из ключа сессии, поэтому сервер связывает пару и
отбрасывает чужие потоки.

PadLen пишется только при наличии паддинга; паддинг добавляется лишь к
мелким пакетам.

Nonce 12 байт: `ssrc(4) || seq(2) || 0x0000 || timestamp(4)`; AAD —
заголовок целиком (12 или 24 байта). Защита от повторов — окно по номерам
пакетов на каждый SSRC, до 4096 назад.
Ключ: `HKDF-SHA256(password, salt="UNITT-WRAP-v1", info="rtp-obfs/chacha20poly1305")`, 32 байта.

Для совместимости с WDTT/qWDTT используется salt `WDTT-WRAP-v1`; Unitt
принимает оба варианта на сервере (в конфиге `obfsCompat: true`).

## 3. SRTP-режим (совместимость MRTT/CSQTT)

```
32-байтовый ключ = HKDF-SHA256(password, "UNITT-WRAP-v1", "rtp-obfs/srtp")
AES-128-CTR(key[0:16]) + HMAC-SHA1-80(key[16:32])
```

RTP-заголовок расширен до 24 байт (RFC 8285, 0xBEDE), шифруется payload,
MAC — 10 байт. Режим включается `obfs: "srtp"`, нужен только для миграции.

## 4. Фрагментация

Пакет больше `maxPayload` режется на `fragTotal` частей. `seq` одинаковый для
всех фрагментов. Сборщик отбрасывает пакет, если:
- неизвестный `fragTotal` или `fragIndex >= fragTotal`;
- пришёл дубль;
- истёк таймаут 300 мс;
- суммарная длина не совпала.

## 5. TURN

Реализован минимум RFC 5766:

- `Allocate` (UDP, requested family);
- `Refresh` (keepalive 10 с, lifetime 600 с);
- `CreatePermission` на peer;
- `ChannelBind` + `ChannelData` для данных;
- `Send`/`Data` indication как fallback.

STUN-заголовок: type(2), length(2), magic `0x2112A442`(4), txid(12).
Атрибуты: USERNAME, PASSWORD (только long-term), REALM, NONCE, XOR-MAPPED-ADDRESS,
REQUESTED-TRANSPORT, LIFETIME, XOR-PEER-ADDRESS, CHANNEL-NUMBER, ERROR-CODE,
MESSAGE-INTEGRITY (HMAC-SHA1), FINGERPRINT (CRC32).

Транспорт: UDP по умолчанию, TCP через `turn.NewSTUNConn`, TLS по `turns:`.
SNI-фронтинг: отдельный `frontSNI`, проверка цепочки на реальный хост.

## 6. Control (до данных)

```
AUTH:<deviceID>|<password>|<clientVersion>
CONF:{"ip":"10.77.0.2","dns":["1.1.1.1"],"mtu":1280,"mode":"raw"}
DENIED:<reason>
PING / PONG
DISCONNECT:<deviceID>
```

Сервер отвечает `CONF` только после проверки пароля и лимита устройств.
Клиент шлёт keepalive каждые 5 с (экран включён) / 20 с (экран выключен).
Сервер считает сессию мёртвой после 90 с тишины.

## 7. Диагностика

```
QWDTT-DIAG/1\n{"n":"<nonce>","t":<unix>,"p":"<passID>","d":"<device>"}
```

Ответ `QWDTT-DIAG-OK/1\n{...}`. Ключ: `HKDF(diagKey, "QWDTT-DIAG-v1", ...)`.
Совместимо с qWDTT/turnplus для проверки сервера.

## 7a. Probe (проверка после подключения)

Клиент сам просит проверку; сервер отвечает только ему. Новый тип кадра
`5` (`TypeProbe`) несёт bulk-данные для замера скорости. Старые клиенты probe
не запрашивают и таких кадров не получают.

```
PROBE|1|ping|<nonce>      → PROBEOK|1|ping|<nonce>
PROBE|1|geo               → PROBEOK|1|geo|{"ip":"...","country":"DE"}
PROBE|1|down|<bytes>      → поток TypeProbe + PROBEOK|1|down|<bytes>|<ms>
PROBE|1|up|<bytes>        → клиент шлёт TypeProbe, затем PROBE|1|updone
PROBE|1|updone            → PROBEOK|1|up|<bytes>|<ms>
```

Лимит — 8 MiB на замер, таймаут 20 с. Geo — фиксированный запрос с сервера к
`cloudflare.com/cdn-cgi/trace`, кэш 10 минут. Для сторонних qWDTT-серверов
probe не поддерживается: клиент показывает «недоступно».

## 8. S3 канал

```
bucket/
  unitt/<sessionID>/c2s/<seq>.bin     клиент → сервер
  unitt/<sessionID>/s2c/<seq>.bin     сервер → клиент
  unitt/<sessionID>/meta.json         handshake
```

Клиент пишет объект и опрашивает `s2c`; сервер опрашивает `c2s`. Один объект =
один `wire.Frame`, максимум 1 MiB. Старые объекты удаляются после подтверждения
(отдельный `ack/<seq>.bin`).
