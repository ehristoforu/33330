#!/usr/bin/env bash
# FrameCraft server installer. Usage:
#   sudo ./install.sh install|uninstall|status [--purge]
#
# Environment:
#   FRAMECRAFT_LISTEN=0.0.0.0:56000       wire/control (UDP+TCP)
#   FRAMECRAFT_DTLS_PORT=56001            DTLS (UDP)
#   FRAMECRAFT_RAW_PORT=56003             qWDTT raw (UDP)
#   FRAMECRAFT_ADMIN_PORT=56002           admin (TCP, localhost only)
#   FRAMECRAFT_DNS=1.1.1.1,1.0.0.1
#   FRAMECRAFT_SUBNET=10.77.0.0/16
#   FRAMECRAFT_TUN=framecraft0
#   FRAMECRAFT_PASSWORD_FILE=/path         0600 file with connection password
#   FRAMECRAFT_PASSWORD=<connection password> (legacy, prefer file)
#   FRAMECRAFT_BIN=/path/to/framecraft-server
#   FRAMECRAFT_SHA256=<expected binary sha256>
#   FRAMECRAFT_PUBLIC_HOST=<host or ip>
#   FRAMECRAFT_EXTRA_ARGS=<extra server flags>
set -Eeuo pipefail

ACTION="${1:-install}"
PURGE=0
[[ "${2:-}" == "--purge" ]] && PURGE=1

CONFIG_DIR=/etc/framecraft
BIN=/usr/local/bin/framecraft-server
SERVICE=/etc/systemd/system/framecraft.service
LOG_DIR=/var/log/framecraft
LOG_FILE="$LOG_DIR/install.log"
LISTEN="${FRAMECRAFT_LISTEN:-0.0.0.0:56000}"
DTLS_PORT="${FRAMECRAFT_DTLS_PORT:-56001}"
RAW_PORT="${FRAMECRAFT_RAW_PORT:-56003}"
ADMIN_PORT="${FRAMECRAFT_ADMIN_PORT:-56002}"
DNS="${FRAMECRAFT_DNS:-1.1.1.1,1.0.0.1}"
SUBNET="${FRAMECRAFT_SUBNET:-10.77.0.0/16}"
TUN="${FRAMECRAFT_TUN:-framecraft0}"
PUBLIC_HOST="${FRAMECRAFT_PUBLIC_HOST:-}"
SRC_BIN="${FRAMECRAFT_BIN:-$(dirname "$0")/framecraft-server}"
CURRENT_STAGE="init"
LAST_PERCENT=0
BACKUP_DIR=""
ROLLED_BACK=0

timestamp() { date -u +%Y-%m-%dT%H:%M:%SZ; }

log_line() {
  local level="$1" msg="$2"
  local line
  line="$(timestamp) [$level] [$CURRENT_STAGE] $msg"
  if [[ -d "$LOG_DIR" || -w "$(dirname "$LOG_DIR")" ]]; then
    mkdir -p "$LOG_DIR" 2>/dev/null || true
    printf '%s\n' "$line" >>"$LOG_FILE" 2>/dev/null || true
  fi
  printf 'FRAMECRAFT_LOG|%s|%s|%s|%s\n' "$(timestamp)" "$level" "$CURRENT_STAGE" "$msg"
}

log() { log_line "INFO" "$*"; printf 'FRAMECRAFT_PROGRESS|%s|%s\n' "$CURRENT_STAGE" "$*"; }
warn() { log_line "WARN" "$*"; }
die() {
  local code="${2:-1}"
  local hint="${3:-Проверьте лог установки и повторите запуск}"
  log_line "ERROR" "$*"
  printf 'FRAMECRAFT_ERROR|%s|%s|%s|%s\n' "$CURRENT_STAGE" "$code" "$*" "$hint" >&2
  rollback_if_needed
  exit "$code"
}
stage() {
  CURRENT_STAGE="$1"
  local percent="$2" detail="${3:-}"
  LAST_PERCENT="$percent"
  log_line "INFO" "$detail"
  printf 'FRAMECRAFT_PROGRESS|%s|%d|%s\n' "$CURRENT_STAGE" "$percent" "$detail"
}
on_error() {
  local code=$? line="${1:-?}"
  if [[ $code -ne 0 ]]; then
    log_line "ERROR" "команда завершилась с кодом $code (строка $line, стадия $CURRENT_STAGE)"
    printf 'FRAMECRAFT_ERROR|%s|%s|script failed at line %s|Проверьте %s\n' "$CURRENT_STAGE" "$code" "$line" "$LOG_FILE" >&2
    rollback_if_needed
    exit "$code"
  fi
}
trap 'on_error $LINENO' ERR

need_root() { [[ $(id -u) -eq 0 ]] || die "нужны права root (sudo)" 1 "Запустите установщик через sudo"; }

detect_pm() {
  if command -v apt-get >/dev/null; then echo apt
  elif command -v dnf >/dev/null; then echo dnf
  elif command -v yum >/dev/null; then echo yum
  elif command -v pacman >/dev/null; then echo pacman
  else echo none; fi
}

install_deps() {
  local pm; pm=$(detect_pm)
  stage "deps" 10 "установка зависимостей ($pm)"
  case "$pm" in
    apt) DEBIAN_FRONTEND=noninteractive apt-get update -qq && apt-get install -y -qq ca-certificates iproute2 iptables procps openssl >/dev/null || die "не удалось установить пакеты через apt" 10 "Проверьте сеть и apt-get update" ;;
    dnf) dnf install -y -q ca-certificates iproute iptables procps-ng openssl >/dev/null || die "не удалось установить пакеты через dnf" 10 "Проверьте сеть и dnf" ;;
    yum) yum install -y -q ca-certificates iproute iptables procps-ng openssl >/dev/null || die "не удалось установить пакеты через yum" 10 "Проверьте сеть и yum" ;;
    pacman) pacman -Sy --noconfirm --needed ca-certificates iproute2 iptables procps-ng openssl >/dev/null || die "не удалось установить пакеты через pacman" 10 "Проверьте сеть и pacman" ;;
    *) warn "неизвестный пакетный менеджер, продолжаем без установки зависимостей" ;;
  esac
}

backup_existing() {
  if [[ -f "$BIN" || -f "$CONFIG_DIR/framecraft.json" || -f "$SERVICE" ]]; then
    BACKUP_DIR="/var/lib/framecraft/backup-$(date +%s)"
    mkdir -p "$BACKUP_DIR"
    [[ -f "$BIN" ]] && cp -p "$BIN" "$BACKUP_DIR/framecraft-server" || true
    [[ -f "$CONFIG_DIR/framecraft.json" ]] && cp -p "$CONFIG_DIR/framecraft.json" "$BACKUP_DIR/framecraft.json" || true
    [[ -f "$SERVICE" ]] && cp -p "$SERVICE" "$BACKUP_DIR/framecraft.service" || true
    log "резервная копия сохранена в $BACKUP_DIR"
  fi
}

rollback_if_needed() {
  [[ $ROLLED_BACK -eq 0 ]] || return 0
  case "$CURRENT_STAGE" in
    install-binary|config|certs|firewall|service|verify) ;;
    *) return 0 ;;
  esac
  if [[ -n "$BACKUP_DIR" && -f "$BACKUP_DIR/framecraft-server" ]]; then
    ROLLED_BACK=1
    warn "откат к предыдущей версии сервера из $BACKUP_DIR"
    cp -p "$BACKUP_DIR/framecraft-server" "$BIN" 2>/dev/null || true
    if [[ -f "$BACKUP_DIR/framecraft.json" ]]; then
      cp -p "$BACKUP_DIR/framecraft.json" "$CONFIG_DIR/framecraft.json" 2>/dev/null || true
    fi
    if [[ -f "$BACKUP_DIR/framecraft.service" ]]; then
      cp -p "$BACKUP_DIR/framecraft.service" "$SERVICE" 2>/dev/null || true
      systemctl daemon-reload 2>/dev/null || true
    fi
    systemctl restart framecraft 2>/dev/null || true
    log "откат завершён"
  fi
}

install_server() {
  stage "verify-binary" 20 "проверка бинарника"
  [[ -x "$SRC_BIN" ]] || die "серверный бинарник не найден: $SRC_BIN" 20 "Убедитесь, что файл передан и исполняемый"
  if [[ -n "${FRAMECRAFT_SHA256:-}" ]]; then
    local actual
    actual=$(sha256sum "$SRC_BIN" | awk '{print $1}')
    [[ "$actual" == "$FRAMECRAFT_SHA256" ]] || die "несовпадение sha256: $actual" 20 "Файл повреждён или устарел"
    log "sha256 подтверждён"
  fi
  stage "backup" 25 "резервная копия текущей установки"
  backup_existing
  stage "install-binary" 35 "установка бинарника в $BIN"
  install -m 0755 "$SRC_BIN" "$BIN"
  mkdir -p "$CONFIG_DIR"
  chmod 0700 "$CONFIG_DIR"
  if [[ ! -f "$CONFIG_DIR/framecraft.json" ]]; then
    stage "config" 45 "генерация конфигурации"
    "$BIN" -gen-config "$CONFIG_DIR/framecraft.json" || die "не удалось создать конфигурацию" 45 "Проверьте права на $CONFIG_DIR"
  else
    log "существующая конфигурация сохранена"
  fi
  if [[ ! -f "$CONFIG_DIR/admin.crt" || ! -f "$CONFIG_DIR/admin.key" ]]; then
    stage "certs" 55 "генерация admin-сертификата"
    if command -v openssl >/dev/null; then
      CN="${PUBLIC_HOST:-framecraft-server}"
      openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 \
        -nodes -days 3650 -subj "/CN=$CN" \
        -keyout "$CONFIG_DIR/admin.key" -out "$CONFIG_DIR/admin.crt" >/dev/null 2>&1 || warn "не удалось создать сертификат, admin будет по HTTP внутри SSH"
      chmod 0600 "$CONFIG_DIR/admin.key" "$CONFIG_DIR/admin.crt" 2>/dev/null || true
    else
      warn "openssl не найден, пропускаем генерацию сертификата"
    fi
  fi
  local pwfile="$CONFIG_DIR/password"
  if [[ -n "${FRAMECRAFT_PASSWORD_FILE:-}" ]]; then
    [[ -r "$FRAMECRAFT_PASSWORD_FILE" ]] || die "файл пароля не читается" 55 "Передайте FRAMECRAFT_PASSWORD_FILE с правами 0600"
    install -m 0600 "$FRAMECRAFT_PASSWORD_FILE" "$pwfile"
    log "пароль подключения установлен из файла"
  elif [[ -n "${FRAMECRAFT_PASSWORD:-}" ]]; then
    printf '%s\n' "$FRAMECRAFT_PASSWORD" >"$pwfile"
    chmod 0600 "$pwfile"
    log "пароль подключения установлен"
  fi
}

write_service() {
  stage "service" 65 "настройка systemd-сервиса"
  local extra="-listen $LISTEN -raw-listen 0.0.0.0:$RAW_PORT -dtls-listen 0.0.0.0:$DTLS_PORT -admin-listen 127.0.0.1:$ADMIN_PORT -dns $DNS -subnet $SUBNET -tun $TUN"
  [[ -n "$PUBLIC_HOST" ]] && extra="$extra -public-host $PUBLIC_HOST"
  [[ -f "$CONFIG_DIR/password" ]] && extra="$extra -access-file $CONFIG_DIR/password"
  [[ -n "${FRAMECRAFT_EXTRA_ARGS:-}" ]] && extra="$extra ${FRAMECRAFT_EXTRA_ARGS}"
  cat >"$SERVICE" <<EOF
[Unit]
Description=FrameCraft exit server
After=network-online.target
Wants=network-online.target

[Service]
Type=simple
ExecStart=$BIN -config $CONFIG_DIR/framecraft.json $extra
Restart=always
RestartSec=3
LimitNOFILE=1048576
AmbientCapabilities=CAP_NET_ADMIN CAP_NET_RAW
CapabilityBoundingSet=CAP_NET_ADMIN CAP_NET_RAW
NoNewPrivileges=true
PrivateTmp=true
ProtectHome=true
ProtectSystem=full
ProtectKernelTunables=true
ProtectKernelModules=true
ProtectControlGroups=true
RestrictSUIDSGID=true
RestrictRealtime=true
LockPersonality=true
StandardOutput=journal
StandardError=journal

[Install]
WantedBy=multi-user.target
EOF
  systemctl daemon-reload || die "systemctl daemon-reload не выполнен" 65 "Проверьте наличие systemd"
  systemctl enable framecraft >/dev/null 2>&1 || true
  systemctl restart framecraft || die "не удалось запустить сервис framecraft" 65 "Смотрите journalctl -u framecraft -n 50"
}

verify() {
  stage "verify" 85 "проверка запуска сервиса"
  sleep 2
  if ! systemctl is-active --quiet framecraft; then
    local tail_log
    tail_log=$(journalctl -u framecraft -n 8 --no-pager 2>/dev/null | tail -n 3 | tr '\n' ' ' || true)
    die "сервис не активен: ${tail_log:-нет вывода journalctl}" 85 "Проверьте journalctl -u framecraft -n 100"
  fi
  ip link show "$TUN" >/dev/null 2>&1 || die "интерфейс $TUN не создан" 85 "Проверьте права CAP_NET_ADMIN и journalctl"
  local ver
  ver=$("$BIN" -version | awk '{print $2}')
  log "сервер запущен, версия $ver"
  if command -v ss >/dev/null 2>&1; then
    if ! ss -H -ltn "sport = :$ADMIN_PORT" 2>/dev/null | grep -q .; then
      warn "admin-порт $ADMIN_PORT пока не слушает"
    fi
  fi
  printf 'FRAMECRAFT_VERSION|%s\n' "$ver"
  printf 'FRAMECRAFT_LISTEN|%s\n' "$LISTEN"
  printf 'FRAMECRAFT_RAW|%s\n' "$RAW_PORT"
  printf 'FRAMECRAFT_PROTOCOLS|qwdtt,csqtt,mrtt,wdttplus,freeturn,olcrtc,openflux,openfluxkey,s3bypass,aivpn,sstp,jorey,tots,dnstt,vaydns,slipstream,masterdns,stormdns,cottendns,soar,slipnet\n'
  printf 'FRAMECRAFT_METHODS|raw,dtls,wg,socks,ws,turn,s3,webrtc,probe\n'
  if command -v openssl >/dev/null && [[ -f "$CONFIG_DIR/admin.crt" ]]; then
    printf 'FRAMECRAFT_PIN|sha256/%s\n' "$(openssl x509 -in "$CONFIG_DIR/admin.crt" -outform DER | openssl dgst -sha256 -binary | openssl base64 -A)"
  fi
  if [[ -f "$CONFIG_DIR/admin.token" && "${FRAMECRAFT_EMIT_ADMIN_TOKEN:-0}" == "1" ]]; then
    printf 'FRAMECRAFT_ADMIN_TOKEN|%s\n' "$(tr -d '\r\n' < "$CONFIG_DIR/admin.token")"
  fi
  printf 'FRAMECRAFT_OK\n'
}

do_install() {
  need_root
  install_deps
  install_server
  open_ports
  write_service
  verify
  stage "done" 100 "установка завершена"
}

open_ports() {
  stage "firewall" 75 "открытие портов в фаерволе"
  local p1="${LISTEN##*:}"
  local rules=("udp:$p1" "tcp:$p1" "udp:$DTLS_PORT" "udp:$RAW_PORT")
  local listen6=0
  if [[ "$LISTEN" == \[* || "$PUBLIC_HOST" == *:* ]]; then
    listen6=1
  fi
  if command -v ufw >/dev/null && ufw status 2>/dev/null | grep -q "Status: active"; then
    log "ufw: открываю $p1/$DTLS_PORT/$RAW_PORT"
    for r in "${rules[@]}"; do ufw allow "${r/:/\/}" >/dev/null || warn "ufw не открыл $r"; done
  elif command -v firewall-cmd >/dev/null && firewall-cmd --state >/dev/null 2>&1; then
    log "firewalld: открываю $p1/$DTLS_PORT/$RAW_PORT"
    for r in "${rules[@]}"; do firewall-cmd --permanent --add-port="${r/:/\/}" >/dev/null || warn "firewalld не открыл $r"; done
    firewall-cmd --reload >/dev/null || warn "firewalld reload не выполнен"
  elif command -v iptables >/dev/null; then
    log "iptables: открываю $p1/$DTLS_PORT/$RAW_PORT"
    for r in "${rules[@]}"; do
      proto="${r%%:*}"; port="${r##*:}"
      iptables -C INPUT -p "$proto" --dport "$port" -j ACCEPT 2>/dev/null ||
        iptables -I INPUT -p "$proto" --dport "$port" -j ACCEPT || warn "iptables не открыл $r"
      if [[ $listen6 -eq 1 ]] && command -v ip6tables >/dev/null; then
        ip6tables -C INPUT -p "$proto" --dport "$port" -j ACCEPT 2>/dev/null ||
          ip6tables -I INPUT -p "$proto" --dport "$port" -j ACCEPT || warn "ip6tables не открыл $r"
      fi
    done
  else
    warn "фаервол не обнаружен, порты не изменялись"
  fi
}

do_status() {
  local active="inactive"
  local ver="unknown"
  local tun_state="absent"
  systemctl is-active --quiet framecraft 2>/dev/null && active="active"
  [[ -x "$BIN" ]] && ver=$("$BIN" -version 2>/dev/null | awk '{print $2}') || ver="unknown"
  ip link show "$TUN" >/dev/null 2>&1 && tun_state="up"
  printf 'FRAMECRAFT_STATUS|%s|%s|%s\n' "$active" "$ver" "$tun_state"
  systemctl status framecraft --no-pager 2>/dev/null || true
}

do_uninstall() {
  need_root
  systemctl stop framecraft 2>/dev/null || true
  systemctl disable framecraft 2>/dev/null || true
  rm -f "$SERVICE" "$BIN"
  systemctl daemon-reload
  ip link del "$TUN" 2>/dev/null || true
  if [[ $PURGE -eq 1 ]]; then
    rm -rf "$CONFIG_DIR"
    rm -rf "$LOG_DIR"
  fi
  printf 'FRAMECRAFT_UNINSTALL_OK\n'
}

case "$ACTION" in
  install|upgrade) do_install ;;
  uninstall) do_uninstall ;;
  status) do_status ;;
  *) die "неизвестное действие: $ACTION" 2 "Используйте install|upgrade|uninstall|status" ;;
esac
