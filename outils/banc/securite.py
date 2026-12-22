#!/usr/bin/env python3
"""Attaques contre le pair à pair Témoin, dans le même réseau que banc.py (téléphone en 4G, PC derrière une box, vrai Tailscale).

usage (root) : securite.py [internet|wifi|vole|ecoute|imposteur|saturation|saturation_wifi|saturation_inconnu]…   sans nom : tout, trois bancs en parallèle
Chaque attaque affiche OK (bloquée) ou FAILLE. Résultats : /opt/banc/resultats/securite-<nom>.json
"""
import base64, concurrent.futures as cf, json, os, re, shutil, socket, ssl, subprocess, sys, threading, time
from banc import B, ENV, PRISE, Banc, sha

class Lot(Banc):
    """Un banc, plus une liste de constats."""
    def __init__(self, p, **k): super().__init__(p, **k); self.constats = []
    def dit(self, ok, quoi, detail=''): self.constats.append({'ok': bool(ok), 'quoi': quoi, 'detail': str(detail)}); return ok
    def dans(self, qui, script, *args, timeout=60, fond=False):
        """Exécute un bout de Python depuis un appareil du banc ; il répond en JSON sur la dernière ligne."""
        c = ['ip', 'netns', 'exec', self.p + qui, sys.executable, '-c', COMMUN + script, *map(str, args)]
        if fond: q = subprocess.Popen(c, env=ENV, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True); self.procs.append(q); return q
        r = subprocess.run(c, env=ENV, capture_output=True, text=True, timeout=timeout)
        if r.returncode: raise RuntimeError(r.stderr[-1500:])
        return json.loads(r.stdout.strip().splitlines()[-1])
    def appairage(self):
        from urllib.parse import parse_qs, urlparse
        q = parse_qs(urlparse(open(f'{self.r}/code').read()).query); return q['u'][0], q['p'][0], q['f'][0]
    def intrus(self):
        """Appareil inconnu branché sur le Wi-Fi de la maison (invité, objet connecté piraté…)."""
        s = self.sh; p = self.p
        s(['ip', 'netns', 'add', p + 'intrus']); s(['ip', '-n', p + 'box', 'link', 'add', 'lintrus', 'type', 'veth', 'peer', 'name', 'eth0', 'netns', p + 'intrus'])
        s(['ip', '-n', p + 'box', 'link', 'set', 'lintrus', 'master', 'lan', 'up'])
        for c in ('link set lo up', 'addr add 192.168.1.66/24 dev eth0', 'link set eth0 up'): s(['ip', '-n', p + 'intrus', *c.split()])
        for x, i in ((p + 'box', 'lintrus'), (p + 'intrus', 'eth0')): subprocess.run(['ip', 'netns', 'exec', x, 'ethtool', '-K', i, 'tx', 'off', 'rx', 'off'], capture_output=True)
    def demonter(self): super().demonter(); subprocess.run(['ip', 'netns', 'del', self.p + 'intrus'], capture_output=True)

COMMUN = r'''
import base64, http.client, json, os, select, socket, ssl, sys, threading, time
def ctx(mini=None, maxi=None):
    c = ssl.create_default_context(); c.check_hostname = False; c.verify_mode = ssl.CERT_NONE   # l'attaquant accepte tout
    if maxi: c.minimum_version = ssl.TLSVersion.MINIMUM_SUPPORTED; c.maximum_version = maxi
    return c
def basic(u, p): return 'Basic ' + base64.b64encode(f'{u}:{p}'.encode()).decode()
def appel(h, m, chemin, corps=None, auth=None, port=8443, entetes={}):
    """Requête brute : le chemin n'est ni corrigé ni encodé, contrairement à un client honnête."""
    s = ctx().wrap_socket(socket.create_connection((h, port), 5)); s.settimeout(10)
    corps = corps if corps is None or isinstance(corps, bytes) else corps.encode()
    e = {'Host': 'x', 'Connection': 'close', **({'Authorization': auth} if auth else {}), **({'Content-Length': str(len(corps))} if corps is not None else {}), **entetes}
    s.sendall((f'{m} {chemin} HTTP/1.1\r\n' + ''.join(f'{k}: {v}\r\n' for k, v in e.items()) + '\r\n').encode('utf-8', 'surrogateescape') + (corps or b''))
    d = b''
    try:
        while True:
            b = s.recv(65536)
            if not b: break
            d += b
    except (TimeoutError, ssl.SSLError, ConnectionError): pass
    s.close(); return (int(d.split(b' ')[1]) if d.startswith(b'HTTP/1.1 ') else 0), d.partition(b'\r\n\r\n')[2]
'''

# ------------------------------------------------------------------ attaques

def internet(b):
    "Depuis Internet : rien n'est joignable, ni la box, ni le téléphone"
    b.pc(); q = b.tel(8, envoihd='non')
    r = b.dans('inet', r'''
import asyncio
async def un(h, p, sem, ouverts):
    async with sem:
        try: _, w = await asyncio.wait_for(asyncio.open_connection(h, p), 1.0); ouverts.append(f'{h}:{p}'); w.close()
        except (OSError, asyncio.TimeoutError): pass
async def tout():
    sem = asyncio.Semaphore(900); o = []; ports = list(range(1, 10001)) + [22000, 32400, 41641, 51820] + list(range(49152, 50200))
    await asyncio.gather(*(un(h, p, sem, o) for h in ('5.6.7.10', '5.6.7.20') for p in ports)); return o, 2 * len(ports)
o, n = asyncio.run(tout())
print(json.dumps({'ouverts': o, 'testes': n}))''', timeout=90)
    b.dit(not r['ouverts'], f"{r['testes']} ports TCP essayés sur la box et sur l'opérateur : aucun ouvert", r['ouverts'])
    # Adresses privées visées directement depuis Internet, et depuis un autre abonné de l'opérateur
    d = b.dans('inet', r'''
r = []
for h in ('192.168.1.20', '10.20.0.2', '100.64.0.1'):
    try: socket.create_connection((h, 8443), 2).close(); r.append(h)
    except OSError: pass
print(json.dumps(r))''')
    b.dit(not d, "l'ordinateur et le téléphone ne répondent pas à leurs adresses privées", d)
    q.wait(60); b.dit(json.load(open(f'{b.r}/bilan.json'))['toutArrive'], "pendant ce temps, l'enregistrement est arrivé en entier")

def wifi(b):
    "Appareil inconnu sur le même Wi-Fi que l'ordinateur, sans le mot de passe"
    b.pc(); b.intrus(); u, mdp, _ = b.appairage()
    r = b.dans('intrus', r'''
h = '192.168.1.20'; codes = {}
for m, c in (('PROPFIND', '/'), ('PROPFIND', '/Temoin/'), ('GET', '/'), ('HEAD', '/'), ('OPTIONS', '/'), ('MKCOL', '/Temoin/x/'), ('PUT', '/Temoin/x/a.mp4'), ('DELETE', '/Temoin/'), ('GET', '/../../etc/passwd'), ('TRACE', '/'), ('POST', '/')):
    codes[f'{m} {c}'] = appel(h, m, c, 'x' if m in ('PUT', 'POST') else None)[0]
faux = {'mauvais mot de passe': basic('temoin', 'azerty'), 'mot de passe vide': basic('temoin', ''), 'mot de passe du nom': basic('temoin', 'temoin'), 'base64 invalide': 'Basic ????', 'autre schéma': 'Bearer x', 'accents': basic('temoin', 'é' * 50), 'très long': basic('temoin', 'a' * 60000)}
for n, a in faux.items(): codes[n] = appel(h, 'PROPFIND', '/', auth=a)[0]
vieux = {}
for nom, v in (('TLS 1.0', ssl.TLSVersion.TLSv1), ('TLS 1.1', ssl.TLSVersion.TLSv1_1), ('TLS 1.2', ssl.TLSVersion.TLSv1_2)):
    try: ctx(maxi=v).wrap_socket(socket.create_connection((h, 8443), 5)).close(); vieux[nom] = 'accepté'
    except (ssl.SSLError, OSError): vieux[nom] = 'refusé'
s = socket.create_connection((h, 8443), 5); s.settimeout(3); s.sendall(b'GET / HTTP/1.1\r\nHost: x\r\n\r\n')
try: clair = s.recv(200)
except OSError: clair = b''
# Force brute : débit maximal, 8 connexions gardées ouvertes pendant 8 s
n = [0]; ok = [0]; fin = time.time() + 8
def brute(i):
    c = http.client.HTTPSConnection(h, 8443, context=ctx(), timeout=5); k = 0
    while time.time() < fin:
        try:
            c.request('HEAD', '/', headers={'Authorization': basic('temoin', f'{i}{k:011d}')}); r = c.getresponse(); r.read(); n[0] += 1; ok[0] += r.status != 401; k += 1
        except Exception: c.close()
t = [threading.Thread(target=brute, args=(i,)) for i in range(8)]; [x.start() for x in t]; [x.join() for x in t]
print(json.dumps({'codes': codes, 'vieux': vieux, 'clair': clair.decode('latin1'), 'essais_s': n[0] / 8, 'passes': ok[0]}))''', timeout=60)
    b.dit(all(c in (401, 0, 400, 404, 431) for c in r['codes'].values()), 'aucune demande sans mot de passe valable n\'est acceptée', r['codes'])
    b.dit(set(r['vieux'].values()) == {'refusé'}, 'anciennes versions de TLS refusées', r['vieux'])
    b.dit('HTTP/1.1 200' not in r['clair'], 'rien n\'est servi sans chiffrement', r['clair'][:60])
    combinaisons = 31 ** len(mdp); ans = combinaisons / 2 / max(r['essais_s'], 1) / 31_557_600
    b.dit(r['passes'] == 0 and ans > 1e6, f"force brute : {r['essais_s']:.0f} essais/s au plus, soit {ans:.1e} ans pour trouver le mot de passe", f'{len(mdp)} caractères')
    b.dit('demandes refusées depuis 192.168.1.66' in b.journal(), "l'ordinateur signale les essais dans son journal")

def vole(b):
    "Téléphone volé ou saisi : l'attaquant a le mot de passe et vise un enregistrement déjà arrivé"
    b.pc('--attente', '4'); q = b.tel(6); q.wait(90); v = b.video(); rec = f'{b.r}/pc/reception'; d = f'{rec}/Temoin/{PRISE}'
    b.dit(v['etat'] == 'COMPLETE', 'point de départ : enregistrement complet et assemblé', v)
    def photo(): return {os.path.relpath(os.path.join(a, f), rec): sha(os.path.join(a, f)) for a, _, l in os.walk(rec) for f in l if '.temoin' not in a and f != 'journal-reception.txt'}
    avant = photo(); dehors = {f: os.path.getmtime(f) for f in ('/etc/passwd', f'{b.r}/code')}
    man = open(f'{d}/manifest.json', encoding='utf-8').read(); u, mdp, _ = b.appairage()
    faux = open(f'{B}/media/leger/seg_000009.mp4', 'rb').read()
    open(f'{b.r}/tel/faux.mp4', 'wb').write(faux); open(f'{b.r}/tel/manifest.json', 'w').write(man)
    r = b.dans('tel', r'''
u, mdp, prise, rep = sys.argv[1:5]; h = '100.64.0.1'; a = basic(u, mdp); s = f'/Temoin/{prise}'; faux = open(rep + '/faux.mp4', 'rb').read(); man = json.load(open(rep + '/manifest.json')); R = {}
def t(nom, m, c, corps=None, **e): R[nom] = [f'{m} {c[:70]}', appel(h, m, c, corps, a, entetes=e)[0]]
t('lire un morceau', 'GET', f'{s}/morceaux/seg_000001.mp4'); t('lire le manifeste', 'GET', f'{s}/manifest.json'); t('lire le journal', 'GET', f'{s}/journal-reception.txt')
R['lister la prise'] = ['PROPFIND', appel(h, 'PROPFIND', s + '/', None, a, entetes={'Depth': '1'})[0]]
c, corps = appel(h, 'PROPFIND', '/Temoin/', None, a, entetes={'Depth': 'infinity'}); R['deviner les prises'] = ['PROPFIND /Temoin/', 'visible' if prise.encode() in corps else 'invisible']
t('effacer un morceau', 'DELETE', f'{s}/morceaux/seg_000001.mp4'); t('effacer la prise', 'DELETE', s + '/'); t('effacer tout', 'DELETE', '/')
t('déplacer', 'MOVE', f'{s}/morceaux/seg_000001.mp4', Destination=f'https://x{s}/morceaux/seg_000099.mp4'); t('copier par-dessus', 'COPY', f'{s}/morceaux/seg_000001.mp4', Destination=f'https://x{s}/morceaux/seg_000002.mp4'); t('modifier', 'PATCH', f'{s}/morceaux/seg_000001.mp4', b'x')
t('écraser un morceau', 'PUT', f'{s}/morceaux/seg_000001.mp4', faux); t('écraser un morceau léger', 'PUT', f'{s}/version-legere/seg_000001.mp4', faux); t('vider un morceau', 'PUT', f'{s}/morceaux/seg_000002.mp4', b'')
m = json.loads(json.dumps(man))
for x in m['segments']: x['sha256'] = '0' * 64
t('manifeste falsifié', 'PUT', f'{s}/manifest.json', json.dumps(m)); m = json.loads(json.dumps(man)); m['segments'] = m['segments'][:1]; t('manifeste raccourci', 'PUT', f'{s}/manifest.json', json.dumps(m))
m = json.loads(json.dumps(man)); m['complete'] = [{'file': prise + '.mp4', 'sha256': __import__('hashlib').sha256(faux).hexdigest(), 'durationMs': 12000}]; t('faux fichier complet annoncé', 'PUT', f'{s}/manifest.json', json.dumps(m)); t('faux fichier complet', 'PUT', f'{s}/{prise}.mp4', faux)
t('morceaux ajoutés à la fin', 'PUT', f'{s}/morceaux/seg_000007.mp4', faux); t('faux horodatage', 'PUT', f'{s}/manifest.tsr', b'faux')
t('journal falsifié', 'PUT', f'{s}/journal-reception.txt', b'x'); t('vidéo assemblée remplacée', 'PUT', f'/Videos/{prise}.mp4', faux); t('état de l\'assemblage falsifié', 'PUT', f'/Videos/.temoin/{prise}.json', b'{}')
for i, c in enumerate(['/../../../../../../etc/passwd', '/Temoin/../../code', '/Temoin/%2e%2e/%2e%2e/code', '/Temoin/..%2f..%2fcode', '/%2e%2e%5c%2e%2e%5ccode', '//etc/passwd', '/Temoin/%252e%252e/code', s + '/..;/..;/x.mp4', s + '/%00.mp4', s + '/a%0d%0ab.mp4', 'https://x/../../code', s + '/morceaux/../../../../code',
    '/C:/Windows/a.mp4', s + '/a.mp4::$DATA', s + '/a.mp4%3a%3a$DATA', '/%5c%5cserveur%5cpartage%5ca.mp4', s + '/morceaux/.seg_000001.mp4.x.reception', s + '/' + 'a' * 5000 + '.mp4']): t(f'sortir du dossier {i + 1}', 'PUT', c, b'pirate')
for i, c in enumerate(['programme.exe', 'page.html', 'raccourci.lnk', 'script.sh', '.bashrc', 'desktop.ini', 'autorun.inf', 'manifest.json.exe', 'a.mp4.html', 'CON.mp4', 'aux.mp4', 'a.mp4.']): t(f'déposer {c}', 'PUT', f'{s}/{c}', b'x')
t('manifeste géant', 'PUT', f'{s}/manifest-x.json', b'x', **{'Content-Length': str(10 ** 12)}); t('taille négative', 'PUT', f'{s}/seg_000050.mp4', b'x', **{'Content-Length': '-1'}); t('fichier géant annoncé', 'PUT', f'{s}/seg_000051.mp4', b'x', **{'Content-Length': str(10 ** 15)})
print(json.dumps(R))''', u, mdp, PRISE, f'{b.r}/tel', timeout=100)
    time.sleep(9); apres = photo(); touches = [f for f in avant if apres.get(f) != avant[f]]; neufs = sorted(set(apres) - set(avant))
    lire = [k for k in ('lire un morceau', 'lire le manifeste', 'lire le journal', 'lister la prise') if r[k][1] in (200, 206, 207)]
    b.dit(not lire and r['deviner les prises'][1] == 'invisible', 'rien ne peut être lu ni listé', lire)
    b.dit(not touches, f'{len(avant)} fichiers déjà arrivés (vidéo assemblée comprise) : aucun modifié, déplacé ou effacé', touches)
    permis = re.compile(rf'(Temoin/{PRISE}/((morceaux|version-legere)/seg_\d+\.mp4(\.autre-version-[\d-]+)?|manifest\.(json|tsr)(\.autre-version-[\d-]+)?|{PRISE}\.mp4)|Videos/{PRISE} - suite non verifiee\.mp4)')
    b.dit(all(permis.fullmatch(f) for f in neufs), 'les faux envois sont soit refusés, soit gardés à part sous un autre nom', neufs)
    intrus = [f for f in neufs if not f.startswith((f'Temoin/{PRISE}/', 'Videos/'))] + [k for k, v in dehors.items() if os.path.getmtime(k) != v] + [k for k, v in r.items() if k.startswith(('sortir', 'déposer')) and 200 <= (v[1] or 0) < 300]
    b.dit(not intrus, 'aucun fichier déposé hors du dossier de la prise, aucun programme ni page web accepté', intrus)
    b.dit(all(r[k][1] in (0, 400, 411, 413, 507) for k in ('manifeste géant', 'taille négative', 'fichier géant annoncé')), 'tailles absurdes refusées', {k: r[k][1] for k in ('manifeste géant', 'taille négative', 'fichier géant annoncé')})
    f = f'{b.r}/pc/reception/Videos/{PRISE}.mp4'; j = json.load(open(f'{b.r}/pc/reception/Videos/.temoin/{PRISE}.json'))
    b.dit(j['etat'] == 'COMPLETE' and sha(f) == avant[f'Videos/{PRISE}.mp4'], 'la vidéo assemblée est identique, au bit près, après toutes les attaques', j['detail'])
    b.dit('contenu différent reçu' in b.journal(), "l'ordinateur signale les faux envois dans son journal")
    b.tel(3, prise='2026-12-22_11-00-00', attente=30).wait(60); w = b.video('2026-12-22_11-00-00'); b.dit(w['etat'] == 'COMPLETE' and w['images'] == 180, 'le logiciel fonctionne toujours normalement ensuite', w)
    b.details = r

def ecoute(b):
    "Écoute du réseau : Internet, relais, et même l'intérieur du tunnel Tailscale"
    b.pc(); u, mdp, _ = b.appairage(); pcap = {'internet': f'{b.r}/internet.pcap', 'tunnel': f'{b.r}/tunnel.pcap'}
    for (qui, i), f in ((('inet', 'br0'), pcap['internet']), (('pc', 'tailscale0'), pcap['tunnel'])):
        b.procs.append(subprocess.Popen(['ip', 'netns', 'exec', b.p + qui, 'tcpdump', '-i', i, '-s', '0', '-U', '-w', f, '-Z', 'root'], env=ENV, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL))
    time.sleep(1); q = b.tel(8); q.wait(90); j = json.load(open(f'{b.r}/bilan.json')); time.sleep(0.5)
    for x in b.procs[-3:-1]: x.terminate(); x.wait(5)
    # Extraits qui trahiraient le contenu : mot de passe, noms, mots du protocole, et des morceaux de la vidéo elle-même.
    secrets = {'mot de passe': mdp.encode(), 'mot de passe encodé': base64.b64encode(f'{u}:{mdp}'.encode())[:20], 'nom de la prise': PRISE.encode(), 'nom de morceau': b'seg_0000', 'dossier': b'Temoin/', 'commande': b'PUT /', 'manifeste': b'"sha256"', 'MP4': b'moov'}
    for d in ('hd', 'leger'):
        c = open(f'{B}/media/{d}/seg_000003.mp4', 'rb').read()
        for k in range(1, 6): secrets[f'vidéo {d} n° {k}'] = c[len(c) * k // 7:][:24]
    octets = sum(os.path.getsize(f'{b.r}/tel/prises/{PRISE}/{s}/{f}') for s in ('morceaux', 'version-legere') for f in os.listdir(f'{b.r}/tel/prises/{PRISE}/{s}') if f.endswith('.mp4'))
    for nom, f in pcap.items():
        t = open(f, 'rb').read(); vus = [k for k, x in secrets.items() if x in t]
        b.dit(j['toutArrive'] and len(t) > octets, f"écoute « {nom} » : {len(t) / 1e6:.0f} Mo captés pour {octets / 1e6:.0f} Mo de vidéo, la capture contient bien tout l'envoi")
        b.dit(not vus, f"écoute « {nom} » : ni mot de passe, ni nom, ni extrait de vidéo en clair", vus)
    temoin = open(f'{b.r}/tel/prises/{PRISE}/morceaux/seg_000003.mp4', 'rb').read(); b.dit(all(x in temoin for k, x in secrets.items() if k.startswith('vidéo hd')), 'contrôle : ces mêmes extraits sont bien présents dans la vidéo d\'origine')

def imposteur(b):
    "Un autre serveur prend la place de l'ordinateur (même adresse, autre certificat)"
    b.pc(); u, mdp, _ = b.appairage(); q = b.tel(12); b.a(5); b.logiciel.kill(); b.logiciel.wait()
    k = f'{b.r}/imposteur'; os.makedirs(k); b.sh(['openssl', 'req', '-x509', '-newkey', 'ec', '-pkeyopt', 'ec_paramgen_curve:prime256v1', '-nodes', '-days', '30', '-keyout', f'{k}/cle', '-out', f'{k}/cert', '-subj', '/CN=Témoin – ordinateur', '-addext', 'subjectAltName=IP:100.64.0.1,IP:192.168.1.20,DNS:temoin.local', '-utf8'])
    faux = b.dans('pc', r'''
c = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER); c.load_cert_chain(sys.argv[1] + '/cert', sys.argv[1] + '/cle'); s = socket.create_server(('0.0.0.0', 8443), reuse_port=False); fin = time.time() + 9; n = 0; recu = b''; s.settimeout(0.3)
while time.time() < fin:
    try: x, _ = s.accept()
    except TimeoutError: continue
    n += 1; x.settimeout(2)
    try: t = c.wrap_socket(x, server_side=True); recu += t.recv(65536)
    except (OSError, ssl.SSLError): pass
print(json.dumps({'connexions': n, 'recu': recu.decode('latin1')}))''', k, fond=True)
    out, err = faux.communicate(timeout=30); r = json.loads(out.strip().splitlines()[-1])
    b.dit(r['connexions'] > 0, f"le téléphone a bien frappé à la porte de l'imposteur ({r['connexions']} fois)")
    b.dit(not r['recu'], "l'imposteur n'a rien reçu : ni mot de passe, ni nom de fichier, ni vidéo", r['recu'][:80])
    b.pc(); q.wait(120); j = json.load(open(f'{b.r}/bilan.json'))
    b.dit(any('identité' in m for m in j['messages']), 'le téléphone affiche que le serveur n\'est pas reconnu', [m.split(' ', 1)[1] for m in j['messages']])
    v = b.video(); b.dit(j['toutArrive'] and v['etat'] == 'COMPLETE' and v['images'] == 720, "le vrai ordinateur revenu, tout est envoyé et assemblé", v)

INONDATION = r'''
h = '192.168.1.20'; fin = time.time() + 30; ouvertes = []; n = 0; refus = 0; adresses = [f'192.168.1.{i}' for i in range(100, 100 + int(sys.argv[1]))] or ['0.0.0.0']
while time.time() < fin:
    if len(ouvertes) < 700:
        try:
            s = socket.create_connection((h, 8443), 1, (adresses[n % len(adresses)], 0)); n += 1
            if n % 2: s.sendall(b'\x16\x03\x01\x02\x00\x01')   # une sur deux commence une connexion sécurisée et s'arrête là
            s.setblocking(False); ouvertes.append(s)
        except OSError: refus += 1; time.sleep(0.05)
    else: time.sleep(0.1)
    viv = []
    for s in ouvertes[:]:
        try:
            if s.recv(1) == b'': s.close(); continue
        except BlockingIOError: pass
        except OSError: s.close(); continue
        viv.append(s)
    ouvertes = viv
print(json.dumps({'ouvertes': len(ouvertes), 'total': n, 'refus': refus}))'''

def saturation(b):
    "Appareil hostile sur le Wi-Fi : inondation de connexions pendant un enregistrement"
    b.pc(); b.intrus(); x = b.dans('intrus', INONDATION, 0, fond=True)
    time.sleep(3); q = b.tel(10, envoihd='non') # le téléphone doit se connecter PENDANT l'attaque
    out, err = x.communicate(timeout=60); r = json.loads(out.strip().splitlines()[-1]); q.wait(120); j = json.load(open(f'{b.r}/bilan.json'))
    b.dit(j['toutArrive'], 'tout finit par arriver', j['leger']); b.dit(j['leger']['max'] < 12, f"retard maximal pendant l'attaque : {j['leger']['max']:.1f} s ({r['total']} connexions hostiles)", [m.split(' ', 1)[1] for m in j['messages']])

def saturation_wifi(b):
    "Même inondation, mais depuis vingt adresses à la fois, le téléphone étant lui aussi sur ce Wi-Fi, sans Tailscale"
    b.pc(); b.intrus()
    for i in range(20): b.sh(['ip', '-n', b.p + 'intrus', 'addr', 'add', f'192.168.1.{100 + i}/24', 'dev', 'eth0'])
    b.ts('tel', 'down')
    for c in ('addr add 192.168.1.50/24 dev wlan0', 'link set wlan0 up', 'route replace default via 192.168.1.1 dev wlan0'): b.sh(['ip', '-n', b.p + 'tel', *c.split()])
    q = b.tel(1, prise='2026-12-22_09-00-00', envoihd='non'); q.wait(60); avant = json.load(open(f'{b.r}/bilan.json'))
    b.dit(avant['toutArrive'], "avant l'attaque, le téléphone est reconnu par l'ordinateur")
    x = b.dans('intrus', INONDATION, 20, fond=True); time.sleep(3); q = b.tel(10, envoihd='non')
    out, err = x.communicate(timeout=60); r = json.loads(out.strip().splitlines()[-1]); q.wait(120); j = json.load(open(f'{b.r}/bilan.json'))
    b.dit(j['toutArrive'], 'tout finit par arriver', j['leger']); b.dit(j['leger']['max'] < 12, f"retard maximal pendant l'attaque : {j['leger']['max']:.1f} s ({r['total']} connexions hostiles, {r['ouvertes']} gardées à la fin)", [m.split(' ', 1)[1] for m in j['messages']])

def saturation_inconnu(b):
    "Même inondation depuis vingt adresses, l'ordinateur venant de redémarrer : il ne reconnaît pas encore le téléphone"
    b.pc(); b.intrus()
    for i in range(20): b.sh(['ip', '-n', b.p + 'intrus', 'addr', 'add', f'192.168.1.{100 + i}/24', 'dev', 'eth0'])
    b.ts('tel', 'down')
    for c in ('addr add 192.168.1.50/24 dev wlan0', 'link set wlan0 up', 'route replace default via 192.168.1.1 dev wlan0'): b.sh(['ip', '-n', b.p + 'tel', *c.split()])
    x = b.dans('intrus', INONDATION, 20, fond=True); time.sleep(4); q = b.tel(10, envoihd='non')
    out, err = x.communicate(timeout=60); r = json.loads(out.strip().splitlines()[-1]); q.wait(120); j = json.load(open(f'{b.r}/bilan.json'))
    b.dit(j['toutArrive'], 'tout finit par arriver', j['leger']); b.dit(j['leger']['max'] < 12, f"retard maximal pendant l'attaque : {j['leger']['max']:.1f} s ({r['total']} connexions hostiles, {r['ouvertes']} gardées à la fin)", r)

TOUS = {f.__name__: f for f in (internet, wifi, vole, ecoute, imposteur, saturation, saturation_wifi, saturation_inconnu)}

def lancer(nom, i):
    t = time.time(); b = Lot(f's{i}', nat_facile=nom in ('vole',))
    try:
        with b: TOUS[nom](b)
    except Exception as e: b.dit(False, 'essai interrompu', f'{type(e).__name__}: {e}'[:3000])
    r = {'nom': nom, 'titre': TOUS[nom].__doc__, 'constats': b.constats, 'details': getattr(b, 'details', None), 'duree_s': round(time.time() - t)}
    os.makedirs(f'{B}/resultats', exist_ok=True); json.dump(r, open(f'{B}/resultats/securite-{nom}.json', 'w'), ensure_ascii=False, indent=1); return r

if __name__ == '__main__':
    noms = sys.argv[1:] or list(TOUS)
    with cf.ThreadPoolExecutor(int(os.environ.get('PARALLELE', 3))) as ex:
        for f in cf.as_completed([ex.submit(lancer, n, i) for i, n in enumerate(noms)]):
            r = f.result(); print(f"\n{r['titre']} ({r['duree_s']} s)")
            for c in r['constats']: print('  ' + ('OK     ' if c['ok'] else 'FAILLE ') + c['quoi'] + ('' if c['ok'] or not c['detail'] else f"\n         {c['detail'][:1500]}"), flush=True)
