# Сторонние компоненты и лицензии

FrameCraft использует открытые библиотеки и сервисы. Ниже — актуальный
список, происхождение и лицензии. Компоненты не входят в реестры
запрещённых в РФ материалов; доступность внешних сервисов зависит от их
операторов и условий использования.

## Движок Base (desync)

`android/app/src/main/cpp/desync` — собственная модификация
[ciadpi/byedpi](https://github.com/hufrea/byedpi) (MIT, © 2024 hufrea).
Добавлены JNI-обёртка, TOML-стратегии FrameCraft и собственные названия.
Лицензия: MIT (полный текст — `android/app/src/main/cpp/desync/LICENSE`).

## Сетевой мост (hev-socks5-tunnel)

`android/app/src/main/cpp/third_party/hev-socks5-tunnel` — git-submodule
[heiher/hev-socks5-tunnel](https://github.com/heiher/hev-socks5-tunnel)
(MIT, © 2022 hev). Сборка через `Android.mk`; JNI-обёртка
`hev_jni.c` — наша. Вложенные компоненты: lwip (BSD), yaml (MIT),
hev-task-system (MIT).

## Telegram WS-прокси (Mirrly)

`android/app/src/main/tglibs/arm64-v8a/libmirrlyengine.so` — движок
[Mirrly-TG-Proxy](https://github.com/joycecurcirt539-dot/Mirrly-TG-Proxy)
(GPL-3.0), единственный движок Telegram WS-прокси. Используется C-API:
`StartProxy`/`StopProxy`, TLS split ClientHello и всех доменов, padding
записей, профили отпечатков, Flowseal per-DC Anycast, медиа-шлюз,
CDN-полоса, буферы сокетов, сброс сокетов при смене сети и QoS экрана.
Полный текст лицензии — `android/app/src/main/rust/mirrly/LICENSE`.

## Tor

- `info.guardianproject:tor-android` — Tor (BSD-3-Clause) и обвязка
  Guardian Project, Maven-зависимость.
- `com.netzarchitekten:IPtProxy` — pluggable transports (MIT),
  Maven-зависимость.
- Параметры TUN и схема работы повторяют [Orbot](https://github.com/guardianproject/orbot-android)
  (GPL-3.0); наш код написан самостоятельно.

## Ориентиры и примеры (в сборку не входят)

При проектировании универсального клиента и протоколов использовались
открытые примеры из каталога `examples`:

- [OpenFlux](https://github.com/p1neappleXpress/OpenFlux) (GPL-3.0) —
  спецификация и эталон протокола OpenFlux.
- [csqtt](https://github.com/amurcanov/csqtt) и MRTT (PolyForm Noncommercial
  1.0.0, © 2026 amurcanov) — совместимость форматов ссылок и протоколов с
  сохранением обязательной атрибуции.
- [olcRTC](https://github.com/openlibrecommunity/olcrtc), [WDTT Plus](https://github.com/Ivan4537/WDTT-Plus),
  [turn-proxy-android](https://github.com/SpaceNeuroX/proxy-turn-vk-android),
  [turnplus-client](https://github.com/ttrroyy/turnplus-client) — форматы
  ссылок, TURN-провайдеры и параметры VK/MAX.

## Native protocol carriers

Бинарники протоколов OpenFlux, OpenFlux Key, olcRTC, qWDTT/CSQTT, MRTT,
WDTT Plus и FreeTurn (arm64-v8a) собираются из исходников оригинальных
проектов закреплённых версий (`native-carriers.lock.json`) скриптом
`scripts/build-native-carriers.sh` с NDK. Обёртки запуска (локальный
SOCKS5-мост) находятся в `native/carriers/`. Лицензии клиентов
распространяются на своих условиях (GPL-3.0, PolyForm Noncommercial 1.0.0
и др.) и упаковываются в APK в `assets/carrier-licenses/`.
Источники: OpenFlux (p1neappleXpress/OpenFlux), olcRTC
(ghostlane-project/olcrtc), CSQTT (amurcanov/csqtt), MRTT, WDTT-Plus
(Ivan4537/WDTT-Plus), free-turn-proxy (hackdiaz-dev), VayDNS, MasterDnsVPN,
Fedarisha/Xray-core-fedarisha.

## Go

| Модуль | Лицензия |
|---|---|
| github.com/pion/dtls, turn, ice, webrtc, transport, logging, stun | MIT |
| golang.zx2c4.com/wireguard | MIT |
| github.com/gorilla/websocket | BSD-3-Clause |
| github.com/google/uuid | BSD-3-Clause |
| golang.org/x/crypto, x/sys, x/net, x/time | BSD-3-Clause |
| gvisor.dev/gvisor | Apache-2.0 |
| github.com/wlynxg/anet | MIT |

## Android

| Компонент | Лицензия |
|---|---|
| AndroidX, Jetpack Compose, Material 3, WebKit | Apache-2.0 |
| OkHttp | Apache-2.0 |
| JSch (mwiede) | BSD-3-Clause |
| ZXing core | Apache-2.0 |
| JNA | Apache-2.0 / LGPL-2.1 (двойная) |

## Лицензия проекта

Собственная лицензия проекта пока не указана — файл `LICENSE` удалён.
Компоненты выше распространяются на своих условиях; для GPL-3.0
компонентов (Telegram WS-прокси) действует GPL-3.0, исходники включены в
репозиторий.
