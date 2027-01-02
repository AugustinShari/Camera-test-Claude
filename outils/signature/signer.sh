#!/bin/bash
# Signe l'APK distribué avec la clé privée de Témoin. usage : CLE_SIGNATURE=… signer.sh ENTRÉE.apk SORTIE.apk [DÉJÀ_PUBLIÉ.apk]
# NOUVELLE=oui : application jamais installée ailleurs (org.temoin.essai) : signée avec la seule clé privée, sans aucun lien avec l'ancienne.
# DÉJÀ_PUBLIÉ : version en ligne. Signer avec une autre clé qu'elle bloquerait la mise à jour de tous les téléphones : refusé.
#
# L'ancienne clé (keystore/debug.keystore) est publique. Elle ne sert plus qu'à prouver aux téléphones déjà équipés que la nouvelle clé
# prend la suite (« lignée ») : la mise à jour s'installe donc par-dessus, sans rien effacer. Tous ses autres droits lui sont retirés :
#  - rollback : une fausse mise à jour signée avec l'ancienne clé est refusée ;
#  - permission, shared-uid, auth : une autre app signée avec elle n'obtient rien de Témoin.
# --rotation-min-sdk-version 30 est indispensable : sans lui, Android 11 et 12 continueraient de se fier à l'ancienne clé.
set -euo pipefail; umask 077; set +x
ENTREE=${1:?usage : signer.sh ENTRÉE.apk SORTIE.apk}; SORTIE=${2:?usage : signer.sh ENTRÉE.apk SORTIE.apk}; PUBLIE=${3:-}
ICI=$(cd "$(dirname "$0")" && pwd); RACINE=$ICI/../..
SDK=${ANDROID_HOME:-/opt/android-sdk}; SIGNATURE=$(ls -d "$SDK"/build-tools/*/apksigner | sort -V | tail -1)
non() { echo "Signature impossible : $1" >&2; exit 1; }
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT

# La ligne peut avoir été collée avec tout le fichier de secours, ou coupée par des retours à la ligne.
L=$(printf '%s' "${CLE_SIGNATURE:-}" | tr -d ' \r\n\t' | grep -oE 'TEMOIN1\.[A-Za-z0-9+/=]+\.[A-Za-z0-9+/=]+\.[0-9a-f]{16}' | head -1) || non "le secret CLE_SIGNATURE est absent ou incomplet. Recopiez la ligne entière, qui commence par TEMOIN1."
[ "$(printf '%s' "${L%.*}" | sha256sum | cut -c1-16)" = "${L##*.}" ] || non "la clé a été mal copiée (somme de contrôle fausse). Recopiez-la depuis votre copie de secours."
IFS=. read -r _ CLE CERT _ <<< "$L"
printf '%s' "$CLE" | base64 -d > "$T/cle.pk8"; printf '%s' "$CERT" | base64 -d > "$T/cert.der"; unset L CLE CERT CLE_SIGNATURE
openssl x509 -inform DER -in "$T/cert.der" -out "$T/cert.pem" 2>/dev/null || non "certificat illisible."
[ "$(openssl x509 -in "$T/cert.pem" -noout -pubkey | openssl sha256)" = "$(openssl pkey -inform DER -in "$T/cle.pk8" -pubout 2>/dev/null | openssl sha256)" ] || non "la clé et son certificat ne vont pas ensemble."
EMPREINTE=$(sha256sum "$T/cert.der" | cut -c1-64)

ANCIENNE=(--ks "$RACINE/keystore/debug.keystore" --ks-pass pass:android --ks-key-alias androiddebugkey --key-pass pass:android)
PUBLIQUE=$(keytool -exportcert -keystore "$RACINE/keystore/debug.keystore" -storepass android -alias androiddebugkey 2>/dev/null | sha256sum | cut -c1-64)
[ "$EMPREINTE" != "$PUBLIQUE" ] || non "c'est la clé de test, que tout le monde connaît."
# Une fois l'empreinte inscrite dans le dépôt, aucune autre clé n'est acceptée : un secret remplacé en douce ne passe pas.
if [ -f "$ICI/empreinte.txt" ]; then
  ATTENDUE=$(grep -oiE '([0-9a-f]{2}:){31}[0-9a-f]{2}|[0-9a-f]{64}' "$ICI/empreinte.txt" | head -1 | tr -d ':' | tr A-F a-f) || non "empreinte.txt est illisible : il doit contenir seulement l'empreinte de la clé."
  [ "$EMPREINTE" = "$ATTENDUE" ] || non "ce n'est pas la clé habituelle de Témoin (empreinte.txt). N'en créez pas d'autre : reprenez votre copie de secours."
fi
if [ -n "$PUBLIE" ]; then
  AVANT=$("$SIGNATURE" verify --min-sdk-version 33 --max-sdk-version 33 --print-certs "$PUBLIE" | sed -n 's/.*certificate SHA-256 digest: *//p' | sort -u) || non "la version en ligne est illisible."
  [ "$AVANT" = "$PUBLIQUE" ] || [ "$AVANT" = "$EMPREINTE" ] || non "la version en ligne est signée avec une autre clé ($AVANT). Les téléphones refuseraient cette mise à jour : reprenez votre première copie de secours."
fi

LIGNEE=()
if [ -z "${NOUVELLE:-}" ]; then
"$SIGNATURE" rotate --out "$T/lignee" --old-signer "${ANCIENNE[@]}" --set-installed-data true --set-shared-uid false --set-permission false --set-rollback false --set-auth false \
  --new-signer --key "$T/cle.pk8" --cert "$T/cert.pem"
LIGNEE=(--lineage "$T/lignee" --rotation-min-sdk-version 30)
fi
"$SIGNATURE" sign --key "$T/cle.pk8" --cert "$T/cert.pem" "${LIGNEE[@]}" \
  --v1-signing-enabled false --v2-signing-enabled false --v3-signing-enabled true --v4-signing-enabled false --out "$T/signe.apk" "$ENTREE"

# Contrôle du résultat, comme le ferait chaque version d'Android prise en charge.
for api in 30 31 32 33 34 35 36 37; do
  VU=$("$SIGNATURE" verify --min-sdk-version $api --max-sdk-version $api --print-certs "$T/signe.apk" | sed -n 's/.*certificate SHA-256 digest: *//p' | sort -u)
  [ "$VU" = "$EMPREINTE" ] || non "sur Android API $api, l'APK serait reconnu par une autre clé ($VU)."
done
if [ -z "${NOUVELLE:-}" ]; then
RETIRES=$("$SIGNATURE" lineage --in "$T/signe.apk" --print-certs -v | sed '/Signer #2/,$d' | grep -cE "Has (shared UID|permission|rollback|auth) capability *: false" || true)
[ "$RETIRES" = 4 ] || non "l'ancienne clé garderait des droits."
fi
umask 022; cp "$T/signe.apk" "$SORTIE"; chmod 644 "$SORTIE"
echo "$EMPREINTE" | tr a-f A-F | sed 's/../&:/g; s/:$//' > "$SORTIE.empreinte"
echo "APK signé. Empreinte de la clé : $(cat "$SORTIE.empreinte")"
