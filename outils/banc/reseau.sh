#!/bin/bash
# Topologie du banc (root nécessaire), isolée dans des espaces réseau :
#
# Les adresses « publiques » 5.6.7.x sont inventées : rien ne sort des espaces réseau du banc.
#   tel (téléphone) --[lien 4G imité]-- cgn (opérateur, NAT « dur ») -- inet (Internet : Headscale, relais) -- box (NAT maison) -- pc
#   tel --[Wi-Fi]-- box   (coupé au départ : sert aux changements de réseau)
#
# usage : reseau.sh monter|demonter PREFIXE
set -e
[[ $1 = monter || $1 = demonter ]] && [ -n "$2" ] || { echo "usage : reseau.sh monter|demonter PREFIXE" >&2; exit 2; }
P=$2; B=${BANC:-/opt/banc}; R=$B/essais/$P
n() { ip netns exec "$P$1" "${@:2}"; }
if [ "$1" = demonter ]; then
  [ -f $R/pids ] && while read -r p; do kill -9 "$p" 2>/dev/null || true; done < $R/pids
  for x in inet box pc cgn tel; do ip netns del $P$x 2>/dev/null || true; rm -rf /etc/netns/$P$x; done
  rm -rf "$R"; exit 0
fi
mkdir -p $R; : > $R/pids
for x in inet box pc cgn tel; do
  ip netns add $P$x; mkdir -p /etc/netns/$P$x
  printf '127.0.0.1 localhost\n5.6.7.1 headscale.banc\n' > /etc/netns/$P$x/hosts; echo 'nameserver 5.6.7.1' > /etc/netns/$P$x/resolv.conf
  ip -n $P$x link set lo up
done
# Internet
ip -n ${P}inet link add br0 type bridge; ip -n ${P}inet addr add 5.6.7.1/24 dev br0; ip -n ${P}inet link set br0 up
for x in box cgn; do ip -n ${P}inet link add v$x type veth peer name wan netns $P$x; ip -n ${P}inet link set v$x master br0 up; done
ip -n ${P}box addr add 5.6.7.10/24 dev wan; ip -n ${P}cgn addr add 5.6.7.20/24 dev wan
for x in box cgn; do ip -n $P$x link set wan up; ip -n $P$x route add default via 5.6.7.1; n $x sysctl -qw net.ipv4.ip_forward=1; done
IPT=iptables; [ -z "$UPNP" ] || IPT=iptables-legacy # miniupnpd (paquet « iptables ») n'écrit que dans ces tables-là
# Maison : la box relie le PC et le Wi-Fi, et ne laisse rien entrer
ip -n ${P}box link add lan type bridge; ip -n ${P}box addr add 192.168.1.1/24 dev lan; ip -n ${P}box link set lan up
ip -n ${P}box link add lpc type veth peer name eth0 netns ${P}pc; ip -n ${P}box link set lpc master lan up
ip -n ${P}pc addr add 192.168.1.20/24 dev eth0; ip -n ${P}pc link set eth0 up; ip -n ${P}pc route add default via 192.168.1.1
ip -n ${P}box link add ltel type veth peer name wlan0 netns ${P}tel; ip -n ${P}box link set ltel master lan up
n box $IPT -t nat -A POSTROUTING -o wan -j MASQUERADE
for c in INPUT FORWARD; do n box $IPT -A $c -i wan -m conntrack --ctstate ESTABLISHED,RELATED -j ACCEPT; n box $IPT -A $c -i wan -j DROP; done
if [ -n "$UPNP" ]; then # option « UPnP » de la box : le PC peut demander l'ouverture du port de Tailscale
  n box $IPT -t nat -N MINIUPNPD; n box $IPT -t nat -A PREROUTING -i wan -j MINIUPNPD
  n box $IPT -t nat -N MINIUPNPD-POSTROUTING; n box $IPT -t nat -I POSTROUTING -o wan -j MINIUPNPD-POSTROUTING
  n box $IPT -N MINIUPNPD; n box $IPT -I FORWARD 1 -i wan -o lan -j MINIUPNPD
  printf '%s\n' ext_ifname=wan listening_ip=lan enable_natpmp=yes enable_upnp=yes secure_mode=yes lease_file=$R/upnp.leases \
    "uuid=$(cat /proc/sys/kernel/random/uuid)" "allow 1024-65535 192.168.1.0/24 1024-65535" "deny 0-65535 0.0.0.0/0 0-65535" > $R/upnp.conf
  ip netns exec ${P}box miniupnpd -d -f $R/upnp.conf -P $R/upnp.pid > $R/upnp.log 2>&1 & echo $! >> $R/pids
fi
# Opérateur mobile : NAT « dur » (port différent pour chaque destinataire), rien n'entre
"$B/bin/lien4g" ${P}r0 ${P}r1 $R/lien.conf > $R/lien.log 2>&1 & echo $! >> $R/pids
for i in $(seq 50); do ip link show ${P}r1 >/dev/null 2>&1 && break; sleep 0.05; done
ip link set ${P}r0 netns ${P}tel name radio0; ip link set ${P}r1 netns ${P}cgn name radio
ip -n ${P}tel addr add 10.20.0.2/24 dev radio0; ip -n ${P}tel link set radio0 mtu 1400 up; ip -n ${P}tel route add default via 10.20.0.1 dev radio0
ip -n ${P}cgn addr add 10.20.0.1/24 dev radio; ip -n ${P}cgn link set radio mtu 1400 up
n cgn iptables -t nat -A POSTROUTING -o wan -j MASQUERADE $([ -n "$NAT_FACILE" ] || echo --random-fully)
for c in INPUT FORWARD; do n cgn iptables -A $c -i wan -m conntrack --ctstate ESTABLISHED,RELATED -j ACCEPT; n cgn iptables -A $c -i wan -j DROP; done
# Sommes de contrôle calculées tout de suite : l'émulateur recopie les paquets tels quels
for x in "inet vbox" "inet vcgn" "box wan" "box lpc" "box ltel" "pc eth0" "cgn wan" "tel wlan0"; do set -- $x; ip netns exec $P$1 ethtool -K $2 tx off rx off tso off gso off gro off >/dev/null 2>&1 || true; done
