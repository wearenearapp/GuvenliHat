"""Telefon yeniden başlatılınca, uygulama açılmadan rehberde kayıtlı olmayan numara engelleniyor mu?"""
import os, subprocess, time
PKG = 'app.wearenear'; APK = 'app/build/outputs/apk/play/debug/app-play-debug.apk'; OUT = 'ekranlar'; os.makedirs(OUT, exist_ok=True)
STRANGER = '5550177042'; log = [f"API {os.environ.get('API')}"]
def adb(*a, t=180):
    r = subprocess.run(['adb', *a], capture_output=True, timeout=t); return (r.stdout + r.stderr).decode('utf8', 'replace')
def sh(c): return adb('shell', c)
def say(s): log.append(s); print(s, flush=True)
def boot():
    adb('wait-for-device')
    for _ in range(120):
        if sh('getprop sys.boot_completed').strip() == '1' and 'package:' in sh('pm path android'): break
        time.sleep(2)
    time.sleep(25)
def pid(): return sh(f'pidof {PKG}').strip() or 'yok'
def stopped(): return ' '.join(x for x in sh(f'dumpsys package {PKG}').split() if x.startswith('stopped='))
def call(what):
    before = pid(); adb('logcat', '-c'); adb('emu', 'gsm', 'call', STRANGER); time.sleep(8)
    ring = 'mCallState=1' in sh('dumpsys telephony.registry')
    ui = [l.strip()[-110:] for l in sh('dumpsys activity activities').splitlines() if 'ResumedActivity' in l][:1]
    say(f"  {what}: {'ÇALDI' if ring else 'engellendi'} | aramadan önce süreç: {before}, sonra: {pid()} | {stopped()} | {ui}")
    for l in adb('logcat', '-d').splitlines():
        if PKG in l and any(k in l for k in ('SCREENING_BOUND', 'BIND_CS', 'Unable to start service', 'Attempting to bind', 'bindToInCallService')): say('      ' + l[-230:])
    adb('emu', 'gsm', 'cancel', STRANGER); time.sleep(5)
try:
    boot(); say(adb('install', '-g', APK).strip()[-20:])
    sh(f'am start -n {PKG}/com.guvenlihat.MainActivity'); time.sleep(6)
    sh(f'cmd role add-role-holder android.app.role.DIALER {PKG}'); time.sleep(3)
    say('Rol: ' + sh('cmd role get-role-holders android.app.role.DIALER').strip()); call('kurulumdan sonra')
    sh('input keyevent 3'); adb('reboot'); time.sleep(15); boot(); call('yeniden başlatma')
    sh(f'am force-stop {PKG}'); time.sleep(2); call('zorla durdurulmuş, yeniden başlatmadan')
    sh(f'am start -n {PKG}/com.guvenlihat.MainActivity'); time.sleep(5); sh('input keyevent 3')
    sh(f'am force-stop {PKG}'); time.sleep(2); adb('reboot'); time.sleep(15); boot(); call('zorla durdurulmuş + yeniden başlatma')
except Exception:
    import traceback; say(traceback.format_exc()[-1500:])
open(f'{OUT}/sonuc.txt', 'w', encoding='utf8').write('\n'.join(log) + '\n\nÇÖKME:\n' + adb('logcat', '-d', '-b', 'crash')[-3000:])
