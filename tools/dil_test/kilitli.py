"""Ekran kilidi olan telefon yeniden açılınca, kilit HİÇ açılmadan: yabancı engellenmeli, kayıtlı kişi çalmalı."""
import json, os, re, subprocess, time
import xml.etree.ElementTree as ET
PKG = 'app.wearenear'; APK = 'app/build/outputs/apk/play/debug/app-play-debug.apk'; OUT = 'ekranlar'; os.makedirs(OUT, exist_ok=True)
SAFE, STRANGER, STRANGER2 = '5550100101', '5550177042', '5550177043'; PREF = f'/data/data/{PKG}/shared_prefs/guvenli_hat.xml'
log = [f"API {os.environ.get('API')}"]; bad = 0
def adb(*a, t=180):
    r = subprocess.run(['adb', *a], capture_output=True, timeout=t); return (r.stdout + r.stderr).decode('utf8', 'replace')
def sh(c): return adb('shell', c)
def say(s): log.append(s); print(s, flush=True)
def root(): adb('root'); time.sleep(3); adb('wait-for-device')
def boot():
    adb('wait-for-device')
    for _ in range(120):
        if sh('getprop sys.boot_completed').strip() == '1' and 'package:' in sh('pm path android'): break
        time.sleep(2)
    time.sleep(25); root()
def locked(): return 'RUNNING_LOCKED' in sh('dumpsys activity users | grep -i state') 
def sms(): return sh('content query --uri content://sms --projection body')
def call(num, want, what):
    global bad
    adb('logcat', '-c'); adb('emu', 'gsm', 'call', num); time.sleep(9)
    reg = sh('dumpsys telephony.registry'); ring = 'mCallState=1' in reg
    bad += ring != want
    say(f"  {'OK  ' if ring == want else 'HATA'} {what}: {'çaldı' if ring else 'engellendi'} | kilitli: {locked()} | süreç: {sh(f'pidof {PKG}').strip() or 'yok'}")
    for l in adb('logcat', '-d').splitlines():
        if ('SCREENING_BOUND' in l or 'SCREENING_COMPLETED' in l or 'FATAL' in l) : say('      ' + l[-200:])
    adb('emu', 'gsm', 'cancel', num); time.sleep(5)
def crashes():
    out = adb('logcat', '-d', '-b', 'crash').splitlines()
    names = [l.split('Process: ')[1][:60] for l in out if 'Process: ' in l]
    say(f"      çöken süreçler: { {n: names.count(n) for n in set(names)} }")
    k = [i for i, l in enumerate(out) if 'FATAL' in l]
    if k: say('\n'.join('        ' + l[31:230] for l in out[k[-1]:k[-1] + 14]))
    say('      telefon süreci: ' + (sh('pidof com.android.phone').strip() or 'yok') + ' | dosya kilidi: ' + sh('getprop ro.crypto.type').strip() + ' ' + sh('getprop ro.crypto.state').strip())
def contact(name, num):
    ids = []
    for acc in ('--bind account_type:n: --bind account_name:n:', '--bind account_type:s:deneme --bind account_name:s:deneme'):
        sh('content insert --uri content://com.android.contacts/raw_contacts ' + acc)
        ids = re.findall(r'_id=(\d+)', sh('content query --uri content://com.android.contacts/raw_contacts --projection _id'))
        if ids: break
    i = ids[-1]
    sh(f"content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:{i} --bind mimetype:s:vnd.android.cursor.item/name --bind data1:s:'{name}'")
    sh(f"content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:{i} --bind mimetype:s:vnd.android.cursor.item/phone_v2 --bind data1:s:{num} --bind data2:i:2")
try:
    boot(); contact('Emma', SAFE)
    if int(os.environ['API']) < 29:
        say('KARŞILAŞTIRMA, WeAreNear KURULU DEĞİL'); sh('locksettings set-pin 1234'); adb('reboot'); time.sleep(15); boot()
        call(SAFE, True, 'uygulama yokken, kilit açılmadan'); crashes(); bad = 0
        say('kilit kaldırıldı: ' + sh('locksettings clear --old 1234').strip()); adb('reboot'); time.sleep(15); boot(); sh('input keyevent 82')
    say(adb('install', '-g', APK).strip()[-10:])
    start = f'am start -n {PKG}/com.guvenlihat.MainActivity'
    sh(start); time.sleep(6); sh(f'cmd role add-role-holder android.app.role.DIALER {PKG}' if int(os.environ['API']) >= 29 else f'telecom set-default-dialer {PKG}'); time.sleep(3)
    sh(f'am force-stop {PKG}'); time.sleep(1)
    try: r = ET.fromstring(sh(f'cat {PREF}'))
    except Exception: r = ET.Element('map')
    for k, kind, v in (('setup_done', 'boolean', 'true'), ('consent_at', 'long', '1700000000000'), ('notify_method', 'string', 'SMS'), ('safe_contacts', 'string', json.dumps([{'name': 'Emma', 'number': SAFE}]))):
        for e in [e for e in r if e.get('name') == k]: r.remove(e)
        e = ET.SubElement(r, kind, name=k)
        if kind == 'string': e.text = v
        else: e.set('value', v)
    open('/tmp/p.xml', 'wb').write(ET.tostring(r, encoding='utf-8', xml_declaration=True))
    own = sh(f'stat -c %u:%g /data/data/{PKG}').strip(); adb('push', '/tmp/p.xml', '/data/local/tmp/p.xml')
    sh(f'mkdir -p /data/data/{PKG}/shared_prefs; cat /data/local/tmp/p.xml > {PREF}; chown -R {own} /data/data/{PKG}/shared_prefs; restorecon -R /data/data/{PKG}/shared_prefs')
    sh(start); time.sleep(8); sh('input keyevent 3')
    call(STRANGER, False, 'kilit yokken yabancı'); call(SAFE, True, 'kilit yokken kayıtlı')
    say('Özet dosyası: ' + re.sub(r'<string>[0-9a-f]+</string>', '<özet/>', ' '.join(sh(f'cat /data/user_de/0/{PKG}/shared_prefs/kilit_oncesi.xml').split()))[:500])
    say(sh('locksettings set-pin 1234').strip()); adb('reboot'); time.sleep(15); boot()
    before = sms().count('body=')
    say(f'YENİDEN AÇILDI, kilit açılmadı. Kullanıcı kilitli: {locked()}')
    call(STRANGER2, False, 'KİLİTLİYKEN yabancı'); call(SAFE, True, 'KİLİTLİYKEN kayıtlı'); call(STRANGER2, False, 'KİLİTLİYKEN yabancı, ikinci kez')
    crashes()
    sh('input keyevent 224'); time.sleep(1); sh('wm dismiss-keyguard'); time.sleep(2); sh('input text 1234'); sh('input keyevent 66'); time.sleep(12)
    say(f'Kilit açıldı: {not locked()}'); s = sms(); ok = STRANGER2 in s; bad += not ok
    say(f"  {'OK  ' if ok else 'HATA'} kilit açılınca aileye SMS gitti ({s.count('body=') - before} yeni)")
    time.sleep(8); n = len([x for x in sms().splitlines() if '📱' in x or 'restarted' in x or 'turned' in x]); bad += n != 1; say(f"  {'OK  ' if n == 1 else 'HATA'} açılış haberi {n} kez gitti")
    for x in sms().splitlines(): say('      SMS: ' + x[-150:])
    call(STRANGER, False, 'kilit açıldıktan sonra yabancı'); call(SAFE, True, 'kilit açıldıktan sonra kayıtlı')
    sh(start); time.sleep(4); say('Uygulama açılıyor: ' + str(PKG in sh('dumpsys activity activities | grep -m1 ResumedActivity')))
except Exception:
    import traceback; bad += 1; say(traceback.format_exc()[-1500:])
say(f'SONUÇ: {bad} hata')
open(f'{OUT}/sonuc.txt', 'w', encoding='utf8').write('\n'.join(log) + '\n\nÇÖKME:\n' + adb('logcat', '-d', '-b', 'crash')[-3000:])
