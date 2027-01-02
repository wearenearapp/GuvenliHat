"""Kurulumu gerçek kullanıcı gibi (izinler verilmeden) baştan sona gezer; eski Android sürümlerinde takılma arar."""
import io, os, re, subprocess, time
import xml.etree.ElementTree as ET
from PIL import Image
PKG='app.wearenear'; APK='app/build/outputs/apk/play/debug/app-play-debug.apk'; API=os.environ['API']; OUT='ekranlar'; os.makedirs(OUT,exist_ok=True)
shots=[]; log=[f'API {API}']
def adb(*a,b=False):
    r=subprocess.run(['adb',*a],capture_output=True,timeout=120); return r.stdout if b else (r.stdout+r.stderr).decode('utf8','replace')
def sh(c): return adb('shell',c)
def nodes():
    for _ in range(5):
        sh('uiautomator dump /sdcard/u.xml')
        try: return [(n.get('text') or '',n.get('class'),n.get('package'),list(map(int,re.findall(r'-?\d+',n.get('bounds')))),n.get('checked')) for n in ET.fromstring(adb('exec-out','cat','/sdcard/u.xml')).iter('node')]
        except Exception: time.sleep(1)
    return []
def low(s): return s.replace('İ','i').replace('I','ı').lower().strip()
def snap():
    im=Image.open(io.BytesIO(adb('exec-out','screencap','-p',b=True))).convert('RGB'); shots.append(im.resize((270,int(im.height*270/im.width))))
def hit(n): b=n[3]; sh(f'input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}'); time.sleep(2.2)
def boot():
    adb('wait-for-device')
    for _ in range(90):
        if sh('getprop sys.boot_completed').strip()=='1' and 'package:' in sh('pm path android'): break
        time.sleep(2)
    time.sleep(12)
try:
    boot(); adb('root'); time.sleep(3); adb('wait-for-device'); sh('setprop persist.sys.locale tr-TR'); sh('setprop sys.boot_completed 0'); sh('stop'); time.sleep(3); sh('start'); boot(); sh('input keyevent 82'); sh('wm dismiss-keyguard')
    log.append(adb('install',APK).strip()[-60:]); sh(f'am start -n {PKG}/com.guvenlihat.MainActivity'); time.sleep(6)
    sh('settings put secure user_setup_complete 1')
    PICK=False
    if API in ('26','28','34'):  # telefonun kendi kişi ekranından seçim
        for acc in ("--bind account_type:n: --bind account_name:n:","--bind account_type:s:yerel --bind account_name:s:yerel"):
            o=sh("content insert --uri content://com.android.contacts/raw_contacts "+acc); ids=re.findall(r'_id=(\d+)', sh('content query --uri content://com.android.contacts/raw_contacts --projection _id'))
            log.append('kişi: '+o.strip()[:80]+' '+str(ids))
            if ids: PICK=True; break
        if PICK:
            sh(f"content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:{ids[-1]} --bind mimetype:s:vnd.android.cursor.item/name --bind data1:s:Aysekizim")
            sh(f"content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:{ids[-1]} --bind mimetype:s:vnd.android.cursor.item/phone_v2 --bind data1:s:05990000000 --bind data2:i:2")
    ORDER=(['aysekizim','sms gönderilsin, rehberden seç'] if PICK else [])+['bu telefonu','başlayalım','kabul ediyorum','tamam, anladım','varsayılan olarak ayarla','varsayılan yap','izin ver','uygulamayı kullanırken','başlat','ekle','numarayı yaz','devam et','diğer ayarlara geç','✓ yaptım','kaydet','tamam']
    last=''; same=0
    for i in range(45):
        ns=nodes(); snap(); txt=' | '.join(n[0].replace('\n',' ')[:70] for n in ns if n[0])[:420]; log.append(f'{i:02d} [{(ns[0][2] if ns else "?")}] {txt}')
        same=same+1 if txt==last else 0; last=txt
        if same>=3: log.append('TAKILDI'); break
        edits=[n for n in ns if n[1]=='android.widget.EditText']
        if edits and any(low(n[0])=='ekle' for n in ns):
            hit(edits[0]); sh('input text Kizim'); edits=[n for n in nodes() if n[1]=='android.widget.EditText']; hit(edits[1]); sh('input text 05990000000'); time.sleep(1); ns=nodes()
        elif edits and any(low(n[0])=='kaydet' for n in ns):
            for k in (-2,-1): hit([n for n in nodes() if n[1]=='android.widget.EditText'][k]); sh('input text 1234')
            time.sleep(1); ns=nodes()
        radio=[n for n in ns if n[0]=='WeAreNear' and n[2] and n[2]!=PKG]
        if radio and any('varsayılan' in low(n[0]) for n in ns): hit(radio[-1]); ns=nodes()
        if i and log[-2].startswith('   → Başlat') and any(low(n[0])=='başlat' for n in ns): log.append('   !! Başlat sonrası pencere gelmedi')
        for o in ORDER:
            c=[n for n in ns if low(n[0])==o or (o=='varsayılan olarak ayarla' and low(n[0])=='varsayılan uygulamayı ayarla')]
            if c: log.append('   → '+c[-1][0]); hit(c[-1]); break
        else:
            sh('input swipe 500 1300 500 500'); time.sleep(1)
        if any(k in txt for k in ('Koruma açık','henüz açık değil')): log.append('BİTİŞ EKRANI'); snap(); break
    log.append('GÜVENLİ KİŞİ: '+' '.join(re.findall(r'safe_contacts">([^<]*)', sh(f'cat /data/data/{PKG}/shared_prefs/guvenli_hat.xml')))+' | yöntem '+' '.join(re.findall(r'notify_method">([^<]*)', sh(f'cat /data/data/{PKG}/shared_prefs/guvenli_hat.xml'))))
    log.append('Telefon uygulaması: '+(sh('dumpsys role | grep -A3 role.DIALER') if int(API)>=29 else sh('settings get secure dialer_default_application')).strip())
    if int(API)>=29: log.append('Arama süzme: '+sh('dumpsys role | grep -A3 role.CALL_SCREENING').strip())
    adb('emu','gsm','call','5550177042'); time.sleep(8); snap(); st=sh('dumpsys telephony.registry'); log.append('Yabancı arama çalıyor mu: '+str('mCallState=1' in st)); adb('emu','gsm','cancel','5550177042')
    time.sleep(3); sh(f'am start -n {PKG}/com.guvenlihat.MainActivity'); time.sleep(5); snap(); log.append('ANA EKRAN: '+' | '.join(n[0].replace('\n',' ')[:60] for n in nodes() if n[0]))
    # Koruma kapanırsa: kurulum gerçek kullanıcı gibi yapıldı (izin, role ile birlikte geldiyse geri alınır mı?)
    G=lambda: ' '.join(re.findall(r'permission\.(SEND_SMS|POST_NOTIFICATIONS|READ_CONTACTS|READ_CALL_LOG|CALL_PHONE): granted=(\w+), flags=\[([^\]]*)', sh(f'dumpsys package {PKG}')).__str__().split())
    if int(API)>=29:
        log.append('ÖNCE '+G()); sh('content delete --uri content://sms')
        for p in ('com.google.android.dialer','com.android.dialer'): sh(f'cmd role add-role-holder android.app.role.DIALER {p}')
        time.sleep(5); log.append('SONRA '+G()+' | '+sh('cmd role get-role-holders android.app.role.DIALER').strip())
        sh(f'am broadcast -a com.guvenlihat.DAILY_CHECK -n {PKG}/com.guvenlihat.CareReceiver'); time.sleep(8)
        log.append('SMS (günlük kontrol): '+sh('content query --uri content://sms --projection body')[:200]); log.append('Bildirim: '+str('Koruma şu an kapalı' in sh('dumpsys notification --noredact')))
        sh(f'am start -n {PKG}/com.guvenlihat.MainActivity'); time.sleep(6); snap(); log.append('SMS (açılınca): '+sh('content query --uri content://sms --projection body')[:200])
except Exception:
    import traceback; log.append(traceback.format_exc()[-1500:])
if shots:
    W=9; H=max(s.height for s in shots); im=Image.new('RGB',(W*276,-(-len(shots)//W)*(H+6)),'white')
    for j,s in enumerate(shots): im.paste(s,(j%W*276,j//W*(H+6)))
    im.save(f'{OUT}/ekranlar.jpg',quality=80)
open(f'{OUT}/sonuc.txt','w',encoding='utf8').write('\n'.join(log)+'\n\nÇÖKME:\n'+adb('logcat','-d','-b','crash')[-4000:])
