"""Dil gösterimi APK'sını öykünücüde 13 dilde baştan sona gezer; her dil için ekran görüntülerini birleştirir."""
import json, os, re, subprocess, sys, time, io
import xml.etree.ElementTree as ET
from PIL import Image
PKG = 'app.wearenear.dil'; OUT = 'ekranlar'; os.makedirs(OUT, exist_ok=True)
LANGS = [('en','English'),('de','Deutsch'),('fr','Français'),('es','Español'),('it','Italiano'),('pt','Português'),('ar','العربية'),
         ('ur','اردو'),('hi','हिन्दी'),('bn','বাংলা'),('ja','日本語'),('ko','한국어'),('tr','Türkçe')]
SEC = os.environ.get('DILLER', '').split()
if SEC: LANGS = [l for l in LANGS if l[0] in SEC or l[0] == 'en']
T = {c: ({} if c == 'tr' else json.load(open(f'app/src/main/assets/lang/{c}.json', encoding='utf8'))) for c, _ in LANGS}
cur = 'en'; shots = []; log = []
def tr(k, *a):
    s = T[cur].get(k) or (T['en'].get(k) if cur != 'tr' else None) or k.split('§')[0]
    for i, v in enumerate(a): s = s.replace('{%d}' % i, str(v))
    return s
def adb(*a, b=False):
    r = subprocess.run(['adb', *a], capture_output=True, timeout=90)
    return r.stdout if b else r.stdout.decode('utf8', 'replace')
def dump():
    for _ in range(6):
        adb('shell', 'uiautomator', 'dump', '/sdcard/u.xml')
        x = adb('exec-out', 'cat', '/sdcard/u.xml')
        try:
            out = []
            for n in ET.fromstring(x[x.index('<?xml'):] if '<?xml' in x else x).iter('node'):
                b = list(map(int, re.findall(r'-?\d+', n.get('bounds'))))
                out.append((n.get('text') or '', n.get('class'), b, n.get('package')))
            return out
        except Exception: time.sleep(1)
    raise SystemExit('ekran okunamadı')
def snap():
    im = Image.open(io.BytesIO(adb('exec-out', 'screencap', '-p', b=True))).convert('RGB')
    shots.append(im.resize((270, int(im.height * 270 / im.width))))
def norm(s): return re.sub(r'[\u2066-\u2069]', '', s).strip().casefold()
def find(ns, text, part=False):
    t = norm(text)
    for n in ns:
        if n[2][3] - n[2][1] > 8 and (norm(n[0]) == t or (part and t in norm(n[0]))): return n
def tapn(n):
    b = n[2]; adb('shell', 'input', 'tap', str((b[0]+b[2])//2), str((b[1]+b[3])//2)); time.sleep(1.1)
def swipe(up=True):
    a, b = ('1700', '700') if up else ('700', '1700')
    adb('shell', 'input', 'swipe', '540', a, '540', b, '250'); time.sleep(.9)
def tap(text, part=False, scroll=0):
    for i in range(scroll + 1):
        n = find(dump(), text, part)
        if n: tapn(n); return True
        if i < scroll: swipe()
    log.append(f'{cur}: BULUNAMADI "{text}"'); snap(); return False
def back(): adb('shell', 'input', 'keyevent', '4'); time.sleep(1)
def wizard():
    keys = ['✓ İzin verildi', 'Devam et', 'Başlat', 'SMS gönderilsin, rehberden seç', 'Otomatik başlatmayı aç', 'İzinleri aç', '✓ Yaptım', 'İzin ver', 'Kaydet', 'Diğer ayarlara geç']
    for step in range(22):
        ns = dump()
        if find(ns, tr('Kişi Seçin')):
            snap(); n = next(n for n in ns if '000 555 01 01' in n[0]); tapn(n); continue
        snap()
        if find(ns, tr('✓ Koruma açık')): return True
        ed = [n for n in ns if n[1] == 'android.widget.EditText']
        if len(ed) == 2:
            for e in range(2):
                f = [n for n in dump() if n[1] == 'android.widget.EditText']
                tapn(f[e]); adb('shell', 'input', 'text', '1234'); back(); time.sleep(.5)
        done = False
        for s in range(2):
            for k in keys:
                n = find(ns, tr(k))
                if n: tapn(n); done = True; break
            if done: break
            swipe(); ns = dump()
        if not done: log.append(f'{cur}: kurulumda takıldı'); return False
    log.append(f'{cur}: kurulum bitmedi'); return False
def tour(first):
    ns = dump(); snap()
    if not find(ns, tr('Hangi telefonu koruyalım?')): log.append(f'{cur}: ilk soru ekranı gelmedi')
    if first:
        tap(tr('Yakınımın telefonunu')); snap(); tap(tr('Linki gönder')); snap(); tap(tr('Tamam'))
    tap(tr('Bu telefonu')); snap(); tap(tr('Başlayalım'))
    if not wizard(): return False
    tap(tr('Tamam'), scroll=1); time.sleep(1); snap()
    for k in ('Rehber', 'Aramalar', 'Tuşlar'):
        tap(tr(k)); time.sleep(1); snap(); tap(tr('Geri'), scroll=1)
    tap(tr('⏳  Arama Bekliyorum')); snap(); back()
    tap(tr('⚙ Aile')); snap()
    n = [n for n in dump() if n[1] == 'android.widget.EditText']
    if n: tapn(n[0]); adb('shell', 'input', 'text', '9999'); back()
    tap(tr('Giriş')); snap()
    if first or cur in ('ar', 'hi'):
        for _ in range(9): swipe(); snap()
        for _ in range(12): swipe(False)
    return True
adb('shell', 'am', 'start', '-n', f'{PKG}/com.guvenlihat.MainActivity'); time.sleep(6)
snap(); tap('English', True)
for i, (c, name) in enumerate(LANGS):
    if i:
        n = find(dump(), dict(LANGS)[LANGS[i-1][0]] + '   ▾', True)
        if not n: log.append(f'{cur}: dil düğmesi yok'); snap(); break
        tapn(n)
        for _ in range(3):
            m = find(dump(), name, True)
            if m: break
            adb('shell', 'input', 'swipe', '540', '1500', '540', '900', '300'); time.sleep(.8)
        if not m: log.append(f'{c}: listede yok'); break
        cur = c; tapn(m); time.sleep(2)
    ok = tour(i == 0); pk = {n[3] for n in dump()}
    log.append(f'{c}: {"TAMAM" if ok else "HATA"}, {len(shots)} ekran, {pk}')
    W = 8; H = max(s.height for s in shots); R = -(-len(shots)//W)
    im = Image.new('RGB', (W*276, R*(H+6)), 'white')
    for j, s in enumerate(shots): im.paste(s, (j % W*276, j//W*(H+6)))
    im.save(f'{OUT}/{c}.jpg', quality=80); shots = []
    print(log[-1], flush=True)
    if not ok: break
crash = adb('logcat', '-d', '-b', 'crash')
open(f'{OUT}/sonuc.txt', 'w', encoding='utf8').write('\n'.join(log) + '\n\nÇÖKME KAYDI:\n' + crash[-6000:])
print('\n'.join(log), '\n', crash[-3000:])
