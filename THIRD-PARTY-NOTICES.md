# Сторонние компоненты

Собственный код FrameCraft лицензируется по AGPL-3.0-only (см. `LICENSE`).
Перечисленные ниже компоненты не перелицензируются и распространяются на своих
условиях; для каждого компонента его лицензия имеет приоритет. Вложенные файлы
лицензий и уведомлений сохраняются.

Ниже перечислены сторонние проекты, исходные ссылки и лицензии.

Режим Guardian в Base использует адаптированные части Arman VPN
(`internal/mozilla`, GPL-3.0; текст лицензии — `internal/mozilla/LICENSE`):
аккаунты Guardian, ProxyPass и квоты, список серверов, H2/H1/H3 CONNECT,
маскировку TLS, мультиаккаунтинг и вход через WebView. Исходный код Arman VPN
остаётся под GPL-3.0; адаптированные файлы сохраняют эту лицензию.
Закреплённые ревизии нативных модулей и их зависимости указаны в
`native-carriers.lock.json`, `native/*.properties` и `native/scripts/`.

Режим Ray использует собранное из qThrone (GPL-3.0) и Xray-core (MPL-2.0)
ядро `libframecraft_xray.so` (исходники и патчи — `native/xray-core`,
закреплённая ревизия — `native/nb4a.properties`) и outbound-формат sing-box
(GPL-3.0). Разбор подписок и Clash YAML, конвертация между движками, пинг,
балансировщики, защита WARP MASQUE/AWG и CDN-ротация реализованы в
`android/app/src/main/java/dev/framecraft/app/xray` и `connect/RayWarpBridge.kt`.

Режимы Psiphon и Lantern в Base используют:
- `android/app/libs/psiphon.aar`, собранный из форка
  `shirokhorshid/psiphon-tunnel-core` (GPL-3.0; текст лицензии —
  `native/psiphon/LICENSE`). AAR модифицирован для сосуществования с IPtProxy:
  пакет `go.*` переименован в `fp.*`, JNI-библиотека `libgojni.so` — в
  `libfpgojni.so`, в `libfpgojni.so` пересчитана таблица динамических символов
  ELF (`DT_HASH`) под новые имена. Данные серверов — `android/app/src/main/assets/server_entries.txt`
  из MSN-GUARD. Ревизия и источник — `native/psiphon.properties`.
- `native/lanternbridge` — форк Radiance (GPL-3.0; текст лицензии —
  `native/lanternbridge/third_party/radiance/LICENSE`), собранный в
  `liblantern.so` скриптом `scripts/build-lantern-android.sh`. Происхождение и
  изменения — `native/lanternbridge/PROVENANCE.md`, `native/lantern.properties`.

| Проект | Ссылка | Лицензия |
|---|---|---|
| AndroidX (Compose, Core, Activity, Lifecycle, WebKit, LocalBroadcastManager) | https://github.com/androidx/androidx | Apache-2.0 |
| OkHttp | https://github.com/square/okhttp | Apache-2.0 |
| JSch (mwiede fork) | https://github.com/mwiede/jsch | BSD-3-Clause |
| JZlib | https://github.com/ymnk/jzlib | BSD-3-Clause |
| jBCrypt | https://github.com/mindrot/jbcrypt | ISC |
| ZXing Core | https://github.com/zxing/zxing | Apache-2.0 |
| JNA | https://github.com/java-native-access/jna | LGPL-2.1-or-later OR Apache-2.0 |
| tor-android | https://github.com/guardianproject/tor-android | BSD-3-Clause |
| Tor | https://github.com/torproject/tor | BSD-3-Clause |
| jtorctl | https://github.com/guardianproject/jtorctl | BSD-3-Clause |
| IPtProxy | https://github.com/tladesignz/IPtProxy | MIT |
| Psiphon Tunnel Core (Shirokhorshid fork, AAR) | https://github.com/shirokhorshid/psiphon-tunnel-core | GPL-3.0 |
| Lantern Radiance (vendored fork) | https://github.com/getlantern/radiance | GPL-3.0 |
| Lantern / lantern-box | https://github.com/getlantern/lantern | GPL-3.0 |
| sing-box-minimal | https://github.com/getlantern/sing-box-minimal | GPL-3.0 |
| sing-shadowsocks | https://github.com/getlantern/sing-shadowsocks | GPL-3.0 |
| sing-tun (sagernet) | https://github.com/SagerNet/sing-tun | GPL-3.0 |
| Lyrebird | https://gitlab.torproject.org/tpo/anti-censorship/pluggable-transports/lyrebird | GPL-3.0 |
| Snowflake | https://gitlab.torproject.org/tpo/anti-censorship/pluggable-transports/snowflake | BSD-3-Clause |
| desugar_jdk_libs | https://github.com/google/desugar_jdk_libs | GPL-2.0-with-classpath-exception |
| JUnit 4 | https://github.com/junit-team/junit4 | EPL-1.0 |
| JSON-java (org.json) | https://github.com/stleary/JSON-java | Public Domain |
| hev-socks5-tunnel | https://github.com/heiher/hev-socks5-tunnel | MIT |
| hev-socks5-core | https://github.com/heiher/hev-socks5-core | MIT |
| hev-task-system | https://github.com/heiher/hev-task-system | MIT |
| lwip (heiher fork) | https://github.com/heiher/lwip | BSD-3-Clause |
| yaml (heiher) | https://github.com/heiher/yaml | MIT |
| wintun (prebuilt) | https://www.wintun.net/ | Proprietary |
| Aether | https://github.com/CluvexStudio/Aether | AGPL-3.0-only |
| Arman VPN (arman-vpn-client) | https://github.com/armanlife/arman-vpn-client | GPL-3.0 |
| Mirrly Engine | https://github.com/MirrlyDev/mirrlyengine | GPL-3.0 |
| Mirrly TG Proxy | https://github.com/MirrlyDev/Mirrly-TG-Proxy | GPL-3.0 |
| masquevpn | https://github.com/MirrlyDev/Mirrly-TG-Proxy/tree/v2.1.8/masquevpn | MIT |
| usque-app | https://github.com/GeorgeXie2333/usque-app | MIT |
| usque | https://github.com/Diniboy1123/usque | MIT |
| VelaMirel (JNI-обёртка masquevpn) | https://github.com/FershAni/VelaMirel | MIT |
| quiche | https://github.com/cloudflare/quiche | BSD-2-Clause AND BSD-3-Clause |
| boring-sys | https://github.com/cloudflare/boring | MIT |
| BoringSSL | https://boringssl.googlesource.com/boringssl/ | OpenSSL AND ISC |
| ByeByeDPI-Plus | https://github.com/FershAni/ByeByeDPI-Plus | GPL-3.0 |
| ByeByeDPI | https://github.com/romanvht/ByeByeDPI | GPL-3.0 |
| zapret-discord-youtube (Flowseal) | https://github.com/Flowseal/zapret-discord-youtube | MIT |
| warpscout | https://github.com/vernette/warpscout | MIT |
| SlipNet | https://github.com/anonvector/SlipNet | AGPL-3.0 |
| qThrone | https://github.com/ttrroyy/qThrone | GPL-3.0 |
| Rawline | https://github.com/ttrroyy/Rawline | GPL-3.0 |
| WDTT Plus | https://github.com/Ivan4537/WDTT-Plus | GPL-3.0 |
| olcRTC | https://github.com/ghostlane-project/olcrtc | Apache-2.0 |
| OpenFlux | https://github.com/p1neappleXpress/OpenFlux | GPL-3.0 |
| OpenFlux Server | https://github.com/wlruscfd/openflux-server | GPL-3.0 |
| MRTT | https://github.com/ttrroyy/MRTT | GPL-3.0 |
| FreeTurn | https://github.com/hackdiaz-dev/free-turn-proxy | Happy Bunny License |
| VayDNS | https://github.com/net2share/vaydns | CC0-1.0 |
| MasterDnsVPN | https://github.com/masterking32/MasterDnsVPN | MIT |
| CottenDns | https://github.com/WhiteDNS/CottenDns | MIT |
| StormDNS | https://github.com/iampedii/StormDNS | MIT |
| Soar | https://github.com/getlantern/soar | Apache-2.0 |
| WhiteDNS-Android | https://github.com/WhiteDNS/WhiteDNS-Android | Source-available proprietary license |
| CSQTT | https://github.com/amurcanov/csqtt | PolyForm Noncommercial 1.0.0 |
| CSQTT Compat | https://github.com/ttrroyy/csqttr | PolyForm Noncommercial 1.0.0 |
| CSQTTR | https://github.com/Afteroid/csqttr | PolyForm Noncommercial 1.0.0 |
| ToTS | https://github.com/Endlad2/ToTS | Endlad License 1.0 |
| Jorey | https://github.com/Endlad2/Jorey | Лицензия не указана (отдельные материалы — CC BY 2.0) |
| Xray-core (Fedarisha fork) | https://github.com/Fedarisha/Xray-core-fedarisha | MPL-2.0 |
| Xray-core | https://github.com/XTLS/Xray-core | MPL-2.0 |
| sing-box | https://github.com/SagerNet/sing-box | GPL-3.0 |
| sing | https://github.com/SagerNet/sing | GPL-3.0 |
| govpn | https://github.com/bclswl0827/govpn | MIT |
| wg-obfuscator | https://github.com/ClusterM/wg-obfuscator | GPL-3.0 |
| Phobos | https://github.com/Ground-Zerro/Phobos | AGPL-3.0 |
| aivpn | https://github.com/infosave2007/aivpn | MIT |
| Slipstream | https://github.com/Mygod/slipstream-rust | Apache-2.0 |
| picoquic | https://github.com/private-octopus/picoquic | MIT |
| OpenSSL | https://github.com/openssl/openssl | Apache-2.0 |
| SwiftSSTP | https://github.com/alichdrdzn/swiftsstp | MIT |
| go-shadowsocks2 | https://github.com/shadowsocks/go-shadowsocks2 | Apache-2.0 |
| amneziawg-go | https://github.com/amnezia-vpn/amneziawg-go | MIT |
| BurntSushi/toml | https://github.com/BurntSushi/toml | MIT |
| google/uuid | https://github.com/google/uuid | BSD-3-Clause |
| gorilla/websocket | https://github.com/gorilla/websocket | BSD-2-Clause |
| gotd/td | https://github.com/gotd/td | MIT |
| gotd/ige | https://github.com/gotd/ige | MIT |
| gotd/log | https://github.com/gotd/log | Apache-2.0 |
| gotd/neo | https://github.com/gotd/neo | BSD-3-Clause |
| pion/dtls | https://github.com/pion/dtls | MIT |
| pion/ice | https://github.com/pion/ice | MIT |
| pion/logging | https://github.com/pion/logging | MIT |
| pion/transport | https://github.com/pion/transport | MIT |
| pion/turn | https://github.com/pion/turn | MIT |
| pion/webrtc | https://github.com/pion/webrtc | MIT |
| pion/datachannel | https://github.com/pion/datachannel | MIT |
| pion/interceptor | https://github.com/pion/interceptor | MIT |
| pion/mdns | https://github.com/pion/mdns | MIT |
| pion/randutil | https://github.com/pion/randutil | MIT |
| pion/rtcp | https://github.com/pion/rtcp | MIT |
| pion/rtp | https://github.com/pion/rtp | MIT |
| pion/sctp | https://github.com/pion/sctp | MIT |
| pion/sdp | https://github.com/pion/sdp | MIT |
| pion/srtp | https://github.com/pion/srtp | MIT |
| pion/stun | https://github.com/pion/stun | MIT |
| golang.org/x/crypto | https://github.com/golang/crypto | BSD-3-Clause |
| golang.org/x/net | https://github.com/golang/net | BSD-3-Clause |
| golang.org/x/sys | https://github.com/golang/sys | BSD-3-Clause |
| golang.org/x/exp | https://github.com/golang/exp | BSD-3-Clause |
| golang.org/x/mod | https://github.com/golang/mod | BSD-3-Clause |
| golang.org/x/sync | https://github.com/golang/sync | BSD-3-Clause |
| golang.org/x/text | https://github.com/golang/text | BSD-3-Clause |
| golang.org/x/time | https://github.com/golang/time | BSD-3-Clause |
| golang.org/x/tools | https://github.com/golang/tools | BSD-3-Clause |
| WireGuard (wireguard-go) | https://github.com/WireGuard/wireguard-go | MIT |
| Wintun (Go module) | https://git.zx2c4.com/wintun/ | MIT |
| gVisor | https://github.com/google/gvisor | Apache-2.0 |
| andybalholm/brotli | https://github.com/andybalholm/brotli | MIT |
| cenkalti/backoff | https://github.com/cenkalti/backoff | MIT |
| cespare/xxhash | https://github.com/cespare/xxhash | MIT |
| coder/websocket | https://github.com/coder/websocket | ISC |
| dlclark/regexp2 | https://github.com/dlclark/regexp2 | MIT |
| fatih/color | https://github.com/fatih/color | MIT |
| ghodss/yaml | https://github.com/ghodss/yaml | MIT |
| go-faster/errors | https://github.com/go-faster/errors | BSD-3-Clause |
| go-faster/jx | https://github.com/go-faster/jx | MIT |
| go-faster/xor | https://github.com/go-faster/xor | BSD-3-Clause |
| go-faster/yaml | https://github.com/go-faster/yaml | MIT |
| google/btree | https://github.com/google/btree | Apache-2.0 |
| klauspost/compress | https://github.com/klauspost/compress | BSD-3-Clause |
| mattn/go-colorable | https://github.com/mattn/go-colorable | MIT |
| mattn/go-isatty | https://github.com/mattn/go-isatty | MIT |
| ogen-go/ogen | https://github.com/ogen-go/ogen | Apache-2.0 |
| refraction-networking/utls | https://github.com/refraction-networking/utls | BSD-3-Clause |
| quic-go/quic-go | https://github.com/quic-go/quic-go | MIT |
| quic-go/qpack | https://github.com/quic-go/qpack | MIT |
| segmentio/asm | https://github.com/segmentio/asm | MIT-0 |
| shopspring/decimal | https://github.com/shopspring/decimal | MIT |
| wlynxg/anet | https://github.com/wlynxg/anet | BSD-3-Clause |
| OpenTelemetry Go (otel, metric, trace) | https://github.com/open-telemetry/opentelemetry-go | Apache-2.0 |
| uber-go/atomic | https://github.com/uber-go/atomic | MIT |
| uber-go/multierr | https://github.com/uber-go/multierr | MIT |
| uber-go/zap | https://github.com/uber-go/zap | MIT |
| go-yaml/yaml v2 | https://github.com/go-yaml/yaml/tree/v2 | Apache-2.0 |
| rsc/qr | https://github.com/rsc/qr | BSD-3-Clause |
| Gradle | https://github.com/gradle/gradle | Apache-2.0 |
| Android Gradle Plugin | https://developer.android.com/build/releases/gradle-plugin | Apache-2.0 |
| Kotlin | https://github.com/JetBrains/kotlin | Apache-2.0 |
| Android NDK | https://developer.android.com/ndk | Apache-2.0 |
| Go | https://github.com/golang/go | BSD-3-Clause |
| Rust | https://github.com/rust-lang/rust | MIT OR Apache-2.0 |
| cargo-ndk | https://github.com/bbqsrc/cargo-ndk | MIT OR Apache-2.0 |
| Python | https://github.com/python/cpython | PSF-2.0 |
