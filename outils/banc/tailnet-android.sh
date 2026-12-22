#!/bin/bash
# Réseau d'essai autour d'un téléphone Android virtuel : l'ordinateur est derrière sa box, le téléphone ailleurs, et seul Tailscale les relie.
#
#   téléphone virtuel -- (NAT de l'émulateur) -- cette machine, « Internet » 198.18.0.1 : Headscale et relais -- box (NAT) -- pc 192.168.77.20
#
# Les adresses 198.18.0.x sont réservées aux essais (RFC 2544) : rien ne sort de cette machine. Root nécessaire.
# usage : tailnet-android.sh monter DOSSIER_PROGRAMMES DOSSIER_TRAVAIL     ou     tailnet-android.sh demonter DOSSIER_TRAVAIL
set -e
if [ "$1" = demonter ]; then
  [ -f "$2/pids" ] && while read -r p; do kill "$p" 2>/dev/null || true; done < "$2/pids"
  for x in tpc tbox; do ip netns del $x 2>/dev/null || true; rm -rf /etc/netns/$x; done
  ip link del tinet 2>/dev/null || true; exit 0
fi
[ "$1" = monter ] && [ -x "$2/headscale" ] && [ -n "$3" ] || { sed -n 2,8p "$0" >&2; exit 2; }
BIN=$2; T=$3; E=(env -i PATH="$PATH" TS_NO_LOGS_NO_SUPPORT=true); mkdir -p "$T/hs" "$T/pc" "$T/relais"; : > "$T/pids"
for x in tbox tpc; do ip netns add $x; ip -n $x link set lo up; mkdir -p /etc/netns/$x; printf '127.0.0.1 localhost\n' > /etc/netns/$x/hosts; echo 'nameserver 198.18.0.1' > /etc/netns/$x/resolv.conf; done
ip link add tinet type veth peer name wan netns tbox; ip addr add 198.18.0.1/24 dev tinet; ip link set tinet up
ip -n tbox addr add 198.18.0.10/24 dev wan; ip -n tbox link set wan up; ip -n tbox route add default via 198.18.0.1
ip -n tbox link add lan type veth peer name eth0 netns tpc; ip -n tbox addr add 192.168.77.1/24 dev lan; ip -n tbox link set lan up
ip -n tpc addr add 192.168.77.20/24 dev eth0; ip -n tpc link set eth0 up; ip -n tpc route add default via 192.168.77.1
ip netns exec tbox sysctl -qw net.ipv4.ip_forward=1
ip netns exec tbox iptables -t nat -A POSTROUTING -o wan -j MASQUERADE
for c in INPUT FORWARD; do ip netns exec tbox iptables -A $c -i wan -m conntrack --ctstate ESTABLISHED,RELATED -j ACCEPT; ip netns exec tbox iptables -A $c -i wan -j DROP; done
# Relais : le programme officiel de Tailscale. Son certificat, fait ici, n'est pas vérifié ; les vidéos, elles, restent chiffrées d'un bout à l'autre.
openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -nodes -days 30 -keyout "$T/relais/relais.banc.key" -out "$T/relais/relais.banc.crt" -subj /CN=relais.banc -addext subjectAltName=DNS:relais.banc 2>/dev/null
"${E[@]}" HOME="$T/relais" "$BIN/derper" -c "$T/relais/cle.json" -a 198.18.0.1:3340 -http-port -1 -stun-port 3478 -hostname relais.banc -certmode manual -certdir "$T/relais" > "$T/relais/log" 2>&1 & echo $! >> "$T/pids"
cat > "$T/hs/relais.yaml" <<Y
regions:
  999: {regionid: 999, regioncode: banc, regionname: Banc, nodes: [{name: 999a, regionid: 999, hostname: relais.banc, ipv4: 198.18.0.1, ipv6: none, stunport: 3478, derpport: 3340, insecurefortests: true}]}
Y
cat > "$T/hs/config.yaml" <<Y
server_url: http://198.18.0.1:8080
listen_addr: 198.18.0.1:8080
metrics_listen_addr: 127.0.0.1:9090
grpc_listen_addr: 127.0.0.1:50443
noise: {private_key_path: $T/hs/noise.key}
prefixes: {v4: 100.64.0.0/10, v6: "fd7a:115c:a1e0::/48", allocation: sequential}
derp: {server: {enabled: false}, urls: [], paths: [$T/hs/relais.yaml], auto_update_enabled: false}
disable_check_updates: true
database: {type: sqlite, sqlite: {path: $T/hs/db.sqlite}}
dns: {magic_dns: true, base_domain: tailnet.banc, override_local_dns: false}
unix_socket: $T/hs/hs.sock
log: {level: info}
Y
HS=("${E[@]}" HOME="$T/hs" "$BIN/headscale" -c "$T/hs/config.yaml")
"${HS[@]}" serve > "$T/hs/log" 2>&1 & echo $! >> "$T/pids"
for i in $(seq 80); do "${HS[@]}" users list >/dev/null 2>&1 && break; sleep 0.25; done
"${HS[@]}" users create moi >/dev/null
"${HS[@]}" preauthkeys create --user 1 --reusable --expiration 24h -o json | python3 -c 'import json,sys; print(json.load(sys.stdin)["key"])' > "$T/cle"
ip netns exec tpc "${E[@]}" HOME="$T/pc" "$BIN/tailscaled" --tun=tailscale0 --statedir="$T/pc" --state="$T/pc/state" --socket="$T/pc.sock" --port=41641 --no-logs-no-support > "$T/pc/log" 2>&1 & echo $! >> "$T/pids"
for i in $(seq 80); do [ -S "$T/pc.sock" ] && break; sleep 0.1; done
ip netns exec tpc "${E[@]}" "$BIN/tailscale" --socket="$T/pc.sock" up --login-server=http://198.18.0.1:8080 --auth-key="$(cat "$T/cle")" --hostname=mon-pc --accept-dns=false --timeout=30s
chmod -R a+rX "$T"; chmod a+rw "$T/pc.sock"
ip netns exec tpc "${E[@]}" "$BIN/tailscale" --socket="$T/pc.sock" status
