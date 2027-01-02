#!/usr/bin/env python3
"""Essai court de la nouvelle application (dossier temoin/) sur un téléphone Android virtuel : filmer droit, couché, avec la caméra
avant, écran éteint, puis application tuée en pleine prise. Les vidéos et les diagnostics sont ensuite examinés ici.

usage : temoin.py [DOSSIER DES RÉSULTATS]     après : android-emulateur.sh NIVEAU_API, et
        ./gradlew :temoin:app:assembleRelease :temoin:app:assembleReleaseAndroidTest :temoin:media:assembleDebugAndroidTest :temoin:capture:assembleDebugAndroidTest
Refuse un téléphone réel : l'essai commence par désinstaller l'application, donc par effacer ses vidéos.
"""
import glob, json, os, re, subprocess, sys, threading, time

RACINE = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', '..'))
R = os.path.abspath(sys.argv[1] if len(sys.argv) > 1 else 'resultats-android')
LONG = os.environ.get('LONG') == 'oui' # avant de proposer une étape : trois minutes par prise, comme l'essai réel
ETEINT, MINI = (165, 170) if LONG else (6, 12)
# La version définitive (TEMOIN_APP=org.temoin, compilée avec -Pdefinitif) garde les noms internes de la version d'essai.
APP, CODE, ICI = os.environ.get('TEMOIN_APP') or 'org.temoin.essai', 'org.temoin.essai', '/data/local/tmp/essai'
rates = []


def sh(*c, timeout=180, ok=True):
    q = subprocess.run(c, capture_output=True, text=True, timeout=timeout, errors='replace')
    if ok and q.returncode:
        raise RuntimeError(f"{' '.join(c)[:120]} : {(q.stdout + q.stderr)[-600:]}")
    return q.stdout.strip()


def adb(*c, **k): return sh('adb', *c, **k)


def constat(texte, bon):
    print(('OK    ' if bon else 'RATÉ  ') + texte, flush=True)
    if not bon: rates.append(texte)


def essai(methode, paquet=APP, classe=f'{CODE}.StageOneTest', **args):
    plus = ' '.join(f'-e {k} {v}' for k, v in args.items())
    cible = classe + (f'#{methode}' if methode else '')
    s = adb('shell', f'am instrument -w -r {plus} -e class {cible} {paquet}.test/androidx.test.runner.AndroidJUnitRunner', timeout=400, ok=False)
    bon = bool(re.search(r'^OK \(\d+ tests?\)', s, re.M))
    if not bon: print('\n'.join(l for l in s.splitlines() if re.search(r'stack=|Error|Exception|at org\.temoin|crash', l))[:2500])
    return bon


def coucher_en_route():
    """Couche le téléphone quand l'essai le demande, application déjà ouverte : le geste réel d'une personne."""
    fin = time.time() + 60
    while time.time() < fin:
        if 'COUCHER' in adb('logcat', '-d', '-s', 'TemoinEssai:I', ok=False): return coucher()
        time.sleep(0.5)


def coucher(): adb('emu', 'sensor', 'set', 'acceleration', '9.81:0:0')


def recuperer():
    """Copie les prises et les diagnostics ; renvoie les prises, de la plus ancienne à la plus récente."""
    adb('pull', f'/data/data/{APP}/files', f'{R}/', ok=False)
    return sorted(glob.glob(f'{R}/files/prises/*'))


def sonde(f):
    return json.loads(sh('ffprobe', '-v', 'error', '-show_streams', '-show_format', '-show_entries',
                         'stream=codec_type,codec_name,width,height,start_time,duration,nb_frames:stream_side_data=rotation:format=duration', '-of', 'json', f))


def video(prise, nom, couche, minimum):
    d = open(f'{R}/files/diagnostics/diagnostic_{os.path.basename(prise)}.txt', errors='replace').read()
    liens = re.findall(r'liée : écran (\w+), vidéo true', d.split('| arrêt :')[0])
    constat(f"{nom} : l'image est à l'écran à la fin de la prise {liens}", liens[-1:] == ['true'])
    fs = glob.glob(f'{prise}/*.mp4')
    if len(fs) != 1: return constat(f'{nom} : une seule vidéo ({len(fs)} trouvées)', False)
    j = sonde(fs[0]); v = next(s for s in j['streams'] if s['codec_type'] == 'video'); a = [s for s in j['streams'] if s['codec_type'] == 'audio']
    tour = abs(int(next((d['rotation'] for d in v.get('side_data_list', []) if 'rotation' in d), 0)))
    l, h = (v['height'], v['width']) if tour in (90, 270) else (v['width'], v['height'])
    constat(f'{nom} : {l}x{h} une fois lue (rotation {tour})', (l > h) == couche)
    d = float(v['duration']); constat(f'{nom} : {d:.1f} s, {v["nb_frames"]} images, au moins {minimum} s attendues', d >= minimum)
    if a:
        trous = float(a[0]['duration']) - int(a[0]['nb_frames']) * 1024 / 48000
        # Sur une machine surchargée, l'encodeur logiciel refuse parfois un bloc de 0,1 s : le diagnostic doit alors le dire.
        diag = open(f'{R}/files/diagnostics/diagnostic_{os.path.basename(prise)}.txt', errors='replace').read()
        refus = max([int(n) for n in re.findall(r'(\d+) blocs refusés', diag)] or [0])
        annonces = max([float(n) for n in re.findall(r'([\d.]+) s de trous', diag)] or [0])
        constat(f'{nom} : son continu ({trous:.2f} s de trous ; annoncés : {annonces} s et {refus} blocs refusés)', abs(trous) < 0.15 + annonces + 0.1 * refus)
    if a: constat(f'{nom} : son de {float(a[0]["duration"]):.1f} s, départ à {float(a[0]["start_time"]) - float(v["start_time"]):+.3f} s de l\'image',
                  abs(float(a[0]['duration']) - d) < (3 if nom == 'tuee' else 0.6) and abs(float(a[0]['start_time']) - float(v['start_time'])) < 0.2)
    else: constat(f"{nom} : pas de son, seulement parce que le micro est refusé", nom == 'muet')
    sh('ffmpeg', '-v', 'error', '-y', '-ss', '2', '-i', fs[0], '-frames:v', '1', f'{R}/ecrans/{nom}-9-image-de-la-video.png', ok=False)


def apercu(nom, couche, etape='1-pret'):
    """Proportions de l'image de la caméra à l'écran : 16/9, sans déformation. Mesurées entre ses bords noirs."""
    f = f'{R}/ecrans/{nom}-{etape}.png'
    if not os.path.exists(f): return constat(f"{nom} : capture de l'aperçu", False)
    l, h = map(int, sh('ffprobe', '-v', 'error', '-show_entries', 'stream=width,height', '-of', 'csv=p=0', f).split(','))
    zone = f'crop=iw:1:0:ih*0.6' if couche else 'crop=1:ih:iw*0.75:0'
    g = subprocess.run(['ffmpeg', '-v', 'error', '-i', f, '-vf', f'{zone},format=gray', '-f', 'rawvideo', '-'], capture_output=True).stdout
    g = g[:int(l * 0.82)] if couche else g[:int(h * 0.85)] # sans les boutons
    clairs = [i for i, x in enumerate(g) if x > 45]
    rapport = (clairs[-1] - clairs[0]) / (h if couche else l) if clairs else 0
    constat(f"{nom}, {etape} : aperçu présent et sans déformation (rapport {rapport:.2f}, 1.78 attendu)", abs(rapport - 16 / 9) < 0.09)


def camera_avant(fois):
    """La même prise, caméra avant et téléphone couché, plusieurs fois de suite : combien de fois la caméra virtuelle se fige-t-elle ?"""
    coucher(); adb('shell', 'settings put system accelerometer_rotation 0'); time.sleep(4)
    for i in range(fois): essai('filmScreenOffThenWatch', nom=f'avant{i}', sens='couche', camera='avant')
    recuperer(); figees = 0; prises = 0
    for f in sorted(glob.glob(f'{R}/files/diagnostics/*')):
        t = open(f, errors='replace').read()
        if 'première image' not in t: continue
        prises += 1; n = t.count('plus aucune image'); figees += n > 0
        print(f"{os.path.basename(f)} : {re.findall(r'terminée : ([^;]*)', t)} {'FIGÉE' if n else 'bonne'}")
    print(f'CAMERA AVANT : figée {figees} fois sur {prises}')


def piece():
    """La copie légère seule, sans la caméra. Le relevé dit combien de temps prend chaque étape."""
    # Le plantage du 27/12/2026 ne venait pas à chaque fois : une seule réussite ne prouve pas grand-chose.
    for i in range(5 if LONG or os.environ.get('SEUL') == 'piece' else 1):
        constat(f'copie légère tirée de la vraie vidéo, sans la caméra ({i + 1})', essai('', 'org.temoin.capture', 'org.temoin.capture.LightCopyDeviceTest'))
    print(adb('logcat', '-d', '-v', 'time', '-s', 'TemoinPiece:I', 'TestRunner:I', ok=False)[-9000:])
    print(adb('logcat', '-d', '-b', 'crash', '-v', 'time', ok=False)[-6000:])


def premier():
    """Étape 7 : les quatre pages du premier lancement, sans ordinateur ; puis Témoin comme neuf pour la suite."""
    constat("premier lancement : autoriser, passer, filmer ; une seule fois, et à revoir depuis l'aide", essai('withoutComputer', classe=f'{CODE}.StageSevenTest', nom='premier'))
    adb('shell', f'pm clear {APP}')


def rapide():
    """Étape 5 : filmer en un geste, téléphone verrouillé par un code. Seul le vrai Galaxy dira ce que Samsung en fait."""
    cinq = f'{CODE}.StageFiveTest'; tuile = f'{APP}/{CODE}.quick.QuickTile'; icone = f'{APP}/{CODE}.Filmer'
    diag = lambda: (adb('shell', f'cat $(ls -t /data/data/{APP}/files/diagnostics/* | head -1)', ok=False))
    tous = lambda: adb('shell', f'cat $(ls -tr /data/data/{APP}/files/diagnostics/*)', ok=False)
    prises = lambda: int(adb('shell', f'ls /data/data/{APP}/files/prises 2>/dev/null | wc -l', ok=False) or 0)
    def verrouille(): adb('shell', 'input keyevent 223; sleep 1; input keyevent 224; sleep 1')
    def arrete(attente=4): # le doigt sur le bouton rouge, au même endroit que l'essai l'a trouvé
        ou = re.findall(r'BOUTON (\d+) (\d+)', adb('logcat', '-d', '-s', 'TemoinEssai:I'))
        if ou: x, y = ou[-1]; adb('shell', f'input swipe {x} {y} {x} {y} 1500'); time.sleep(attente)
        else: adb('shell', f'am force-stop {APP}')
    def photo(nom): adb('shell', f'screencap -p {ICI}/{nom}.png', ok=False)
    adb('shell', f'cmd statusbar add-tile {tuile}; locksettings set-pin 1234'); time.sleep(3)
    ordre = adb('shell', 'settings get secure sysui_qs_tiles'); la = f'custom({tuile})' # ajoutée en dernière page : la mettre en première
    if la not in ordre: la = f'custom({APP}/{CODE.removeprefix(APP)}.quick.QuickTile)' # la même, en abrégé
    adb('shell', "settings put secure sysui_qs_tiles '" + ','.join([la] + [t for t in ordre.split(',') if t != la]) + "'"); time.sleep(3)
    try:
        constat('volet rapide, téléphone verrouillé : cinq départs, rien d\'autre à voir sans le code', essai('tileWhileLocked', classe=cinq, nom='rapide'))
        temps = [int(x) for x in re.findall(r'DEPART (\d+)', adb('logcat', '-d', '-s', 'TemoinEssai:I'))]
        constat(f'de l\'appui sur la tuile au bouton d\'arrêt affiché : {temps} ms (moins de 3 s demandées sur le vrai téléphone)', len(temps) == 5 and max(temps) < 8000)
        v = adb('shell', 'dumpsys vibrator_manager 2>/dev/null; dumpsys vibrator 2>/dev/null', ok=False)
        constat('le départ a vibré, même en mode silencieux', APP in v and 'ALARM' in v)
        constat('S2 : une prise lancée dans Témoin ne s\'arrête pas par la tuile, téléphone verrouillé', essai('aTakeStartedInTemoinKeepsItsLock', classe=cinq, nom='verrou'))
        constat('Témoin rouvert sur le lecteur de carré, pendant une prise lancée par la tuile : l\'image ne se coupe pas', essai('comingBackToTheCodeReaderDoesNotCutTheTake', classe=cinq, nom='lecteur'))
        # Témoin fermé, comme après des heures : Android garde la tuile reliée une demi-minute après s'en être servi.
        verrouille(); time.sleep(40); adb('shell', f'am kill {APP}'); time.sleep(2)
        mort = not adb('shell', f'pidof {APP}', ok=False); adb('shell', 'cmd statusbar expand-settings'); time.sleep(4); photo('volet-ouvert')
        constat(f'ouvrir le volet rapide ne réveille pas Témoin (fermé avant : {mort})', mort and not adb('shell', f'pidof {APP}', ok=False)); adb('shell', 'cmd statusbar collapse')
        verrouille(); adb('shell', f'cmd statusbar click-tile {tuile}'); time.sleep(9); photo('tuile-a-froid'); d = diag()
        ms = re.findall(r'première image (\d+) ms', d); constat(f'Témoin fermé, téléphone verrouillé : la tuile filme, première image {ms} ms après l\'ouverture', bool(ms))
        n = prises(); arrete(0); adb('shell', f'cmd statusbar click-tile {tuile}'); time.sleep(9); photo('tuile-de-suite')
        constat('tuile touchée aussitôt après un arrêt : elle filme encore', prises() == n + 1); arrete()
        restes = adb('shell', f'ps -T -p $(pidof {APP}) | grep -c AudioRecordingM', ok=False) # une surveillance par micro ouvert, rendue avec lui
        constat(f'deux prises finies, le micro est rendu en entier ({restes} surveillance gardée)', restes.strip() == '0')
        coucher(); verrouille(); adb('shell', f'cmd statusbar click-tile {tuile}'); time.sleep(9); d = diag()
        constat('téléphone couché : la vidéo le sait dès le départ', bool(re.search('première image', d)) and bool(re.search(r'rotation de la vidéo (0|180)°', d))); adb('shell', f'am force-stop {APP}'); adb('emu', 'sensor', 'set', 'acceleration', '0:9.81:0')
        constat('créer l\'icône « Filmer » dans Réglages', essai('makeIcon', classe=cinq, nom='icone'))
        for nom, verrou in (('verrouillé', True), ('déverrouillé', False)):
            if verrou: verrouille()
            else: verrouille(); adb('shell', 'cmd statusbar collapse; wm dismiss-keyguard; sleep 2; input text 1234; input keyevent 66; sleep 2; input keyevent 3; sleep 2')
            n = prises(); adb('shell', f'am start -n {icone}'); time.sleep(8); d = diag()
            constat(f'icône ouverte par le téléphone, {nom} : elle filme ({re.findall(r'icône ouverte par .*', tous())[-1:]})', 'première image' in d and prises() == n + 1); arrete()
        constat('icône touchée sur l\'écran d\'accueil : elle filme', essai('theIconTouchedByThePersonFilms', classe=cinq, nom='accueil'))
        adb('shell', 'appops set org.temoin.capture.test SYSTEM_ALERT_WINDOW allow; input keyevent 3'); time.sleep(2)
        constat('S5 : un faux écran dessiné par une autre application par-dessus Témoin est effacé (Android 12 et suivants)', essai('aFakeScreenOverTemoinIsErased', 'org.temoin.capture', 'org.temoin.capture.AnotherAppTest', temoin=APP))
        for verrou in (False, True): # verrouillé, elle y arrive aussi si on l'autorise à s'afficher par-dessus les autres
            if verrou: verrouille()
            n = prises(); mot = 'verrouillé' if verrou else 'déverrouillé'
            constat(f'S5, {mot} : la fenêtre rapide est fermée aux autres applications', all([essai(m, 'org.temoin.capture', 'org.temoin.capture.AnotherAppTest', temoin=APP) for m in ('theQuickWindowIsClosed', 'theIconOnlyOpensTemoin')])); time.sleep(3)
            dits = [x for x in re.findall(r'icône ouverte par .*', tous()) if 'shell' not in x and 'launcher' not in x and f'verrouillé : {str(verrou).lower()}' in x]
            constat(f'S5, {mot} : l\'icône ouverte par une autre application ne filme pas {dits}, {prises() - n} prise de plus', len(dits) >= 2 and all('READY' in x for x in dits) and prises() == n)
    finally: adb('shell', 'input keyevent 224; locksettings clear --old 1234; wm dismiss-keyguard', ok=False); time.sleep(2)


def code():
    """Étape 6 : le code d'arrêt. Le doigt est posé sur le lecteur virtuel quand l'essai le demande."""
    six = f'{CODE}.StageSixTest'; tuile = f'{APP}/{CODE}.quick.QuickTile'; fini = threading.Event(); adb('shell', 'logcat -c')
    def doigt():
        n = 0
        while not fini.is_set():
            l = re.findall(r'DOIGT (\d)', adb('logcat', '-d', '-s', 'TemoinEssai:I', ok=False))
            for x in l[n:]: adb('emu', 'finger', 'touch', x, ok=False); time.sleep(0.4); adb('emu', 'finger', 'remove', ok=False)
            n = len(l); time.sleep(0.3)
    adb('shell', f'cmd statusbar add-tile {tuile}; locksettings set-pin 1234'); time.sleep(3)
    ordre = adb('shell', 'settings get secure sysui_qs_tiles').split(','); la = [t for t in ordre if 'QuickTile' in t]
    adb('shell', "settings put secure sysui_qs_tiles '" + ','.join(la + [t for t in ordre if t not in la]) + "'"); time.sleep(3)
    t = threading.Thread(target=doigt); t.start()
    try:
        bons = sum(essai('filmsAsSoonAsItOpens', classe=six, nom=f'ouvre{i}') for i in range(10))
        if not constat(f'Témoin à peine ouvert, « Filmer » touché : ça filme {bons} fois sur 10', bons == 10):
            j = adb('logcat', '-d', '-v', 'time', ok=False).splitlines()
            print('\n'.join('      ' + l[:300] for l in j if re.search('TOUCHE|InputDispatcher|InputTransport|START u0.*temoin|Displayed org.temoin|TransitionController|Finish Transition', l))[-14000:])
        constat('un doigt enregistré dans les réglages d\'Android', essai('enrollMyFinger', classe=six, nom='doigt'))
        constat('F12 : le code d\'arrêt ne se crée qu\'avec mon empreinte', essai('onlyMyFingerCreatesTheCode', classe=six, nom='code'))
        constat('S6, dans Témoin : un mauvais code n\'arrête rien ; mon empreinte, puis le bon code arrêtent', essai('inTemoin', classe=six, nom='code'))
        constat('S6, téléphone verrouillé : la même chose', essai('lockedWithTheCodeThenMyFinger', classe=six, nom='code'))
        constat('D25 : supprimer avec le code d\'arrêt ou mon empreinte, pas avec le code du téléphone', essai('myCodeDeletesToo', classe=six, nom='code'))
        constat('lecteur bloqué : le code du téléphone n\'arrête rien, le code d\'arrêt si', essai('thePhoneCodeNeverStops', classe=six, nom='code'))
        j = adb('logcat', '-d', '-v', 'time', ok=False).splitlines()
        print('\n'.join('      ' + l[:900] for l in j if 'adbd' not in l and re.search('TemoinEssai|[Ll]ockout|AuthSession|BiometricService|CredentialView', l))[-9000:])
        d = adb('shell', f'cat /data/data/{APP}/files/diagnostics/*', ok=False)
        dits = re.findall(r"(?:code d'arrêt|empreinte) \| .*", d); print('      ' + '\n      '.join(dits))
        constat('le diagnostic raconte le code sans le dire', 'bon code' in d and not re.search('4826|1111', ' '.join(dits)))
    finally: fini.set(); t.join(); adb('shell', 'input keyevent 224; locksettings clear --old 1234; wm dismiss-keyguard', ok=False); time.sleep(2)


def garder():
    """Prises, diagnostics, écrans et journal du téléphone, gardés même quand l'essai s'arrête en route ; renvoie le journal."""
    recuperer(); adb('pull', ICI, f'{R}/', ok=False)
    for f in glob.glob(f'{R}/essai/*.png'): os.replace(f, f'{R}/ecrans/{os.path.basename(f)}')
    j = adb('logcat', '-d', '-v', 'threadtime', ok=False); open(f'{R}/logcat.txt', 'w').write(j)
    return j


def montrer():
    """Les diagnostics, dans le journal."""
    for f in sorted(glob.glob(f'{R}/files/diagnostics/*')): print(f'\n===== {os.path.basename(f)}\n' + open(f, errors='replace').read())
    j = open(f'{R}/logcat.txt', errors='replace').read() if os.path.exists(f'{R}/logcat.txt') else ''
    print('\n===== départs, vus par Android\n' + '\n'.join([l[:260] for l in j.splitlines() if re.search(r'START u0|[Tt]ile(Service|Lifecycle)|CustomTile|ackground activity|TemoinEssai', l)][-60:]))


def main():
    if adb('shell', 'getprop', 'ro.hardware') not in ('ranchu', 'goldfish'): sys.exit("Ce téléphone n'est pas virtuel : essai refusé, il effacerait les vidéos.")
    os.makedirs(f'{R}/ecrans', exist_ok=True)
    adb('root', ok=False); time.sleep(3); adb('wait-for-device')
    for p in (APP, f'{APP}.test', 'org.temoin.media.test', 'org.temoin.capture.test'): adb('uninstall', p, ok=False)
    b = f'{RACINE}/temoin'
    for f in (f'{b}/app/build/outputs/apk/release/*.apk', f'{b}/app/build/outputs/apk/androidTest/release/*.apk', f'{b}/media/build/outputs/apk/androidTest/debug/*.apk', f'{b}/capture/build/outputs/apk/androidTest/debug/*.apk'):
        adb('install', '-r', glob.glob(f)[0], timeout=300)
    adb('shell', f'rm -rf {ICI}; mkdir -p {ICI}; chmod 777 {ICI}; settings put system accelerometer_rotation 1; settings put global hide_error_dialogs 1; logcat -G 8M; logcat -c')
    fois = int(os.environ.get('CAMERA_AVANT') or 0)
    if fois: return camera_avant(fois)
    seul = {'piece': piece, 'rapide': rapide, 'code': code, 'premier': premier}.get(os.environ.get('SEUL') or '')
    if seul:
        adb('shell', f'mkdir -p {ICI} && chmod 777 {ICI}')
        try: seul()
        finally: garder(); montrer()
        sys.exit('\nRATÉ : ' + ' ; '.join(rates) if rates else 0)
    try:
        constat('découpage et assemblage avec le vrai Android', essai('', 'org.temoin.media', 'org.temoin.media.SegmentMuxerDeviceTest'))
        piece()
        premier()
        constat("micro refusé : filme quand même, et l'écran le dit", essai('withoutMicrophone', nom='muet'))
        constat('téléphone droit : filmer, écran éteint, arrêter, relire, partager', essai('filmScreenOffThenWatch', nom='droit', eteint=ETEINT))
        t = threading.Thread(target=coucher_en_route); t.start()
        constat('ouvert droit, puis couché avant de filmer', essai('filmScreenOffThenWatch', nom='tourne', sens='couche', tourner='oui'))
        t.join(); coucher(); time.sleep(4)
        constat('téléphone couché : la même chose', essai('filmScreenOffThenWatch', nom='couche', sens='couche', eteint=ETEINT))
        # Rotation automatique coupée dans les réglages : la vidéo doit quand même suivre la main.
        adb('shell', 'settings put system accelerometer_rotation 0')
        constat('couché, caméra avant, rotation coupée dans les réglages', essai('filmScreenOffThenWatch', nom='avant', sens='couche', camera='avant'))
        adb('emu', 'sensor', 'set', 'acceleration', '0:9.81:0'); time.sleep(4)
        essai('killedWhileFilming', nom='tuee')
        adb('shell', f'am force-stop {APP}; sleep 1; am start -n {APP}/{CODE}.MainActivity'); time.sleep(8)
        prises = recuperer(); constat(f'six prises gardées ({len(prises)})', len(prises) == 6)
        for p, (nom, couche, mini) in zip(prises, (('muet', False, 4), ('droit', False, MINI), ('tourne', True, 12), ('couche', True, MINI), ('avant', True, 12), ('tuee', False, 5))): video(p, nom, couche, mini)
        rapide()
        code()
    finally:
        j = garder()
    for nom, couche in (('droit', False), ('tourne', True), ('couche', True), ('avant', True)):
        for etape in ('1-pret', '2-appui-court', '3-ecran-rallume'): apercu(nom, couche, etape)
    plante = re.search(r'Process: org\.temoin\.essai,|ANR in org\.temoin\.essai|>>> org\.temoin\.essai <<<', j)
    constat("aucun plantage de l'application", not plante)
    if plante: print('\n'.join(l[:240] for l in j.splitlines() if re.search(r' F DEBUG | E AndroidRuntime', l))[:9000])
    for f in sorted(glob.glob(f'{R}/files/diagnostics/*')): print(f'\n===== {os.path.basename(f)}\n' + open(f, errors='replace').read())
    if rates: sys.exit('\nRATÉ : ' + ' ; '.join(rates))
    print('\nTout est bon.')


main()
