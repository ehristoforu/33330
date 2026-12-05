# CLAUDE.md

UnifiedTT (Unitt): один VPN-клиент (Android + Go-ядро) и один сервер (Go) на
все TURN-провайдеры (VK/OK/MAX/Jitsi) плюс qWDTT-совместимые сторонние серверы.
Лицензия GPL-3.0. Модуль: `github.com/unitt/unitt`.

## Жёсткие правила

- **Сборки и тесты запускаются только в GitHub CI.** Машина разработчика
  слабая. Не запускай `gradlew assemble`, эмуляторы, долгие сборки локально.
  Быстрый локальный `go test ./internal/...` и `go vet` допустим, но зелёный
  результат — только CI.
- **Релиз = тег.** Release-workflow собирает APK и серверные бинарники по
  тегу `v*` и публикует в GitHub Releases. Тег ставь сразу после коммита,
  если пользователь просит релиз.
- **Не копируй код MRTT/CSQTT и прочих закрытых проектов.** Совместимость
  только через открытые спецификации/собственную реализацию.
- **Совместимость важнее чистоты.** Импорт `qwdtt://`, `wdtt://`,
  `freeturn://`, `mrtt://`, `csqtt://`, `openflux://` и старых VK/OK-ссылок
  обязан продолжать работать. Ломать старые форматы нельзя.
- Комментарии и документация — по-русски; идентификаторы, флаги и API — по-английски.
- Секреты (пароли, токены, ключи) не логировать. В логах уже есть
  `sanitize` в `CoreController`; сохраняй это поведение.

## Эталон поведения сторонних серверов

`../examples/proxy-turn-vk-android` (вне git-репозитория) — рабочий qWDTT.
Когда клиент «виснет» или «не идёт трафик», сверяйся с ним, а не угадывай:
`go_client/session.go`, `go_client/obfs.go`, `server/connections.go`,
`server/raw.go`, `server/obfs.go`. Наш код должен повторять их wire-формат
байт-в-байт.

## Структура

```
cmd/unitt-core       клиентское ядро (Android libunitt.so / desktop CLI, флаг -mode raw|wg)
cmd/unitt-server     сервер VPS (raw TUN + NAT, DTLS, admin API, store)
internal/provider    TURN-креды провайдеров (VK/OK/MAX/Jitsi) + кэш/троттлинг
internal/carrier     каналы до сервера: turn, direct, s3, webrtc, room-*
internal/turn        минимальный STUN/TURN-клиент
internal/obfs        RTP-обфускация ChaCha20-Poly1305 и SRTP; соли wdtt/mrtt/csqtt/unitt
internal/tunnel      wire-кадры, AUTH/CONF, qWDTT raw-хендшейк, серверные сессии
internal/wgmode      qWDTT classic: DTLS + GETCONF + WireGuard по локальному UDP-релею
internal/wire        формат кадров и фрагментация
internal/link        парсер/энкодер unitt:// и legacy-ссылок
internal/config      единая JSON-модель клиента и сервера
internal/wrtc        WebRTC DataChannel-канал (pion)
android/             Kotlin/Compose приложение (dev.unitt.app)
deploy/install.sh    установщик сервера (systemd + NAT + firewall)
docs/                ARCHITECTURE, PROTOCOLS, CARRIERS, DEPLOY, STATUS и др.
```

## Команды

```bash
go test ./...                 # Go-тесты (обязательно перед коммитом)
go vet ./...                  # статический анализ
./scripts/build-core-android.sh   # PIE-ядро в android/app/src/main/jniLibs
./scripts/build-server.sh         # dist/ + assets install.sh
cd android && ./gradlew testDebugUnitTest && ./gradlew assembleDebug
```

Android: compileSdk/targetSdk 35, minSdk 28, JDK 17, только `arm64-v8a`, NDK
не нужен. Ядро — чистый Go, `CGO_ENABLED=0`, PIE, ldflags
`-checklinkname=0` (pion/transport → anet linkname). Без этого флага ядро не
собирается на Go >= 1.23.

## Wire-инварианты (каждый уже стоил бага)

- **obfs-кадр:** последний байт = длина хвоста в байтах, *включая сам байт*.
  Случайных байт паддинга на 1 меньше. Хвост на байт длиннее = сервер qWDTT
  молча отбрасывает пакет и DTLS «висит на GETCONF». Тест:
  `TestQwDTTFrameFormat` (`internal/obfs/qwdtt_compat_test.go`).
- **Соли HKDF:** `WDTT-WRAP-v1` по умолчанию для qWDTT/TurnPlus, плюс
  MRTT/CSQTT/Unitt. Ключ: `HKDF-SHA256(password, salt, "rtp-obfs/chacha20poly1305")`.
  Векторы — `TestDeriveKeyFamilies`.
- **DTLS-клиент = qWDTT:** свой самоподписанный сертификат, `InsecureSkipVerify`,
  обязательный EMS, единственный suite `ECDHE_ECDSA_AES128_GCM_SHA256`, без
  SNI, MTU 1100, ретрансмиссия 500 мс.
- **WireGuard (режим `wg`):** ключи в ini — base64, а wireguard-go UAPI ждёт
  **hex**: конвертируй (`keyToHex`). WG-трафик ходит через локальный UDP-релей
  `127.0.0.1:9000` (`ProxyLocal`), endpoint в конфиге ставится на этот релей.
  Без релея WG «поднимается», но трафика нет.
- **Raw-режим (qWDTT-совместимость):** первый пакет — plaintext
  `GETCONF_RAW:deviceID|password` (не wire-фрейм), ответ `RAWCONF:ip|dns|mtu`.
  Дальше — сырые IPv4-пакеты и keepalive `0xFF`. Wire-фрейм первым ломает
  сторонний сервер («server silent»).
- **Порты:** qWDTT DTLS 56000, direct 56002, raw 56003. В raw/direct режиме
  клиент идёт на `Server.RawPort` (`carrier.PeerPort`), импорт `qwdtt://`
  ставит 56003. Наш сервер слушает свой `-listen`, raw/direct включаются явно.
- **DNS на Android:** слушай `dnsfix` и сетевые DNS; `[::1]:53` не работает.

## Диагностика

Ядро печатает в stdout машинные строки: `STAGE|carrier|...`,
`STAGE|auth|sending ...`, `STAGE|dtls|handshake sent=N recv=M`, `CONF|...`,
`WGCONF|<base64 ini>`, `ERR|...`. Android-лог их показывает. По ним и
локализуй обрыв:
`recv=0` — пакеты не доходят (обфускация/порт/пароль), `sent/recv>0` без
финиша — несовместимость DTLS, «server silent» — сервер не ответил ничем.

## Тесты

- Новая wire-логика = тест рядом с пакетом (`internal/obfs`, `internal/link`,
  `internal/wire`, `internal/tunnel`, `internal/wgmode`).
- Для совместимости с qWDTT — эталонная копия формата в тесте, как
  `qwdtt_compat_test.go`.
- Не «чини» тест под баг: сначала пойми, чей формат неверен.

## Чего не делать

- Не добавляй зависимости без нужды; для обфускации/крипты уже есть
  `golang.org/x/crypto`, pion, wireguard-go.
- Не выдумывай флаги/поля профиля: конфиг общий у клиента, сервера и Android
  (`internal/config`), изменения тянут за собой Kotlin-модель и `unitt://`.
- Не удаляй legacy-ветки импорта ссылок и совместимые соли.
- Не обещай, что фича «работает», без прогона в CI или живого лога.
