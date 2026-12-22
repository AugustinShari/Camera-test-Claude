#!/bin/bash
# Démarre le logiciel d'ordinateur (sans fenêtre) dans le banc. usage : lancer-pc.sh PREFIXE [options du logiciel]
P=$1; shift; B=${BANC:-/opt/banc}; R=$B/essais/$P
exec ip netns exec ${P}pc env -i PATH="$PATH" HOME=$R/pc LC_ALL=C.UTF-8 TEMOIN_TAILSCALE="$B/bin/tailscale --socket=$R/pc.sock" \
  java -Xmx400m -cp "$(cat $B/pc.cp)" org.temoin.desktop.MainKt --sans-fenetre --reglages $R/pc/reglages --dossier $R/pc/reception --code "$@"
