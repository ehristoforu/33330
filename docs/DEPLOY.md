# Деплой сервера

## Требования

- Linux (Debian/Ubuntu, RHEL/Rocky/Alma/Fedora, Arch), root или sudo.
- `/dev/net/tun`, `iptables` или `nftables`.
- Порты: `56000/udp+tcp` (wire/control), `56001/udp` (DTLS+WireGuard),
  `56003/udp` (qWDTT raw). Admin `56002/tcp` слушает только `127.0.0.1`.

## Версии

Единственный источник — файл `VERSION` в корне (`X.Y.Z`, компоненты
однозначные). Он попадает в `unitt-server -version`, `versionName` APK и
ассет `server-version.txt`. Приложение сравнивает версию сервера через
`/admin/info` и предлагает передеплой при рассинхроне.

## Из приложения

1. Серверы → «Добавить» → хост, SSH-порт, логин, пароль или ключ.
2. Пароль соединения генерируется на телефоне.
3. Приложение загружает `install.sh`, `unitt-server` и файл пароля `0600`
   в `/tmp/unitt-<rand>/`, проверяет SHA-256 бинарника.
4. Запускает `bash install.sh install` с env:
   `UNITT_RAW_PORT`, `UNITT_DTLS_PORT`, `UNITT_DNS`, `UNITT_PUBLIC_HOST`,
   `UNITT_PASSWORD_FILE`, `UNITT_SHA256`.
5. Установщик создаёт `/etc/unitt`, systemd-юнит, TUN `unitt0`, DTLS-TUN
   `unitt0wg`, NAT и firewall.
6. Приложение читает `UNITT_OK`, `UNITT_PIN`, `UNITT_VERSION`.

## Вручную

```bash
sudo ./install.sh install
```

Переменные:

```bash
UNITT_LISTEN=0.0.0.0:56000
UNITT_DTLS_PORT=56001
UNITT_RAW_PORT=56003
UNITT_ADMIN_PORT=56002
UNITT_DNS=1.1.1.1,1.0.0.1
UNITT_SUBNET=10.77.0.0/16
UNITT_TUN=unitt0
UNITT_PASSWORD_FILE=./password   # предпочтительно, 0600
UNITT_SHA256=<sha256 бинарника>
UNITT_EMIT_ADMIN_TOKEN=1         # только первичный деплой
```

## Проверка

```bash
systemctl status unitt
ip addr show unitt0
ip addr show unitt0wg
/usr/local/bin/unitt-server -version
journalctl -u unitt -f
```

## Удаление

```bash
sudo ./install.sh uninstall
```

Сохраняет `/etc/unitt`; `--purge` удаляет всё.
