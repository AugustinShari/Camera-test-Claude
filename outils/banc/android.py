#!/usr/bin/env python3
"""Essai de bout en bout sur un vrai Android : l'app, installée sur un téléphone virtuel, est reliée au vrai logiciel d'ordinateur
puis filme, comme le ferait une personne (RealPhoneTest.kt). Pendant la prise, le réseau est coupé sans prévenir, puis par le mode avion.

usage : android.py [DOSSIER DES RÉSULTATS]     après : android-emulateur.sh NIVEAU_API, et
        ./gradlew :app:assembleRelease :app:assembleReleaseAndroidTest :desktop:classes
Refuse un téléphone réel : l'essai commence par désinstaller l'app, donc par effacer ses vidéos.
"""
import glob, json, os, re, subprocess, sys, threading, time

RACINE = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', '..'))
R = os.path.abspath(sys.argv[1] if len(sys.argv) > 1 else 'resultats-android')
DUREE = 60

def sh(*c, timeout=120, ok=True):
    q = subprocess.run(c, capture_output=True, text=True, timeout=timeout, errors='replace')
    if ok and q.returncode: raise RuntimeError(f"{' '.join(c)[:120]} : {(q.stdout + q.stderr)[-500:]}")
    return q.stdout.strip()
def adb(*c, **k): return sh('adb', *c, **k)
def lire(f):
    try: return open(f, encoding='utf-8', errors='replace').read()
    except OSError: return ''
def sonde(f, *c): return sh('ffprobe', '-v', 'error', *c, '-of', 'json', f, ok=False)
def images(f):
    j = json.loads(sonde(f, '-select_streams', 'v:0', '-show_entries', 'packet=pts_time') or '{}'); return sorted(float(p['pts_time']) for p in j.get('packets', []) if 'pts_time' in p)

def logiciel():
    """Démarre le logiciel d'ordinateur, sans fenêtre, et renvoie son code d'appairage."""
    cp = [l for l in sh(f'{RACINE}/gradlew', '-p', RACINE, '-q', ':desktop:cheminBanc', timeout=600).splitlines() if ':/' in l][-1]
    log = open(f'{R}/ordinateur.log', 'w')
    q = subprocess.Popen(['java', '-Xmx500m', '-cp', cp, 'org.temoin.desktop.MainKt', '--sans-fenetre', '--reglages', f'{R}/pc/reglages', '--dossier', f'{R}/pc/reception', '--code', '--attente', '20'], stdout=log, stderr=subprocess.STDOUT)
    for _ in range(300):
        m = re.search(r'^temoin://\S+', lire(log.name), re.M)
        if m: return q, m.group(0)
        time.sleep(0.1)
    raise RuntimeError('logiciel non démarré : ' + lire(log.name)[-600:])

def plante(journal): return re.search(r'Process: org\.temoin,|ANR in org\.temoin', journal)

def ecran_verrouille(constat):
    """Filmer téléphone verrouillé, faux arrêt sous la contrainte, puis vrai arrêt (LockedPhoneTest.kt)."""
    jl = f'{R}/logcat-verrou.txt'; adb('logcat', '-c', ok=False); f = open(jl, 'w'); lc = subprocess.Popen(['adb', 'logcat', '-v', 'threadtime'], stdout=f, stderr=subprocess.DEVNULL)
    s = sh('adb', 'shell', 'am instrument -w -r -e verrou oui -e class org.temoin.LockedPhoneTest org.temoin.test/androidx.test.runner.AndroidJUnitRunner', timeout=600, ok=False)
    time.sleep(1); lc.terminate(); f.close(); open(f'{R}/essai-verrou.txt', 'w').write(s); j = lire(jl)
    for l in re.findall(r'TemoinEssai: (OK .*)', j): constat(l[3:], True)
    constat("téléphone verrouillé et faux arrêt, du début à la fin", re.search(r'^OK \(1 test\)', s, re.M) and 'FIN VERROU' in j)
    if 'FIN VERROU' not in j: print('\n'.join(l for l in s.splitlines() if 'stack=' in l or 'Error' in l)[:1200]); print('\n'.join('      ' + l[:260] for l in j.splitlines() if re.search(r'START u0.*temoin|CustomTile|TileServices?\b|Falsing|Background activity|BAL_|TemoinEssai', l))[-5000:])
    constat("aucun plantage de l'app pendant cet essai", not plante(j))
    m = re.search(r'TemoinEssai: PRISE (\S+)', j)
    if m: e = etat_final(m.group(1)); constat(f"la prise faite sous la contrainte est entière sur l'ordinateur ({e.get('etat')}, {e.get('dureeMs', 0) / 1000:.0f} s)", e.get('etat') == 'COMPLETE' and e['dureeMs'] > 15000)

def etat_final(prise, secondes=90, voulu='COMPLETE'):
    e = {}; fin = time.time() + secondes
    while time.time() < fin and e.get('etat') != voulu:
        try: e = json.load(open(f'{R}/pc/reception/Videos/.temoin/{prise}.json'))
        except (OSError, ValueError): pass
        time.sleep(0.3)
    return e

def pannes(constat):
    """On tue en pleine prise ce dont l'app dépend : l'encodeur vidéo, la caméra, le son, puis l'app elle-même, sans réseau."""
    jl = f'{R}/logcat-pannes.txt'; adb('logcat', '-c', ok=False); f = open(jl, 'w'); lc = subprocess.Popen(['adb', 'logcat', '-v', 'threadtime'], stdout=f, stderr=subprocess.DEVNULL)
    def tuer(nom):
        p = adb('shell', f'pidof {nom}', ok=False).split()
        if p: adb('shell', 'kill -9 ' + ' '.join(p), ok=False)
        return bool(p)
    def filmer():
        base = f'{R}/pc/reception/Temoin'; avant = set(os.listdir(base)); adb('shell', 'am start -n org.temoin/.QuickRecordActivity')
        for _ in range(300):
            n = [x for x in set(os.listdir(base)) - avant if arrivees(x)]
            if n: return n[0]
            time.sleep(0.2)
        raise RuntimeError("la prise n'a pas démarré")
    def manifeste(prise, f='manifest.json'):
        try: return json.load(open(f'{R}/pc/reception/Temoin/{prise}/{f}'))
        except (OSError, ValueError): return {}
    def autre_app():
        """L'app « Appareil photo » d'Android arrive-t-elle à ouvrir la caméra ? Si non, c'est le téléphone virtuel qui n'en a plus."""
        n = 'com.android.camera2'; debut = len(lire(jl)); [adb('shell', f'pm grant {n} android.permission.{x}', ok=False) for x in ('CAMERA', 'RECORD_AUDIO', 'ACCESS_FINE_LOCATION')]
        adb('shell', f'am force-stop {n}; am start -a android.media.action.STILL_IMAGE_CAMERA', ok=False); time.sleep(10); q = adb('shell', f'pidof {n}', ok=False).strip() or 'absente'
        l = [x for x in lire(jl)[debut:].splitlines() if re.search(r'rror configuring streams|Function not implemented|CAMERA_ERROR|onConfigureFailed', x)]; siennes = [x for x in l if f' {q} ' in x]
        adb('shell', f'am force-stop {n}; input keyevent KEYCODE_HOME', ok=False); print(f"      app Appareil photo ({q}) : {len(siennes)} erreurs de caméra", *[x[:200] for x in (siennes or l)[:3]], sep='\n      '); return q != 'absente' and not siennes
    adb('shell', 'input keyevent KEYCODE_WAKEUP; wm dismiss-keyguard', ok=False)
    # App tuée net, sans réseau, et jamais rouverte : Android relance l'envoi par la tâche de secours.
    prise = filmer(); time.sleep(6); adb('shell', 'cmd connectivity airplane-mode enable'); time.sleep(7); tuer('org.temoin'); avant = len(arrivees(prise)); time.sleep(1)
    adb('shell', 'cmd connectivity airplane-mode disable'); retour = time.time(); time.sleep(4); adb('shell', 'cmd jobscheduler run -f org.temoin 1', ok=False)
    e = etat_final(prise); m = manifeste(prise)
    # Tuée entre la fermeture du dernier morceau léger et celle du HD, l'app laisse un morceau de moins en HD : l'ordinateur dit alors « incomplète » et prend la version
    # légère. Ce qui compte : les deux manifestes refermés, et tout ce qu'ils annoncent sur l'ordinateur.
    ml = manifeste(prise, 'version-legere/manifest.json'); base = f'{R}/pc/reception/Temoin/{prise}'
    manquants = [x['file'] for q in (m, ml) for x in q.get('segments', []) if not any(os.path.exists(f"{base}/{d}{x['file']}") for d in ('', 'version-legere/'))]
    constat(f"app tuée net, sans réseau, puis jamais rouverte : la suite part toute seule ({avant} fichiers avant, {len(arrivees(prise))} après, manquants : {manquants or 'aucun'}) et la prise est refermée ({e.get('etat')}, {e.get('dureeMs', 0) / 1000:.0f} s)",
            all(q.get('interrupted') and q.get('finishedAtMs') and len(q['segments']) >= 5 for q in (m, ml)) and not manquants and len(arrivees(prise)) > avant and e.get('dureeMs', 0) >= 10000)
    for g in sorted(glob.glob(f'{R}/pc/reception/Temoin/{prise}/**/*', recursive=True), key=os.path.getmtime):
        if os.path.isfile(g) and os.path.getmtime(g) > retour: print(f'      {os.path.getmtime(g) - retour:5.1f} s après le retour du réseau : {g.split(prise + "/")[1]}')
    if e.get('etat') != 'COMPLETE':
        print('      ', e.get('detail')); print('\n'.join('      ' + l[:220] for l in lire(jl).splitlines() if re.search(r'JobS.*temoin|temoin.*(Job|died|Killing|Start proc)', l))[-3000:])
    # Services d'Android tués en pleine prise.
    ancien = int(adb('shell', 'getprop', 'ro.build.version.sdk')) <= 30; prise = filmer(); t0 = time.time(); faits = []
    for nom, quoi in (('media.swcodec', 'encodeur vidéo'), ('audioserver', 'son'), ('cameraserver', 'caméra')):
        time.sleep(11)
        if tuer(nom): faits.append((quoi, round(time.time() - t0, 1)))
    time.sleep(12); adb('shell', 'am start-foreground-service -n org.temoin/.RecorderService -a org.temoin.service.STOP'); film = time.time() - t0
    e = etat_final(prise, 90, 'COMPLETE'); m = manifeste(prise); segs = m.get('segments', []); vu = sum(x['durationMs'] for x in segs) / 1000
    trous = [round((b['startUs'] - a['startUs']) / 1e6 - a['durationMs'] / 1000, 1) for a, b in zip(segs, segs[1:])]; trous = [x for x in trous if x > 0.5]; voulu = film - 9 # la caméra, tuée 12 s avant la fin, doit être revenue
    if vu <= voulu and ancien and not autre_app():
        voulu = faits[-1][1] - 12; print("      Sur ce téléphone virtuel, plus aucune app ne peut ouvrir la caméra une fois son service tué : la reprise de la caméra n'y est pas vérifiable (elle l'est sur Android 16).")
    constat(f"services d'Android tués en pleine prise ({', '.join(f'{q} à {t:.0f} s' for q, t in faits)}) : la prise continue ({len(segs)} morceaux, {vu:.0f} s filmées sur {film:.0f}, trous {trous} s)", len(faits) == 3 and vu > voulu)
    v = [x['fichier'] for x in e.get('videos', [])]
    constat(f"l'ordinateur en fait une vidéo principale ({e.get('etat')} : {e.get('detail')}) {v}", e.get('etat') in ('COMPLETE', 'PARTIAL') and v and e['dureeMs'] / 1000 > voulu)
    time.sleep(1); lc.terminate(); f.close(); j = lire(jl); constat("aucun plantage de l'app pendant ces pannes", not plante(j))
    for l in re.findall(r' Temoin *: (.*)', j)[:30]: print('      ' + l[:200])

def empreinte(constat):
    """Code d'arrêt et empreinte : le doigt est posé sur le lecteur virtuel quand l'essai le demande."""
    adb('shell', 'locksettings set-pin 1234', ok=False); jl = f'{R}/logcat-empreinte.txt'; adb('logcat', '-c', ok=False)
    f = open(jl, 'w'); lc = subprocess.Popen(['adb', 'logcat', '-v', 'threadtime'], stdout=f, stderr=subprocess.DEVNULL); fini = threading.Event()
    def doigt():
        n = 0
        while not fini.is_set():
            l = re.findall(r'TemoinEssai: DOIGT (\d)', lire(jl))
            for x in l[n:]: adb('emu', 'finger', 'touch', x, ok=False); time.sleep(0.4); adb('emu', 'finger', 'remove', ok=False)
            n = len(l); time.sleep(0.2)
    t = threading.Thread(target=doigt); t.start()
    s = sh('adb', 'shell', 'am instrument -w -r -e empreinte oui -e class org.temoin.FingerprintTest org.temoin.test/androidx.test.runner.AndroidJUnitRunner', timeout=600, ok=False)
    fini.set(); t.join(); time.sleep(1); lc.terminate(); f.close()
    open(f'{R}/essai-empreinte.txt', 'w').write(s); j = lire(jl)
    for l in re.findall(r'TemoinEssai: (OK .*)', j): constat(l[3:], True)
    constat("code d'arrêt protégé par l'empreinte, du début à la fin", re.search(r'^OK \(1 test\)', s, re.M) and 'FIN EMPREINTE' in j)
    if 'FIN EMPREINTE' not in j: print('\n'.join(l for l in s.splitlines() if 'stack=' in l or 'Error' in l)[:1200])
    constat("aucun plantage de l'app pendant cet essai", not plante(j))

def arrivees(prise):
    """Heure d'arrivée de chaque vidéo sur l'ordinateur."""
    return sorted(os.path.getmtime(f) for f in glob.glob(f'{R}/pc/reception/Temoin/{prise}/**/seg_*.mp4', recursive=True))

def installer():
    adb('uninstall', 'org.temoin', ok=False); adb('uninstall', 'org.temoin.test', ok=False)
    for d in ('release', 'androidTest/release'): adb('install', '-r', glob.glob(f'{RACINE}/app/build/outputs/apk/{d}/*.apk')[0], timeout=300)

def telephone_virtuel():
    if adb('shell', 'getprop', 'ro.hardware') not in ('ranchu', 'goldfish'): sys.exit("Ce téléphone n'est pas virtuel : essai refusé, il effacerait les vidéos de l'app.")
    os.makedirs(R + '/ecrans', exist_ok=True); adb('root', ok=False); time.sleep(2); adb('wait-for-device')

def muet(oui): adb('shell', '; '.join(f'iptables -{"I" if oui else "D"} {c} -p tcp --{p} 8443 -j DROP' for c, p in (('OUTPUT', 'dport'), ('INPUT', 'sport'))), ok=False)
def mode_avion(oui): adb('shell', 'cmd', 'connectivity', 'airplane-mode', 'enable' if oui else 'disable')

def filmer_et_controler(constat, bilan, code, duree, coupures, nom='', delai=25, classe='-e class org.temoin.RealPhoneTest'):
    """Une personne relie l'ordinateur, filme, arrête (RealPhoneTest.kt). [coupures] : (nom, début, durée, action(vrai puis faux), fichiers qui passent quand même ?)."""
    adb('logcat', '-c', ok=False); jl = open(f'{R}/logcat{nom}.txt', 'w'); lc = subprocess.Popen(['adb', 'logcat', '-v', 'threadtime'], stdout=jl, stderr=subprocess.DEVNULL)
    essai = {}; bilan['coupures'] = []
    def gestes(): essai['sortie'] = sh('adb', 'shell', f"am instrument -w -r -e code '{code}' -e duree {duree} {classe} org.temoin.test/androidx.test.runner.AndroidJUnitRunner", timeout=900, ok=False)
    fil = threading.Thread(target=gestes); fil.start(); prise = None
    while fil.is_alive() and not prise:
        m = re.search(r'TemoinEssai: DEBUT (\S+) (.*)', lire(jl.name)); prise = m and m.group(1); time.sleep(0.2)
    if prise:
        t0 = time.time(); bilan['prise'], bilan['video_filmee'] = prise, m.group(2).strip()
        def attendre(s): time.sleep(max(0, t0 + s - time.time()))
        for quoi, debut, long, action, passe in coupures:
            attendre(debut); action(True); time.sleep(0 if not passe else 1); avant = len(arrivees(prise)); attendre(debut + long); pendant = len(arrivees(prise)) - avant; action(False)
            bilan['coupures'].append({'nom': quoi, 'duree_s': long, 'arrives_pendant': pendant, 'passe': passe, 'retour': time.time()})
    fil.join(); s = essai.get('sortie', ''); open(f'{R}/essai{nom}.txt', 'w').write(s.replace(code, 'temoin://…')); time.sleep(1); lc.terminate(); jl.close()
    adb('pull', '/sdcard/Android/data/org.temoin/files/.', f'{R}/ecrans', ok=False)
    constat("les gestes d'une personne : relier l'ordinateur, filmer, arrêter, consulter l'historique", re.search(r'^OK \(\d+ tests?\)', s, re.M))
    if not re.search(r'^OK \(\d+ tests?\)', s, re.M): print('\n'.join(l for l in s.splitlines() if 'stack=' in l or 'Error' in l or 'introuvable' in l)[:1500])
    j = lire(jl.name); constat("aucun plantage de l'app", not plante(j))
    for l in re.findall(r'(?:TemoinEssai| Temoin *): (.*)', j): print('      ' + l)
    if not prise: return
    d = f'{R}/pc/reception'; etat = etat_final(prise, 30)
    hd, legers = (sorted(glob.glob(f'{d}/Temoin/{prise}/{x}/seg_*.mp4')) for x in ('morceaux', 'version-legere')); v = f'{d}/Videos/{prise}.mp4'
    constat(f"l'ordinateur en a fait une seule vidéo ({etat.get('etat')} : {etat.get('detail')})", etat.get('etat') == 'COMPLETE' and len(etat['videos']) == 1 and os.path.exists(v))
    if os.path.exists(v):
        im = images(v); attendu = sum(len(images(f)) for f in hd); flux = json.loads(sonde(v, '-show_entries', 'stream=codec_name,codec_type,width,height,duration'))['streams']
        son = next((x for x in flux if x['codec_type'] == 'audio'), None); vid = next(x for x in flux if x['codec_type'] == 'video'); trous = [round(b - a, 2) for a, b in zip(im, im[1:]) if b - a > 1]
        bilan.update(images=len(im), duree_s=round(im[-1] - im[0], 1), definition=f"{vid['width']}x{vid['height']} {vid['codec_name']}", son_s=son and round(float(son['duration']), 1), morceaux=len(hd), legers=len(legers), trous_s=trous)
        constat(f"toutes les images des {len(hd)} morceaux y sont ({len(im)} sur {attendu})", len(im) == attendu > 0)
        constat(f"elle dure autant que la prise ({bilan['duree_s']} s pour {duree} s demandées), sans trou d'image de plus d'une seconde {trous or ''}", bilan['duree_s'] >= duree - 1 and not trous)
        constat(f"le son y est et couvre toute l'image ({bilan['son_s']} s ; l'émulateur rend ses images en retard)", son and -0.5 < float(son['duration']) - float(vid['duration']) < 2)
        q = subprocess.run(['ffprobe', '-v', 'error', '-count_frames', '-show_entries', 'stream=nb_read_frames', '-of', 'csv=p=0', v], capture_output=True, text=True); constat(f"elle se lit du début à la fin sans erreur (images et sons décodés : {' / '.join(q.stdout.split())}) {q.stderr[:200]}", not q.stderr.strip())
    a = arrivees(prise)
    for c in bilan['coupures']:
        r = c.pop('retour'); apres = [x for x in a if x >= r]
        if c.pop('passe'): constat(f"{c['nom']} pendant {c['duree_s']} s : l'envoi continue ({c['arrives_pendant']} fichiers arrivés pendant)", c['arrives_pendant'] >= 2); continue
        c['reprise_s'] = round(apres[0] - r, 1) if apres else None
        constat(f"{c['nom']} de {c['duree_s']} s : l'envoi reprend {c['reprise_s']} s après le retour ({c['arrives_pendant']} fichier arrivé pendant)", apres and c['reprise_s'] < delai)

COUPURES = (('coupure muette', 10, 10, muet, False), ('mode avion', 34, 6, mode_avion, False))

def main():
    telephone_virtuel(); pc, code = logiciel(); bilan = {'android': adb('shell', 'getprop', 'ro.build.version.release')}; constats = []
    def constat(quoi, ok): constats.append((bool(ok), quoi)); print(('OK    ' if ok else 'ÉCHEC ') + quoi, flush=True)
    try:
        installer(); filmer_et_controler(constat, bilan, code, DUREE, COUPURES, classe='') # et les autres essais sur téléphone (SegmentMuxerDeviceTest…)
        for etape in (empreinte, ecran_verrouille, lambda c: adb('shell', 'locksettings clear --old 1234', ok=False), pannes):
            try: etape(constat)
            except Exception as x: constat(f"étape interrompue : {type(x).__name__} {str(x)[:300]}", False)
        adb('pull', '/sdcard/Android/data/org.temoin/files/.', f'{R}/ecrans', ok=False)
    finally:
        pc.terminate(); bilan['constats'] = [{'ok': o, 'quoi': q} for o, q in constats]; bilan['ok'] = bool(constats) and all(o for o, _ in constats)
        json.dump(bilan, open(f'{R}/bilan.json', 'w'), ensure_ascii=False, indent=1)
        f = f'{R}/ordinateur.log'; t = lire(f).replace(code, 'temoin://…'); open(f, 'w').write(t)
    print(json.dumps({k: v for k, v in bilan.items() if k != 'constats'}, ensure_ascii=False)); sys.exit(0 if bilan['ok'] else 1)

if __name__ == '__main__': main()
