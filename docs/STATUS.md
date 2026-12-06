# Статус реализации

Честная карта: что готово, что помечено experimental и что требует
дополнительной работы. Ничего не выдаётся за работающее без пометки.

## Готово (код + протокол)

| Часть | Статус |
|---|---|
| `unitt://` encode/decode, парольные ссылки | готово |
| Импорт qwdtt/wdtt/freeturn/mrtt/csqtt/olcrtc/openflux | готово |
| wire.Frame + фрагментация + сборка | готово |
| RTP-obfs ChaCha20-Poly1305 + RTP-заголовок, расширения RFC 8285, режим «голос + видео» | готово |
| RTP-obfs SRTP-режим (AES-CTR + HMAC-SHA1-80) | готово |
| TURN client (Allocate/Refresh/Permission/ChannelBind) | готово |
| VK account (OAuth token → call → TURN) | готово |
| VK anonymous (legacy) | готово, но сервис отключил |
| OK guest join | готово |
| MAX account token → call params | готово (зависит от API MAX) |
| Jitsi XEP-0215 over BOSH | экспериментально |
| direct UDP/TCP | готово |
| S3 channel (SigV4, объекты) | beta |
| Server raw TUN + NAT + access store | готово (Linux) |
| Server admin API | готово |
| Android: VpnService + TUN bridge + core process | готово |
| Android: профили, серверы, деплой SSH, VK/MAX WebView | готово |
| Настройки одним файлом `unitt.json` + Keystore | готово |

## Experimental / требует проверки

| Часть | Ограничение |
|---|---|
| Jitsi | публичные серверы часто не дают TURN анонимно; нужен room + BOSH |
| S3 | высокая задержка, нет потока; хорош для TCP-сценариев, не для игр |
| room-boards/yadocs/mailru/cups/avito | нужен готовый WebSocket relay URL и токен провайдера; полный bootstrap провайдера не перенесён |
| Telemost | требует SFU-мост: в v1 адаптер не реализован, возвращает ошибку |
| DTLS | серверный листенер есть в плане, клиент v1 использует raw/obfs; DTLS не включён в приложение |
| VK Teams (гость) | цепочка перенесена; креды переиспользуются почти весь срок (~8 ч), кэш на диске 0600 с пометкой «на проверке»; live-проверка нужна |
| Tor | beta: Snowflake/obfs4/meek/свои мосты; tun2socks подключается к Tor через собственный Dialer (без локального релея): TCP идёт по имени, UDP — только DNS; DNS — mapdns как в Orbot: фейковый адрес 100.64.0.0/10 отдаётся сразу, имя резолвит выходной узел Tor при CONNECT, поэтому резолвер Android не ждёт DoH; TUN 198.18.0.1/32, DNS 198.18.0.2, MTU 8500, IPv6 fc00::1/128; «подключено» показывается только после подтверждения от ядра, что TUN-fd принят и gVisor запущен. Плоскость данных проверена на настоящем Linux TUN (`UNITT_E2E=1 unshare -Urn go test ./internal/torvpn`), включая передачу fd в отдельный процесс через SCM_RIGHTS |

## Не реализовано намеренно

- WireGuard-режим (raw TUN проще и уже покрывает VPN).
- IPv6.
- МультиHop / каскад.
- Встроенный QR-сканер (импорт текстом; камера не запрошена).
- Автообновление APK.
- iOS.

## Что уже проверено в CI

- `go test ./...` и `go vet ./...` — зелёные.
- Плоскость Tor end-to-end на настоящем TUN: TCP через TUN → gVisor → Dialer → «Tor» и DNS через TUN отвечают; то же для реального бинарника ядра с передачей fd через SCM_RIGHTS.
- Сборка `linux/amd64`, `linux/arm64`.
- Сборка Android `arm64-v8a` (чистый Go PIE) и `assembleDebug`.
- Release `v0.1.0` с APK и серверными бинарниками.

## Что проверить перед релизом

1. `go build ./...` на чистой машине (CI уже собирает).
2. `./scripts/build-core-android.sh` — PIE-бинарники в jniLibs.
3. `./scripts/build-server.sh` — серверные ассеты.
4. Реальный деплой на чистый VPS Debian/Ubuntu.
5. VK OAuth: redirect и scope `messages`.
6. OK/MAX API на живых ссылках.
7. Замер MTU/фрагментации на мобильной сети.
