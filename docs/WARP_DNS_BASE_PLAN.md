# План: WARP, DNS-режим, BASE

## Сделано (0.2.9)

WARP — отдельный верхний режим `Turn | WARP | Tor`.

- Ядро: `amneziawg-go v3.1` вместо plain wireguard-go; режимы `wg`, `awg 1.5`,
  `awg 2.0`, `awg 3.0`, `awg 3.1`.
- Параметры из `[Interface]`: `Jc/Jmin/Jmax`, `S1..S4`, `H1..H4`, `I1..I5`,
  `ContentPaddingAddition`, `RandomTrailers`, `DisableCookies`,
  `RekeyAfterTime/RekeyTimeout/RejectAfterTime/KeepaliveTimeout/MaxHandshakeAttempts`,
  `HeaderProtectionKey`. Диапазоны (`100-120`, `25-35`) и `on/off` поддерживаются.
- I1-генераторы: Auto/DNS/SIP/STUN/TLS/QUIC/static (`<b 0x…>`).
- IPv6-адрес и `AllowedIPs` (`::/0`) из ini.
- Списки из `examples/warp-data`: точки входа (13) и DNS (15).
- Логи: `STAGE|wg|dev`, `STAGE|wg|relay`, `wgmode: awg params …`.

## DNS-режим (не реализован)

Цель — отдельный режим `DNS` с профилями `stormdns://`, `cottendns://`,
`slipnet://` и резолверами из `examples/whitedns-data`.

Нужно:
1. Модель профиля DNS: протокол, домены, ключ, метод шифрования, резолверы.
2. Импорт ключей (`whitedns.py`: схема → поля), встроенные списки резолверов.
3. Движок: `soar`/`dnstt` (SlipNet, WhiteDNS) как отдельный Go-модуль или
   зависимость; локальный SOCKS5 + TUN через `HevTunnel`.
4. Логи этапов: резолвер → туннель → SOCKS → TUN.
5. UI: вкладка DNS, добавление резолверов и ключей.

StormDNS/CottenDNS используют собственные схемы шифрования: без их
спецификации перенос невозможен, только SlipNet/dnstt-совместимые.

## BASE-режим (не реализован)

ByeByeDPI-Plus: подбор стратегий фрагментации/десинка без Telegram-прокси.

Нужно:
1. Встроить движок byedpi (локальный SOCKS/прозрачный прокси).
2. Список стратегий из `examples/ByeByeDPI-Plus`, автоподбор по проверке.
3. Профили BASE и TUN через `HevTunnel`.
4. UI: список стратегий, статус проверки, логи.

## Порядок

1. DNS-движок на SlipNet/dnstt + профили + UI.
2. BASE на byedpi + автоподбор стратегий.
3. Общие списки и редакторы в настройках.
