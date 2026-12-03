# Архитектура

## Принципы

1. **Одно ядро — два бинаря.** `internal/*` общий для клиента и сервера.
2. **Транспорт отдельно от туннеля.** Любой `carrier.Channel` (байтовый или
   сообщенческий) несёт один и тот же формат кадров `wire`.
3. **Провайдер отдельно от транспорта.** Провайдер отдаёт `turn.Credentials`,
   транспорт решает, как их использовать.
4. **Сервер не знает, откуда пришёл трафик.** TURN, S3, direct и room-каналы
   сходятся в один обработчик `tunnel.Handler`.
5. **Настройки — данные, не код.** `unitt.json` описывает профили, серверы,
   провайдеров и транспорты. UI только редактирует файл.

## Потоки

### Android → сервер (raw TUN)

```
VpnService TUN
  │ IPv4 packet
  ▼
Kotlin TunBridge ── UDP 127.0.0.1:9000 ──► unitt-core
                                              │ control: AUTH/CONF
                                              │ wire.Frame + fragment
                                              ▼
                                          carrier.Channel
                                              │ TURN relay / direct / S3
                                              ▼
                                         unitt-server
                                              │ reassembly
                                              ▼
                                         /dev/net/tun (unitt0)
                                              │ kernel forward + NAT
                                              ▼
                                           Internet
```

Ответный путь симметричен: сервер читает TUN, выбирает сессию по IP назначения,
фрагментирует и шлёт в её канал.

### Control-протокол

Первое сообщение после установки канала:

```
AUTH:<deviceID>|<password>|<clientVersion>
```

Ответ:

```
CONF:{"ip":"10.77.0.2","dns":["1.1.1.1"],"mtu":1280,"mode":"raw"}
```

Ошибки: `DENIED:wrong_password`, `DENIED:expired`, `DENIED:device_limit`.
Далее — только кадры `wire.Frame` (данные/keepalive/control), завёрнутые в
obfs-слой, если транспорт этого требует.

## Слои

```
┌──────────────────────────────────────────────┐
│ IPv4                                        │
├──────────────────────────────────────────────┤
│ wire.Frame (fragmentation, seq, type)       │
├──────────────────────────────────────────────┤
│ DTLS (optional)                             │
├──────────────────────────────────────────────┤
│ obfs.Wrap (RTP header + AEAD/SRTP)          │
├──────────────────────────────────────────────┤
│ carrier.Channel (TURN/direct/S3/room)       │
└──────────────────────────────────────────────┘
```

TURN-канал уже даёт датаграммы. Direct и S3 — тоже сообщения. Room-каналы
(документы/доски/Телемост) приводятся к тому же интерфейсу.

## Компоненты Go

| Пакет | Ответственность |
|---|---|
| `config` | типы конфигурации клиента/сервера, валидация |
| `link` | `unitt://`, legacy-схемы, конвертация в профиль |
| `wire` | кадры, фрагментация, сборка |
| `obfs` | RTP-заголовок, ChaCha20-Poly1305, SRTP-режим |
| `turn` | STUN/TURN: Allocate, Refresh, Permission, ChannelBind |
| `provider` | VK/OK/MAX/Jitsi → TURN credentials |
| `carrier` | direct, turn, s3, room-адаптеры |
| `tunnel` | клиентская сессия, серверный handler, raw TUN |
| `server` | листенеры, access store, admin API, NAT |
| `profile` | файловое хранилище профилей (клиент/сервер) |
| `diag` | диагностический обмен |

## Android

```
MainActivity (Compose)
  ├─ UnittStore       unitt.json + Keystore-секреты
  ├─ LinkImporter     intent unitt:// / qwdtt:// / ...
  ├─ CoreController   запуск libunitt.so, парсинг stdout
  ├─ UnittVpnService  VpnService + TunBridge(threads)
  ├─ SshDeployer      JSch: upload + install.sh
  └─ VK/MAX WebView   OAuth/localStorage → токены
```

`CoreController` запускает `nativeLibraryDir/libunitt.so` как процесс.
Аргументы: `-mode raw -listen 127.0.0.1:9000 -carrier ... -provider ...`.
Пароль передаётся через stdin (`PASSWORD\n`), а не через argv.

## Почему raw TUN, а не WireGuard

- Нет NDK и лишней native-зависимости.
- Сервер делает обычный kernel forward + NAT — минимум кода.
- WireGuard можно добавить как отдельный режим без изменения транспорта.
- MTU 1280 и фрагментация покрывают TURN-путь.

## Масштабирование сервера

- Один UDP-листенер на порт, сессии в map по `(peerIP, peerPort, localIP)`.
- TUN читается одним циклом, диспетчеризация по IP назначения.
- Access store — атомарный JSON, запись раз в 30 секунд.
- Admin API — loopback по умолчанию, Bearer-токен, TLS pin.

## Ограничения v1

- IPv4 только.
- Jitsi/Телемост — экспериментальные адаптеры: внешние API нестабильны.
- S3-канал даёт высокую задержку; предназначен для сетей, где UDP закрыт.
- Нет forward secrecy для WRAP-режима (ключ из пароля). DTLS-режим даёт
  эфемерные ключи, но сертификат самоподписанный; аутентификация — пароль.
