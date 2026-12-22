#!/usr/bin/env python3
"""Passage de la clé de signature publique à une clé privée, sur un vrai Android, puis fausses mises à jour.

usage : mise_a_jour.py ANCIENNE.apk     (la 0.9.0, signée avec la clé publique)
après : android-emulateur.sh NIVEAU_API, et ./gradlew :app:assembleRelease
Refuse un téléphone réel : l'essai désinstalle l'app, donc efface ses vidéos. Les clés sont jetables, créées ici.
"""
import base64, glob, hashlib, os, re, subprocess, sys, tempfile, time

RACINE = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', '..'))
SDK = os.environ.get('ANDROID_HOME', '/opt/android-sdk')
OUTILS = max(glob.glob(f'{SDK}/build-tools/*/'), key=lambda d: [int(x) for x in re.findall(r'\d+', os.path.basename(d.rstrip('/')))])
TEST = ['--ks', f'{RACINE}/keystore/debug.keystore', '--ks-pass', 'pass:android', '--ks-key-alias', 'androiddebugkey', '--key-pass', 'pass:android']
MARQUE = '/data/data/org.temoin/files/marque-essai'
echecs = 0

def sh(*c, ok=True, env=None):
    q = subprocess.run(c, capture_output=True, text=True, timeout=300, env={**os.environ, **(env or {})})
    if ok and q.returncode: raise RuntimeError(f"{' '.join(c)[:150]} : {(q.stdout + q.stderr)[-600:]}")
    return (q.stdout + q.stderr).strip()
def adb(*c, **k): return sh('adb', *c, **k)
def constat(texte, bon):
    global echecs; echecs += not bon; print(('OK    ' if bon else 'ÉCHEC ') + texte, flush=True)

def cle(nom):
    """Clé jetable, au format de la page creer-la-cle.html ; renvoie aussi les fichiers utiles à apksigner."""
    sh('openssl', 'req', '-x509', '-newkey', 'rsa:3072', '-nodes', '-keyout', f'{nom}.pem', '-out', f'{nom}.crt', '-days', '9000', '-subj', f'/CN={nom}')
    sh('openssl', 'pkcs8', '-topk8', '-nocrypt', '-in', f'{nom}.pem', '-outform', 'DER', '-out', f'{nom}.pk8'); sh('openssl', 'x509', '-in', f'{nom}.crt', '-outform', 'DER', '-out', f'{nom}.der')
    b = lambda f: base64.b64encode(open(f, 'rb').read()).decode(); t = f"TEMOIN1.{b(nom + '.pk8')}.{b(nom + '.der')}"
    return t + '.' + hashlib.sha256(t.encode()).hexdigest()[:16], ['--key', f'{nom}.pk8', '--cert', f'{nom}.crt'], hashlib.sha256(open(nom + '.der', 'rb').read()).hexdigest()

def installer(apk, *options):
    r = adb('install', '-r', *options, apk, ok=False); m = re.search(r'INSTALL_\w+|Success', r); return m.group(0) if m else r[-200:]
def fiche(app='org.temoin'): return adb('shell', 'dumpsys', 'package', app)
def lancer():
    """L'app s'ouvre sans planter ; renvoie vrai si elle est toujours là 6 s après."""
    adb('logcat', '-c', ok=False); adb('shell', 'am start -W -n org.temoin/.MainActivity'); time.sleep(6)
    return bool(adb('shell', 'pidof org.temoin', ok=False)) and 'Process: org.temoin,' not in adb('logcat', '-d', ok=False)
def droit(app): return 'granted=true' in ''.join(re.findall(r'org\.temoin\.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION: .*', fiche(app)))

if not adb('shell', 'getprop ro.kernel.qemu') and 'ranchu' not in adb('shell', 'getprop ro.hardware'): sys.exit('téléphone réel : essai refusé')
ancienne = os.path.abspath(sys.argv[1]); os.chdir(tempfile.mkdtemp()); adb('root', ok=False); time.sleep(3); adb('wait-for-device')
publique = f'{RACINE}/app/build/outputs/apk/release/app-release.apk'
secret, prive, empreinte = cle('Essai'); _, pirate, _ = cle('Pirate')
print(sh(f'{RACINE}/outils/signature/signer.sh', publique, 'nouvelle.apk', env={'CLE_SIGNATURE': secret}))
# Fausse mise à jour la plus habile possible : l'ancienne clé publique « désigne » la clé du pirate comme sa suite, avec tous les droits.
sh(f'{OUTILS}apksigner', 'rotate', '--out', 'lignee-pirate', '--old-signer', *TEST, '--set-rollback', 'true', '--new-signer', *pirate, '--set-rollback', 'true')
sh(f'{OUTILS}apksigner', 'sign', *pirate, '--lineage', 'lignee-pirate', '--rotation-min-sdk-version', '30', '--v1-signing-enabled', 'false', '--v2-signing-enabled', 'false', '--out', 'pirate-lignee.apk', publique)
sh(f'{OUTILS}apksigner', 'sign', *pirate, '--out', 'pirate-seul.apk', publique)
# Autre app, signée avec l'ancienne clé publique, qui déclare avant elle, et réclame, l'autorisation interne des versions à clé publique :
# elle ne doit ni bloquer la mise à jour, ni obtenir quoi que ce soit.
open('AndroidManifest.xml', 'w').write('<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="org.exemple.voisine"><uses-sdk android:minSdkVersion="30" android:targetSdkVersion="36"/><permission android:name="org.temoin.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION" android:protectionLevel="signature"/><uses-permission android:name="org.temoin.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"/><application android:hasCode="false"/></manifest>')
sh(f'{OUTILS}aapt2', 'link', '--manifest', 'AndroidManifest.xml', '-I', max(glob.glob(f'{SDK}/platforms/android-*/android.jar'), key=os.path.getmtime), '-o', 'voisine0.apk')
sh(f'{OUTILS}apksigner', 'sign', *TEST, '--out', 'voisine.apk', 'voisine0.apk')
print(f"Android {adb('shell', 'getprop ro.build.version.release')}", flush=True)

for a in ('org.temoin', 'org.exemple.voisine'): adb('uninstall', a, ok=False)
constat("0.9.0, à clé publique, installée et ouverte", installer(ancienne) == 'Success' and lancer())
adb('shell', f'mkdir -p $(dirname {MARQUE}) && echo intact > {MARQUE}'); avant = re.search(r'firstInstallTime=.*', fiche()).group(0)
constat("une autre app, qui déclare l'ancienne autorisation interne de Témoin, est installée à côté", installer('voisine.apk') == 'Success' and droit('org.exemple.voisine'))
r = installer('nouvelle.apk'); constat(f"la version à clé privée s'installe par-dessus ({r})", r == 'Success')
constat("rien n'est effacé, et l'app s'ouvre", adb('shell', f'cat {MARQUE}', ok=False) == 'intact' and avant in fiche() and lancer())
constat("Android reconnaît la clé privée", (lambda c: empreinte[:8] in c or 'Essai' in c)(sh('bash', '-c', f"adb pull $(adb shell pm path org.temoin | head -1 | cut -d: -f2 | tr -d '\\r') installee.apk >/dev/null && {OUTILS}apksigner verify --print-certs installee.apk")))
for nom, apk in (("signée avec l'ancienne clé publique", publique), ("signée par un inconnu", 'pirate-seul.apk'), ("signée par un inconnu qui se dit héritier de l'ancienne clé", 'pirate-lignee.apk')):
    for opt in ((), ('-d',)):
        r = installer(apk, *opt); constat(f"fausse mise à jour {nom}{' (retour en arrière demandé)' if opt else ''} : refusée ({r})", r.startswith('INSTALL_FAILED'))
constat("Témoin n'a plus d'autorisation interne qu'une autre app pourrait obtenir ou déclarer avant lui", 'DYNAMIC_RECEIVER' not in fiche())
adb('shell', 'pm uninstall -k org.temoin', ok=False); r = installer(publique)
constat(f"désinstallée en gardant les données, puis remplacée par une fausse : refusé ({r})", r != 'Success')
r = installer('nouvelle.apk'); constat(f"la vraie se réinstalle et retrouve ses données ({r})", r == 'Success' and adb('shell', f'cat {MARQUE}', ok=False) == 'intact' and lancer())
adb('uninstall', 'org.temoin', ok=False); constat("première installation directe de la version à clé privée", installer('nouvelle.apk') == 'Success' and lancer())
print(f'{echecs} échec(s)'); sys.exit(echecs > 0)
