#!/bin/bash
# WiX fabrique l'installateur Windows. Le module Compose le télécharge et l'exécute sans rien contrôler : il est donc pris ici, comparé à son
# empreinte connue, et le module s'en sert (WIX_PATH). Écrit le dossier dans « wix-ici ».
set -e
URL=https://github.com/wixtoolset/wix3/releases/download/wix3112rtm/wix311-binaries.zip
SOMME=2c1888d5d1dba377fc7fa14444cf556963747ff9a0a289a3599cf09da03b9e2e
D=${RUNNER_TEMP:-/tmp}/wix; mkdir -p "$D"
curl -fsSL --retry 3 -o "$D.zip" "$URL"
echo "$SOMME *$D.zip" | sha256sum -c -
# La machine Windows de GitHub n'a pas unzip, mais PowerShell sait le faire.
if command -v unzip > /dev/null; then unzip -qo "$D.zip" -d "$D"
else powershell -NoProfile -Command "Expand-Archive -Force -Path '$(cygpath -w "$D.zip")' -DestinationPath '$(cygpath -w "$D")'"; fi
[ -f "$D/candle.exe" ] || { echo "WiX incomplet"; exit 1; }
{ command -v cygpath > /dev/null && cygpath -w "$D" || echo "$D"; } > wix-ici
