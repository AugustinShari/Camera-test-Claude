#!/bin/bash
# Attend la fin de « Nouvelle application » pour un commit, range journaux et écrans, et ne montre que ce qui a raté.
# Usage : essais-github.sh COMMIT DOSSIER (hors du dépôt). À lancer en arrière-plan : une heure pour un essai long.
# Lancer l'essai long : gh api -X POST repos/augustinshari/camera-test-claude/actions/workflows/temoin.yml/dispatches -f ref=main -f 'inputs[long]=true'
R=repos/augustinshari/camera-test-claude; mkdir -p "$2"; cd "$2" || exit 1
for _ in $(seq 60); do id=$(gh api "$R/actions/runs?head_sha=$1&per_page=10" --jq '.workflow_runs[]|select(.name=="Nouvelle application")|.id' | head -1); [ -n "$id" ] && break; sleep 10; done
[ -n "$id" ] || { echo "aucun essai pour $1"; exit 1; }
for _ in $(seq 360); do [ "$(gh api "$R/actions/runs/$id" --jq .status)" = completed ] && break; sleep 20; done; sleep 10
gh api "$R/actions/runs/$id/jobs" --jq '.jobs[]|[.id,.name,.conclusion]|@tsv' | tr ' ' _ | while read -r j n c; do
  for _ in 1 2 3 4; do gh api "$R/actions/jobs/$j/logs" 2>/dev/null | sed 's/^\xef\xbb\xbf//; s/^[0-9T:.-]*Z //' > "$n.log"; [ "$(wc -l < "$n.log")" -gt 50 ] && break; sleep 15; done
  mkdir -p "$n"; python3 -I - "$n" <<'P'
import base64, collections, re, sys
n = sys.argv[1]; d = collections.OrderedDict()
for l in open(n + '.log', errors='replace'):
    m = re.match(r'ECRAN (\S+) (\S+)$', l.strip())
    if m and re.fullmatch(r'[\w.-]+', m[1]): d.setdefault(m[1], []).append(m[2])
for k, v in d.items(): open(f'{n}/{k}.jpg', 'wb').write(base64.b64decode(''.join(v)))
P
  echo "#### $n : $c, $(grep -c '^OK' "$n.log") bonnes"; grep '^RATÉ  ' "$n.log" | cut -c1-240
done
