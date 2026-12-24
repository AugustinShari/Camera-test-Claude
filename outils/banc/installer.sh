#!/bin/bash
# Installe tout ce qu'il faut au banc d'essai dans /opt/banc. Prérequis : Debian ou Ubuntu, root, JDK 21, Go, SDK Android (voir docs/ancienne-base/AVANCEMENT.md).
set -e
B=${BANC:-/opt/banc}; mkdir -p "$B/bin" "$B/media"
apt-get install -y -q iproute2 iptables tcpdump ffmpeg gcc openssl miniupnpd-iptables >/dev/null
# Mêmes versions que pour les mesures publiées dans LISEZMOI.md
export GOBIN=$B/bin GOFLAGS=-mod=mod
[ -x "$B/bin/tailscaled" ] || go install tailscale.com/cmd/tailscale@v1.106.7 tailscale.com/cmd/tailscaled@v1.106.7
[ -x "$B/bin/headscale" ] || go install github.com/juanfont/headscale/cmd/headscale@v0.29.8
# 40 s d'images d'essai en morceaux de 2 s (60 images) : pleine qualité à 8 Mb/s, version légère à 0,7 Mb/s
media() { # dossier taille débit
  [ -f "$B/media/$1/seg_000020.mp4" ] && return; mkdir -p "$B/media/$1"
  ffmpeg -hide_banner -loglevel error -y -threads 2 -f lavfi -i "testsrc2=size=$2:rate=30,noise=alls=20:allf=t" -f lavfi -i sine=frequency=440:sample_rate=48000 -t 40 \
    -c:v libx264 -preset ultrafast -pix_fmt yuv420p -b:v "$3" -maxrate "$3" -bufsize "$3" -g 60 -keyint_min 60 -sc_threshold 0 -c:a aac -b:a "$4" \
    -f segment -segment_time 2 -segment_start_number 1 -reset_timestamps 1 -segment_format mp4 "$B/media/$1/seg_%06d.mp4"
}
media hd 1920x1080 8M 128k; media leger 640x360 650k 64k
"$(dirname "$0")/preparer.sh"
