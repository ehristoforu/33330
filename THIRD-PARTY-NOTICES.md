# Сторонние компоненты и лицензии

FrameCraft использует открытые библиотеки, движки и наборы данных. Ниже
перечислены компоненты, закреплённые версии/коммиты, условия лицензий и
ссылки на исходники. Названия и URL сторонних проектов приведены как
фактические реквизиты источников; условия каждой лицензии применяются
независимо от лицензии FrameCraft.

Собственный код FrameCraft распространяется по GNU AGPL-3.0-or-later
(`LICENSE`). Для нативных модулей актуальные пины хранятся в
`native-carriers.lock.json`, `native/nb4a.properties` и `native/scripts/`;
собранные архивы содержат `SOURCES.txt`, `SHA256SUMS` и файлы лицензий,
которые копируются в `assets/carrier-licenses/`.

## Содержание

1. [Android-приложение](#android-приложение)
2. [Встроенные движки](#встроенные-движки)
3. [Стратегии, списки и данные](#стратегии-списки-и-данные)
4. [Tor и внешние источники мостов](#tor-и-внешние-источники-мостов)
5. [Нативные транспортные модули](#нативные-транспортные-модули)
6. [Go-модули ядра](#go-модули-ядра)
7. [Инструменты сборки](#инструменты-сборки)
8. [Лицензионные примечания](#лицензионные-примечания)

## Android-приложение

Зависимости из `android/app/build.gradle.kts`:

| Компонент | Версия | Лицензия | Источник |
|---|---|---|---|
| AndroidX Core KTX | 1.15.0 | Apache-2.0 | [androidx core](https://developer.android.com/jetpack/androidx/releases/core) |
| AndroidX Activity Compose | 1.9.3 | Apache-2.0 | [androidx activity](https://developer.android.com/jetpack/androidx/releases/activity) |
| AndroidX Lifecycle Runtime KTX / Compose | 2.8.7 | Apache-2.0 | [androidx lifecycle](https://developer.android.com/jetpack/androidx/releases/lifecycle) |
| Jetpack Compose BOM | 2024.12.01 | Apache-2.0 | [Compose BOM](https://developer.android.com/jetpack/compose/bom) |
| Compose UI, Graphics, Tooling Preview, Foundation, Runtime | 1.7.6 | Apache-2.0 | [Compose UI](https://developer.android.com/jetpack/androidx/releases/compose-ui), [Foundation](https://developer.android.com/jetpack/androidx/releases/compose-foundation) |
| Compose Material 3 | 1.3.1 | Apache-2.0 | [Compose Material 3](https://developer.android.com/jetpack/androidx/releases/compose-material3) |
| Compose Material Icons Extended | 1.7.6 | Apache-2.0 | [Compose Material](https://developer.android.com/jetpack/androidx/releases/compose-material) |
| AndroidX WebKit | 1.12.1 | Apache-2.0 | [androidx webkit](https://developer.android.com/jetpack/androidx/releases/webkit) |
| OkHttp (`com.squareup.okhttp3`) | 4.12.0 | Apache-2.0 | [исходники](https://github.com/lysine-dev/okhttp), [Maven Central](https://central.sonatype.com/artifact/com.squareup.okhttp3/okhttp/4.12.0) |
| JSch (mwiede fork) | 0.2.20 | Revised BSD; JZlib — Revised BSD; jBCrypt — ISC | [mwiede/jsch](https://github.com/mwiede/jsch) |
| ZXing Core | 3.5.3 | Apache-2.0 | [zxing/zxing](https://github.com/zxing/zxing) |
| JNA | 5.19.1 | LGPL-2.1-or-later или Apache-2.0 (двойная) | [java-native-access/jna](https://github.com/java-native-access/jna) |
| tor-android | 0.4.8.16 | BSD-3-Clause | [guardianproject/tor-android](https://github.com/guardianproject/tor-android), [Tor](https://github.com/torproject/tor) |
| jtorctl (через tor-android) | 0.4.5.7 | BSD-3-Clause | [guardianproject/jtorctl](https://github.com/guardianproject/jtorctl) |
| LocalBroadcastManager (через tor-android) | 1.1.0 | Apache-2.0 | [androidx localbroadcastmanager](https://developer.android.com/jetpack/androidx/releases/localbroadcastmanager) |
| IPtProxy | 5.10.0 | MIT (обёртка); GPL-3.0 (lyrebird); BSD-3-Clause (snowflake) | [tladesignz/IPtProxy](https://github.com/tladesignz/IPtProxy) |
| desugar_jdk_libs | 2.1.4 | GPL-2.0 with Classpath Exception | [google/desugar_jdk_libs](https://github.com/google/desugar_jdk_libs) |
| JUnit | 4.13.2 | EPL-1.0 (только тесты) | [junit.org](https://junit.org/junit4/) |
| org.json | 20240303 | Public Domain (только тесты) | [stleary/JSON-java](https://github.com/stleary/JSON-java) |

Orbot использован как архитектурный ориентир для Tor-части; его код не
копировался: [guardianproject/orbot-android](https://github.com/guardianproject/orbot-android)
(GPL-3.0). Лицензии IPtProxy и его transports перечислены в Maven POM
артефакта `com.netzarchitekten:IPtProxy:5.10.0`; lyrebird и snowflake
относятся к Tor Project.

## Встроенные движки

### Base

`internal/baseengine` и `cmd/framecraft-base` — собственный Go-движок
FrameCraft (AGPL-3.0-or-later) для локального SOCKS5, TUN-режима и обработки
потоков. Встроенный TCP-стек построен на
[gvisor.dev/gvisor](https://github.com/google/gvisor) (Apache-2.0). Синтаксис
правил и набор техник совместимы с DSL
[hufrea/byedpi](https://github.com/hufrea/byedpi) (MIT, © 2024 hufrea) и
идеями автопилота [VelaMirel](https://github.com/romanvht) (MIT); код этих
проектов не копировался, реализация написана заново. Каталог стратегий и
blob-наборы описаны в разделе «Стратегии, списки и данные».

### Режимы WARP, AWG и MASQUE

`internal/awgmode` и `cmd/framecraft-modes` (`libframecraft_modes.so`)
реализуют клиент WARP/AmneziaWG на основе
[amnezia-vpn/amneziawg-go](https://github.com/amnezia-vpn/amneziawg-go) v3
(MIT); регистрация WARP выполняется по публичному HTTP API Cloudflare.
JNI-обёртка `com.mirrly.tgproxy.service.masque` и предсобранная библиотека
`android/app/src/main/tglibs/arm64-v8a/libmasquevpn.so` (SHA-256
`a608fdf3f498fa3b49a2675e4d35be6742590347c4951063c854d60a13f54ec3`)
адаптированы из проекта VelaMirel (MIT) и используются без изменения
бинарного файла; условия использования самой библиотеки определяются её
исходным проектом и применимыми сторонними уведомлениями.

### hev-socks5-tunnel

`android/app/src/main/cpp/third_party/hev-socks5-tunnel` — git-submodule
[heiher/hev-socks5-tunnel](https://github.com/heiher/hev-socks5-tunnel)
(MIT, © 2022 hev), закреплён на коммите `75dbc1e9ace6c70d3d1b94df7c283efe1de7effc`
(2.20.0). JNI-обёртка `hev_jni.c` — код FrameCraft. Вложенные компоненты:

- [heiher/hev-socks5-core](https://github.com/heiher/hev-socks5-core) — MIT.
- [heiher/hev-task-system](https://github.com/heiher/hev-task-system) — MIT.
- [heiher/lwip](https://github.com/heiher/lwip) — BSD-стиль (текст в
  `third-part/lwip/LICENSE`).
- [heiher/yaml](https://github.com/heiher/yaml) — MIT.
- `third-part/wintun` — prebuilt binaries license ([wintun.net](https://www.wintun.net/)).

Полный текст лицензии submodule —
`android/app/src/main/cpp/third_party/hev-socks5-tunnel/LICENSE`.

### Движок Telegram-сервиса

`android/app/src/main/tglibs/arm64-v8a/libmirrlyengine.so` (SHA-256
`86a14766549c581f04dc6b2b2e070a27b53874beed53d72c559d1c129cfc16c0`)
используется как предсобранный arm64-файл из проекта VelaMirel (MIT) без
изменения бинарника; библиотека основана на
[Mirrly-TG-Proxy](https://github.com/joycecurcirt539-dot/Mirrly-TG-Proxy)
(GPL-3.0). Задействованы C-API `StartProxy`/`StopProxy`, DoH, TLS split и
отпечатки, padding, медиа-шлюз, CDN-полоса, QoS и телеметрия питания,
сетевые профили и жизненный цикл, буферы сокетов, Flowseal и сброс сокетов
при смене сети. Полный текст лицензии —
`android/app/src/main/rust/mirrly/LICENSE`.

### Движок Aether

`android/app/src/main/jniLibs/arm64-v8a/libaether.so` — неизменённый
arm64-бинарник из релиза
[CluvexStudio/Aether](https://github.com/CluvexStudio/Aether) v2.5.0
(AGPL-3.0-only; SHA-256 архива
`24e5ada7cab528da4c876c6686c3b67f3500a70e4a146139f18a620800c12c5f`),
загружаемый при сборке `scripts/fetch-aether-android.sh`. Бинарник
используется как локальный SOCKS5-движок режима Aether (WARP/gool/NAT64)
и не модифицируется; текст лицензии кладётся в `assets/aether-LICENSE.txt`.

### Мобильное ядро и патчи

`native/core-patches` — собственные патчи-оверлеи к закреплённому ядру
[ttrroyy/Rawline](https://github.com/ttrroyy/Rawline) (GPL-3.0; в скриптах
встречается исторический URL `ttrroyy/qThrone`). Ядро Xray-режима
(`libframecraft_xray.so`) собирается `native/scripts/build_xray_core.sh` из
[ttrroyy/qThrone](https://github.com/ttrroyy/qThrone) (GPL-3.0) с
`reality_overlay.py` из того же репозитория; тексты лицензий qThrone,
sing-box, sing и Xray-core копируются в `assets/carrier-licenses/`.
В ядре и патчах используются:

- [SagerNet/sing-box](https://github.com/SagerNet/sing-box),
  [SagerNet/sing](https://github.com/SagerNet/sing),
  [throneproj/sing](https://github.com/throneproj/sing),
  [throneproj/sing-box](https://github.com/throneproj/sing-box) — GPL-3.0.
- [XTLS/Xray-core](https://github.com/XTLS/Xray-core),
  [throneproj/Xray-core](https://github.com/throneproj/xray-core) —
  MPL-2.0.
- [bclswl0827/govpn](https://github.com/bclswl0827/govpn) — MIT.
- [ClusterM/wg-obfuscator](https://github.com/ClusterM/wg-obfuscator) —
  GPL-3.0; [Ground-Zerro/Phobos](https://github.com/Ground-Zerro/Phobos) —
  AGPL-3.0.

## Стратегии, списки и данные

- `strategies/*.toml`, `assets/base/blobs/*.bin` и шаблоны
  `BaseStrategyBuilder` основаны на стратегиях и blob-наборах
  [FershAni/ByeByeDPI-Plus](https://github.com/FershAni/ByeByeDPI-Plus)
  (GPL-3.0; файл `proxytest_strategies.list` и `assets/blobs` взяты из upstream).
- `assets/base/lists/flowseal_*.txt` и обновляемый список
  `FlowsealUpdater` взяты из
  [Flowseal/zapret-discord-youtube](https://github.com/Flowseal/zapret-discord-youtube)
  (MIT, © 2016–2026 bol-van, © 2024–2026 Flowseal; локальный текст —
  `examples_dpi/zapret-discord-youtube/LICENSE.txt`).
- Каталог стратегий `BaseCatalog` загружает во время работы
  `proxytest_strategies.list` из
  [romanvht/ByeByeDPI](https://github.com/romanvht/ByeByeDPI) (GPL-3.0) и
  кэширует его в файлах приложения; исходный файл в APK не входит.
- `assets/dns/protocols.json` и `assets/dns/resolvers.json` — наборы
  DNS-профилей и публичных резолверов из локального каталога
  `whitedns-data` (файлы включены в репозиторий). Форматы и данные
  относятся к проектам [StormDNS](https://github.com/nullroute1970/StormDNS),
  [CottenDNS](https://github.com/WhiteDNS/CottenDns),
  [MasterDnsVPN](https://github.com/masterking32/MasterDnsVPN) (MIT) и
  [SlipNet](https://github.com/anonvector/SlipNet) (AGPL-3.0). Публичные
  адреса DNS-резолверов принадлежат их операторам.

## Xray и встроенные подписки

Режим Xray загружает во время работы только публичные списки подписок
(в APK данные не входят): [igareck/vpn-configs-for-russia](https://github.com/igareck/vpn-configs-for-russia)
(GPL-3.0), `hub.mos.ru/rkp/subs`, `subrostunnel.pages.dev`,
[zieng2/wl](https://github.com/zieng2/wl),
[aviamastersgh/vpn-free-russia](https://github.com/aviamastersgh/vpn-free-russia),
`gitverse.ru/bywarm/rser`. Для части адресов LTE используется публичный
прокси `translated.turbopages.org` (Яндекс). Пользовательские ключи и
подписки в режим не добавляются; доступность источников зависит от их
операторов.

## Tor и внешние источники мостов

- Официальный портал мостов: [bridges.torproject.org](https://bridges.torproject.org/),
  Moat API и Snowflake broker `snowflake-broker.torproject.net` (Tor Project).
- Автообновление мостов в `TorBridges.kt` использует публичные коллекции:
  [igareck/vpn-configs-for-russia](https://github.com/igareck/vpn-configs-for-russia)
  (GPL-3.0) и
  [scriptzteam/Tor-Bridges-Collector-v2](https://github.com/scriptzteam/Tor-Bridges-Collector-v2)
  (отдельный файл лицензии в репозитории не заявлен; данные загружаются по
  сети во время работы и не входят в APK).
- Встроенный `assets/builtin-bridges.json` содержит стартовые строки мостов
  Tor Project/публичных коллекций. Доступность внешних сервисов зависит от
  их операторов.

## Нативные транспортные модули

Скрипт `scripts/build-native-carriers.sh` собирает `arm64-v8a` библиотеки из
закреплённых исходников. Ниже перечислены все upstream-репозитории,
используемые скриптами `native/scripts/build_*.sh` и
`native-carriers.lock.json`.

| Модуль | Источник | Пин (коммит) | Лицензия |
|---|---|---|---|
| Rawline / qThrone (ядро, обёртки, qWDTT, DNS/SOCK/FreeTurn-производные) | [ttrroyy/Rawline](https://github.com/ttrroyy/Rawline) | `4470a1f`, `e2acdb2`, `75b842b`, `933e8d5`, `2434273`, `8a472e4`, `d3b382c`; AAR `b3c41af`; qWDTT `81179e5` | GPL-3.0 |
| qThrone Xray-режим (`libframecraft_xray.so`) | [ttrroyy/qThrone](https://github.com/ttrroyy/qThrone) | `a46feb7` | GPL-3.0 (sing-box/sing — GPL-3.0, Xray-core — MPL-2.0) |
| WDTT-Plus | [Ivan4537/WDTT-Plus](https://github.com/Ivan4537/WDTT-Plus) | `f706ccd`, `d5b1048` | GPL-3.0 |
| olcRTC | [ghostlane-project/olcrtc](https://github.com/ghostlane-project/olcrtc) | `00189ef` | Apache-2.0 |
| OpenFlux | [p1neappleXpress/OpenFlux](https://github.com/p1neappleXpress/OpenFlux) | `f492a1a` | GPL-3.0 |
| OpenFlux Key | [wlruscfd/openflux-server](https://github.com/wlruscfd/openflux-server) | `fc56477` | GPL-3.0 |
| CSQTT | [amurcanov/csqtt](https://github.com/amurcanov/csqtt), [ttrroyy/csqtt-rebirth](https://github.com/ttrroyy/csqtt-rebirth) | `71712b0`, `2066156` | PolyForm Noncommercial 1.0.0 |
| CSQTT Compat / CSQTTR | [ttrroyy/csqttr](https://github.com/ttrroyy/csqttr), [Afteroid/csqttr](https://github.com/Afteroid/csqttr) | `446293a`, `84a2ce8` | PolyForm Noncommercial 1.0.0 |
| MRTT | [ttrroyy/MRTT](https://github.com/ttrroyy/MRTT) | `29b236e` | GPL-3.0 |
| FreeTurn | [hackdiaz-dev/free-turn-proxy](https://github.com/hackdiaz-dev/free-turn-proxy) | `f254ba7` | Happy Bunny License (HBL) |
| VayDNS (DNSTT-совместимый клиент) | [net2share/vaydns](https://github.com/net2share/vaydns) | `a0ff701` | CC0-1.0 |
| MasterDnsVPN | [masterking32/MasterDnsVPN](https://github.com/masterking32/MasterDnsVPN) | `7198b45` | MIT |
| CottenDNS | [TaJirax/cottenDNS](https://github.com/TaJirax/cottenDNS) | `ac8e86e` | MIT |
| Soar | [getlantern/soar](https://github.com/getlantern/soar) | `2a113bf` | Apache-2.0 |
| Xray-core-fedarisha (S3-профиль) | [Fedarisha/Xray-core-fedarisha](https://github.com/Fedarisha/Xray-core-fedarisha), upstream [XTLS/Xray-core](https://github.com/XTLS/Xray-core) | `a04f4c0` | MPL-2.0 |
| AI-профиль (клиент) | [infosave2007](https://github.com/infosave2007/aivpn) | `80deb78` | MIT |
| Slipstream | [Mygod/slipstream-rust](https://github.com/Mygod/slipstream-rust) | `7de506b` | Apache-2.0 |
| SSTP | `native/carriers/sstp` (локальная реализация SwiftSSTP) | включена в репозиторий | MIT (`native/carriers/sstp/LICENSE`) |
| ToTS | [Endlad2/ToTS](https://github.com/Endlad2/ToTS) | `5c7dd3e` | Endlad License 1.0 (см. примечания) |
| Jorey | [Endlad2/Jorey](https://github.com/Endlad2/Jorey) | `669a2a0` | Файл лицензии отсутствует (см. примечания) |

Компоненты, подключаемые при сборке нативных модулей и мобильного ядра:

| Компонент | Версия/пин | Лицензия | Источник |
|---|---|---|---|
| picoquic (в сборке Slipstream) | submodule upstream | MIT | [private-octopus/picoquic](https://github.com/private-octopus/picoquic) |
| OpenSSL (vendored сборка Slipstream) | submodule upstream | Apache-2.0 | [openssl/openssl](https://github.com/openssl/openssl) |
| govpn | v0.4.3 | MIT | [bclswl0827/govpn](https://github.com/bclswl0827/govpn) |
| go-shadowsocks2 | v0.1.5 | Apache-2.0 | [shadowsocks/go-shadowsocks2](https://github.com/shadowsocks/go-shadowsocks2) |
| amneziawg-go | v3 | MIT | [amnezia-vpn/amneziawg-go](https://github.com/amnezia-vpn/amneziawg-go) |
| BurntSushi/toml | зависит от pinned-клиента | MIT | [BurntSushi/toml](https://github.com/BurntSushi/toml) |
| pion/stun | v4 | MIT | [pion/stun](https://github.com/pion/stun) |
| gvisor | v0.0.0-20260906120324-45bde0d1defa | Apache-2.0 | [gvisor.dev/gvisor](https://pkg.go.dev/gvisor.dev/gvisor) |

FreeTurn-LICENSE — текст Happy Bunny License; CottenDNS-LICENSE содержит
уведомления MIT для MasterDnsVPN (Amin Mahmoudi), StormDNS (NullRoute1970) и
CottenDNS (tajirax). Исходники и лицензии, скопированные из upstream при
сборке, перечислены в `SOURCES.txt` соответствующих архивов и в
`assets/carrier-licenses/`. Транзитивные Go/Rust-зависимости pinned-клиентов
распространяются под лицензиями их авторов и фиксируются в `go.sum` /
`Cargo.lock` этих upstream-репозиториев.

## Go-модули ядра

Корневой `go.mod` (`github.com/framecraft/framecraft`, Go 1.24) использует
следующие модули:

| Модуль | Версия | Лицензия |
|---|---|---|
| [github.com/google/uuid](https://pkg.go.dev/github.com/google/uuid) | v1.6.0 | BSD-3-Clause |
| [github.com/gorilla/websocket](https://pkg.go.dev/github.com/gorilla/websocket) | v1.5.3 | BSD-2-Clause |
| [github.com/pion/dtls/v3](https://pkg.go.dev/github.com/pion/dtls/v3) | v3.1.16 | MIT |
| [github.com/pion/ice/v4](https://pkg.go.dev/github.com/pion/ice/v4) | v4.4.9 | MIT |
| [github.com/pion/logging](https://pkg.go.dev/github.com/pion/logging) | v0.2.4 | MIT |
| [github.com/pion/transport/v5](https://pkg.go.dev/github.com/pion/transport/v5) | v5.1.6 | MIT |
| [github.com/pion/turn/v5](https://pkg.go.dev/github.com/pion/turn/v5) | v5.1.3 | MIT |
| [github.com/pion/webrtc/v4](https://pkg.go.dev/github.com/pion/webrtc/v4) | v4.2.29 | MIT |
| [golang.org/x/crypto](https://pkg.go.dev/golang.org/x/crypto) | v0.48.0 | BSD-3-Clause |
| [golang.org/x/sys](https://pkg.go.dev/golang.org/x/sys) | v0.41.0 | BSD-3-Clause |
| [golang.zx2c4.com/wireguard](https://pkg.go.dev/golang.zx2c4.com/wireguard) | v0.0.0-20261024220952-b3bc704ef0ee | MIT |
| [github.com/google/btree](https://pkg.go.dev/github.com/google/btree) | v1.1.3 | Apache-2.0 |
| [github.com/pion/datachannel](https://pkg.go.dev/github.com/pion/datachannel) | v1.6.4 | MIT |
| [github.com/pion/interceptor](https://pkg.go.dev/github.com/pion/interceptor) | v0.1.51 | MIT |
| [github.com/pion/mdns/v2](https://pkg.go.dev/github.com/pion/mdns/v2) | v2.2.2 | MIT |
| [github.com/pion/randutil](https://pkg.go.dev/github.com/pion/randutil) | v0.1.0 | MIT |
| [github.com/pion/rtcp](https://pkg.go.dev/github.com/pion/rtcp) | v1.2.20 | MIT |
| [github.com/pion/rtp](https://pkg.go.dev/github.com/pion/rtp) | v1.10.6 | MIT |
| [github.com/pion/sctp](https://pkg.go.dev/github.com/pion/sctp) | v1.12.1 | MIT |
| [github.com/pion/sdp/v3](https://pkg.go.dev/github.com/pion/sdp/v3) | v3.0.20 | MIT |
| [github.com/pion/srtp/v3](https://pkg.go.dev/github.com/pion/srtp/v3) | v3.1.3 | MIT |
| [github.com/pion/stun/v4](https://pkg.go.dev/github.com/pion/stun/v4) | v4.0.1 | MIT |
| [github.com/wlynxg/anet](https://pkg.go.dev/github.com/wlynxg/anet) | v0.0.5 | BSD-3-Clause |
| [0xacab.org/leap/obfsvpn](https://pkg.go.dev/0xacab.org/leap/obfsvpn) | v1.5.1 | BSD-2-Clause |
| [gitlab.torproject.org/tpo/anti-censorship/pluggable-transports/lyrebird](https://pkg.go.dev/gitlab.torproject.org/tpo/anti-censorship/pluggable-transports/lyrebird) | v0.0.0-20260115133752-0b10edbb61e0 | BSD-2-Clause; GPL-3.0 (отдельные файлы) |
| [golang.org/x/net](https://pkg.go.dev/golang.org/x/net) | v0.50.0 | BSD-3-Clause |
| [golang.org/x/time](https://pkg.go.dev/golang.org/x/time) | v0.14.0 | BSD-3-Clause |
| [golang.zx2c4.com/wintun](https://pkg.go.dev/golang.zx2c4.com/wintun) | v0.0.0-20230126152724-0fa3db229ce2 | MIT |
| [gvisor.dev/gvisor](https://pkg.go.dev/gvisor.dev/gvisor) | v0.0.0-20250523182742-eede7a881b20 | Apache-2.0 |

В `native/carriers/sstp/go.mod` дополнительно закреплены
`golang.org/x/crypto v0.49.0` (BSD-3-Clause),
`gvisor.dev/gvisor v0.0.0-20260906120324-45bde0d1defa` (Apache-2.0),
`github.com/google/btree v1.1.2` (Apache-2.0),
`golang.org/x/exp v0.0.0-20250711185948-6ae5c78190dc`,
`golang.org/x/sys v0.43.0` и `golang.org/x/time v0.15.0`
(BSD-3-Clause).

## Инструменты сборки

- [Gradle](https://gradle.org/) 9.1.0 — Apache-2.0
  ([gradle/gradle](https://github.com/gradle/gradle)).
- [Android Gradle Plugin](https://developer.android.com/build/releases/gradle-plugin)
  9.0.1 — Apache-2.0.
- [Kotlin](https://kotlinlang.org/) 2.1.20 — Apache-2.0.
- [Android NDK](https://developer.android.com/ndk) 29.0.14206865 — Apache-2.0.
- [Go](https://go.dev/) 1.25+ — BSD-3-Clause.
- [Rust](https://www.rust-lang.org/) 1.97.1 и
  [cargo-ndk](https://github.com/bbqsrc/cargo-ndk) 4.1.2 — MIT/Apache-2.0.
- [Python 3](https://www.python.org/) — PSF License.

## Лицензионные примечания

- **AGPL-3.0-or-later** — лицензия собственного кода FrameCraft и SlipNet
  (используется как совместимый формат ссылок). Компоненты GPL-3.0
  (Rawline, WDTT-Plus, OpenFlux, OpenFlux Key, MRTT, ByeByeDPI-Plus,
  sing-box/sing, wg-obfuscator и др.), MPL-2.0 (Xray-core), Apache-2.0,
  MIT, BSD, ISC, CC0 и HBL совместимы при сохранении авторства и
  уведомлений.
- **PolyForm Noncommercial 1.0.0** (CSQTT, CSQTTR, CSQTT-Compat) — не
  OSI-лицензия с запретом коммерческого использования без отдельного
  разрешения. Она несовместима с условиями AGPL/GPL для распространения
  коммерческих сборок; требуется разрешение правообладателя либо исключение
  этих модулей из сборки.
- **Endlad License 1.0** (ToTS) — самостоятельная source-available лицензия,
  не одобренная OSI, с дополнительными ограничениями; в файле `LICENSE`
  также сохранён текст Apache-2.0 для ранее лицензированных частей.
  `ToTS-NOTICE` содержит MIT-уведомление для `Providers/jazz-session` и
  уведомление WTFPL v2 для кода, адаптированного из olcRTC. Перед
  распространением сборки необходимо проверить условия и при необходимости
  получить разрешение правообладателя или исключить компонент.
- **Jorey** — в upstream-репозитории отсутствует файл лицензии и явная
  лицензионная оферта; `README.md` включается как `Jorey-NOTICE`. Для
  распространения требуется разрешение автора либо исключение компонента.
- **FreeTurn** — Happy Bunny License (HBL), разрешительная лицензия с
  условием доброжелательности к кроликам; полный текст включается в
  `FreeTurn-LICENSE`.
- **wintun** в составе submodule hev-socks5-tunnel распространяется по
  отдельной лицензии на prebuilt binaries (`third-part/wintun/LICENSE.txt`),
  которая не является MIT/BSD; на Android бинарники wintun не используются.
- **warpscout** (https://github.com/vernette/warpscout) — MIT License,
  Copyright (c) 2026 Nikita S.; схема сканирования WARP-эндпоинтов и
  тестовый I1-пакет адаптированы для FrameCraft.
- **Данные внешних коллекций мостов** загружаются по сети и не входят в APK;
  для `scriptzteam/Tor-Bridges-Collector-v2` лицензия в репозитории не
  указана, для `igareck/vpn-configs-for-russia` действует GPL-3.0.
