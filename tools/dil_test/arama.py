"""Gerçek uygulamayı (play) telefonun diline göre açar; engelleme, gelen arama, süre sınırı ve SMS'i gerçek aramalarla dener."""
import io, json, os, re, subprocess, sys, time
import xml.etree.ElementTree as ET
from PIL import Image
PKG = 'app.wearenear'; APK = 'app/build/outputs/apk/play/debug/app-play-debug.apk'; OUT = 'ekranlar'; os.makedirs(OUT, exist_ok=True)
SAFE, SAFE_INT, STRANGER, NEW = '5550100101', '+15550100101', '5550177042', '5550188099'
T = {'tr': {}}
for c in ('en', 'ar', 'de', 'fr', 'es', 'it', 'pt'): T[c] = json.load(open(f'app/src/main/assets/lang/{c}.json', encoding='utf8'))
cur = 'tr'; shots = []; log = []
def tr(k): return T[cur].get(k) or (T['en'].get(k) if cur != 'tr' else None) or k.split('§')[0]
def adb(*a, b=False, t=120):
    r = subprocess.run(['adb', *a], capture_output=True, timeout=t)
    return r.stdout if b else (r.stdout + r.stderr).decode('utf8', 'replace')
def sh(c): return adb('shell', c)
def dump():
    for _ in range(6):
        sh('uiautomator dump /sdcard/u.xml'); x = adb('exec-out', 'cat', '/sdcard/u.xml')
        try:
            return [(n.get('text') or '', n.get('class'), list(map(int, re.findall(r'-?\d+', n.get('bounds'))))) for n in ET.fromstring(x).iter('node')]
        except Exception: time.sleep(1)
    return []
def snap():
    im = Image.open(io.BytesIO(adb('exec-out', 'screencap', '-p', b=True))).convert('RGB'); shots.append(im.resize((270, int(im.height*270/im.width))))
def norm(s): return re.sub(r'[\u2066-\u2069]', '', s).strip().casefold()
def find(t, part=False, ns=None):
    for n in ns if ns is not None else dump():
        if norm(n[0]) == norm(t) or (part and norm(t) in norm(n[0])): return n
def tap(t, part=False, tries=4):
    for _ in range(tries):
        n = find(t, part)
        if n: b = n[2]; sh(f'input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}'); time.sleep(1.2); return True
        time.sleep(1)
    log.append(f'  {cur}: BULUNAMADI "{t}"'); snap(); return False
def check(ok, what): log.append(f'  {cur}: {"OK  " if ok else "HATA"} {what}'); print(log[-1], flush=True); return ok
def screen_has(k, what): snap(); return check(find(tr(k), True) is not None, what)
def boot():
    adb('wait-for-device')
    for _ in range(90):
        if sh('getprop sys.boot_completed').strip() == '1' and 'package:' in sh('pm path android'): break
        time.sleep(2)
    time.sleep(12)
def locale(tag):
    adb('root'); time.sleep(3); adb('wait-for-device')
    sh(f'setprop persist.sys.locale {tag}'); sh('setprop sys.boot_completed 0'); sh('stop'); time.sleep(3); sh('start'); boot()
    sh('input keyevent 82'); sh('wm dismiss-keyguard'); time.sleep(2)
def contact(name, num):
    sh("content insert --uri content://com.android.contacts/raw_contacts --bind account_type:n: --bind account_name:n:")
    i = re.findall(r'_id=(\d+)', sh('content query --uri content://com.android.contacts/raw_contacts --projection _id'))[-1]
    sh(f"content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:{i} --bind mimetype:s:vnd.android.cursor.item/name --bind data1:s:'{name}'")
    sh(f"content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:{i} --bind mimetype:s:vnd.android.cursor.item/phone_v2 --bind data1:s:{num} --bind data2:i:2")
PREF = f'/data/data/{PKG}/shared_prefs/guvenli_hat.xml'
def prefs(): return sh(f'cat {PREF}')
def setprefs(d):
    sh(f'am force-stop {PKG}'); time.sleep(1); root = ET.fromstring(prefs())
    for k, (kind, v) in d.items():
        for e in [e for e in root if e.get('name') == k]: root.remove(e)
        e = ET.SubElement(root, kind, name=k)
        if kind == 'string': e.text = v
        else: e.set('value', str(v))
    open('/tmp/p.xml', 'wb').write(ET.tostring(root, encoding='utf-8', xml_declaration=True))
    own = sh(f'stat -c %u:%g {PREF}').strip(); adb('push', '/tmp/p.xml', '/data/local/tmp/p.xml'); sh(f'cat /data/local/tmp/p.xml > {PREF}; chown {own} {PREF}')
def install():
    adb('uninstall', PKG); print(adb('install', '-g', APK).strip()[-40:])
def roles():
    sh(f'cmd role add-role-holder android.app.role.DIALER {PKG}')  # arayan kimliği rolü bilerek verilmez
    time.sleep(3)
def start(): sh(f'am start -n {PKG}/com.guvenlihat.MainActivity'); time.sleep(5)
def sms(): return sh('content query --uri content://sms --projection body --sort "_id DESC"')
def gsm(op, n): adb('emu', 'gsm', op, n)
def full():
    sh('content delete --uri content://com.android.contacts/raw_contacts'); sh('content delete --uri content://sms')
    contact('Emma', SAFE); install(); start()
    snap(); ns = dump()
    check(find(tr('Hangi telefonu koruyalım?'), ns=ns) is not None, 'ilk ekran telefonun dilinde, dil sorusu yok')
    tap(tr('Bu telefonu')); snap(); tap(tr('Başlayalım')); time.sleep(3); snap(); check(find(tr('SMS gönderilsin, rehberden seç')) is not None, 'kişi adımı ve yeni düğme')
    tap(tr('Diğer ayarlara geç')); time.sleep(1); snap(); check(find(tr('Android bu pencerede kamera ve mikrofonu da sayar. {0} ikisini de kullanmaz.').replace('{0}', 'WeAreNear')) is not None, 'Başlat adımında kamera ve mikrofon açıklaması')
    roles(); start()
    check('>auto<' in prefs(), 'dil telefonu izliyor')
    setprefs({'setup_done': ('boolean', 'true'), 'notify_method': ('string', 'SMS'), 'limit_minutes': ('int', 1), 'safe_contacts': ('string', json.dumps([{'name': 'Emma', 'number': SAFE}]))})
    start(); screen_has('✓ Koruma Açık', 'ana ekran, koruma açık')
    n = find(tr('Yardım'))  # 3 saniye dolmadan bırakılır, çağrı gitmez
    if n:
        b = n[2]; x, y = (b[0]+b[2])//2, (b[1]+b[3])//2; h = subprocess.Popen(['adb', 'shell', f'input swipe {x} {y} {x} {y} 2300']); time.sleep(1.4); snap(); h.wait(); time.sleep(1); sh(f'input tap {x} {y}'); time.sleep(4)
        check('body=' not in sms() and find(tr('Yardım')) is not None, 'Yardım: kısa dokunuş ve 2,3 sn basış çağrı göndermedi')
    tap(tr('Tuşlar')); sh('input tap 540 900'); snap(); sh('input keyevent 4'); time.sleep(1)
    tap(tr('⚙ Aile')); snap(); check(find('Language / Dil', True) is None, 'ayarlarda dil menüsü yok'); sh('input keyevent 4'); sh('input keyevent 3'); time.sleep(1)
    # 1) rehberde kayıtlı olmayan
    gsm('call', STRANGER); time.sleep(7); snap()
    check(find(tr('Sizi Arıyor')) is None and 'mCallState=1' not in sh('dumpsys telephony.registry'), 'rehberde kayıtlı olmayan numara çalmadı')
    log.append('    Süzgeç rolü: [' + sh('cmd role get-role-holders android.app.role.CALL_SCREENING').strip() + ']\n    ' + '\n    '.join(l[-200:] for l in sh('logcat -d | grep -iE "screening" | tail -12').splitlines()))
    gsm('cancel', STRANGER); time.sleep(4)
    want = norm(tr('Rehberde kayıtlı olmayan {0} numarası aradı, arama engellendi.').split('{0}')[0 if cur != 'tr' else 0])[:14]
    s = sms(); check(STRANGER in s, 'engelleme SMS yakına gitti'); log.append('    SMS: ' + '\n    '.join(l[:260] for l in s.splitlines()[:3]))
    # 2) rehberdeki (uluslararası yazımla)
    gsm('call', SAFE_INT); time.sleep(7); snap()
    sh(f'am start -n {PKG}/com.guvenlihat.InCallActivity'); time.sleep(2)
    screen_has('Sizi Arıyor', 'rehberdeki kişi (+1 yazımıyla) çaldı'); check(find('Emma', True) is not None, 'adı göründü')
    tap(tr('Aç')); time.sleep(3); screen_has('Görüşme Sürüyor', 'açıldı'); tap(tr('Tuşlar')); snap(); tap(tr('Kapat')); time.sleep(4)
    # 3) yeni eklenen numara, 1 dakikada kesilir, yakın aranır
    contact('Police', NEW); time.sleep(6)
    gsm('call', NEW); time.sleep(7); sh(f'am start -n {PKG}/com.guvenlihat.InCallActivity'); time.sleep(2)
    screen_has('⚠ Rehbere Yeni Eklendi', 'yeni eklenen uyarısı'); tap(tr('Aç')); time.sleep(58)
    cut = False  # uyarı, yakın açınca kaybolur; bir kez görülmesi yeter
    for _ in range(25):
        if find(tr('Bu konuşma güvenliğiniz için sonlandırıldı.'), True): cut = True; break
        time.sleep(0.6)
    snap(); check(cut, 'süre dolunca kesildi'); time.sleep(5); snap()
    check(find('Emma', True) is not None, 'yakın kendiliğinden arandı'); gsm('cancel', SAFE); time.sleep(3)
    s = sms(); log.append('    SMS: ' + '\n    '.join(l[:300] for l in s.splitlines()[:5]))
    sh('input keyevent 3')
    # 4) Yardım: 3 saniye dolunca çağrı gider
    time.sleep(3); sh('content delete --uri content://sms'); start(); n = find(tr('Yardım'))
    if n:
        b = n[2]; x, y = (b[0]+b[2])//2, (b[1]+b[3])//2; sh(f'input swipe {x} {y} {x} {y} 4000'); time.sleep(5); snap()
        check('body=' in sms(), 'Yardım: 3 saniye basınca çağrı gitti'); gsm('cancel', SAFE)
def punto():
    # Yardım kartı: dar ekran ve büyük yazıda satır kesilmesin (basılıyken de)
    setprefs({'help_sent_at': ('long', 0)})
    for size, fs in (('1080x2400', 1.0), ('1080x2400', 1.3), ('1080x2400', 1.6)):
        d = 480; sh(f'wm density {d}'); sh(f'settings put system font_scale {fs}'); time.sleep(3); sh(f'am force-stop {PKG}'); start()
        adb('exec-out', 'true'); open(f'{OUT}/punto-{fs}.png', 'wb').write(adb('exec-out', 'screencap', '-p', b=True))
        n = find(tr('Yardım')); check(n is not None, f'Yardım yazısı var ({fs})')
        if n:
            b = n[2]; x, y = (b[0]+b[2])//2, (b[1]+b[3])//2; h = subprocess.Popen(['adb', 'shell', f'input swipe {x} {y} {x} {y} 2300']); time.sleep(1.4)
            open(f'{OUT}/punto-{fs}-basili.png', 'wb').write(adb('exec-out', 'screencap', '-p', b=True)); h.wait(); time.sleep(1)
    sh('wm density reset'); sh('settings put system font_scale 1.0'); time.sleep(3)
    # Aile sayfası: Sil düğmesi tek satır mı
    start(); tap(tr('⚙ Aile')); time.sleep(1)
    for i in range(6):
        if find(tr('Sil')): break
        sh('input swipe 540 1700 540 900 500'); time.sleep(1.2)
    open(f'{OUT}/sil.png', 'wb').write(adb('exec-out', 'screencap', '-p', b=True)); sh('input keyevent 4'); sh('input keyevent 3')
def pick():
    # İlk kurulumda "rehberden seç": telefonun kişi ekranı; o ekran yoksa izin ve kendi listemiz
    contact('Emma', SAFE); C = ['com.google.android.contacts', 'com.android.contacts']
    for own in (False, True):
        for p in C: sh(f'pm {"disable-user --user 0" if own else "enable"} {p}')
        adb('uninstall', PKG); adb('install', APK); start(); tap(tr('Bu telefonu')); tap(tr('Başlayalım')); time.sleep(3)
        tap(tr('SMS gönderilsin, rehberden seç')); time.sleep(5); snap()
        if own:
            for w in ('Allow', 'İzin ver', 'İZİN VER'):
                n = find(w)
                if n: b = n[2]; sh(f'input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}'); break
            time.sleep(4); snap()
        log.append('    öndeki: ' + sh('dumpsys activity activities | grep -iE topResumed | head -1').strip()[:140])
        check(own or find('İzin verme') is None, 'araya izin penceresi girmedi')
        for w in ('Skip', 'Atla', 'Not now', 'Şimdi değil'):
            n = find(w)
            if n: b = n[2]; sh(f'input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}'); time.sleep(3)
        tap('Emma', True); time.sleep(4); snap()
        check(find(tr('Güvenli kişi ekle')) is None, 'elle yazma penceresi çıkmadı')
        check(SAFE in re.sub(r'[^0-9]', '', prefs()), 'kişi rehberden eklendi ' + ('(kendi listemiz)' if own else '(telefonun ekranı)'))
    for p in C: sh(f'pm enable {p}')
def lost():
    # 5) koruma kapanınca günlük kontrol: telefonda bildirim, aileye bir mesaj
    sh('input keyevent 3'); sh('content delete --uri content://sms')
    start(); log.append('    SMS izni önce: ' + ' '.join(sh(f'dumpsys package {PKG} | grep -E "(SEND_SMS|POST_NOTIFICATIONS|READ_CONTACTS|READ_CALL_LOG): granted"').split()))
    sh(f'cmd role add-role-holder android.app.role.DIALER com.google.android.dialer'); sh('cmd role add-role-holder android.app.role.DIALER com.android.dialer'); time.sleep(4)
    log.append('    SMS izni sonra: ' + ' '.join(sh(f'dumpsys package {PKG} | grep -E "(SEND_SMS|POST_NOTIFICATIONS|READ_CONTACTS|READ_CALL_LOG): granted"').split()) + ' | ' + sh('cmd role get-role-holders android.app.role.DIALER').strip())
    for _ in range(2): sh(f'am broadcast -a com.guvenlihat.DAILY_CHECK -n {PKG}/com.guvenlihat.CareReceiver'); time.sleep(6)
    s = sms(); log.append('    SMS: ' + s[:300]); log.append('    SMS sayısı: ' + str(s.count('body=')))
    check(tr('Koruma şu an kapalı') in sh('dumpsys notification --noredact'), 'koruma kapanınca telefonda bildirim çıktı')
    sh('cmd statusbar expand-notifications'); time.sleep(2); snap(); sh('cmd statusbar collapse'); start(); snap(); check(find(tr('Kuruluma devam et')) is not None, 'ana ekranda düğme var')
    tap(tr('Aramalar')); snap(); sh('input keyevent 4'); time.sleep(1); tap(tr('Rehber')); snap(); sh('input keyevent 4')
    tap(tr('Kuruluma devam et')); time.sleep(2); snap()
def save(name):
    global shots
    W = 8; H = max(s.height for s in shots); im = Image.new('RGB', (W*276, -(-len(shots)//W)*(H+6)), 'white')
    for j, s in enumerate(shots): im.paste(s, (j % W*276, j//W*(H+6)))
    im.save(f'{OUT}/{name}.jpg', quality=82); shots = []
try:
    boot(); sh('settings put global heads_up_notifications_enabled 1')
    AD = os.environ['TUR']
    if AD.startswith('ulke'):
        # Her ülkenin numara biçimi: cep rehberde yerel yazılı, ülke kodlu arar; sabit hat rehberde ülke kodlu, yerel arar
        cur = 'en'; locale('en-US'); D = json.load(open('tools/dil_test/numaralar.json')); keys = list(D); keys = keys[::2] if AD.endswith('1') else keys[1::2]
        install(); start(); roles(); start(); setprefs({'setup_done': ('boolean', 'true'), 'notify_method': ('string', 'NONE')})
        ringing = lambda: 'mCallState=1' in sh('dumpsys telephony.registry')
        for c in keys:
            sh(f'setprop gsm.sim.operator.iso-country {c}'); sh(f'setprop gsm.operator.iso-country {c}'); sh('am force-stop com.android.providers.contacts'); sh(f'am force-stop {PKG}')
            sh('content delete --uri content://com.android.contacts/raw_contacts'); (cy, ci), (sy, si) = D[c]['cep'], D[c]['sabit']
            contact('Cep', cy); contact('Sabit', "'" + si + "'"); 
            setprefs({'safe_contacts': ('string', json.dumps([{'name': 'Cep', 'number': cy}, {'name': 'Sabit', 'number': si}]))}); start(); time.sleep(2); sh('input keyevent 3')
            iso = sh('getprop gsm.sim.operator.iso-country').strip()
            for what, num, want in (('cep', ci, True), ('sabit', sy, True), ('yabancı', ci[:-3] + ('777' if ci[-3:] != '777' else '444'), False)):
                gsm('call', num); r = False
                for _ in range(8 if want else 5):
                    time.sleep(1); r = ringing()
                    if r: break
                check(r == want, f"{c} ({iso}) {what} {num}: {'çaldı' if r else 'engellendi'}"); gsm('cancel', num); time.sleep(2)
    elif AD != 'diger':
        cur = AD[:2]; log.append(AD); locale(AD); full(); punto(); lost(); save(AD)
    else:
        cur = 'tr'; locale('tr-TR'); pick(); log.append('Güncelleme: önceden Türkçe kurulmuş, telefon İngilizce'); locale('tr-TR'); install(); start(); tap(tr('Bu telefonu')); tap(tr('Başlayalım')); roles()
        setprefs({'language': ('string', ''), 'setup_done': ('boolean', 'true')}); locale('en-US'); start(); screen_has('✓ Koruma Açık', 'Türkçe kaldı')
        for r in ('DIALER', 'CALL_SCREENING'): sh(f'cmd role remove-role-holder android.app.role.{r} {PKG}')
        log.append('Felemenkçe telefon (ABD hattı)'); cur = 'en'; locale('nl-NL'); install(); start(); screen_has('Hangi telefonu koruyalım?', 'İngilizce açıldı')
        log.append('Uygulama dili telefon ayarından Arapça yapılır'); cur = 'ar'; sh(f'cmd locale set-app-locales {PKG} --user 0 --locales ar'); time.sleep(2); sh(f'am force-stop {PKG}'); start(); screen_has('Hangi telefonu koruyalım?', 'Arapça açıldı')
        save('diger')
except Exception as e:
    import traceback; log.append(traceback.format_exc()[-1500:]); shots and save('hata')
crash = adb('logcat', '-d', '-b', 'crash')
open(f'{OUT}/sonuc.txt', 'w', encoding='utf8').write('\n'.join(log) + '\n\nÇÖKME KAYDI:\n' + crash[-5000:])
