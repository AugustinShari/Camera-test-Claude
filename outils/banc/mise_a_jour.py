#!/usr/bin/env python3
"""La version définitive par-dessus la 0.9.0 et la 0.9.1, sur un vrai Android, puis fausses mises à jour.

usage : mise_a_jour.py 0.9.0.apk 0.9.1.apk [PUBLIÉE.apk]     (compilées depuis leurs sources, clé publique ; la version en ligne, signée avec la vraie clé)
après : android-emulateur.sh NIVEAU_API, et ./gradlew -Pdefinitif :temoin:app:assembleRelease
Refuse un téléphone réel : l'essai désinstalle l'app, donc efface ses vidéos. Les clés sont jetables, créées ici.
"""
import base64, glob, hashlib, os, re, shutil, subprocess, sys, tempfile, time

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
    ecran = '.essai.MainActivity' if 'org.temoin/.essai.MainActivity' in fiche() else '.MainActivity' # la nouvelle garde les noms internes de l'essai
    adb('logcat', '-c', ok=False); adb('shell', f'am start -W -n org.temoin/{ecran}'); time.sleep(6)
    return bool(adb('shell', 'pidof org.temoin', ok=False)) and 'Process: org.temoin,' not in adb('logcat', '-d', ok=False)
def montre(texte):
    """Ce texte est-il à l'écran ?"""
    adb('shell', 'uiautomator dump /sdcard/ecran.xml', ok=False); return texte in adb('shell', 'cat /sdcard/ecran.xml', ok=False)
def toucher(texte):
    """Touche ce texte, s'il est à l'écran."""
    adb('shell', 'uiautomator dump /sdcard/ecran.xml', ok=False); m = re.search(rf'text="{texte}"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', adb('shell', 'cat /sdcard/ecran.xml', ok=False))
    if m: x, y, x2, y2 = map(int, m.groups()); adb('shell', f'input tap {(x + x2) // 2} {(y + y2) // 2}'); time.sleep(3)
    return bool(m)
def ecrire(fichier, texte):
    """Écrit dans le dossier privé de Témoin, au nom de Témoin : créé par root, il serait à l'abri de tout, même d'une application qui effacerait."""
    adb('shell', f"mkdir -p $(dirname {fichier}) && echo '{texte}' > {fichier} && chown -R $(stat -c %u:%g /data/data/org.temoin/files) $(dirname {fichier}) && restorecon -R $(dirname {fichier})")
def droit(app): return 'granted=true' in ''.join(re.findall(r'org\.temoin\.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION: .*', fiche(app)))

if not adb('shell', 'getprop ro.kernel.qemu') and 'ranchu' not in adb('shell', 'getprop ro.hardware'): sys.exit('téléphone réel : essai refusé')
ancienne, derniere = map(os.path.abspath, sys.argv[1:3]); publiee = os.path.abspath(sys.argv[3]) if len(sys.argv) > 3 else None; os.chdir(tempfile.mkdtemp()); adb('root', ok=False); time.sleep(3); adb('wait-for-device')
publique = f'{RACINE}/temoin/app/build/outputs/apk/release/app-release.apk'
secret, prive, empreinte = cle('Essai'); _, pirate, _ = cle('Pirate')
# La clé jetable n'est pas celle de l'empreinte inscrite dans le dépôt : le script doit la refuser. L'essai en utilise donc une copie, sans empreinte.
EMPREINTE = f'{RACINE}/outils/signature/empreinte.txt'
if os.path.exists(EMPREINTE):
    r = sh(f'{RACINE}/outils/signature/signer.sh', publique, 'refusee.apk', ok=False, env={'CLE_SIGNATURE': secret})
    constat("une autre clé que celle de l'empreinte inscrite ne peut pas signer", "pas la clé habituelle" in r and not os.path.exists('refusee.apk'))
os.makedirs('copie/outils/signature'); shutil.copy(f'{RACINE}/outils/signature/signer.sh', 'copie/outils/signature/'); shutil.copytree(f'{RACINE}/keystore', 'copie/keystore')
print(sh('copie/outils/signature/signer.sh', publique, 'nouvelle.apk', env={'CLE_SIGNATURE': secret}))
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
constat("le fichier installé porte la clé privée", (lambda c: empreinte[:8] in c or 'Essai' in c)(sh('bash', '-c', f"adb pull $(adb shell pm path org.temoin | head -1 | cut -d: -f2 | tr -d '\\r') installee.apk >/dev/null && {OUTILS}apksigner verify --print-certs installee.apk")))
for nom, apk in (("signée avec l'ancienne clé publique", publique), ("signée par un inconnu", 'pirate-seul.apk'), ("signée par un inconnu qui se dit héritier de l'ancienne clé", 'pirate-lignee.apk')):
    for opt in ((), ('-d',)):
        r = installer(apk, *opt); constat(f"fausse mise à jour {nom}{' (retour en arrière demandé)' if opt else ''} : refusée ({r})", r.startswith('INSTALL_FAILED'))
constat("Témoin n'a plus d'autorisation interne qu'une autre app pourrait obtenir ou déclarer avant lui", 'DYNAMIC_RECEIVER' not in fiche())
adb('shell', 'pm uninstall -k org.temoin', ok=False); r = installer(publique)
constat(f"désinstallée en gardant les données, puis remplacée par une fausse : refusé ({r})", r != 'Success')
r = installer('nouvelle.apk'); constat(f"la vraie se réinstalle et retrouve ses données ({r})", r == 'Success' and adb('shell', f'cat {MARQUE}', ok=False) == 'intact' and lancer())
adb('uninstall', 'org.temoin', ok=False); constat("première installation directe de la version à clé privée", installer('nouvelle.apk') == 'Success' and lancer())
# Le vrai chemin des personnes équipées : 0.9.0, puis 0.9.1, puis la version définitive, avec des vidéos de l'ancienne application.
VIEILLE = '/data/data/org.temoin/files/sessions/2026-12-24_15-00-00/video.mp4'
adb('uninstall', 'org.temoin', ok=False); print(sh('copie/outils/signature/signer.sh', derniere, 'neuf-un.apk', env={'CLE_SIGNATURE': secret}))
constat("la 0.9.1 par-dessus la 0.9.0", installer(ancienne) == 'Success' and lancer() and installer('neuf-un.apk') == 'Success' and lancer())
ecrire(VIEILLE, 'vieille'); adb('shell', 'am force-stop org.temoin') # puis une personne qui s'en servait vraiment : caméra permise, code d'arrêt créé
ecrire('/data/data/org.temoin/shared_prefs/settings.xml', '<map><string name="stop_pin">4826</string></map>')
for d in ('CAMERA', 'RECORD_AUDIO'): adb('shell', f'pm grant org.temoin android.permission.{d}')
r = installer('nouvelle.apk')
constat(f"la version définitive par-dessus la 0.9.1 ({r}), et elle s'ouvre", r == 'Success' and lancer())
constat("les vidéos de la 0.9.1 sont toujours dans la mémoire du téléphone", adb('shell', f'cat {VIEILLE}', ok=False) == 'vieille')
constat("le premier lancement se montre, et propose de relier l'ordinateur", montre('Relier mon ordinateur'))
constat("il dit que l'ancien code d'arrêt ne sert plus", toucher('Plus tard') and montre('Votre ancien code d'))
constat("elle dit son nom et son numéro dans le diagnostic", 'Témoin 1.0 (15)' in adb('shell', 'cat /data/data/org.temoin/files/diagnostics/*', ok=False))
if publiee:
    adb('uninstall', 'org.temoin', ok=False); constat("version en ligne : la 0.9.0 est remise", installer(ancienne) == 'Success' and lancer())
    adb('shell', f'mkdir -p $(dirname {MARQUE}) && echo intact > {MARQUE}'); r = installer(publiee)
    constat(f"la version en ligne, signée avec la vraie clé, s'installe par-dessus la 0.9.0 ({r})", r == 'Success')
    constat("rien n'est effacé, et l'app s'ouvre", adb('shell', f'cat {MARQUE}', ok=False) == 'intact' and lancer())
    attendue = re.search(r'([0-9A-Fa-f]{2}:){31}[0-9A-Fa-f]{2}|[0-9A-Fa-f]{64}', open(EMPREINTE).read()).group(0).replace(':', '').lower()
    constat("elle porte l'empreinte inscrite dans le dépôt", attendue in sh(f'{OUTILS}apksigner', 'verify', '--print-certs', publiee))
    r = installer(publique, '-d'); constat(f"fausse mise à jour par-dessus la version en ligne : refusée ({r})", r.startswith('INSTALL_FAILED'))
print(f'{echecs} échec(s)'); sys.exit(echecs > 0)
