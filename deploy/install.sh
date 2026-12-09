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
set -euo pipefail

ACTION="${1:-install}"
PURGE=0
[[ "${2:-}" == "--purge" ]] && PURGE=1

CONFIG_DIR=/etc/framecraft
BIN=/usr/local/bin/framecraft-server
SERVICE=/etc/systemd/system/framecraft.service
LISTEN="${FRAMECRAFT_LISTEN:-0.0.0.0:56000}"
DTLS_PORT="${FRAMECRAFT_DTLS_PORT:-56001}"
RAW_PORT="${FRAMECRAFT_RAW_PORT:-56003}"
ADMIN_PORT="${FRAMECRAFT_ADMIN_PORT:-56002}"
DNS="${FRAMECRAFT_DNS:-1.1.1.1,1.0.0.1}"
SUBNET="${FRAMECRAFT_SUBNET:-10.77.0.0/16}"
TUN="${FRAMECRAFT_TUN:-framecraft0}"
PUBLIC_HOST="${FRAMECRAFT_PUBLIC_HOST:-}"
SRC_BIN="${FRAMECRAFT_BIN:-$(dirname "$0")/framecraft-server}"

log() { printf 'FRAMECRAFT_PROGRESS|%s\n' "$*"; }
die() { printf 'FRAMECRAFT_ERROR|%s\n' "$*" >&2; exit 1; }

need_root() { [[ $(id -u) -eq 0 ]] || die "run as root"; }

detect_pm() {
  if command -v apt-get >/dev/null; then echo apt
  elif command -v dnf >/dev/null; then echo dnf
  elif command -v yum >/dev/null; then echo yum
  elif command -v pacman >/dev/null; then echo pacman
  else echo none; fi
}

install_deps() {
  local pm; pm=$(detect_pm)
  log "deps ($pm)"
  case "$pm" in
    apt) DEBIAN_FRONTEND=noninteractive apt-get update -qq && apt-get install -y -qq ca-certificates iproute2 iptables procps openssl >/dev/null ;;
    dnf) dnf install -y -q ca-certificates iproute iptables procps-ng openssl >/dev/null ;;
    yum) yum install -y -q ca-certificates iproute iptables procps-ng openssl >/dev/null ;;
    pacman) pacman -Sy --noconfirm --needed ca-certificates iproute2 iptables procps-ng openssl >/dev/null ;;
    *) log "unknown package manager, continuing" ;;
  esac
}

install_server() {
  [[ -x "$SRC_BIN" ]] || die "server binary not found: $SRC_BIN"
  if [[ -n "${FRAMECRAFT_SHA256:-}" ]]; then
    actual=$(sha256sum "$SRC_BIN" | awk '{print $1}')
    [[ "$actual" == "$FRAMECRAFT_SHA256" ]] || die "sha256 mismatch: $actual"
  fi
  install -m 0755 "$SRC_BIN" "$BIN"
  mkdir -p "$CONFIG_DIR"
  chmod 0700 "$CONFIG_DIR"
  if [[ ! -f "$CONFIG_DIR/framecraft.json" ]]; then
    "$BIN" -gen-config "$CONFIG_DIR/framecraft.json"
  fi
  if [[ ! -f "$CONFIG_DIR/admin.crt" || ! -f "$CONFIG_DIR/admin.key" ]]; then
    if command -v openssl >/dev/null; then
      CN="${PUBLIC_HOST:-framecraft-server}"
      openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 \
        -nodes -days 3650 -subj "/CN=$CN" \
        -keyout "$CONFIG_DIR/admin.key" -out "$CONFIG_DIR/admin.crt" >/dev/null 2>&1 || true
      chmod 0600 "$CONFIG_DIR/admin.key" "$CONFIG_DIR/admin.crt" 2>/dev/null || true
    fi
  fi
  # Адреса и пароль передаются серверу флагами при старте (см. write_service):
  # так установщик не зависит от python3 и пароль не попадает в argv.
  local pwfile="$CONFIG_DIR/password"
  if [[ -n "${FRAMECRAFT_PASSWORD_FILE:-}" ]]; then
    [[ -r "$FRAMECRAFT_PASSWORD_FILE" ]] || die "password file not readable"
    install -m 0600 "$FRAMECRAFT_PASSWORD_FILE" "$pwfile"
  elif [[ -n "${FRAMECRAFT_PASSWORD:-}" ]]; then
    printf '%s\n' "$FRAMECRAFT_PASSWORD" > "$pwfile"
    chmod 0600 "$pwfile"
  fi
}

write_service() {
  local extra="-listen $LISTEN -raw-listen 0.0.0.0:$RAW_PORT -dtls-listen 0.0.0.0:$DTLS_PORT -admin-listen 127.0.0.1:$ADMIN_PORT -dns $DNS -subnet $SUBNET -tun $TUN"
  [[ -n "$PUBLIC_HOST" ]] && extra="$extra -public-host $PUBLIC_HOST"
  [[ -f "$CONFIG_DIR/password" ]] && extra="$extra -access-file $CONFIG_DIR/password"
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

[Install]
WantedBy=multi-user.target
EOF
  systemctl daemon-reload
  systemctl enable framecraft >/dev/null 2>&1 || true
  systemctl restart framecraft
}

verify() {
  sleep 2
  systemctl is-active --quiet framecraft || die "service is not active"
  ip link show "$TUN" >/dev/null 2>&1 || die "tun $TUN not found"
  local ver
  ver=$("$BIN" -version | awk '{print $2}')
  printf 'FRAMECRAFT_VERSION|%s\n' "$ver"
  printf 'FRAMECRAFT_LISTEN|%s\n' "$LISTEN"
  printf 'FRAMECRAFT_RAW|%s\n' "$RAW_PORT"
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
}

# Открываем UDP-порты туннеля в фаерволе, если он есть. Без этого сервер
# молчит, а клиент показывает auth timeout (server silent).
open_ports() {
  local p1="${LISTEN##*:}"
  local rules=("udp:$p1" "tcp:$p1" "udp:$DTLS_PORT" "udp:$RAW_PORT")
  if command -v ufw >/dev/null && ufw status 2>/dev/null | grep -q "Status: active"; then
    log "ufw open $p1/$DTLS_PORT/$RAW_PORT"
    for r in "${rules[@]}"; do ufw allow "${r/:/\/}" >/dev/null || true; done
  elif command -v firewall-cmd >/dev/null && firewall-cmd --state >/dev/null 2>&1; then
    log "firewalld open $p1/$DTLS_PORT/$RAW_PORT"
    for r in "${rules[@]}"; do firewall-cmd --permanent --add-port="${r/:/\/}" >/dev/null || true; done
    firewall-cmd --reload >/dev/null || true
  elif command -v iptables >/dev/null; then
    log "iptables open $p1/$DTLS_PORT/$RAW_PORT"
    for r in "${rules[@]}"; do
      proto="${r%%:*}"; port="${r##*:}"
      iptables -C INPUT -p "$proto" --dport "$port" -j ACCEPT 2>/dev/null ||
        iptables -I INPUT -p "$proto" --dport "$port" -j ACCEPT || true
    done
  fi
}

do_uninstall() {
  need_root
  systemctl stop framecraft 2>/dev/null || true
  systemctl disable framecraft 2>/dev/null || true
  rm -f "$SERVICE" "$BIN"
  systemctl daemon-reload
  ip link del "$TUN" 2>/dev/null || true
  if [[ $PURGE -eq 1 ]]; then rm -rf "$CONFIG_DIR"; fi
  printf 'FRAMECRAFT_UNINSTALL_OK\n'
}

case "$ACTION" in
  install) do_install ;;
  uninstall) do_uninstall ;;
  status) systemctl status framecraft --no-pager || true ;;
  *) die "unknown action: $ACTION" ;;
esac
