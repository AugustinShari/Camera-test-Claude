#!/usr/bin/env python3
"""Étapes 2 à 4 sur un téléphone Android virtuel, relié au vrai logiciel d'ordinateur : relier, filmer avec le réseau coupé deux fois,
application tuée en pleine prise, avis de l'ordinateur, filmer sans Wi-Fi, puis téléphone éteint d'un coup. Ce qui est arrivé sur l'ordinateur est comparé à ce qui a été filmé.

usage : envoi.py [DOSSIER DES RÉSULTATS]     après : android-emulateur.sh NIVEAU_API, et
        ./gradlew :temoin:app:assembleRelease :temoin:app:assembleReleaseAndroidTest :desktop:classes
Refuse un téléphone réel : l'essai commence par désinstaller l'application, donc par effacer ses vidéos.
"""
import glob, json, os, re, shutil, subprocess, sys, threading, time
from urllib.parse import unquote

RACINE = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', '..'))
R = os.path.abspath(sys.argv[1] if len(sys.argv) > 1 else 'resultats-android')
LONG = os.environ.get('LONG') == 'oui' # avant de proposer une étape : trois minutes écran éteint, une minute avant l'extinction
ETEINT, AVANT_COUPURE, RUE = (165, 60, 60) if LONG else (8, 25, 8)
PETITE = 'Copie légère, puis haute qualité en Wi-Fi;Petite (360p)' # un téléphone virtuel n'a pas de carte graphique : la HD le ralentirait partout
# La version définitive (TEMOIN_APP=org.temoin, compilée avec -Pdefinitif) garde les noms internes de la version d'essai.
APP, CODE = os.environ.get('TEMOIN_APP') or 'org.temoin.essai', 'org.temoin.essai'
ICI, PC = '/data/local/tmp/essai', f'{R}/pc'
rates = []


def sh(*c, timeout=180, ok=True):
    q = subprocess.run(c, capture_output=True, text=True, timeout=timeout, errors='replace')
    if ok and q.returncode: raise RuntimeError(f"{' '.join(c)[:120]} : {(q.stdout + q.stderr)[-600:]}")
    return q.stdout.strip()


def adb(*c, **k): return sh('adb', *c, **k)


def lire(f):
    try: return open(f, encoding='utf-8', errors='replace').read()
    except OSError: return ''


def constat(texte, bon):
    print(('OK    ' if bon else 'RATÉ  ') + texte, flush=True)
    if not bon: rates.append(texte)
    return bon


def logiciel():
    """Démarre le logiciel d'ordinateur, sans fenêtre, et renvoie son code de liaison."""
    cp = [l for l in sh(f'{RACINE}/gradlew', '-p', RACINE, '-q', ':desktop:cheminBanc', timeout=600).splitlines() if ':/' in l][-1]
    log = open(f'{R}/ordinateur.log', 'w')
    q = subprocess.Popen(['java', '-Xmx500m', '-cp', cp, 'org.temoin.desktop.MainKt', '--sans-fenetre', '--reglages', f'{PC}/reglages',
                          '--dossier', f'{PC}/reception', '--code', '--attente', '20'], stdout=log, stderr=subprocess.STDOUT)
    for _ in range(300):
        m = re.search(r'^temoin://\S+', lire(log.name), re.M)
        if m: return q, m.group(0)
        time.sleep(0.1)
    raise RuntimeError('logiciel non démarré : ' + lire(log.name)[-600:])


def couper(oui):
    """Coupure muette : le téléphone garde son réseau, mais plus rien n'arrive de l'ordinateur ni n'y va."""
    adb('shell', '; '.join(f'iptables -{"I" if oui else "D"} {c} -p tcp --{p} 8443 -j DROP' for c, p in (('OUTPUT', 'dport'), ('INPUT', 'sport'))))


def avion(oui):
    """Cette commande reste parfois bloquée : redemandée jusqu'à ce que le téléphone dise l'avoir faite."""
    for _ in range(4):
        try: sh('adb', 'shell', 'cmd', 'connectivity', 'airplane-mode', 'enable' if oui else 'disable', timeout=10, ok=False)
        except subprocess.TimeoutExpired: print('      mode avion : commande bloquée, nouvel essai', flush=True)
        if adb('shell', 'settings', 'get', 'global', 'airplane_mode_on', ok=False) == ('1' if oui else '0'): return


def wifi(oui):
    """Sans lui, le téléphone virtuel passe par ses données mobiles, qu'Android compte."""
    adb('shell', 'svc', 'wifi', 'enable' if oui else 'disable')
    for _ in range(40):
        actif = 'WIFI' in adb('shell', "dumpsys connectivity | grep -m1 -A0 'Active default network' ; dumpsys connectivity | grep -E 'NetworkAgentInfo.*(WIFI|CELLULAR|MOBILE)' | head -4", ok=False).upper().replace('WIFI AWARE', '')
        if actif == oui: break
        time.sleep(0.5)


GESTES = {'COUPER': lambda: couper(True), 'RETABLIR': lambda: couper(False), 'AVION': lambda: avion(True), 'RETOUR': lambda: avion(False), 'WIFI': lambda: wifi(True)}


def essai(methode, gestes={}, classe='StageTwoTest', **args):
    """Lance un essai ; fait les gestes qu'il demande au moment où il les demande."""
    depart = adb('shell', "date '+%m-%d %H:%M:%S.000'")
    fini = []; lecture = []
    def suivre():
        faits = 0 # la lecture du journal s'arrête parfois toute seule : reprise du début, sans refaire les gestes déjà faits
        while not fini:
            lecture[:] = [subprocess.Popen(['adb', 'logcat', '-v', 'raw', '-T', depart, '-s', 'TemoinEssai:I'], stdout=subprocess.PIPE, text=True, errors='replace')]; vus = 0
            for l in lecture[0].stdout:
                g = {**GESTES, **gestes}.get(l.strip()); vus += bool(g)
                if g and vus > faits: faits = vus; print('      geste : ' + l.strip(), flush=True); threading.Thread(target=g, daemon=True).start()
            if not fini: print('      lecture du journal interrompue, reprise', flush=True); time.sleep(1)
    fil = threading.Thread(target=suivre, daemon=True); fil.start()
    plus = ' '.join(f"-e {k} '{v}'" for k, v in args.items())
    s = adb('shell', f'am instrument -w -r {plus} -e class {CODE}.{classe}#{methode} {APP}.test/androidx.test.runner.AndroidJUnitRunner', timeout=500, ok=False)
    time.sleep(0.5); fini.append(1); lecture[0].terminate()
    bon = bool(re.search(r'^OK \(\d+ tests?\)', s, re.M))
    if not bon: print('\n'.join(l for l in s.splitlines() if re.search(r'stack=|Error|Exception|at org\.temoin|crash', l))[:2500])
    return bon


def etat(prise, voulu, secondes=60):
    """Ce que le logiciel d'ordinateur dit de cette prise, une fois l'état [voulu] atteint."""
    e = {}; fin = time.time() + secondes
    while time.time() < fin and e.get('etat') != voulu:
        try: e = json.load(open(f'{PC}/reception/Videos/.temoin/{prise}.json'))
        except (OSError, ValueError): pass
        time.sleep(0.3)
    return e


def flux(f):
    j = json.loads(sh('ffprobe', '-v', 'error', '-count_packets', '-show_entries', 'stream=codec_type,nb_read_packets,duration', '-of', 'json', f))
    return {s['codec_type']: (int(s['nb_read_packets']), float(s['duration'])) for s in j['streams']}


def lisible(f):
    """Décode toutes les images et tous les sons. (« ffmpeg -f null » se plaint aussi d'images irrégulières, qui n'ont rien d'une erreur.)"""
    e = subprocess.run(['ffprobe', '-v', 'error', '-count_frames', '-show_entries', 'stream=nb_read_frames', '-of', 'csv=p=0', f], capture_output=True, text=True).stderr.strip()
    if e: print('      ' + e[:400])
    return not e


def prises(): return sorted(p for p in os.listdir(f'{PC}/reception/Temoin') if re.match(r'\d{4}-', p)) if os.path.isdir(f'{PC}/reception/Temoin') else []


def arrivee(nom, prise, minimum, coupee=False):
    """Une prise terminée : une seule vidéo entière sur l'ordinateur, la même que celle du téléphone."""
    e = etat(prise, 'COMPLETE', 20 if coupee else 60); v = f'{PC}/reception/Videos/{prise}.mp4'
    if coupee and e.get('etat') == 'PARTIAL': # la copie légère avait un morceau d'avance quand tout s'est arrêté
        return constat(f"{nom} : la haute qualité reste la vidéo principale ({largeur(prise)} points, {flux(v)['video'][1]:.1f} s), la suite est à côté ({len(e['videos'])} vidéos)", largeur(prise) > 640 and len(e['videos']) == 2 and flux(v)['video'][1] >= minimum and lisible(v))
    if not constat(f"{nom} : l'ordinateur en a fait une seule vidéo complète ({e.get('etat')} : {e.get('detail')})", e.get('etat') == 'COMPLETE' and len(e['videos']) == 1): return
    a = flux(v); constat(f'{nom} : elle dure {a["video"][1]:.1f} s (au moins {minimum} attendues) et se lit sans erreur', a['video'][1] >= minimum and lisible(v))
    adb('pull', f'/data/data/{APP}/files', f'{R}/', ok=False)
    ici = f'{R}/files/prises/{prise}'; b = flux(f'{ici}/{prise}.mp4')
    constat(f'{nom} : mêmes images et mêmes sons sur le téléphone {b} et sur l\'ordinateur {a}', {k: x[0] for k, x in a.items()} == {k: x[0] for k, x in b.items()})
    constat(f'{nom} : une fois à l\'abri, le téléphone ne garde que la vidéo', not glob.glob(f'{ici}/morceaux/*'))
    autres = [f for f in glob.glob(f'{PC}/reception/Temoin/{prise}/**/*', recursive=True) if 'autre-version' in f]
    constat(f"{nom} : rien n'a été mis à part par l'ordinateur {autres}", not autres)


def avis_affiche(): return 'plus sur votre ordinateur' in adb('shell', 'dumpsys notification --noredact', ok=False)
def demarrages(n):
    """Qui a ouvert Témoin ? Android l'écrit à chaque démarrage : une fenêtre, un avis, un réveil, ou un service relancé."""
    for l in re.findall(rf'.*(?:Start proc \d+:{re.escape(APP)}/|Scheduling restart of.*{re.escape(APP)}|Killing \d+:{re.escape(APP)}/).*', lire(f'{R}/logcat.txt'))[-n:]: print('      ' + l[:260], flush=True)


def bouton_tenu(): return 'ConnectionRecord' in adb('shell', f'dumpsys activity services {APP}/{CODE}.quick.QuickTile', ok=False)


def reveils(): return re.findall(r'JOB #\S+ .*CatchUpJob', adb('shell', 'dumpsys jobscheduler', ok=False))


def prevenir(effacer):
    """Témoin fermé, sans rien qui tourne : l'avis passe par le vrai service de Google, puis la notification s'affiche."""
    adb('shell', f'am start -n {APP}/{CODE}.MainActivity'); fin = time.time() + 60
    while time.time() < fin and '"url"' not in lire(f'{PC}/reglages/avis.json'): time.sleep(0.5)
    if not constat("le téléphone a dit à l'ordinateur où le prévenir", '"url"' in lire(f'{PC}/reglages/avis.json')): return effacer()
    adb('shell', 'input keyevent HOME'); time.sleep(4); debut = time.time()
    # Bouton rapide posé par l'essai du premier lancement : le volet d'Android tient Témoin un moment, et le rouvre s'il est tué entre-temps.
    while time.time() < debut + 90 and bouton_tenu(): time.sleep(1)
    if not constat(f"batterie : le volet d'Android ne tient plus Témoin ouvert pour son bouton rapide, {time.time() - debut:.0f} s après", not bouton_tenu()):
        print('\n'.join('      ' + l.strip()[:200] for l in adb('shell', f'dumpsys activity services {APP}/{CODE}.quick.QuickTile', ok=False).splitlines()[:40]))
    adb('shell', f'am kill {APP}'); time.sleep(3)
    ouvert, prevus, avis = adb('shell', 'pidof', APP, ok=False), reveils(), avis_affiche()
    if not constat(f'Témoin est fermé, aucun réveil prévu, aucune notification {[bool(ouvert), prevus, avis]}', not ouvert and not prevus and not avis): demarrages(6)
    efface = time.time(); effacer(); parti = lambda: 'Téléphone prévenu' in lire(f'{R}/ordinateur.log')
    while time.time() < efface + 60 and not parti(): time.sleep(0.1)
    envoi = time.time()
    while time.time() < envoi + 90 and not avis_affiche(): time.sleep(0.1)
    # Supprimée à la main, elle est remarquée en 20 s au plus ; par le bouton du logiciel, tout de suite.
    constat(f"vidéo supprimée de l'ordinateur, Témoin fermé : prévenu {envoi - efface:.0f} s après, et notification affichée {time.time() - envoi:.1f} s plus tard", parti() and avis_affiche())
    constat('batterie : cet avis ne laisse aucun réveil derrière lui', not reveils())


def renvoyer(ferme):
    """La dernière vidéo disparaît de l'ordinateur, morceaux compris, comme par le bouton « Supprimer » du logiciel."""
    import shutil
    prise = prises()[-1]; v = f'{PC}/reception/Videos/{prise}.mp4'; avant = flux(v); avis = []
    def effacer(): shutil.rmtree(f'{PC}/reception/Temoin/{prise}'); os.remove(v); os.remove(f'{PC}/reception/Videos/.temoin/{prise}.json')
    if ferme: prevenir(effacer)
    else: effacer() # Témoin arrêté de force par l'essai précédent : aucun avis ne peut lui parvenir, l'ouverture doit suffire
    def averti():
        fin = time.time() + 9
        while time.time() < fin and not avis_affiche(): time.sleep(0.3)
        avis.append(avis_affiche())
    bon = essai('sendAgainWhatTheComputerLost', {'AVERTI': averti, 'VU': lambda: avis.append(avis_affiche())}, nom='renvoyer')
    constat("vidéo disparue de l'ordinateur : le téléphone le sait à l'ouverture et la renvoie", bon)
    constat(f'vidéo disparue : une notification le dit, et « Mes vidéos » l\'efface {avis}', avis == [True, False])
    e = etat(prise, 'COMPLETE'); constat(f"vidéo renvoyée : de nouveau complète sur l'ordinateur ({e.get('etat')}), identique", e.get('etat') == 'COMPLETE' and flux(v) == avant)


def supprimer():
    """Deux vidéos à l'abri sont supprimées du téléphone : d'abord refusé, puis avec le code. L'ordinateur garde les siennes."""
    videos = lambda: sorted(glob.glob(f'{PC}/reception/Videos/*.mp4')); avant = videos()
    adb('shell', 'locksettings set-pin 1234')
    try: constat('supprimer : rien sans le code du téléphone, puis une vidéo, puis toutes', essai('deleteOnlyWithTheCode', nom='supprimer'))
    finally: adb('shell', 'locksettings clear --old 1234', ok=False)
    constat(f"supprimer : les {len(avant)} vidéos de l'ordinateur sont intactes", len(avant) >= 2 and videos() == avant)


def rallume():
    """Attend la fin d'un redémarrage, et déverrouille. Témoin n'est pas rouvert."""
    time.sleep(15); adb('wait-for-device', timeout=180)
    for _ in range(90):
        if adb('shell', 'getprop', 'sys.boot_completed', ok=False) == '1': break
        time.sleep(2)
    adb('root', ok=False); time.sleep(4); adb('wait-for-device'); time.sleep(10)
    adb('shell', 'input keyevent 82; wm dismiss-keyguard', ok=False)


def arrives(prise): return [len(glob.glob(f'{PC}/reception/Temoin/{prise}/{d}/seg_*.mp4')) for d in ('version-legere', 'morceaux')]
def largeur(prise): return int(sh('ffprobe', '-v', 'error', '-select_streams', 'v', '-show_entries', 'stream=width', '-of', 'csv=p=0', f'{PC}/reception/Videos/{prise}.mp4').strip(',') or 0)


def pas_montres(prise):
    """Morceaux de haute qualité arrivés sans Wi-Fi, et ce que la copie légère montre du même passage : ils ne doivent partir que si elle ne le montre pas."""
    lit = lambda f: [(s['file'].split('/')[-1], s['startUs'] / 1e6, s['startUs'] / 1e6 + s['durationMs'] / 1e3) for s in json.load(open(f))['segments']]
    d = f'{PC}/reception/Temoin/{prise}'; leger = lit(f'{d}/version-legere/manifest.json'); a_tort = []
    for nom, a, b in lit(f'{d}/manifest.json'):
        if not os.path.exists(f'{d}/morceaux/{nom}'): continue
        vu = sum(max(0, min(b, y) - max(a, x)) for _, x, y in leger)
        print(f'      {nom}, de {a:.2f} à {b:.2f} s : la copie légère en montre {vu:.2f} s ; sa fin : {leger[-1]}', flush=True)
        if vu > 0 and vu >= b - a - 0.5: a_tort.append(nom)
    return a_tort


def legere(nom, vu):
    """Une prise faite sans Wi-Fi : visible sur l'ordinateur pendant qu'on filme, puis complète en petite image, sans rien de la haute qualité."""
    prise = prises()[-1]; e = etat(prise, 'LIGHT'); a = arrives(prise)
    # L'encodeur virtuel saute parfois des secondes de la copie légère : la haute qualité de ces seuls passages part quand même (ECHANGE.md, partie des
    # réseaux comptés), et l'ordinateur dit « incomplète » tant que le reste attend le Wi-Fi (29/12/2026). Un morceau que la copie montrait reste un raté.
    comble = 0 < a[1] <= 2 and not pas_montres(prise)
    constat(f"{nom} : pendant la prise, {vu.get('pendant')} morceaux légers déjà sur l'ordinateur, et rien de la haute qualité, sauf ce qu'ils ne montrent pas", vu.get('pendant', [0])[0] >= 3 and (vu['pendant'][1] == 0 or comble))
    # Piège du 27/12/2026 : le S25 Ultra accepte trois images à la fois, puis n'en donne aucune. Rien n'était filmé.
    constat(f"{nom} : jamais plus de deux images demandées à la caméra ({vu.get('images')})", vu.get('images') in (1, 2))
    if constat(f"{nom} : vidéo complète en copie légère sur l'ordinateur ({e.get('etat')} : {e.get('detail')})", e.get('etat') == 'LIGHT' or comble and e.get('etat') == 'PARTIAL' and 'La vidéo est en version légère' in e.get('detail', '')):
        constat(f'{nom} : petite image ({largeur(prise)} points), haute qualité pas encore partie, sauf ce qu\'elle ne montre pas {a}', largeur(prise) <= 640 and a[1] <= 2 and not pas_montres(prise) and lisible(f'{PC}/reception/Videos/{prise}.mp4'))
    return prise


def images_demandees():
    """Combien d'images différentes l'application demande à la caméra en ce moment, d'après Android."""
    d = adb('shell', 'dumpsys media.camera', ok=False); n = len(re.findall(r'^\s*Stream\[\d+\]: Output', d, re.M))
    if not n: print('\n'.join('      ' + l.strip()[:160] for l in d.splitlines() if re.search('stream', l, re.I))[:3000], flush=True)
    return n


def meme_image(prise):
    """La copie légère montre la même chose que la haute qualité au même instant : ni retournée, ni noire, ni décalée. Écart moyen, de 0 à 255."""
    d = f'{PC}/reception/Temoin/{prise}'; m = json.load(open(f'{d}/version-legere/manifest.json'))['segments'][2]
    def image(f, t): return subprocess.run(['ffmpeg', '-v', 'error', '-ss', f'{t:.3f}', '-i', f, '-frames:v', '1', '-vf', 'scale=96:96,format=gray', '-f', 'rawvideo', '-'], capture_output=True).stdout
    petite = image(f"{d}/version-legere/{m['file'].split('/')[-1]}", 0.5); grande = image(f'{PC}/reception/Videos/{prise}.mp4', m['startUs'] / 1e6 + 0.5)
    if len(petite) != 9216 or len(grande) != 9216: return None
    ecart = lambda x: sum(abs(a - b) for a, b in zip(petite, x)) / 9216
    lignes = [grande[i:i + 96] for i in range(0, 9216, 96)]
    return [round(ecart(x), 1) for x in (grande, b''.join(reversed(lignes)), b''.join(l[::-1] for l in lignes))] + [max(petite) - min(petite)]


def rue():
    """Étape 4 : sans Wi-Fi, la copie légère arrive pendant la prise ; la haute qualité, au retour du Wi-Fi."""
    vu = {}; pendant = lambda: vu.update(pendant=arrives(prises()[-1]), images=images_demandees())
    def une(duree):
        wifi(False); vu.clear()
        return essai('lightCopyThenWifiComesBack', {'PENDANT LA PRISE': pendant, 'COPIE LEGERE': lambda: vu.update(prise=legere('dans la rue', vu))}, nom='rue', duree=duree)
    # Le retour du Wi-Fi tombe à un instant différent à chaque fois : une seule réussite ne prouve pas grand-chose (défaut trouvé au sixième passage).
    for i in range(5 if LONG else 1):
        if i and not constat(f'retour en Wi-Fi n° {i + 1} : la haute qualité arrive', une(8) and 'prise' in vu and etat(vu['prise'], 'COMPLETE').get('etat') == 'COMPLETE'): return wifi(True)
    bon = une(RUE)
    if not constat("dans la rue : l'écran dit « copie légère », attend le Wi-Fi, puis dit « à l'abri »", bon and 'prise' in vu): return wifi(True)
    arrivee('retour en Wi-Fi', vu['prise'], 10); constat(f"retour en Wi-Fi : l'ordinateur a remplacé la copie légère par la haute qualité ({largeur(vu['prise'])} points)", largeur(vu['prise']) > 640)
    e = meme_image(vu['prise']); constat(f'dans la rue : la copie légère montre la même image que la haute qualité (écarts : tel quel, tête en bas, en miroir ; contraste) {e}', e and e[0] < 15 and e[0] < min(e[1:3]) and e[3] > 40)
    wifi(False); vu = {}
    essai('lightCopyThenRestart', {'PENDANT LA PRISE': pendant, 'REDEMARRER': lambda: (vu.update(fin=1), time.sleep(3), adb('reboot', ok=False))}, nom='rue2', duree=RUE)
    if not constat('dans la rue, puis téléphone redémarré : copie légère annoncée', 'fin' in vu): return wifi(True)
    prise = legere('redémarré sans Wi-Fi', vu); rallume(); time.sleep(20)
    r = adb('shell', f'dumpsys jobscheduler {APP}', ok=False)
    constat(f"redémarré sans Wi-Fi : rien de plus n'est parti {arrives(prise)}, le réveil attend le Wi-Fi", not pas_montres(prise) and re.search(r'etwork( type)?:.*WIFI', r))
    if not re.search(r'etwork( type)?:.*WIFI', r): print('\n'.join('      ' + l.strip()[:200] for l in r.splitlines() if 'etwork' in l or 'JOB #' in l)[:3000])
    wifi(True); retour = time.time(); e = etat(prise, 'COMPLETE', 240)
    if constat(f"Wi-Fi revenu, Témoin jamais rouvert : la haute qualité arrive, {time.time() - retour:.0f} s après ({e.get('etat')})", e.get('etat') == 'COMPLETE'): arrivee('Wi-Fi revenu', prise, 10)


def choix():
    """Décision D17 : dehors, tout arrive sans Wi-Fi. D'abord la copie légère en HD puis la haute qualité, ensuite la haute qualité seule."""
    deux = 'Copie légère, puis haute qualité sans attendre le Wi-Fi;'
    for nom, options, leger in (('les deux', deux + 'Petite (360p)', 640), ('les deux, HD', deux + 'HD (720p)', 1280), ('haute', 'Haute qualité seulement', 0)):
        wifi(False); vu = {}
        def pendant():
            vu.update(pendant=arrives(prises()[-1]), images=images_demandees())
            if leger and vu['pendant'][1]: vu['tort'] = pas_montres(prises()[-1])
        bon = essai('everythingArrivesOutside', {'PENDANT LA PRISE': pendant}, nom=nom.replace(', ', '-').replace(' ', '-'), choix=options)
        if not constat(f"dehors, choix « {nom} » : l'écran dit « à l'abri » sans jamais retrouver de Wi-Fi", bon): continue
        prise = prises()[-1]; p = vu.get('pendant', [0, 0]); d = f'{PC}/reception/Temoin/{prise}/version-legere'
        if leger:
            # Sans carte graphique, la HD saute des images : ce qu'elle ne montre pas part alors en haute qualité, exprès.
            constat(f'dehors, « {nom} » : pendant la prise, {p} morceaux arrivés, haute qualité seulement pour ce que la copie légère ne montre pas {vu.get("tort", [])}', p[0] >= 1 and (p[1] == 0 or leger > 640 and vu.get('tort') == []))
            f = sorted(glob.glob(f'{d}/seg_*.mp4'))[0]; l = int(sh('ffprobe', '-v', 'error', '-select_streams', 'v', '-show_entries', 'stream=width', '-of', 'csv=p=0', f).strip(','))
            constat(f'dehors, « {nom} » : copie légère de {l} points', l == leger)
            fins = [(m.get('finishedAtMs', 0) > 0, (m['segments'][-1]['startUs'] / 1e6 + m['segments'][-1]['durationMs'] / 1e3)) for m in (json.load(open(f'{x}/manifest.json')) for x in (d, os.path.dirname(d)))]
            entiere = fins[0][0] and abs(fins[0][1] - fins[1][1]) < 0.6
            # En HD, le téléphone virtuel, sans carte graphique, a le droit de ne pas suivre : seul le vrai le dira.
            if leger == 640: constat(f'dehors, « {nom} » : copie légère entière, jusqu\'à la fin {fins}', entiere)
            else: print(f'      copie légère en HD {"entière" if entiere else "incomplète"} sur ce téléphone virtuel {fins}', flush=True)
        else: constat(f'dehors, « {nom} » : pendant la prise, {p} morceaux arrivés, haute qualité seulement', p[0] == 0 and p[1] >= 2 and not os.path.exists(d))
        constat(f"dehors, « {nom} » : jamais plus de deux images demandées à la caméra ({vu.get('images')})", vu.get('images') in (1, 2))
        arrivee(f'dehors, « {nom} »', prise, 10)
    wifi(True); constat('retour au choix du début', essai('choose', nom='choix', choix=PETITE))


def redemarre():
    """Étape 3 : prise finie sans réseau, téléphone redémarré, réseau revenu. Témoin n'est jamais rouvert."""
    vu = []
    essai('offlineUntilRestart', {'REDEMARRER': lambda: (vu.append(1), time.sleep(3), adb('reboot', ok=False))}, nom='redemarre')
    if not constat("filmer, perdre le réseau, arrêter : l'écran dit que la vidéo est gardée", vu): return
    prise = prises()[-1]; avant = len(glob.glob(f'{PC}/reception/Temoin/{prise}/morceaux/*.mp4'))
    rallume(); avion(False); retour = time.time()
    e = etat(prise, 'COMPLETE', 240)
    print('\n'.join('      ' + l for l in adb('shell', f'dumpsys jobscheduler {APP}', ok=False).splitlines() if re.search(r'CatchUp|Required|Unsatisfied|Ready|bucket', l))[:2500])
    constat(f"téléphone redémarré : la suite part toute seule, {time.time() - retour:.0f} s après le retour du réseau ({avant} morceaux avant, {e.get('etat')})", e.get('etat') == 'COMPLETE')
    if e.get('etat') != 'COMPLETE': return
    arrivee('téléphone redémarré', prise, 10); time.sleep(3)
    travaux = reveils()
    constat(f"batterie : plus rien à envoyer, Android n'a plus aucun réveil prévu pour Témoin {travaux}", not travaux)


def eteint():
    """Téléphone éteint d'un coup en pleine prise : ce que la personne essaiera en vrai."""
    vu = {}
    fil = threading.Thread(target=lambda: essai('filmUntilPowerIsCut', {'DIX SECONDES': lambda: vu.update(t=time.time())}, nom='coupe'), daemon=True); fil.start()
    fin = time.time() + 90
    while 't' not in vu and time.time() < fin: time.sleep(0.1)
    if 't' not in vu: return constat('téléphone éteint : la prise a démarré', False)
    time.sleep(AVANT_COUPURE)
    adb('pull', f'/data/data/{APP}/files/diagnostics', f'{R}/files/', ok=False)
    subprocess.run(['pkill', '-9', '-f', 'qemu-system']); filme = time.time() - vu['t'] + 10
    prise = prises()[-1]; e = etat(prise, 'PARTIAL', 60); v = f'{PC}/reception/Videos/{prise}.mp4'
    if not constat(f"téléphone éteint après {filme:.0f} s : l'ordinateur a fait une vidéo de ce qui est arrivé ({e.get('etat')} : {e.get('detail')})", os.path.exists(v)): return
    d = flux(v)['video'][1]
    constat(f'téléphone éteint : la vidéo reçue dure {d:.1f} s, il manque {filme - d:.1f} s (moins de 10 exigées)', filme - d < 10)
    constat('téléphone éteint : la vidéo reçue se lit du début à la fin sans erreur', lisible(v))
    constat(f'téléphone éteint en Wi-Fi : la vidéo principale est en haute qualité ({largeur(prise)} points)', largeur(prise) > 640)


def recuperer():
    if adb('get-state', ok=False, timeout=20) != 'device': return
    adb('pull', f'/data/data/{APP}/files', f'{R}/', ok=False); adb('pull', ICI, f'{R}/', ok=False)


def premier(code):
    """Étape 7 : un proche, téléphone et ordinateur neufs. Puis tout est effacé des deux côtés, pour la suite."""
    if constat("premier lancement : relier, vidéo d'essai de 5 secondes bien arrivée, bouton ajouté, relire", essai('withTheComputer', classe='StageSevenTest', nom='premier', code=code)):
        prise = prises()[-1]; arrivee("vidéo d'essai", prise, 4)
        shutil.rmtree(f'{PC}/reception/Temoin/{prise}'); os.remove(f'{PC}/reception/Videos/{prise}.mp4'); os.remove(f'{PC}/reception/Videos/.temoin/{prise}.json')
    recuperer(); adb('shell', f'pm clear {APP}')


def derouler(code):
    premier(code)
    if not constat("relier l'ordinateur, puis vérifier", essai('link', nom='relier', code=code)): return
    constat('choisir la petite copie légère', essai('choose', nom='choix', choix=PETITE))
    if constat('filmer écran éteint, ordinateur muet, puis sans réseau : la phrase dit vrai à chaque fois', essai('filmThroughCuts', nom='coupures', eteint=ETEINT)):
        arrivee('avec coupures', prises()[-1], 25)
    essai('killedWhileFilming', nom='tuee'); tuee = prises()[-1]
    adb('shell', f'am force-stop {APP}; sleep 1; am start -n {APP}/{CODE}.MainActivity')
    arrivee('application tuée puis rouverte', tuee, 6, coupee=True)
    renvoyer(True); renvoyer(False); supprimees = prises(); supprimer(); redemarre(); rue(); choix()
    dits = [p for p in supprimees if os.path.exists(f'{PC}/reception/Temoin/{p}/retiree-du-telephone.txt')]
    constat(f"l'ordinateur sait que le téléphone n'a plus les {len(supprimees)} vidéos supprimées ({len(dits)} annoncées)", dits == supprimees)
    recuperer(); eteint()


def main():
    if adb('shell', 'getprop', 'ro.hardware') not in ('ranchu', 'goldfish'): sys.exit("Ce téléphone n'est pas virtuel : essai refusé, il effacerait les vidéos.")
    os.makedirs(f'{R}/ecrans', exist_ok=True); os.makedirs(f'{R}/files', exist_ok=True)
    pc, code = logiciel()
    adb('root', ok=False); time.sleep(3); adb('wait-for-device')
    for p in (APP, f'{APP}.test'): adb('uninstall', p, ok=False)
    for d in ('release', 'androidTest/release'): adb('install', '-r', glob.glob(f'{RACINE}/temoin/app/build/outputs/apk/{d}/*.apk')[0], timeout=300)
    adb('shell', f'rm -rf {ICI}; mkdir -p {ICI}; chmod 777 {ICI}; logcat -G 8M; logcat -c')
    adb('shell', 'settings put global hide_error_dialogs 1') # l'accueil d'un téléphone virtuel lent se met devant Témoin ; un plantage de Témoin se voit dans le journal
    jl = open(f'{R}/logcat.txt', 'w'); lc = subprocess.Popen(['adb', 'logcat', '-v', 'threadtime'], stdout=jl, stderr=subprocess.DEVNULL)
    try: derouler(code)
    except Exception as x: constat(f'essai interrompu : {type(x).__name__} {str(x)[:400]}', False)
    finally:
        recuperer(); lc.terminate(); jl.close(); pc.terminate()
        for f in glob.glob(f'{R}/essai/*.png'): os.replace(f, f'{R}/ecrans/{os.path.basename(f)}')
        pc_dit = lire(f'{R}/ordinateur.log').replace(code, 'temoin://…'); open(f'{R}/ordinateur.log', 'w').write(pc_dit)
    plante = re.search(r'Process: org\.temoin\.essai,|ANR in org\.temoin\.essai|>>> org\.temoin\.essai <<<', lire(f'{R}/logcat.txt'))
    constat("aucun plantage de l'application", not plante)
    if plante: print('\n'.join(l[:240] for l in lire(f'{R}/logcat.txt').splitlines() if re.search(r' F DEBUG | E AndroidRuntime', l))[:9000])
    diag = {f: lire(f) for f in sorted(glob.glob(f'{R}/files/diagnostics/*'))}
    champs = [(k, unquote(v)) for k, v in re.findall(r'[?&](\w)=([^&]+)', code)]
    secrets = [v for k, v in champs if k in 'pf'] + [v.split('//')[1].split(':')[0] for k, v in champs if k == 'a']
    secrets += [v.split('/')[-1] for v in re.findall(r'"(?:url|auth|p256dh)":"([^"]+)"', lire(f'{PC}/reglages/avis.json'))]
    fuites = [os.path.basename(f) for f, t in diag.items() if any(s in t for s in secrets)]
    constat(f'ni adresse, ni mot de passe, ni empreinte, ni canal des avis dans les {len(diag)} diagnostics {fuites}', diag and not fuites)
    for f, t in diag.items(): print(f'\n===== {os.path.basename(f)}\n{t}')
    print(f'\n===== ordinateur\n{pc_dit}')
    if rates: sys.exit('\nRATÉ : ' + ' ; '.join(rates))
    print('\nTout est bon.')


main()
