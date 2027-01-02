"""Yayındaki kurulum: sıfırdan, izin verilmeden kurulur; Android'in açtığı her pencere ve kendiliğinden verdiği izinler yazılır."""
import io, os, re, subprocess, time
import xml.etree.ElementTree as ET
from PIL import Image
PKG = 'app.wearenear'; APK = 'app/build/outputs/apk/play/debug/app-play-debug.apk'; OUT = 'ekranlar'; os.makedirs(OUT, exist_ok=True)
API = int(os.environ['API']); log = [f'API {API}']; no = 0
def adb(*a, b=False, t=180):
    r = subprocess.run(['adb', *a], capture_output=True, timeout=t); return r.stdout if b else (r.stdout + r.stderr).decode('utf8', 'replace')
def sh(c): return adb('shell', c)
def say(s): log.append(s); print(s, flush=True)
def boot():
    adb('wait-for-device')
    for _ in range(120):
        if sh('getprop sys.boot_completed').strip() == '1' and 'package:' in sh('pm path android'): break
        time.sleep(2)
    time.sleep(20)
def root(): adb('root'); time.sleep(3); adb('wait-for-device')
def dump():
    for _ in range(6):
        sh('uiautomator dump /sdcard/u.xml')
        try: return [(n.get('text') or '', n.get('class'), list(map(int, re.findall(r'-?\d+', n.get('bounds')))), n.get('package')) for n in ET.fromstring(adb('exec-out', 'cat', '/sdcard/u.xml')).iter('node')]
        except Exception: time.sleep(1)
    return []
def snap(name):
    global no
    no += 1; im = Image.open(io.BytesIO(adb('exec-out', 'screencap', '-p', b=True))).convert('RGB'); im.resize((360, int(im.height * 360 / im.width))).save(f'{OUT}/{no:02d}-{name}.png')
def texts(ns): return ' | '.join(n[0].replace('\n', ' ') for n in ns if n[0])
def hit(n): b = n[2]; sh(f'input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}'); time.sleep(1.8)
def tap(*ts, part=False, tries=4):
    for _ in range(tries):
        ns = dump()
        for t in ts:
            for n in ns:
                if n[0].strip().casefold() == t.casefold() or (part and t.casefold() in n[0].casefold()): hit(n); return True
        time.sleep(1)
    say(f'  BULUNAMADI {ts}: ' + texts(dump())[:300]); snap('bulunamadi'); return False
def granted(): return sorted(set(re.findall(r'android\.permission\.(\w+): granted=true, flags', sh(f'dumpsys package {PKG}'))))
try:
    boot(); root(); sh('setprop persist.sys.locale tr-TR'); sh('setprop sys.boot_completed 0'); sh('stop'); time.sleep(3); sh('start'); boot(); root(); sh('input keyevent 82'); sh('wm dismiss-keyguard')
    say(adb('install', '-i', 'com.android.vending', APK).strip()[-10:]); sh(f'am start -n {PKG}/com.guvenlihat.MainActivity'); time.sleep(6)
    tap('Bu telefonu'); tap('Başlayalım'); snap('izin-girisi'); tap('Devam et'); snap('kime'); tap('Numarayı yaz')
    e = [n for n in dump() if n[1] == 'android.widget.EditText'][-2:]
    hit(e[0]); sh('input text Emma'); hit([n for n in dump() if n[1] == 'android.widget.EditText'][-1]); sh('input text 5550100101'); time.sleep(1); tap('Ekle'); time.sleep(1); snap('baslat')
    say(f'  telefon uygulaması olmadan önce verilen: {granted()}'); tap('Başlat'); time.sleep(3); n = 0; seen = 0; pin = False
    for _ in range(14):
        ns = dump(); sysw = [x for x in ns if x[3] and x[3] != PKG and 'systemui' not in x[3]]
        if sysw:
            n += 1; say(f'  PENCERE {n} [{sysw[0][3].split(".")[-1]}]: {texts(sysw)[:420]}'); snap(f'pencere-{n}')
            if any('varsayılan' in x[0].casefold() for x in sysw):
                if any(x[0] == 'Yok' or 'Telefon' == x[0] for x in sysw): tap('WeAreNear'); snap('secili'); say('    seçilince: ' + texts(dump())[:500])
                tap('Varsayılan olarak ayarla', 'Varsayılanı ayarla', part=True); time.sleep(4); say(f'    sonrasında kendiliğinden verilen: {granted()}')
            elif not tap('İzin ver', 'Allow', tries=2): break
            seen = 0
        else:
            seen += 1; t = texts(ns)
            if 'PIN' in t: pin = True; break
            if seen >= 2: say('  uygulama ekranı: ' + t[:300]); snap('ara'); break
            time.sleep(1.5)
    snap('son'); say(f'  son ekran: {texts(dump())[:300]}'); say(f'  son izinler: {granted()}'); say(f'SONUÇ: {n} sistem penceresi, PIN adımına ulaştı: {pin}')
except Exception:
    import traceback; say(traceback.format_exc()[-1500:]); snap('hata')
open(f'{OUT}/sonuc.txt', 'w', encoding='utf8').write('\n'.join(log) + '\n\nÇÖKME:\n' + adb('logcat', '-d', '-b', 'crash')[-2000:])
