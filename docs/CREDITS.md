# Credits / источники идей

Unitt написан заново. Ниже — проекты, чьи протоколы и архитектурные решения
изучались. Код MRTT/CSQTT (PolyForm Noncommercial) не копировался.

| Проект | Лицензия | Что взято как идея |
|---|---|---|
| qWDTT / proxy-turn-vk-android | GPL-3.0 | WRAP RTP/ChaCha20, GETCONF, raw TUN, deploy, DataStore-профили |
| WDTT-Plus | GPL-3.0 | VK Calls credential chain, worker model, server admin |
| turnplus-client/server | GPL-3.0 | OK fallback, Raw-IP TUN, diag protocol, admin API |
| s3-bypass | GPL-3.0 | S3 как транспорт, конфиг fedarisha |
| turn-proxy-android | GPL-3.0 | RTP-obfs профили, KCP-идея, SSH install.sh |
| OpenFlux | GPL-3.0 | carrier-абстракция, документы/доски, batched codec |
| olcrtc | WTFPL | OLC2/OLVC, SEI/VP8-идеи, XEP-0215 |
| MRTT / CSQTT | PolyForm NC | MAX flow, link encryption, fragmentation (только идеи) |

Сторонние библиотеки: Pion DTLS, gorilla/websocket, x/crypto, x/sys.
