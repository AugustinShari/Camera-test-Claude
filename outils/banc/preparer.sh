#!/bin/bash
# Compile l'app et le logiciel, puis copie leurs classes dans le banc (on peut ainsi modifier le code pendant un essai).
set -e
ICI=$(cd "$(dirname "$0")" && pwd); RACINE=$(cd "$ICI/../.." && pwd); B=${BANC:-/opt/banc}; mkdir -p "$B/bin"
JH=$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")
[ "$B/bin/lien4g" -nt "$ICI/lien4g.go" ] || (cd "$ICI" && go build -o "$B/bin/lien4g" lien4g.go)
gcc -shared -fPIC -O1 -I"$JH/include" -I"$JH/include/linux" -o "$B/bin/libveille.so" "$ICI/veille.c"
cd "$RACINE" && ./gradlew -q :core:testClasses :app:cheminBanc :desktop:cheminBanc 2>&1 | grep -v JAVA_ > "$B/chemins.txt"
python3 - "$RACINE" "$B" <<'PY'
import os, shutil, sys
racine, b = sys.argv[1:]
lignes = [l.strip() for l in open(b + '/chemins.txt') if ':/' in l]
for qui, marque, plus in (('tel', '/app/build/', []), ('pc', '/desktop/build/', [racine + '/core/build/classes/kotlin/test'])):
    chemin = next(l for l in lignes if marque in l).split(':') + plus
    d = f'{b}/classes/{qui}.neuf'; shutil.rmtree(d, ignore_errors=True); os.makedirs(d); out = []
    for i, e in enumerate(chemin):
        if not e.startswith(racine): out.append(e); continue
        if not os.path.exists(e): continue
        c = f'{d}/{i}-{os.path.basename(e)}'; (shutil.copytree if os.path.isdir(e) else shutil.copy)(e, c); out.append(c.replace('.neuf/', '/'))
    shutil.rmtree(f'{b}/classes/{qui}', ignore_errors=True); os.rename(d, f'{b}/classes/{qui}')
    open(f'{b}/{qui}.cp', 'w').write(':'.join(out))
PY
echo "banc prêt"
