#!/usr/bin/env python3
"""La vraie app Témoin, sur un vrai Android, avec la vraie app Tailscale : le téléphone et l'ordinateur sont sur deux réseaux différents.
Pendant la prise : liaison directe interdite (il ne reste que le relais), passage du Wi-Fi au réseau mobile, mode avion, Tailscale arrêté puis relancé.

usage : android_reseaux.py DOSSIER_RÉSULTATS DOSSIER_PROGRAMMES     (programmes : tailscale, tailscaled, headscale, derper, tailscale.apk en version de débogage)
après : android-emulateur.sh NIVEAU_API, et ./gradlew :app:assembleRelease :app:assembleReleaseAndroidTest :desktop:classes
Réseau d'essai : tailnet-android.sh (demande sudo). Refuse un téléphone réel.
"""
import collections, getpass, json, os, re, subprocess, sys, threading, time
from android import R, RACINE, adb, sh, lire, telephone_virtuel, installer, mode_avion, filmer_et_controler

BIN = os.path.abspath(sys.argv[2]); T = R + '/tailnet'; ICI = os.path.dirname(os.path.abspath(__file__)); IPN = 'com.tailscale.ipn'
RELAIS = [['-i', 'tinet', '-p', 'udp', '!', '--dport', '3478'], ['-o', 'tinet', '-p', 'udp', '!', '--sport', '3478']] # tout l'UDP, sauf la question « quelle est mon adresse ? »

def root(*c, **k): return sh('sudo', '-n', *c, **k)
def etat_pc():
    """Ce que voit Tailscale sur l'ordinateur : la même source que l'écran « Relier un téléphone »."""
    try: j = json.loads(root('ip', 'netns', 'exec', 'tpc', f'{BIN}/tailscale', f'--socket={T}/pc.sock', 'status', '--json', timeout=8))
    except (RuntimeError, ValueError, subprocess.TimeoutExpired): return None
    return next((p for p in (j.get('Peer') or {}).values() if p['OS'] == 'android'), None)
def attendre(quoi, s, ok):
    t = time.time()
    while time.time() - t < s:
        r = ok()
        if r: return r, round(time.time() - t, 1)
        time.sleep(0.5)
    raise RuntimeError(f'{quoi} : toujours pas après {s} s')
def joint(hote, port=8443):
    """Le téléphone arrive-t-il à ouvrir une connexion ?"""
    return adb('shell', f'(echo; sleep 1) | nc -w 4 {hote} {port} > /dev/null 2>&1 && echo oui || echo non', ok=False).endswith('oui')

def logiciel():
    cp = [l for l in sh(f'{RACINE}/gradlew', '-p', RACINE, '-q', ':desktop:cheminBanc', timeout=600).splitlines() if ':/' in l][-1]; log = open(f'{R}/ordinateur.log', 'w')
    q = subprocess.Popen(['sudo', '-n', 'ip', 'netns', 'exec', 'tpc', 'sudo', '-n', '-u', getpass.getuser(), 'env', f'TEMOIN_TAILSCALE={BIN}/tailscale --socket={T}/pc.sock', 'LC_ALL=C.UTF-8', subprocess.check_output(['which', 'java'], text=True).strip(),
        '-Xmx500m', '-cp', cp, 'org.temoin.desktop.MainKt', '--sans-fenetre', '--reglages', f'{R}/pc/reglages', '--dossier', f'{R}/pc/reception', '--code', '--attente', '20'], stdout=log, stderr=subprocess.STDOUT)
    return q, attendre('code du logiciel', 40, lambda: re.search(r'^temoin://\S+', lire(log.name), re.M))[0].group(0)

def intention(action, *plus): adb('shell', 'am', 'broadcast', '-a', f'{IPN}.{action}', '-n', f'{IPN}/.IPNReceiver', '--include-stopped-packages', *plus)
def relais_seul(oui):
    for sens, regle in zip(('INPUT', 'OUTPUT'), RELAIS): root('iptables', '-I' if oui else '-D', sens, *regle, '-j', 'DROP')
def mobile(oui): adb('shell', 'svc', 'wifi', 'disable' if oui else 'enable')
def sans_tailscale(oui): intention('DISCONNECT_VPN' if oui else 'CONNECT_VPN')

def main():
    telephone_virtuel(); constats = []; bilan = {'android': adb('shell', 'getprop', 'ro.build.version.release'), 'tailscale': None}; pc = capture = None; fini = threading.Event(); suivi = []
    def constat(quoi, ok): constats.append((bool(ok), quoi)); print(('OK    ' if ok else 'ÉCHEC ') + quoi, flush=True)
    try:
        os.makedirs(T, exist_ok=True); root(f'{ICI}/tailnet-android.sh', 'monter', BIN, T, timeout=90)
        capture = subprocess.Popen(['sudo', '-n', 'tcpdump', '-i', 'tinet', '-s', '96', '-U', '-Z', 'root', '-w', f'{T}/capture.pcap'], stderr=subprocess.DEVNULL)
        pc, code = logiciel(); ip = sh('sudo', '-n', 'ip', 'netns', 'exec', 'tpc', f'{BIN}/tailscale', f'--socket={T}/pc.sock', 'ip', '-4')
        installer(); adb('install', '-r', '-t', f'{BIN}/tailscale.apk', timeout=300)
        bilan['tailscale'] = re.search(r'versionName=(\S+)', adb('shell', 'dumpsys', 'package', IPN)).group(1)
        constat("avant Tailscale, le téléphone ne peut pas atteindre l'ordinateur (ni par son adresse, ni par celle de sa box)", not joint('192.168.77.20') and not joint('198.18.0.10') and not joint(ip))
        # Ce que fait une personne en se connectant à son compte : la version de débogage de l'app accepte serveur et clé d'essai.
        adb('shell', 'appops', 'set', IPN, 'ACTIVATE_VPN', 'allow')
        intention('integration.LOGIN', '--es', 'control_url', 'http://198.18.0.1:8080', '--es', 'auth_key', lire(f'{T}/cle').strip())
        tel, s = attendre("le téléphone apparaît dans Tailscale", 90, lambda: (lambda p: p if p and p['Online'] else None)(etat_pc()))
        constat(f"l'app Tailscale {bilan['tailscale']} relie le téléphone en {s} s ; l'ordinateur le voit ({tel['HostName']}, {tel['OS']})", True)
        attendre("l'ordinateur répond par Tailscale", 60, lambda: joint(ip)); constat("par Tailscale, le téléphone atteint l'ordinateur", True)
        def suivre():
            while not fini.wait(1): p = etat_pc(); suivi.append((time.time(), 'injoignable' if not p else 'directe' if p['CurAddr'] else 'relais' if p['Active'] else 'au repos'))
        threading.Thread(target=suivre, daemon=True).start()
        filmer_et_controler(constat, bilan, code, 130, (
            ('liaison directe interdite (relais seul)', 8, 40, relais_seul, True), ('Wi-Fi coupé, réseau mobile', 58, 14, mobile, True),
            ('mode avion', 82, 6, mode_avion, False), ('Tailscale arrêté', 104, 8, sans_tailscale, False)), nom='-reseaux', delai=45)
        fini.set(); bilan['liaison_s'] = dict(collections.Counter(x for _, x in suivi)); print('      liaison vue par l\'ordinateur, en secondes :', bilan['liaison_s'])
        constat("la prise est passée tantôt en liaison directe, tantôt par le relais", bilan['liaison_s'].get('directe') and bilan['liaison_s'].get('relais'))
        root('kill', str(capture.pid)); capture.wait(timeout=10)
        lignes = root('tcpdump', '-nn', '-q', '-r', f'{T}/capture.pcap', timeout=60).splitlines(); ports = collections.Counter(p for l in lignes for p in re.findall(r'\.(8443|8080|3340|3478|41641)(?=[ :])', l))
        # Restent les demandes de connexion de cet essai lui-même, avant Tailscale (« joint » vers la box), laissées sans réponse. Aucun contenu ne doit sortir ainsi.
        directs = [l for l in lignes if re.search(r'\.8443(?=[ :])', l)]; pleins = [l for l in directs if not l.rstrip().endswith('tcp 0')]
        for l in directs[:12]: print('      hors Tailscale : ' + l[:160])
        constat(f"entre les deux réseaux, aucun contenu ne passe hors de Tailscale : {len(lignes)} paquets, dont {len(directs)} demandes de connexion vides vers le port de Témoin et {len(pleins)} avec du contenu", len(lignes) > 1000 and not pleins)
        bilan['paquets'] = dict(ports)
    except Exception as x: constat(f"étape interrompue : {type(x).__name__} {str(x)[:400]}", False)
    finally:
        fini.set()
        for l in [l for l in adb('logcat', '-d', '-t', '4000', ok=False).splitlines() if re.search(r'tailscale|IPN|libtailscale', l, re.I)][-25:] if not all(o for o, _ in constats) else []: print('      ' + l[:260])
        for q in (pc, capture):
            if q and q.poll() is None: root('kill', str(q.pid), ok=False) # lancés par sudo, qui transmet le signal
        time.sleep(1)
        root(f'{ICI}/tailnet-android.sh', 'demonter', T, ok=False); root('chown', '-R', getpass.getuser(), R, ok=False)
        bilan['constats'] = [{'ok': o, 'quoi': q} for o, q in constats]; bilan['ok'] = bool(constats) and all(o for o, _ in constats); json.dump(bilan, open(f'{R}/bilan.json', 'w'), ensure_ascii=False, indent=1)
    print(json.dumps({k: v for k, v in bilan.items() if k != 'constats'}, ensure_ascii=False)); sys.exit(0 if bilan['ok'] else 1)

if __name__ == '__main__': main()
