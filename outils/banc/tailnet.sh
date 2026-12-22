#!/bin/bash
# Installe un réseau Tailscale complet dans le banc : serveur de contrôle et relais Headscale (libre), et deux clients Tailscale officiels.
# usage : tailnet.sh PREFIXE
set -e
P=$1; R=/run/banc/$P; B=${BANC:-/opt/banc}; E=(env -i PATH="$PATH" HOME=$R TS_NO_LOGS_NO_SUPPORT=true)
mkdir -p $R/hs $R/pc $R/tel
if [ ! -f $B/ca.pem ]; then
  openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -nodes -days 3650 -keyout $B/tls.key -out $B/ca.pem -subj /CN=headscale.banc -addext subjectAltName=DNS:headscale.banc,IP:198.51.100.1 2>/dev/null
fi
cat > $R/hs/config.yaml <<Y
server_url: https://headscale.banc
listen_addr: 198.51.100.1:443
metrics_listen_addr: 127.0.0.1:9090
grpc_listen_addr: 127.0.0.1:50443
tls_cert_path: $B/ca.pem
tls_key_path: $B/tls.key
noise: {private_key_path: $R/hs/noise.key}
prefixes: {v4: 100.64.0.0/10, v6: "fd7a:115c:a1e0::/48", allocation: sequential}
derp:
  server: {enabled: true, region_id: 999, region_code: banc, region_name: Banc, stun_listen_addr: "198.51.100.1:3478", private_key_path: $R/hs/derp.key, automatically_add_embedded_derp_region: true, ipv4: 198.51.100.1}
  urls: []
  paths: []
  auto_update_enabled: false
disable_check_updates: true
database: {type: sqlite, sqlite: {path: $R/hs/db.sqlite}}
dns: {magic_dns: true, base_domain: tailnet.banc, override_local_dns: false}
unix_socket: $R/hs/hs.sock
log: {level: info}
Y
ip netns exec ${P}inet "${E[@]}" $B/bin/headscale serve -c $R/hs/config.yaml > $R/hs/log 2>&1 & echo $! >> $R/pids
HS=(ip netns exec ${P}inet "${E[@]}" $B/bin/headscale -c $R/hs/config.yaml)
for i in $(seq 60); do "${HS[@]}" users list >/dev/null 2>&1 && break; sleep 0.25; done
"${HS[@]}" users create moi >/dev/null
KEY=$("${HS[@]}" preauthkeys create --user 1 --reusable --expiration 24h -o json | python3 -c 'import json,sys; print(json.load(sys.stdin)["key"])')
for x in pc tel; do
  ip netns exec $P$x "${E[@]}" SSL_CERT_FILE=$B/ca.pem $B/bin/tailscaled --tun=tailscale0 --statedir=$R/$x --state=$R/$x/state --socket=$R/$x.sock --port=41641 --no-logs-no-support > $R/$x/log 2>&1 & echo $! >> $R/pids
done
for x in pc tel; do
  for i in $(seq 40); do [ -S $R/$x.sock ] && break; sleep 0.1; done
  # Le téléphone Android n'a pas de pare-feu géré par Tailscale ; le PC, si.
  M=on; [ $x = tel ] && M=off; N=mon-pc; [ $x = tel ] && N=mon-telephone
  ip netns exec $P$x "${E[@]}" $B/bin/tailscale --socket=$R/$x.sock up --login-server=https://headscale.banc --auth-key=$KEY --hostname=$N --accept-dns=false --netfilter-mode=$M --timeout=20s
done
ip netns exec ${P}tel "${E[@]}" $B/bin/tailscale --socket=$R/tel.sock status
