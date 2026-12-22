#!/bin/bash
# Démarre le téléphone de test (vrai code d'envoi de l'app) dans le banc. usage : lancer-tel.sh PREFIXE clé=valeur…
P=$1; shift; B=${BANC:-/opt/banc}; R=$B/essais/$P
exec ip netns exec ${P}tel env -i PATH="$PATH" HOME=$R/tel LC_ALL=C.UTF-8 java -Xmx300m --add-opens java.base/java.net=ALL-UNNAMED --add-opens java.base/java.io=ALL-UNNAMED -Djava.library.path=$B/bin -cp "$(cat $B/tel.cp)" org.temoin.BancTelephone \
  code=$R/code hd=$B/media/hd leger=$B/media/leger travail=$R/tel/prises signal=$R/signal "$@"
