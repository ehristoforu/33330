# Unitt (UnifiedTT)

Один мультипротокольный клиент и один сервер на все случаи жизни: TURN-звонки
(VK, OK, MAX, Jitsi), Яндекс Телемост, документы и доски, S3 и прямой канал.

```
Android (Kotlin/Compose)                 VPS (Go)
  VpnService / TUN                         unitt-server
        │  raw IP packets                       │
        ▼                                       │
  unitt-core (Go, PIE)  ── carrier ──────────►  ├─ raw TUN  ── NAT ── Internet
   providers / TURN / obfs / DTLS               ├─ DTLS
                                                └─ admin API
```

## Что уже есть

| Слой | Реализация |
|---|---|
| Провайдеры TURN | VK (аккаунт OAuth), VK anonymous (legacy), OK guest, MAX (токен аккаунта), Jitsi (room, experimental) |
| Транспорт до сервера | TURN + RTP-obfs, direct UDP/TCP, DTLS, S3 object relay |
| Tor (beta) | Snowflake по умолчанию, obfs4, meek, свои мосты; VPN через tun2socks, выход по стране |
| Обфускация | RTP/OPUS-подобный заголовок, ChaCha20-Poly1305 (WDTT-совместимый ключ), SRTP-режим AES-CTR+HMAC |
| Туннель | Raw IPv4 TUN, фрагментация, keepalive, control-протокол |
| Сервер | Мульти-листенер, raw TUN + NAT, DTLS, admin API, access store, S3 relay |
| Android | Compose Material 3 (чёрно-белая тема), профили, серверы, деплой по SSH, VK/MAX WebView-вход, импорт ссылок |
| Ссылки | `unitt://` (канон), импорт `qwdtt://`, `wdtt://`, `freeturn://`, `mrtt://`, `csqtt://`, `olcrtc://`, `openflux://`, legacy VK/OK ссылки |
| Настройки | Один файл `unitt.json` в `filesDir` + секреты через Android Keystore |

## Структура

```
cmd/unitt-core        клиентское ядро (Android .so / desktop CLI)
cmd/unitt-server      сервер VPS
internal/provider     получение TURN-кредов у VK/OK/MAX/Jitsi
internal/carrier      каналы до сервера (TURN, direct, s3, room-*)
internal/turn         минимальный STUN/TURN клиент
internal/obfs         RTP-обфускация и AEAD/SRTP
internal/tunnel       фрагментация, контроль, raw-туннель
internal/wire         общий формат кадров
internal/link         парсер/энкодер unitt:// и legacy-схем
internal/config       единая JSON-конфигурация
deploy/install.sh     установщик сервера (systemd + NAT)
android/              Kotlin/Compose приложение
docs/                 архитектура, протоколы, провайдеры, деплой
```

## Сборка

Скрипты не запускают ничего автоматически. Требования: Go 1.22+, JDK 17,
Android SDK (compileSdk 35). NDK не нужен: клиентское ядро — чистый Go,
кросс-компилируется с `CGO_ENABLED=0` в PIE-бинарник.

```bash
./scripts/build-core-android.sh   # соберёт jniLibs/*/libunitt.so
./scripts/build-server.sh         # linux/amd64 + linux/arm64
cd android && ./gradlew assembleDebug
```

## CI и релизы

- `.github/workflows/ci.yml` — на каждый push и pull request: `gofmt`, `go vet`,
  `go test -race ./...`, сборка сервера и ядра, Android unit-тесты,
  `assembleDebug`, `bash -n deploy/install.sh`.
- `.github/workflows/release.yml` — ручной запуск: версия `X.Y.Z`,
  чекбокс pre-release и описание. Собирает подписанный APK и серверные
  бинарники и публикует GitHub Release в этом же репозитории
  (`ehristoforu/33330`). Приложение проверяет обновления через GitHub API
  этого репозитория.
- Текущая версия: `VERSION` (`0.2.0`).

## Честный статус

Не всё одинаково зрелое. Полная карта — `docs/STATUS.md`: что готово, что
experimental (Jitsi, S3, room-каналы, Telemost), а что требует проверки на
живых сетях. Сборки и тесты на машине разработчика не запускались.

## Лицензия

GPL-3.0. См. `LICENSE` и `docs/OPEN_SOURCE.md`.
