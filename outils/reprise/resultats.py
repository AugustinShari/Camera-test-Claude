"""Résultat des essais automatiques, sans le journal : resultats.py DOSSIER… (dossiers « test-results/<tâche> »). Huit échecs montrés au plus."""
import glob, sys, xml.etree.ElementTree as T

for dossier in sys.argv[1:]:
    total = rates = sautes = 0
    for f in glob.glob(dossier + '/*.xml'):
        for c in T.parse(f).getroot().iter('testcase'):
            total += 1
            sautes += c.find('skipped') is not None
            x = next((c.find(k) for k in ('failure', 'error') if c.find(k) is not None), None)
            if x is None: continue
            rates += 1
            if rates <= 8: print('RATÉ', c.get('classname').split('.')[-1], c.get('name'), '|', (x.get('message') or '')[:300])
    print(f'{dossier} : {total} essais, {rates} ratés, {sautes} sautés')
