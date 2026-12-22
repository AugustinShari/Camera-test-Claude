#!/bin/bash
# Démarre le téléphone de test (vrai code d'envoi de l'app) dans le banc. usage : lancer-tel.sh PREFIXE clé=valeur…
P=$1; shift; R=/run/banc/$P; B=${BANC:-/opt/banc}
exec ip netns exec ${P}tel env -i PATH="$PATH" HOME=$R/tel LC_ALL=C.UTF-8 java -Xmx300m -cp "$(cat $B/tel.cp)" org.temoin.BancTelephone \
  code=$R/code hd=$B/media/hd leger=$B/media/leger travail=$R/tel/prises signal=$R/signal "$@"
