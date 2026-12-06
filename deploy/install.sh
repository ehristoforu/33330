#!/usr/bin/env bash
# Unitt server installer. Usage:
#   sudo ./install.sh install|uninstall|status [--purge]
#
# Environment:
#   UNITT_LISTEN=0.0.0.0:56000
#   UNITT_RAW_PORT=56003
#   UNITT_ADMIN_PORT=56002
#   UNITT_DNS=1.1.1.1,1.0.0.1
#   UNITT_SUBNET=10.77.0.0/16
#   UNITT_TUN=unitt0
#   UNITT_PASSWORD=<connection password>
#   UNITT_BIN=/path/to/unitt-server
#   UNITT_PUBLIC_HOST=<host or ip>
set -euo pipefail

ACTION="${1:-install}"
PURGE=0
[[ "${2:-}" == "--purge" ]] && PURGE=1

CONFIG_DIR=/etc/unitt
BIN=/usr/local/bin/unitt-server
SERVICE=/etc/systemd/system/unitt.service
LISTEN="${UNITT_LISTEN:-0.0.0.0:${UNITT_DTLS_PORT:-56000}}"
RAW_PORT="${UNITT_RAW_PORT:-56003}"
ADMIN_PORT="${UNITT_ADMIN_PORT:-56002}"
DNS="${UNITT_DNS:-1.1.1.1,1.0.0.1}"
SUBNET="${UNITT_SUBNET:-10.77.0.0/16}"
TUN="${UNITT_TUN:-unitt0}"
PUBLIC_HOST="${UNITT_PUBLIC_HOST:-}"
SRC_BIN="${UNITT_BIN:-$(dirname "$0")/unitt-server}"

log() { printf 'UNITT_PROGRESS|%s\n' "$*"; }
die() { printf 'UNITT_ERROR|%s\n' "$*" >&2; exit 1; }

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
  install -m 0755 "$SRC_BIN" "$BIN"
  mkdir -p "$CONFIG_DIR"
  chmod 0700 "$CONFIG_DIR"
  if [[ ! -f "$CONFIG_DIR/unitt.json" ]]; then
    "$BIN" -gen-config "$CONFIG_DIR/unitt.json"
  fi
  if [[ ! -f "$CONFIG_DIR/admin.crt" || ! -f "$CONFIG_DIR/admin.key" ]]; then
    if command -v openssl >/dev/null; then
      CN="${PUBLIC_HOST:-unitt-server}"
      openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 \
        -nodes -days 3650 -subj "/CN=$CN" \
        -keyout "$CONFIG_DIR/admin.key" -out "$CONFIG_DIR/admin.crt" >/dev/null 2>&1 || true
      chmod 0600 "$CONFIG_DIR/admin.key" "$CONFIG_DIR/admin.crt" 2>/dev/null || true
    fi
  fi
  # Patch addresses in the generated config with a tiny Go-free JSON edit using
  # python3 when available; otherwise keep defaults.
  if command -v python3 >/dev/null; then
    python3 - "$CONFIG_DIR/unitt.json" "$LISTEN" "0.0.0.0:$RAW_PORT" "127.0.0.1:$ADMIN_PORT" "$DNS" "$SUBNET" "$TUN" "$PUBLIC_HOST" "$CONFIG_DIR" <<'PY'
import json,os,sys
p=sys.argv[1]; cfg_dir=sys.argv[9]
c=json.load(open(p))
c["listen"]=sys.argv[2]
c["rawListen"]=sys.argv[3]
c["adminListen"]=sys.argv[4]
c["dns"]=[x for x in sys.argv[5].split(",") if x]
c["subnet"]=sys.argv[6]
c["tunName"]=sys.argv[7]
c["publicHost"]=sys.argv[8]
crt=os.path.join(cfg_dir,"admin.crt"); key=os.path.join(cfg_dir,"admin.key")
if os.path.isfile(crt) and os.path.isfile(key):
    c["adminCert"]=crt; c["adminKey"]=key
json.dump(c,open(p,"w"),indent=2)
PY
    chmod 0600 "$CONFIG_DIR/unitt.json"
  fi
  if [[ -n "${UNITT_PASSWORD:-}" ]]; then
    python3 - "$CONFIG_DIR/unitt.json" "$UNITT_PASSWORD" <<'PY'
import json,sys
p=sys.argv[1]; c=json.load(open(p))
if not c.get("access"): c["access"]=[{"id":"owner","label":"Owner","password":sys.argv[2]}]
else: c["access"][0]["password"]=sys.argv[2]
json.dump(c,open(p,"w"),indent=2)
PY
  fi
}

write_service() {
  cat >"$SERVICE" <<EOF
[Unit]
Description=Unitt exit server
After=network-online.target
Wants=network-online.target

[Service]
Type=simple
ExecStart=$BIN -config $CONFIG_DIR/unitt.json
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
  systemctl enable unitt >/dev/null 2>&1 || true
  systemctl restart unitt
}

verify() {
  sleep 2
  systemctl is-active --quiet unitt || die "service is not active"
  ip link show "$TUN" >/dev/null 2>&1 || die "tun $TUN not found"
  local ver
  ver=$("$BIN" -version | awk '{print $2}')
  printf 'UNITT_VERSION|%s\n' "$ver"
  printf 'UNITT_LISTEN|%s\n' "$LISTEN"
  printf 'UNITT_RAW|%s\n' "$RAW_PORT"
  if command -v openssl >/dev/null && [[ -f "$CONFIG_DIR/admin.crt" ]]; then
    printf 'UNITT_PIN|sha256/%s\n' "$(openssl x509 -in "$CONFIG_DIR/admin.crt" -outform DER | openssl dgst -sha256 -binary | openssl base64 -A)"
  fi
  if [[ -f "$CONFIG_DIR/admin.token" ]]; then
    printf 'UNITT_ADMIN_TOKEN|%s\n' "$(tr -d '\r\n' < "$CONFIG_DIR/admin.token")"
  fi
  printf 'UNITT_OK\n'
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
  local p1="${LISTEN##*:}" p2="$RAW_PORT"
  if command -v ufw >/dev/null && ufw status 2>/dev/null | grep -q "Status: active"; then
    log "ufw open $p1,$p2/udp"
    ufw allow "$p1/udp" >/dev/null || true
    ufw allow "$p2/udp" >/dev/null || true
  elif command -v firewall-cmd >/dev/null && firewall-cmd --state >/dev/null 2>&1; then
    log "firewalld open $p1,$p2/udp"
    firewall-cmd --permanent --add-port="$p1/udp" >/dev/null || true
    firewall-cmd --permanent --add-port="$p2/udp" >/dev/null || true
    firewall-cmd --reload >/dev/null || true
  elif command -v iptables >/dev/null; then
    log "iptables open $p1,$p2/udp"
    iptables -C INPUT -p udp --dport "$p1" -j ACCEPT 2>/dev/null || iptables -I INPUT -p udp --dport "$p1" -j ACCEPT || true
    iptables -C INPUT -p udp --dport "$p2" -j ACCEPT 2>/dev/null || iptables -I INPUT -p udp --dport "$p2" -j ACCEPT || true
  fi
}

do_uninstall() {
  need_root
  systemctl stop unitt 2>/dev/null || true
  systemctl disable unitt 2>/dev/null || true
  rm -f "$SERVICE" "$BIN"
  systemctl daemon-reload
  ip link del "$TUN" 2>/dev/null || true
  if [[ $PURGE -eq 1 ]]; then rm -rf "$CONFIG_DIR"; fi
  printf 'UNITT_UNINSTALL_OK\n'
}

case "$ACTION" in
  install) do_install ;;
  uninstall) do_uninstall ;;
  status) systemctl status unitt --no-pager || true ;;
  *) die "unknown action: $ACTION" ;;
esac
