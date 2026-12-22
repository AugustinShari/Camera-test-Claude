#!/usr/bin/env python3
"""Banc d'essai du pair à pair Témoin : téléphone en 4G et ordinateur derrière une box, reliés par le vrai Tailscale.

usage (root) : banc.py [nom…]      sans nom : tous les scénarios de fiabilité, trois bancs en parallèle
Prérequis dans /opt/banc : voir LISEZMOI.md. Résultats : /opt/banc/resultats/<nom>.json
"""
import concurrent.futures as cf, hashlib, json, os, re, shutil, signal, subprocess, sys, time

ICI = os.path.dirname(os.path.abspath(__file__)); B = os.environ.get('BANC', '/opt/banc')
ENV = {'PATH': os.environ['PATH'], 'BANC': B, 'GOMEMLIMIT': '200MiB'}
BON = dict(latence=30, gigue=10, perte=0.5, montant=12, descendant=40, coupe=0)
FAIBLE = dict(latence=90, gigue=40, perte=3, montant=1.5, descendant=6, coupe=0)
PRISE = '2026-12-22_10-00-00'

def sha(f):
    h = hashlib.sha256()
    with open(f, 'rb') as s:
        for b in iter(lambda: s.read(1 << 20), b''): h.update(b)
    return h.hexdigest()

class Banc:
    def __init__(self, p, nat_facile=False, lien=BON, upnp=False):
        self.p, self.r, self.reg = p, f'{B}/essais/{p}', dict(lien)
        self.nat = {k: '1' for k, v in (('NAT_FACILE', nat_facile), ('UPNP', upnp)) if v}
    def __enter__(self):
        self.demonter(); os.makedirs(self.r); self.lien()
        self.sh([f'{ICI}/reseau.sh', 'monter', self.p], env=dict(ENV, **self.nat))
        self.sh([f'{ICI}/tailnet.sh', self.p]); open(f'{self.r}/signal', 'w').close(); self.procs = []; self.retours = []
        return self
    def __exit__(self, *a):
        for q in self.procs:
            if q.poll() is None: q.kill()
        if a[0]: # échec : garder la fin des journaux avant de tout démonter
            for j in ('tel/sortie.log', 'pc/temoin.log'):
                try: a[1].args = (str(a[1]) + f'\n--- {j}\n' + ''.join(l for l in open(f'{self.r}/{j}', errors='replace').readlines()[-12:] if 'JAVA_' not in l and 'temoin://' not in l),)
                except OSError: pass
        if not os.environ.get('GARDER'): self.demonter()
    def sh(self, c, env=None, timeout=60):
        q = subprocess.run(c, env=env or ENV, capture_output=True, text=True, timeout=timeout)
        if q.returncode: raise RuntimeError(f'{c}: {q.stderr[-600:]}')
        return q.stdout
    def demonter(self): subprocess.run([f'{ICI}/reseau.sh', 'demonter', self.p], env=ENV, capture_output=True)
    def lien(self, **kv):
        self.reg.update(kv); t = f'{self.r}/lien.tmp'
        with open(t, 'w') as f: f.write(' '.join(f'{k}={v}' for k, v in self.reg.items()))
        os.replace(t, f'{self.r}/lien.conf')
    def ns(self, qui, *c, **k): return subprocess.run(['ip', 'netns', 'exec', self.p + qui, *c], capture_output=True, text=True, **k)
    def ts(self, qui, *c): return self.ns(qui, 'env', '-i', f'{B}/bin/tailscale', f'--socket={self.r}/{qui}.sock', *c, timeout=40)
    def chemin(self):
        """Chemin utilisé entre le téléphone et le PC : direct, ou relayé (le relais ne voit que du chiffré)."""
        for q in json.loads(self.ts('tel', 'status', '--json').stdout)['Peer'].values():
            if q['HostName'] == 'mon-pc': return f"direct ({q['CurAddr']})" if q.get('CurAddr') else f"relais ({q.get('Relay')})"
    def pc(self, *opts):
        self.log = open(f'{self.r}/pc/temoin.log', 'a'); t = os.path.getsize(self.log.name)
        q = subprocess.Popen([f'{ICI}/lancer-pc.sh', self.p, *opts], env=ENV, stdout=self.log, stderr=subprocess.STDOUT); self.procs.append(q); self.logiciel = q
        for _ in range(200):
            m = re.search(r'^temoin://\S+', self.journal()[t:], re.M)
            if m: open(f'{self.r}/code', 'w').write(m.group(0)); return
            time.sleep(0.1)
        raise RuntimeError('logiciel non démarré : ' + self.journal()[-500:])
    def journal(self): return open(f'{self.r}/pc/temoin.log', encoding='utf-8', errors='replace').read()
    def tel(self, morceaux, prise=PRISE, attente=60, **kv):
        out = open(f'{self.r}/tel/sortie.log', 'a'); d = out.tell()
        q = subprocess.Popen([f'{ICI}/lancer-tel.sh', self.p, f'prise={prise}', f'morceaux={morceaux}', 'secondes=2', f'attente={attente}', f'bilan={self.r}/bilan.json'] + [f'{k}={v}' for k, v in kv.items()],
                             env=ENV, stdout=out, stderr=subprocess.STDOUT); self.procs.append(q)
        for _ in range(200):
            if 'départ' in open(out.name, encoding='utf-8', errors='replace').read()[d:]: break
            time.sleep(0.05)
        self.t0 = time.time(); return q
    def a(self, s):
        """Attend la seconde s de la prise."""
        time.sleep(max(0, self.t0 + s - time.time()))
    def signal(self): os.utime(f'{self.r}/signal')
    def video(self, prise=PRISE, etat=('COMPLETE',), attente=20):
        """Attend la vidéo assemblée et compte ses images."""
        f = f'{self.r}/pc/reception/Videos/{prise}.mp4'; s = f'{self.r}/pc/reception/Videos/.temoin/{prise}.json'; fin = time.time() + attente; j = None
        while time.time() < fin:
            try: j = json.load(open(s))
            except Exception: j = None
            if j and j['etat'] in etat: break
            time.sleep(0.2)
        if not j: return {'etat': 'AUCUNE', 'images': 0}
        n = 0
        for v in j['videos']:
            o = subprocess.run(['ffprobe', '-v', 'error', '-count_packets', '-select_streams', 'v:0', '-show_entries', 'stream=nb_read_packets', '-of', 'csv=p=0', f'{self.r}/pc/reception/Videos/' + v['fichier']], capture_output=True, text=True).stdout.strip()
            n = max(n, int(o or 0)) # la vidéo principale ; les passages HD à part ne comptent pas deux fois
        return {'etat': j['etat'], 'images': n, 'fichiers': len(j['videos']), 'detail': j['detail']}
    def intacts(self, sous, prise=PRISE, ext=''):
        """Morceaux arrivés, comparés octet pour octet à ceux du téléphone. Renvoie (arrivés, différents)."""
        x, y = f'{self.r}/tel/prises/{prise}/{sous}', f'{self.r}/pc/reception/Temoin/{prise}/{sous}'
        l = [f for f in os.listdir(y) if re.fullmatch(r'seg_\d+\.mp4(\.age)?', f)] if os.path.isdir(y) else []
        return len(l), sum(sha(f'{x}/{f}') != sha(f'{y}/{f}') for f in l)

def bilan(b, q, n, hd=True):
    q.wait(timeout=300); j = json.load(open(f'{b.r}/bilan.json')); r = {'tout_arrive': j['toutArrive'], 'leger': j['leger'], 'hd': j['hd'], 'apres_arret_s': j['apresArret'], 'messages': [m.split(' ', 1)[1] for m in j['messages']]}
    if b.retours: r['reprises_s'] = [round((min([c for c in j['confirmes'] if c >= t] or [0]) - t) / 1000, 1) for t in b.retours]
    a, d = b.intacts('version-legere'); r['legers_recus'], r['legers_differents'] = a, d
    if hd: a, d = b.intacts('morceaux'); r['hd_recus'], r['hd_differents'] = a, d
    v = b.video(etat=('COMPLETE',) if hd else ('LIGHT',)); r['video'] = v
    r['ok'] = bool(j['toutArrive'] and r['legers_recus'] == n and not r['legers_differents'] and (not hd or (r['hd_recus'] == n and not r['hd_differents'])) and v['images'] == n * 60 and v['fichiers'] == 1)
    return r

# ------------------------------------------------------------------ scénarios

def s_relais(p):
    "4G correcte, réseau d'opérateur strict (passage par le relais), HD en direct"
    with Banc(p) as b: b.pc(); q = b.tel(14); b.a(20); c = b.chemin(); r = bilan(b, q, 14); r['chemin'] = c; return r

def s_direct(p):
    "4G correcte, liaison directe téléphone ↔ PC, HD en direct"
    with Banc(p, nat_facile=True) as b: b.pc(); q = b.tel(14); b.a(20); c = b.chemin(); r = bilan(b, q, 14); r['chemin'] = c; return r

def s_upnp(p):
    "Réseau d'opérateur strict, mais option UPnP activée sur la box : liaison directe, HD en direct"
    with Banc(p, upnp=True) as b: b.pc(); q = b.tel(14); b.a(20); c = b.chemin(); r = bilan(b, q, 14); r['chemin'] = c; r['ok'] = r['ok'] and c.startswith('direct'); return r

def s_faible(p):
    "4G faible (180 ms, 3 % de pertes, 1,5 Mbit/s), version légère seule"
    with Banc(p, lien=FAIBLE) as b: b.pc(); q = b.tel(14, envoihd='non'); b.a(20); c = b.chemin(); r = bilan(b, q, 14, hd=False); r['chemin'] = c; return r

def coupures(p, facile, duree=17, **opts):
    with Banc(p, nat_facile=facile) as b:
        b.pc(); q = b.tel(duree, **opts)
        # Coupures muettes : le téléphone n'est prévenu ni de la perte ni du retour du réseau (tunnel, ascenseur).
        for debut, d in ((5, 10), (20, 5), (29, 3)): b.a(debut); b.lien(coupe=1); b.a(debut + d); b.lien(coupe=0); b.retours.append(int(time.time() * 1000))
        c = b.chemin(); r = bilan(b, q, duree, hd=opts.get('envoihd') != 'non'); r['chemin'] = c; return r

def s_coupures(p):
    "Trois coupures muettes pendant la prise (10 s, 5 s, 3 s), liaison directe"
    return coupures(p, True)

def s_coupures_sans_veille(p):
    "Pour comparaison : mêmes coupures, liaison directe, sans la surveillance des connexions"
    return coupures(p, True, veille='non')

def s_coupures_relais(p):
    "Trois coupures muettes pendant la prise (10 s, 5 s, 3 s), par le relais, version légère seule (réglage d'origine en 4G)"
    return coupures(p, False, envoihd='non')

def s_coupures_relais_hd(p):
    "Pire cas : mêmes coupures, par le relais, HD en direct (le débit du relais suit à peine)"
    return coupures(p, False, attente=240)

def s_changement(p):
    "Départ en 4G, arrivée sur le Wi-Fi de la maison, puis retour en 4G"
    with Banc(p) as b:
        b.pc(); q = b.tel(15); chemins = [b.chemin()]
        def ip(c): b.sh(['ip', '-n', p + 'tel', *c.split()])
        b.a(8); ip('addr add 192.168.1.50/24 dev wlan0'); ip('link set wlan0 up'); ip('route replace default via 192.168.1.1 dev wlan0'); b.signal()
        b.a(16); chemins.append(b.chemin())
        b.a(18); ip('route replace default via 10.20.0.1 dev radio0'); ip('link set wlan0 down'); ip('addr flush dev wlan0'); b.signal()
        b.a(28); chemins.append(b.chemin())
        r = bilan(b, q, 15); r['chemin'] = ' → '.join(map(str, chemins)); return r

def s_pc_arrete(p):
    "Logiciel du PC tué brutalement pendant la prise, relancé 10 s plus tard"
    with Banc(p) as b:
        b.pc(); q = b.tel(13); b.a(6); b.logiciel.kill()
        b.a(16); b.pc(); return bilan(b, q, 13)

def s_vpn(p):
    "Tailscale coupé sur le téléphone pendant 10 s, puis reconnecté"
    with Banc(p) as b:
        b.pc(); q = b.tel(13); b.a(6); b.ts('tel', 'down'); b.a(16); b.ts('tel', 'up', '--login-server=https://headscale.banc', '--hostname=mon-telephone', '--accept-dns=false', '--netfilter-mode=off'); b.signal()
        return bilan(b, q, 13)

def s_detruit(p):
    "Téléphone détruit en pleine prise : ce qui est arrivé est assemblé"
    with Banc(p) as b:
        b.pc('--attente', '6'); q = b.tel(30); b.a(20.9); q.kill()
        v = b.video(etat=('PARTIAL',), attente=30); l, dl = b.intacts('version-legere'); h, dh = b.intacts('morceaux')
        return {'filme_s': 20.9, 'sauve_s': v['images'] / 30, 'perdu_s': round(20.9 - v['images'] / 30, 1), 'legers_recus': l, 'hd_recus': h, 'video': v, 'ok': bool(v['images'] >= 18 * 30 and dl == dh == 0)}

def s_chiffre(p):
    "Vidéos chiffrées de bout en bout, une coupure de 5 s, assemblées avec la clé de secours"
    with Banc(p) as b:
        cp = open(f'{B}/pc.cp').read().strip(); k = json.loads(b.sh(['env', '-i', 'java', '-cp', cp, 'org.temoin.CleTest']).splitlines()[-1])
        open(f'{b.r}/pc/cle', 'w').write(k['secrete']); b.pc('--cle-fichier', f'{b.r}/pc/cle')
        q = b.tel(10, chiffre=k['publique']); b.a(6); b.lien(coupe=1); b.a(11); b.lien(coupe=0); b.signal()
        r = bilan(b, q, 10); d = f'{b.r}/pc/reception/Temoin/{PRISE}/morceaux'; r['stocke_chiffre'] = all(f.endswith('.age') for f in os.listdir(d) if f.startswith('seg_')); r['ok'] = r['ok'] and r['stocke_chiffre']; return r

TOUS = {k[2:]: f for k, f in list(globals().items()) if k.startswith('s_') and callable(f)}

def lancer(nom, i):
    t = time.time()
    try: r = TOUS[nom](f'b{i}')
    except Exception as e:
        r = {'ok': False, 'erreur': f'{type(e).__name__}: {e}'[:3000]}
    r.update(nom=nom, titre=TOUS[nom].__doc__, duree_essai_s=round(time.time() - t)); os.makedirs(f'{B}/resultats', exist_ok=True)
    json.dump(r, open(f'{B}/resultats/{nom}.json', 'w'), ensure_ascii=False, indent=1); return r

def resume(r):
    l, h, v = r.get('leger', {}), r.get('hd', {}), r.get('video', {})
    f = lambda x: '-' if x in (None, -1) else f'{x:.1f}'
    return f"{'OK   ' if r['ok'] else 'ÉCHEC'} {r['nom']:<21} léger méd {f(l.get('median'))} max {f(l.get('max'))} | HD méd {f(h.get('median'))} max {f(h.get('max'))} | après l'arrêt {f(r.get('apres_arret_s'))} s | vidéo {v.get('etat')} {v.get('images')} img | {r.get('chemin') or ''} {('perdu %s s' % r['perdu_s']) if 'perdu_s' in r else ''} {('reprise en %s s' % r['reprises_s']) if 'reprises_s' in r else ''} {r.get('erreur','')}"

if __name__ == '__main__':
    noms = sys.argv[1:] or [n for n in TOUS if n != 'coupures_sans_veille']; signal.signal(signal.SIGTERM, lambda *a: sys.exit(1))
    with cf.ThreadPoolExecutor(int(os.environ.get('PARALLELE', 3))) as ex:
        for f in cf.as_completed([ex.submit(lancer, n, i) for i, n in enumerate(noms)]): print(resume(f.result()), flush=True)
