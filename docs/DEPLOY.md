# Деплой сервера

## Требования

- Linux (Debian/Ubuntu, RHEL/Rocky/Alma/Fedora, Arch), root.
- `/dev/net/tun`, `iptables` или `nftables`.
- Открытые порты: `56000/udp` (TURN/direct), `56003/udp` (raw), `56002/tcp`
  (admin, только если не loopback).

## Из приложения

1. Серверы → «Добавить» → хост, SSH-порт, логин, пароль или ключ.
2. Пароль соединения генерируется на телефоне (16 символов).
3. Приложение загружает `unitt-server` и `install.sh` в `/tmp/unitt-<rand>/`.
4. Запускает `bash install.sh install` с env:
   `UNITT_LISTEN`, `UNITT_RAW_PORT`, `UNITT_DNS`, `UNITT_PUBLIC_HOST`.
5. Установщик создаёт `/etc/unitt`, systemd-юнит, TUN `unitt0`, NAT.
6. Приложение читает `UNITT_OK`, `UNITT_PIN`, `UNITT_VERSION`.

## Вручную

```bash
sudo ./install.sh install
```

Переменные:

```bash
UNITT_LISTEN=0.0.0.0:56000
UNITT_RAW_PORT=56003
UNITT_DNS=1.1.1.1,1.0.0.1
UNITT_SUBNET=10.77.0.0/16
UNITT_TUN=unitt0
UNITT_PASSWORD=<пароль>
```

## Проверка

```bash
systemctl status unitt
ip addr show unitt0
cat /etc/unitt/access.json
journalctl -u unitt -f
```

## Удаление

```bash
sudo ./install.sh uninstall
```

Сохраняет `/etc/unitt`; `--purge` удаляет всё.
