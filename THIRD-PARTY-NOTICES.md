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
(GPL-3.0). Используется C-API `StartProxy`/`StopProxy`, TLS ClientHello
split, рандомизация записей, профили отпечатков и CF/Anycast fallback.
Полный текст лицензии — `android/app/src/main/rust/mirrly/LICENSE`.

## Telegram WS-прокси (Flowseal/ByeBye)

`android/app/src/main/rust/tgwsproxy` — исходники
[Flowseal/tg-ws-proxy](https://github.com/Flowseal/tg-ws-proxy) и
[amurcanov/tg-ws-proxy-android](https://github.com/amurcanov/tg-ws-proxy-android)
(GPL-3.0). Предсобранная библиотека `libtgwsproxy.so` (arm64-v8a) взята из
того же открытого проекта. Исходники приложены для соблюдения GPL-3.0;
сборка: `cargo ndk -t arm64-v8a -o ../../tglibs build --release`.

## Tor

- `info.guardianproject:tor-android` — Tor (BSD-3-Clause) и обвязка
  Guardian Project, Maven-зависимость.
- `com.netzarchitekten:IPtProxy` — pluggable transports (MIT),
  Maven-зависимость.
- Параметры TUN и схема работы повторяют [Orbot](https://github.com/guardianproject/orbot-android)
  (GPL-3.0); наш код написан самостоятельно.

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

Собственный код FrameCraft — PolyForm Noncommercial 1.0.0 (`LICENSE`).
Компоненты выше распространяются на своих условиях; для GPL-3.0
компонентов (Telegram WS-прокси) действует GPL-3.0, исходники включены в
репозиторий.
