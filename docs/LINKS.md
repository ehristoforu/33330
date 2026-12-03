# Ссылки

## Канон `unitt://`

### Вариант 1 — компактный

```
unitt://v1/<base64url-nopad(JSON)>
```

JSON:

```json
{
  "v": 1,
  "name": "Profile",
  "server": {"host": "1.2.3.4", "port": 56000, "password": "..."},
  "carrier": "turn",
  "provider": "vk",
  "invite": "https://vk.com/call/join/abc",
  "mode": "raw",
  "obfs": "rtp-chacha",
  "workers": 9,
  "dns": ["1.1.1.1"]
}
```

### Вариант 2 — читаемый

```
unitt://config?name=...&host=...&port=56000&pass=...&carrier=turn&provider=vk&invite=...&mode=raw
```

Оба варианта дают один `config.Profile`.

### Секреты в ссылке

Если ссылка содержит `pass`/`invite`, её нельзя публиковать. Для передачи
можно использовать пароль:

```
unitt://v1/<base64url(salt16 || nonce12 || AES-256-GCM(JSON))>?enc=1
```

Ключ: `PBKDF2-HMAC-SHA256(passphrase, salt, 210000, 32)`.

## Импорт чужих схем

`internal/link` понимает и конвертирует:

| Схема | Поля |
|---|---|
| `qwdtt://config?...` | name, peer, hashes, workers, port, pass, dk, raw, direct |
| `wdtt://host:dtls:wg:local:pass:hash` | legacy 6 полей |
| `freeturn://base64url(JSON)` | provider, peer, transport, obfs, key, vk, wg |
| `mrtt://base64url(AES(...))` | расшифровывается встроенным ключом MRTT |
| `csqtt://...` | аналогично MRTT |
| `olcrtc://Provider?Transport@Room#Key$MIMO` | provider, transport, room, key |
| `openflux://v1/base64url(deflate(JSON))` | transports[] |
| `https://vk.com/call/join/<hash>` | invite для VK |
| `https://ok.ru/joincall/<token>` | invite для OK |
| `https://telemost.yandex.ru/j/<id>` | invite для telemost |

Конвертация всегда создаёт профиль Unitt и **не** сохраняет чужие схемы.

## Резервный формат

```
unitt://connect?server=host:port&password=...&vk=hash1,hash2
```

Поддерживается для ручного ввода и QR.

## QR

QR содержит ту же строку `unitt://`. Для длинных профилей UI предлагает
экспорт файлом `unitt.json` или ссылкой с паролем.
