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
| Свои мосты — отдельные профили в группах (v4 миграция) | готово |
| Проверка после подключения: ping, exit IP/страна, скорость (probe) | готово для своего сервера; для Tor — через SOCKS |
| Фон: wakelock/Wi-Fi lock, battery exemption, backoff, Doze, boot | готово, требует проверки на живых OEM |

## Experimental / требует проверки

| Часть | Ограничение |
|---|---|
| Jitsi | публичные серверы часто не дают TURN анонимно; нужен room + BOSH |
| S3 | высокая задержка, нет потока; хорош для TCP-сценариев, не для игр |
| room-boards/yadocs/mailru/cups/avito | нужен готовый WebSocket relay URL и токен провайдера; полный bootstrap провайдера не перенесён |
| Telemost | требует SFU-мост: в v1 адаптер не реализован, возвращает ошибку |
| DTLS | серверный листенер есть в плане, клиент v1 использует raw/obfs; DTLS не включён в приложение |
| VK Teams (гость) | цепочка перенесена; креды переиспользуются почти весь срок (~8 ч), кэш на диске 0600 с пометкой «на проверке»; live-проверка нужна |
| Tor | VPN-путь как в Orbot: `hev-socks5-tunnel` (C, вендорен, MIT) в процессе приложения на TUN 198.18.0.1/32, DNS-заглушка 198.18.0.2 через mapdns, MTU 8500, IPv6 fc00::1/128; `tor-android` + IPtProxy: Авто (только добытые мосты, Moat → BridgeDB, TCP-проверка), Свои мосты (наборы из вкладки «Профили»), Snowflake/Snowflake AMP/obfs4/meek (встроенные мосты Orbot с обновлением из Moat, кэш 2 дня), Direct. TorRouter перебирает кандидатов с порогом застоя, перезапускает TorService между попытками, watchdog следит за hev и сетью, авто переподключается; своего Go-модуля Tor больше нет |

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
- Релиз собирается ручным workflow в `ehristoforu/33330` через `GITHUB_TOKEN`; версия — `VERSION`.

## Что проверить перед релизом

1. `go build ./...` на чистой машине (CI уже собирает).
2. `./scripts/build-core-android.sh` — PIE-бинарники в jniLibs.
3. `./scripts/build-server.sh` — серверные ассеты.
4. Реальный деплой на чистый VPS Debian/Ubuntu.
5. VK OAuth: redirect и scope `messages`.
6. OK/MAX API на живых ссылках.
7. Замер MTU/фрагментации на мобильной сети.
