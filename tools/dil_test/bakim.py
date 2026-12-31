"""Bakım sürümü: ekran kilidi olan telefon yeniden açılınca, kilit HİÇ açılmadan engelleme, soru, konum ve SMS çalışıyor mu?"""
import json, os, re, subprocess, time
import xml.etree.ElementTree as ET
PKG = 'app.wearenear.deneme'; APK = 'app/build/outputs/apk/deneme/debug/app-deneme-debug.apk'; OUT = 'ekranlar'; os.makedirs(OUT, exist_ok=True)
SAFE, STRANGER, STRANGER2 = '5550100101', '5550177042', '5550177043'; API = int(os.environ.get('API', 34))
PREF = f'/data/user_de/0/{PKG}/shared_prefs/guvenli_hat.xml'
log = [f"API {API}"]; bad = 0
def adb(*a, t=180):
    r = subprocess.run(['adb', *a], capture_output=True, timeout=t); return (r.stdout + r.stderr).decode('utf8', 'replace')
def sh(c): return adb('shell', c)
def say(s): log.append(s); print(s, flush=True)
def ok(c, what):
    global bad; bad += not c; say(f"  {'OK  ' if c else 'HATA'} {what}"); return c
def root(): adb('root'); time.sleep(3); adb('wait-for-device')
def boot():
    adb('wait-for-device')
    for _ in range(120):
        if sh('getprop sys.boot_completed').strip() == '1' and 'package:' in sh('pm path android'): break
        time.sleep(2)
    time.sleep(8); root()
def locked(): return 'RUNNING_LOCKED' in sh('dumpsys activity users | grep -i state')
def snap(n): open(f'{OUT}/{n}.png', 'wb').write(subprocess.run(['adb', 'exec-out', 'screencap', '-p'], capture_output=True).stdout)
def pval(k):
    try:
        for e in ET.fromstring(sh(f'cat {PREF}')):
            if e.get('name') == k: return e.text if e.tag == 'string' else e.get('value')
    except Exception: return None
def events(): return json.loads(pval('events') or '[]')
def sms(): return [l for l in sh('content query --uri content://sms --projection body').splitlines() if 'body=' in l]
def dump(tag, n=0):
    say(f'    -- {tag}: SMS {len(sms())}'); [say('       SMS ' + x[-230:]) for x in sms()[:14]]; [say('       olay ' + e) for e in events()[:22]]
def sent():
    '''Şebekenin onayladığı mesajlar: "✉ SMS gitti" sayısı'''
    return sum('✉ SMS gitti' in e for e in events())
def ev(*w): return any(all(x.casefold() in e.casefold() for x in w) for e in events())
def radio(): return len(re.findall(r'> (?:RIL_REQUEST_)?(?:IMS_)?SEND_SMS', adb('logcat', '-d', '-b', 'radio')))
def ring(): return 'mCallState=1' in sh('dumpsys telephony.registry')
def call(num, want, what):
    adb('emu', 'gsm', 'call', num); time.sleep(9); r = ring()
    ok(r == want, f"{what}: {'çaldı' if r else 'engellendi'} (kilitli: {locked()})"); adb('emu', 'gsm', 'cancel', num); time.sleep(5)
def contact(name, num):
    ids = []
    for acc in ('--bind account_type:n: --bind account_name:n:', '--bind account_type:s:deneme --bind account_name:s:deneme'):
        sh('content insert --uri content://com.android.contacts/raw_contacts ' + acc)
        ids = re.findall(r'_id=(\d+)', sh('content query --uri content://com.android.contacts/raw_contacts --projection _id'))
        if ids: break
    i = ids[-1]
    sh(f"content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:{i} --bind mimetype:s:vnd.android.cursor.item/name --bind data1:s:'{name}'")
    sh(f"content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:{i} --bind mimetype:s:vnd.android.cursor.item/phone_v2 --bind data1:s:{num} --bind data2:i:2")
def setprefs(d):
    sh(f'am force-stop {PKG}'); time.sleep(1); r = ET.fromstring(sh(f'cat {PREF}'))
    for k, (kind, v) in d.items():
        for e in [e for e in r if e.get('name') == k]: r.remove(e)
        e = ET.SubElement(r, kind, name=k)
        if kind == 'string': e.text = v
        else: e.set('value', str(v))
    open('/tmp/p.xml', 'wb').write(ET.tostring(r, encoding='utf-8', xml_declaration=True))
    own = sh(f'stat -c %u:%g {PREF}').strip(); adb('push', '/tmp/p.xml', '/data/local/tmp/p.xml'); sh(f'cat /data/local/tmp/p.xml > {PREF}; chown {own} {PREF}; restorecon {PREF}')
def wait(f, sec, what):
    t = time.time()
    while time.time() - t < sec:
        if f(): return ok(True, f'{what} ({int(time.time() - t)} sn)')
        time.sleep(5)
    return ok(False, what)
def has(*w): return any(all(x.casefold() in m.casefold() for x in w) for m in sms())
try:
    boot(); sh('settings put secure location_mode 3'); adb('emu', 'geo', 'fix', '32.85', '39.92'); contact('Emma', SAFE)
    say(adb('install', '-g', APK).strip()[-10:]); sh(f'pm grant {PKG} android.permission.ACCESS_BACKGROUND_LOCATION'); sh(f'appops set {PKG} GET_USAGE_STATS allow'); sh(f'dumpsys deviceidle whitelist +{PKG}')
    start = f'am start -n {PKG}/com.guvenlihat.MainActivity'; sh(start); time.sleep(6)
    sh(f'cmd role add-role-holder android.app.role.DIALER {PKG}'); time.sleep(3)
    ok('<map' in sh(f'cat {PREF}'), 'ayarlar kilitliyken de okunabilen bölümde'); ok('No such' in sh(f'ls /data/data/{PKG}/shared_prefs/guvenli_hat.xml'), 'eski yerde ayar dosyası kalmadı')
    now = int(time.time() * 1000)
    setprefs({'language': ('string', 'tr'), 'setup_done': ('boolean', 'true'), 'consent_at': ('long', 1700000000000), 'notify_method': ('string', 'SMS'),
        'safe_contacts': ('string', json.dumps([{'name': 'Emma', 'number': SAFE}])), 'checkin_auto_call': ('boolean', 'true')})
    sh(start); time.sleep(8); sh('input keyevent 3')
    if not os.environ.get('DIL'):
        call(STRANGER, False, 'kilit yokken yabancı'); call(SAFE, True, 'kilit yokken kayıtlı'); ok(has(STRANGER), 'engelleme SMS gitti')
        say(sh('locksettings set-pin 1234').strip())
        now = int(time.time() * 1000)
        setprefs({'inactivity_quick': ('boolean', 'true'), 'quick_until': ('long', now + 7200000), 'last_activity_at': ('long', now), 'location_enabled': ('boolean', 'true'),
            'location_start': ('int', 0), 'location_end': ('int', 0), 'location_interval': ('int', 1), 'last_location_sent': ('long', 0), 'boot_alert': ('boolean', 'true')})
        sh(start); time.sleep(5); sh('input keyevent 3'); time.sleep(2); say('  hareketsizlik anahtarları: ' + str([l.strip()[:70] for l in sh(f'cat {PREF}').splitlines() if 'last_' in l]))
        sh('content delete --uri content://sms'); time.sleep(5); s0 = sent(); adb('reboot'); time.sleep(15); boot(); adb('emu', 'geo', 'fix', '32.85', '39.92')
        ok(locked(), 'YENİDEN AÇILDI, ekran kilidi hiç açılmadı')
        say('  alarmlar: ' + str(sh(f'dumpsys alarm | grep -c "{PKG}"').strip()))
        wait(lambda: ev('yeniden açıldı') and sent() > s0, 180, 'KİLİTLİ: açılış haberini şebeke aldı')
        s1 = sent(); call(STRANGER2, False, 'KİLİTLİ: yabancı'); wait(lambda: ev(STRANGER2) and sent() > s1, 30, 'KİLİTLİ: engelleme haberini şebeke hemen aldı'); call(SAFE, True, 'KİLİTLİ: kayıtlı')
        s2 = sent(); dump('soru öncesi')
        if wait(lambda: 'CheckInActivity' in sh('dumpsys activity activities | grep -iE "ResumedActivity|topResumed"'), 540, 'KİLİTLİ: "İyi misiniz?" ekranı kendiliğinden açıldı'):
            time.sleep(2); snap('kilitli-soru'); ok(locked(), 'hâlâ kilitli')
        wait(lambda: ev('sesli soruldu') and sent() >= s2 + 2, 480, 'KİLİTLİ: cevap yok, konumlu SMS ve düzenli konum SMS şebekece alındı'); ok(ev('sesli soruldu', 'maps.google', 'hemen arayın'), 'mesajda harita ve "hemen arayın" var'); ok(ev('📍 Konum ('), 'düzenli konum mesajı var'); say(f'      radyo kaydındaki SMS isteği: {radio()} | gitmedi: ' + str([e for e in events() if 'gitmedi' in e]))
        ok(locked(), 'bütün bunlar kilit açılmadan oldu'); dump('kilitliyken')
        n = len(sms()); sh('input keyevent 224'); time.sleep(1); sh('wm dismiss-keyguard'); time.sleep(2); sh('input text 1234'); sh('input keyevent 66'); time.sleep(20)
        ok(not locked(), 'kilit açıldı'); wait(lambda: has('tekrar kullan'), 60, 'kilit açılınca "telefon tekrar kullanılıyor" gitti')
        ok(sum('📱' in m for m in events()) == 1, 'açılış haberi yalnız bir kez yazıldı'); ok(sum(STRANGER2 in m for m in events()) == 1, 'engelleme haberi yalnız bir kez yazıldı')
        call(STRANGER, False, 'kilit açıldıktan sonra yabancı'); call(SAFE, True, 'kilit açıldıktan sonra kayıtlı')
        # Şebeke yokken mesaj kaybolmasın
        setprefs({'inactivity_quick': ('boolean', 'false'), 'last_location_sent': ('long', 0), 'checkin_stage': ('int', 0)}); sh('content delete --uri content://sms'); sh('cmd connectivity airplane-mode enable'); time.sleep(12)
        sh(start); time.sleep(3); sh('input keyevent 3'); sh(f'am broadcast -a com.guvenlihat.CARE_TICK -n {PKG}/com.guvenlihat.CareReceiver'); time.sleep(25)
        ok('Konum (' in (pval('outbox') or ''), 'şebeke yok: mesaj bekletiliyor'); sh('cmd connectivity airplane-mode disable'); wait(lambda: has('Konum ('), 200, 'şebeke gelince mesaj gitti'); dump('son')
    else:
        # Diller: ayar sayfası ve soru ekranı
        words = {'tr': ('⚙ Hareketsizlik ve konum ayarları', 'İYİYİM'), 'en': ('⚙ Inactivity and location settings', "I'M OK"), 'ar': ('⚙ إعدادات عدم الاستخدام والموقع', 'أنا بخير')}
        def nodes():
            sh('uiautomator dump /sdcard/u.xml'); x = adb('exec-out', 'cat', '/sdcard/u.xml')
            try: return [(n.get('text') or '', list(map(int, re.findall(r'-?\d+', n.get('bounds'))))) for n in ET.fromstring(x).iter('node')]
            except Exception: return []
        def pin():
            import re as _r
            x = adb('exec-out', 'cat', '/sdcard/u.xml') if sh('uiautomator dump /sdcard/u.xml') else ''
            try: f = [list(map(int, _r.findall(r'-?\d+', n.get('bounds')))) for n in ET.fromstring(x).iter('node') if n.get('class') == 'android.widget.EditText']
            except Exception: f = []
            for b in f[:2]: sh(f'input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}'); time.sleep(1); sh('input text 1234')
            if f:
                sh('input keyevent 4'); time.sleep(1); bt = [b for s, b in nodes() if b and s and b[3]-b[1] > 90 and b[1] > f[min(len(f),2)-1][3]-5]
                if bt: sh(f'input tap {(bt[0][0]+bt[0][2])//2} {(bt[0][1]+bt[0][3])//2}'); time.sleep(3)
        for lang, (page, button) in words.items():
            setprefs({'language': ('string', lang), 'inactivity_hours': ('int', 6), 'sleep_start': ('int', 22), 'location_enabled': ('boolean', 'true'), 'daily_check_hour': ('int', 10)}); sh(f'am start -n {PKG}/com.guvenlihat.SettingsActivity'); time.sleep(5); hit = None
            pin()
            for _ in range(8):
                hit = next((b for s, b in nodes() if page in s), None)
                if hit: break
                sh('input swipe 540 1700 540 900 400'); time.sleep(1)
            snap(f'dil-{lang}-0')
            if ok(hit is not None, f'{lang}: sayfanın düğmesi bulundu'):
                sh(f'input tap {(hit[0]+hit[2])//2} {(hit[1]+hit[3])//2}'); time.sleep(2)
                def press(f, what):
                    h = next((b for t, b in nodes() if f(t)), None)
                    if h: sh(f'input tap {(h[0]+h[2])//2} {(h[1]+h[3])//2}'); time.sleep(2)
                    else: ok(False, f'{lang}: {what} bulunamadı')
                press(lambda t: t == '+', 'artı'); ok(pval('inactivity_hours') == '7', f'{lang}: + ile 7 saat seçildi')
                press(lambda t: '22:00' in t, 'yatış saati'); snap(f'dil-{lang}-saat'); press(lambda t: t == '23:00', '23:00'); ok(pval('sleep_start') == '23', f'{lang}: yatış 23:00 yapıldı')
                for n in range(1, 5): snap(f'dil-{lang}-{n}'); sh('input swipe 540 1900 540 500 500'); time.sleep(1.2)
            sh('input keyevent 3'); sh(f'am start -n {PKG}/com.guvenlihat.CheckInActivity --ez test true'); time.sleep(3); snap(f'dil-{lang}-soru')
            ok(any(button in s for s, b in nodes()), f'{lang}: soru ekranındaki düğme kendi dilinde'); sh(f'am force-stop {PKG}')
        # Kilitliyken İYİYİM düğmesi
        sh('locksettings set-pin 1234'); setprefs({'language': ('string', 'tr'), 'inactivity_hours': ('int', 12)}); sh(start); time.sleep(5); adb('reboot'); time.sleep(15); boot()
        ok(locked(), 'yeniden açıldı, kilitli'); sh(f'am broadcast -a com.guvenlihat.CHECKIN_TEST -n {PKG}/com.guvenlihat.CheckInReceiver'); time.sleep(12); hit = next((b for s, b in nodes() if s == 'İYİYİM'), None) or [0, 1600, 1080, 2050]; snap('kilitli-iyiyim'); say('  öndeki: ' + sh('dumpsys activity activities | grep -iE "topResumed" | head -2').strip()[:160])
        if ok('CheckInActivity' in sh('dumpsys activity activities | grep -iE "ResumedActivity"'), 'KİLİTLİ: soru ekranı'): sh(f'input tap {(hit[0]+hit[2])//2} {(hit[1]+hit[3])//2}'); time.sleep(6)
        ok(ev('İyiyim düğmesine basıldı'), 'KİLİTLİ: İYİYİM düğmesi çalıştı'); ok(ev('diye soruldu', 'düğmesine bastı'), 'KİLİTLİ: aileye "bastı" haberi'); ok(pval('checkin_stage') == '0' and locked(), 'soru bitti, telefon hâlâ kilitli'); dump('İYİYİM')
except Exception:
    import traceback; bad += 1; say(traceback.format_exc()[-1500:])
say(f'SONUÇ: {bad} hata')
open(f'{OUT}/sonuc.txt', 'w', encoding='utf8').write('\n'.join(log) + '\n\nÇÖKME:\n' + adb('logcat', '-d', '-b', 'crash')[-5000:])
