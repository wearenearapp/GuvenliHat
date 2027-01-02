"""Hafif başlangıç: hiçbir izin vermeden, yalnız arama süzme göreviyle. Kayıtlı kişi çalmalı, kayıtlı olmayan engellenmeli."""
import io, os, re, subprocess, time
import xml.etree.ElementTree as ET
from PIL import Image
PKG = 'app.wearenear.hafif'; APK = 'app/build/outputs/apk/hafif/debug/app-hafif-debug.apk'; OUT = 'ekranlar'; os.makedirs(OUT, exist_ok=True)
API = int(os.environ['API']); SAFE, SAFE_INT, S1, S2, S3 = '5550100101', '+15550100101', '5550177042', '5550177043', '5550177044'
log = [f'API {API}']; bad = 0; no = 0
def adb(*a, b=False, t=180):
    r = subprocess.run(['adb', *a], capture_output=True, timeout=t); return r.stdout if b else (r.stdout + r.stderr).decode('utf8', 'replace')
def sh(c): return adb('shell', c)
def say(s): log.append(s); print(s, flush=True)
def check(ok, what):
    global bad
    bad += not ok; say(f"  {'OK  ' if ok else 'HATA'} {what}"); return ok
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
        try: return [(n.get('text') or '', list(map(int, re.findall(r'-?\d+', n.get('bounds'))))) for n in ET.fromstring(adb('exec-out', 'cat', '/sdcard/u.xml')).iter('node')]
        except Exception: time.sleep(1)
    return []
def snap(name):
    global no
    no += 1
    im = Image.open(io.BytesIO(adb('exec-out', 'screencap', '-p', b=True))).convert('RGB'); im.resize((360, int(im.height * 360 / im.width))).save(f'{OUT}/{no:02d}-{name}.png')
def find(t, part=False):
    for n in dump():
        if n[0].strip().casefold() == t.casefold() or (part and t.casefold() in n[0].casefold()): return n
def tap(*ts, part=False, tries=4, must=True):
    for _ in range(tries):
        for t in ts:
            n = find(t, part)
            if n: b = n[1]; sh(f'input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}'); time.sleep(1.5); return True
        time.sleep(1)
    if must: say(f'  BULUNAMADI {ts}: ' + ' | '.join(n[0] for n in dump() if n[0])[:400]); snap('bulunamadi')
    return False
def contact(name, num):
    for acc in ('--bind account_type:n: --bind account_name:n:', '--bind account_type:s:deneme --bind account_name:s:deneme'):
        sh('content insert --uri content://com.android.contacts/raw_contacts ' + acc)
        ids = re.findall(r'_id=(\d+)', sh('content query --uri content://com.android.contacts/raw_contacts --projection _id'))
        if ids: break
    i = ids[-1]
    sh(f"content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:{i} --bind mimetype:s:vnd.android.cursor.item/name --bind data1:s:'{name}'")
    sh(f"content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:{i} --bind mimetype:s:vnd.android.cursor.item/phone_v2 --bind data1:s:{num} --bind data2:i:2")
def call(num, want, what):
    adb('emu', 'gsm', 'call', num); time.sleep(9); ring = 'mCallState=1' in sh('dumpsys telephony.registry')
    check(ring == want, f"{what}: {'çaldı' if ring else 'engellendi'}"); adb('emu', 'gsm', 'cancel', num); time.sleep(5)
def total():
    m = re.search(r'name="blocked_total">(\d+)<', sh(f'cat /data/data/{PKG}/shared_prefs/guvenli_hat.xml')); return int(m.group(1)) if m else 0
def start(): sh(f'am start -n {PKG}/com.guvenlihat.MainActivity'); time.sleep(5)
def granted(): return sorted(set(re.findall(r'android\.permission\.(\w+): granted=true, flags', sh(f'dumpsys package {PKG}'))))
try:
    boot(); root(); sh('setprop persist.sys.locale tr-TR'); sh('setprop sys.boot_completed 0'); sh('stop'); time.sleep(3); sh('start'); boot(); root()
    sh('input keyevent 82'); sh('wm dismiss-keyguard'); contact('Emma', SAFE)
    say(adb('install', APK).strip()[-10:]); start(); snap('ilk'); tap('Bu telefonu'); time.sleep(1); snap('giris'); tap('Başlayalım'); time.sleep(4); snap('sistem-penceresi')
    say('  sistem penceresi: ' + ' | '.join(n[0] for n in dump() if n[0])[:500])
    tap('WeAreNear Hafif', must=False); snap('secildi'); tap('Varsayılan olarak ayarla', 'Varsayılan yap', 'Set as default'); time.sleep(3); snap('ana')
    held = PKG in sh('cmd role get-role-holders android.app.role.CALL_SCREENING')
    check(held, 'arama süzme görevi tek pencereyle verildi')
    if not held: sh(f'cmd role add-role-holder android.app.role.CALL_SCREENING {PKG}'); start()
    dialer = sh('telecom get-default-dialer').strip(); check(PKG not in dialer, f'telefon uygulaması değişmedi ({dialer})')
    check(granted() == [], f'verilen izin yok: {granted()}'); check(find('✓ Koruma Açık') is not None, 'ekranda Koruma Açık')
    sh('input keyevent 3'); call(SAFE, True, 'kayıtlı kişi'); call(SAFE_INT, True, 'kayıtlı kişi, ülke kodlu'); call(S1, False, 'kayıtlı olmayan')
    sh(f'am kill {PKG}'); time.sleep(2); say('  uygulama süreci: ' + (sh(f'pidof {PKG}').strip() or 'yok')); call(S2, False, 'uygulama kapalıyken kayıtlı olmayan'); call(SAFE, True, 'uygulama kapalıyken kayıtlı')
    check(total() == 2, f'engellenen sayısı 2 ({total()})')
    start(); snap('engellenenler'); check(find(S1, True) is not None and find(S2, True) is not None, 'iki numara da listede görünüyor')
    if API >= 33:
        check(find('Bir arama engellenince haber verelim mi?') is not None, 'bildirim sorusu'); tap('Evet, haber verin'); time.sleep(2); snap('bildirim-izni'); tap('İzin ver', 'Allow'); time.sleep(2)
        check(granted() == ['POST_NOTIFICATIONS'], f'yalnız bildirim izni: {granted()}')
    start(); snap('aile-sorusu'); check(find('Bir arama engellenince ailenize haber verelim mi?') is not None, 'fayda görülünce aile sorusu')
    sh('input keyevent 3'); call(S3, False, 'üçüncü numara'); n = sh('dumpsys notification --noredact'); check(S3 in n, 'telefonda bildirim çıktı'); sh('cmd statusbar expand-notifications'); time.sleep(2); snap('bildirim'); sh('cmd statusbar collapse')
    start(); tap('Tanıyorum, rehbere ekle', tries=2); time.sleep(3); snap('rehbere-ekle'); say('  açılan ekran: ' + ' '.join(sh('dumpsys activity activities | grep -m1 -i ResumedActivity').split())[:160]); sh('input keyevent 4'); sh('input keyevent 4'); sh('input keyevent 3')
    contact('Kargo', S1); time.sleep(3); call(S1, True, 'rehbere eklenen artık')
    start(); tap('⏳  Arama Bekliyorum', 'Arama Bekliyorum', part=True); snap('arama-bekliyorum'); tap('15 Dakika'); time.sleep(2); sh('input keyevent 3'); call(S2, True, 'Arama Bekliyorum açıkken kayıtlı olmayan'); start(); tap('Beklemeyi Bitir'); sh('input keyevent 3'); call(S2, False, 'bekleme bitince kayıtlı olmayan')
    adb('reboot'); time.sleep(15); boot(); root(); call(S2, False, 'telefon yeniden açılınca kayıtlı olmayan'); call(SAFE, True, 'telefon yeniden açılınca kayıtlı')
    t = total(); sh('input keyevent 82'); start(); tap('Evet, haber verin'); time.sleep(2); snap('tam-koruma-adimi')
    sh(f'cmd role add-role-holder android.app.role.DIALER {PKG}'); [sh(f'pm grant {PKG} android.permission.{p}') for p in ('READ_CONTACTS', 'WRITE_CONTACTS', 'CALL_PHONE', 'READ_CALL_LOG', 'READ_PHONE_STATE')]; time.sleep(3); start(); sh('input keyevent 3')
    call(S3, False, 'TAM KORUMA kayıtlı olmayan'); call(SAFE, True, 'TAM KORUMA kayıtlı'); check(total() == t + 1, f'tam korumada bir kez sayıldı ({t} → {total()})')
except Exception:
    import traceback; bad += 1; say(traceback.format_exc()[-1500:])
say(f'SONUÇ: {bad} hata'); open(f'{OUT}/sonuc.txt', 'w', encoding='utf8').write('\n'.join(log) + '\n\nÇÖKME:\n' + adb('logcat', '-d', '-b', 'crash')[-3000:])
