#!/usr/bin/env bash
# NoxPhone relay on a Linux server (made for Oracle Cloud's free Ubuntu / Oracle Linux VMs).
#
#   sudo bash install-relay.sh                 first install, or update (run again with a new jar)
#   sudo bash install-relay.sh 25590           ...with a different port (TCP and UDP)
#
# Put these next to this script first:
#   phone-relay.jar      the relay (required)
#   relay-data.zip       optional: the relay-data folder from your old server, to keep everyone's
#                        contacts, posts, followers, streaks and roles
set -euo pipefail

PORT="${1:-25590}"
DIR=/opt/phonerelay
HERE="$(cd "$(dirname "$0")" && pwd)"
JAR="$(ls "$HERE"/phone-relay*.jar "$HERE"/PhoneRelay*.jar 2>/dev/null | head -n1 || true)"

if [ "$(id -u)" != 0 ]; then echo "Run with sudo:  sudo bash $0 $*"; exit 1; fi
if [ -z "$JAR" ]; then echo "Put phone-relay.jar in $HERE first."; exit 1; fi

echo "== Java"
if ! java -version 2>&1 | grep -qE 'version "(2[1-9]|[3-9][0-9])'; then
  if command -v apt-get >/dev/null; then
    apt-get update -y && DEBIAN_FRONTEND=noninteractive apt-get install -y openjdk-21-jre-headless unzip
  else
    dnf install -y java-21-openjdk-headless unzip
  fi
fi
command -v unzip >/dev/null || { command -v apt-get >/dev/null && apt-get install -y unzip || dnf install -y unzip; }

echo "== Files in $DIR"
id phonerelay >/dev/null 2>&1 || useradd --system --home "$DIR" --shell /usr/sbin/nologin phonerelay
mkdir -p "$DIR"
if systemctl is-active --quiet phonerelay; then systemctl stop phonerelay; fi
cp "$JAR" "$DIR/phone-relay.jar"
if [ -f "$HERE/relay-data.zip" ] && [ ! -f "$DIR/relay-data/data.json" ]; then
  echo "   bringing in relay-data.zip"
  tmp="$(mktemp -d)"; unzip -q "$HERE/relay-data.zip" -d "$tmp"
  src="$(dirname "$(find "$tmp" -name data.json -print -quit)")"
  if [ -n "$src" ] && [ -f "$src/data.json" ]; then mkdir -p "$DIR/relay-data" && cp -r "$src"/. "$DIR/relay-data/"; echo "   done"
  else echo "   relay-data.zip has no data.json in it - skipped"; fi
  rm -rf "$tmp"
fi
if [ ! -f "$DIR/relay.properties" ]; then
  cat > "$DIR/relay.properties" <<P
# Phone relay settings
port=$PORT
udp-port=$PORT
online-mode=true
max-image-kb=1024
gram-max-posts=100
gram-max-mb=500
gram-cooldown-seconds=15
max-video-mb=16
media-max-mb=2000
P
else
  PORT="$(grep -E '^port=' "$DIR/relay.properties" | cut -d= -f2 | tr -d ' ')"
fi
chown -R phonerelay:phonerelay "$DIR"

echo "== Firewall (port $PORT TCP+UDP on this machine)"
if command -v firewall-cmd >/dev/null && systemctl is-active --quiet firewalld; then
  firewall-cmd --permanent --add-port="$PORT"/tcp --add-port="$PORT"/udp && firewall-cmd --reload
else
  for proto in tcp udp; do
    iptables -C INPUT -p $proto --dport "$PORT" -j ACCEPT 2>/dev/null || iptables -I INPUT -p $proto --dport "$PORT" -j ACCEPT
  done
  if command -v netfilter-persistent >/dev/null; then netfilter-persistent save >/dev/null
  elif [ -d /etc/iptables ]; then iptables-save > /etc/iptables/rules.v4; fi
fi

echo "== Service"
# half the machine's memory, at most 1 GB (the free AMD micro VMs only have 1 GB)
MEM_MB=$(( $(awk '/MemTotal/ {print $2}' /proc/meminfo) / 1024 ))
HEAP=$(( MEM_MB / 2 )); [ "$HEAP" -gt 1024 ] && HEAP=1024; [ "$HEAP" -lt 256 ] && HEAP=256
cat > /etc/systemd/system/phonerelay.service <<S
[Unit]
Description=NoxPhone relay
After=network-online.target
Wants=network-online.target

[Service]
User=phonerelay
WorkingDirectory=$DIR
ExecStart=$(command -v java) -Xms64m -Xmx${HEAP}m -jar $DIR/phone-relay.jar
Restart=always
RestartSec=3
# give it time to save on stop
TimeoutStopSec=30

[Install]
WantedBy=multi-user.target
S
cat > /usr/local/bin/phonerelay <<C
#!/usr/bin/env bash
# phonerelay role add Steve Content Creator | phonerelay discord <link> | phonerelay roles | ...
cd $DIR && exec sudo -u phonerelay $(command -v java) -jar $DIR/phone-relay.jar cmd "\$@"
C
chmod +x /usr/local/bin/phonerelay
systemctl daemon-reload
systemctl enable --now phonerelay
sleep 4

IP="$(curl -s --max-time 5 https://ifconfig.me || true)"
echo
if systemctl is-active --quiet phonerelay; then
  echo "Relay is running."
  journalctl -u phonerelay -n 5 --no-pager | sed 's/^/   /'
  echo
  echo "Phones connect to:   ${IP:-<public IP of this server>}:$PORT"
  echo "Still to do in Oracle Cloud: open port $PORT for TCP and UDP in the VCN Security List (see the guide)."
  echo "Commands:            phonerelay help"
  echo "Logs:                journalctl -u phonerelay -f"
else
  echo "The relay didn't start. Look at:  journalctl -u phonerelay -n 50 --no-pager"
fi
