"""Fichiers Kotlin de temoin/ modifiés : lignes de plus de 120 caractères, fichiers de plus de 300 lignes. Rien d'affiché : tout va bien."""
import subprocess

noms = subprocess.run(['git', 'ls-files', '-m', '-o', '--exclude-standard', 'temoin'], capture_output=True, text=True).stdout.split('\n')
for f in noms:
    if not f.endswith(('.kt', '.kts')): continue
    lignes = open(f, encoding='utf8').read().rstrip('\n').split('\n')
    if len(lignes) > 300: print(f, len(lignes), 'lignes')
    for i, l in enumerate(lignes, 1):
        if len(l) > 120: print(f'{f}:{i} {len(l)} caractères')
