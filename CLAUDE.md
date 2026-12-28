# CLAUDE.md

FrameCraft — универсальный клиент для работы с сетевым трафиком: Android
(Kotlin/Compose) и Go-ядро, плюс Go-сервер для собственных узлов.
Лицензия собственного кода — GNU Affero General Public License v3.0 or
later (`LICENSE`); сторонние компоненты — см. `THIRD-PARTY-NOTICES.md`.

## Правила

- Сборки и тесты — только в GitHub CI. Локально допустимы `go vet` и
  быстрый `go test ./internal/...`; зелёный результат подтверждает CI.
- Релиз = тег `v*`; release-workflow собирает `framecraft-$VERSION.apk`,
  серверные бинарники и `install.sh`.
- Описание релиза в GitHub: не больше 10 коротких строк (до ~44 символов
  каждая), по одному изменению на строку; приложение рендерит описание
  целиком без обрезки — пиши столько строк, сколько помещается в секции
  обновлений.
- Legacy-форматы ссылок (`qwdtt://`, `wdtt://`, `freeturn://`, `mrtt://`,
  `csqtt://`, `openflux://`) не удалять.
- Идентификаторы, флаги и API — по-английски; секреты не логировать.
- Комментарии в коде не добавлять: структура и имена должны быть
  самодокументируемыми.

## Структура

```
cmd/framecraft-core     клиентское ядро (libframecraft.so, -mode raw|wg)
cmd/framecraft-base     Go-движок Base (libframecraft_base.so, SOCKS5/TUN)
cmd/framecraft-tgcheck  проверка MTProto-узлов (libframecraft_tgcheck.so)
cmd/framecraft-server   серверный узел (raw TUN, NAT, DTLS, admin API)
internal/baseengine     движок Base: netstack, стратегии, автопатчинг пакетов
internal/provider       TURN-креды провайдеров и кэш
internal/carrier        каналы до сервера
internal/turn           STUN/TURN-клиент
internal/obfs           RTP-обфускация
internal/tunnel         кадры, AUTH/CONF, raw-хендшейк, сессии
internal/wgmode         TLS-транспорт + WireGuard
internal/link           framecraft:// и legacy-ссылки
internal/config         JSON-модель клиента и сервера
internal/wrtc           WebRTC DataChannel
android/                приложение dev.framecraft.app
deploy/install.sh       установщик и обслуживание сервера
```

## Команды

```bash
go vet ./...
go test ./internal/...
./scripts/build-core-android.sh
./scripts/build-server.sh
cd android && ./gradlew testDebugUnitTest assembleDebug
```

Android: minSdk 28, targetSdk 35, JDK 17, arm64-v8a/armeabi-v7a/x86_64, NDK 29.
Ядро: CGO_ENABLED=0, PIE, `-checklinkname=0`.

## Инварианты

- obfs-кадр: последний байт — длина хвоста, включая сам байт.
- Соли HKDF: `WDTT-WRAP-v1` для qWDTT, плюс MRTT/CSQTT/FrameCraft.
- TLS-клиент: self-signed, EMS, `ECDHE_ECDSA_AES128_GCM_SHA256`, MTU 1100.
- WireGuard: ini-ключи base64 → UAPI hex; трафик через UDP-релей
  `127.0.0.1:9000`.
- raw-режим: первый пакет — `GETCONF_RAW:deviceID|password`, затем
  IPv4-пакеты и keepalive `0xFF`.
- Порты: 56000 DTLS, 56002 direct, 56003 raw.
- DNS на Android: слушать dnsfix и сетевые DNS; `[::1]:53` не работает.

## Чего не делать

- Не менять wire-формат без теста рядом с пакетом.
- Не выдумывать поля профиля: `internal/config` и Kotlin-модель общие.
- Не удалять legacy-импорт и совместимые соли.
- Не обещать работоспособность без CI или живого лога.
