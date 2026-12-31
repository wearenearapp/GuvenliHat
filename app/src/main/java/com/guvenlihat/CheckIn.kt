package com.guvenlihat

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.location.Location
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date

/**
 * "İyi misiniz?" kontrolü (yalnızca bakım özellikleri olan sürümde).
 *  0. Hareketsizlik süresi dolunca ya da her gün seçilen saatte başlar.
 *  1. Telefon çalar, ekranda büyük "İyi misiniz?" sorusu ve "İYİYİM" düğmesi çıkar, soru sesli okunur (60 sn).
 *  2. Cevap yoksa 5 dakika arayla toplam 3 kez sorulur (~12–13 dakika).
 *  3. Yine cevap yoksa önce güvenli kişilere konum ve pil bilgisiyle mesaj gider.
 *  4. İzin verildiyse 20 saniyelik "İYİYİM" ekranından sonra güvenli kişiler hoparlör açık sırayla aranır.
 *  5. Kimse açmazsa 5 dakika sonra (yine "İYİYİM" ekranından sonra) bir tur daha aranır; üçüncü tur yok.
 * Arada telefon kullanılırsa kontrol kendiliğinden biter. 112 hiçbir zaman kendiliğinden aranmaz.
 */
object CheckIn {

    const val ATTEMPTS = 3
    const val RING_MS = 60_000L
    const val GAP_MS = 5 * 60_000L
    private const val TEST_GAP_MS = 60_000L
    const val CALL_COUNTDOWN_MS = 20_000L
    private const val RETRY_MS = 5 * 60_000L
    private const val HOUR = 60 * 60_000L

    /** 1..3 deneme; sonra: */
    private const val STAGE_CALL = 4
    private const val STAGE_ALERTED = 5

    const val REASON_INACTIVITY = "inactivity"
    const val REASON_DAILY = "daily"
    const val REASON_TEST = "test"

    const val ACTION_STEP = "com.guvenlihat.CHECKIN_STEP"
    const val ACTION_OK = "com.guvenlihat.CHECKIN_OK"
    const val ACTION_DAILY = "com.guvenlihat.CHECKIN_DAILY"
    const val ACTION_TEST = "com.guvenlihat.CHECKIN_TEST"
    const val ACTION_RETRY = "com.guvenlihat.CHECKIN_RETRY"
    private const val CH_ASK = "checkin_v2"
    private const val CH_QUIET = "checkin_quiet_v1"
    private const val NOTIF_ID = 1010 // 1004: DailyCheck
    private const val FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

    // ---------------- Günlük soru ----------------

    /** Bir sonraki günlük soruyu kurar (kapalıysa iptal eder). */
    fun schedule(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val pi = broadcast(ctx, 43, ACTION_DAILY)
        val hour = Prefs(ctx).dailyCheckHour
        if (hour < 0 || !BuildConfig.CARE_FEATURES || Migration.retired(ctx)) {
            am.cancel(pi)
            return
        }
        val c = Calendar.getInstance()
        c.set(Calendar.HOUR_OF_DAY, hour)
        c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        if (c.timeInMillis <= System.currentTimeMillis()) c.add(Calendar.DAY_OF_YEAR, 1)
        setExact(ctx, c.timeInMillis, pi)
    }

    private fun onDaily(ctx: Context) {
        val prefs = Prefs(ctx)
        val now = System.currentTimeMillis()
        schedule(ctx)
        // Telefon kapalıyken kaçan saat çok sonra sorulmasın; aynı gün iki kez sorulmasın
        if (prefs.dailyCheckHour < 0 || now - prefs.lastDailyCheckAt < 12 * HOUR) return
        val late = (CareMonitor.hourOf(now) - prefs.dailyCheckHour + 24) % 24
        if (late >= 2) return
        prefs.lastDailyCheckAt = now
        start(ctx, REASON_DAILY, tr("⚠ Günlük \"İyi misiniz?\" sorusuna cevap vermedi."))
    }

    // ---------------- Akış ----------------

    /** Kontrolü başlatır. [alertText]: üç deneme cevapsız kalırsa gönderilecek metnin başı. */
    fun start(ctx: Context, reason: String, alertText: String, fast: Boolean = false) {
        val prefs = Prefs(ctx)
        if (prefs.checkInStage in 1..STAGE_CALL) return
        prefs.checkInReason = reason
        prefs.checkInFast = fast
        prefs.checkInStartedAt = System.currentTimeMillis()
        prefs.checkInAlertText = alertText
        prefs.checkInStage = 1
        prefs.addEvent(tr("\"İyi misiniz?\" kontrolü başladı."))
        showAttempt(ctx, 1)
    }

    /** Alarm: sonraki deneme, aileye haber ya da otomatik arama. */
    @Synchronized
    fun onStep(ctx: Context, done: () -> Unit) {
        val prefs = Prefs(ctx)
        // Bu adımı öteki zamanlayıcı zaten yürüttü: sıradaki adımın vakti gelmedi
        if (System.currentTimeMillis() < prefs.checkInNextAt - 1_500L) {
            done()
            return
        }
        val stage = prefs.checkInStage
        if (stage == STAGE_CALL) {
            callNow(ctx)
            done()
            return
        }
        if (stage !in 1..ATTEMPTS) {
            done()
            return
        }
        val use = CareMonitor.humanUseSince(ctx, prefs.checkInStartedAt + 5_000L)
        if (use != null) {
            finishOk(ctx, pressed = false, why = use)
            done()
            return
        }
        if (stage < ATTEMPTS) {
            prefs.checkInStage = stage + 1
            showAttempt(ctx, stage + 1)
            done()
            return
        }
        escalate(ctx, prefs, done)
    }

    /** Üç deneme de cevapsız: önce mesaj, hemen ardından (izinliyse) arama. */
    private fun escalate(ctx: Context, prefs: Prefs, done: () -> Unit) {
        val call = canAutoCall(ctx, prefs)
        prefs.checkInNextAt = System.currentTimeMillis() + 30_000L // konum beklenirken ikinci kez çalışmasın
        prefs.checkInAlertedAt = System.currentTimeMillis()
        prefs.checkInRound = 1
        prefs.checkInStage = if (call) STAGE_CALL else STAGE_ALERTED
        CheckInActivity.closeAll()
        if (prefs.checkInReason == REASON_INACTIVITY) prefs.inactivityAlerted = true
        val started = SimpleDateFormat("HH:mm", L.locale).format(Date(prefs.checkInStartedAt))
        val head = prefs.checkInAlertText ?: tr("⚠ \"İyi misiniz?\" sorusuna cevap vermedi.")
        // Konum alınamazsa mesaj beklemez (getLocation en çok ~9 sn sürer)
        CareMonitor.getLocation(ctx) { fresh ->
            // Tam bu sırada "İyiyim" dendiyse kimseyi telaşlandırma
            if (prefs.checkInStage != 0) {
                val loc = best(fresh, prefs.checkInLocation())
                val tail = if (call) tr(" Telefon şimdi sizi arayacak, hoparlörü açık olacak.") else tr(" Lütfen hemen arayın.")
                Notifier.send(
                    ctx,
                    tr("{0} İlk soru {1}, {2} kez sesli soruldu.{3} ", head, started, ATTEMPTS, tail) +
                        "${CareMonitor.locationText(loc)} ${CareMonitor.batteryText(ctx)}".trim(),
                )
                if (call) showCallCountdown(ctx) else showQuietNotice(ctx, tr("Yakınlarınıza haber verildi"))
            }
            done()
        }
    }

    fun canAutoCall(ctx: Context, prefs: Prefs): Boolean =
        // Ekran kilidi hiç açılmamışken görüşmeleri biz yönetemeyiz (rehber şifreli): yalnızca mesaj gider
        prefs.checkInAutoCall && LockedGuard.unlocked(ctx) && Setup.isDefaultDialer(ctx) &&
            prefs.safeContacts.any { !PhoneUtils.isEmergency(it.number) }

    /** Geri sayım bitti. Hem ekran hem yedek alarm çağırır; yalnızca ilki arar. */
    @Synchronized
    fun callNow(ctx: Context) {
        val prefs = Prefs(ctx)
        if (prefs.checkInStage != STAGE_CALL) return
        prefs.checkInStage = STAGE_ALERTED
        cancelUi(ctx)
        showQuietNotice(ctx, tr("Yakınlarınıza haber verildi"))
        CallManager.startCheckInCalls(ctx)
    }

    /** Güvenli kişilerin hiçbiri açmadı (meşgul, kapalı, cevapsız). Aileye gidecek metni döner, gerekirse ikinci turu kurar. */
    fun onNobodyAnswered(ctx: Context): String {
        val prefs = Prefs(ctx)
        if (prefs.checkInStage == STAGE_ALERTED && prefs.checkInRound < 2) {
            prefs.checkInRound = 2
            setClock(ctx, System.currentTimeMillis() + RETRY_MS, broadcast(ctx, 47, ACTION_RETRY))
            return tr("⚠ \"İyi misiniz?\" sorusu cevapsız kaldı, telefon sizi aradı ama kimseye ulaşılamadı. Lütfen HEMEN arayın! 5 dakika sonra sizi bir kez daha arayacak.")
        }
        return tr("⚠ Telefon sizi ikinci kez aradı, yine kimseye ulaşılamadı. Lütfen HEMEN arayın!")
    }

    /** İkinci tur: arada biri iyi olduğunu göstermediyse yeniden "İYİYİM" ekranı, sonra arama. */
    @Synchronized
    private fun onRetry(ctx: Context) {
        val prefs = Prefs(ctx)
        if (prefs.checkInStage != STAGE_ALERTED || prefs.checkInRound != 2) return
        checkUsedAfterAlert(ctx)
        if (prefs.checkInStage != STAGE_ALERTED || CallManager.isTalking() || !canAutoCall(ctx, prefs)) return
        prefs.checkInStage = STAGE_CALL
        showCallCountdown(ctx)
    }

    /** Telefon kontrol sırasında kapanıp açıldıysa alarmlar silinmiştir: kaldığı yerden devam. */
    fun onBoot(ctx: Context) {
        if (Prefs(ctx).checkInStage in 1..STAGE_CALL) scheduleStep(ctx, System.currentTimeMillis() + 60_000L)
    }

    /** "İYİYİM" düğmesi (ekrandan ya da bildirimden). */
    fun confirmOk(ctx: Context) = finishOk(ctx, pressed = true)

    @Synchronized
    private fun finishOk(ctx: Context, pressed: Boolean, why: String = "") {
        val prefs = Prefs(ctx)
        val stage = prefs.checkInStage
        if (stage <= 0) return
        prefs.checkInStage = 0
        prefs.inactivityAlerted = false
        if (pressed) prefs.lastActivityAt = System.currentTimeMillis()
        cancelUi(ctx)
        prefs.addEvent(tr("\"İyi misiniz?\" kontrolü bitti: ") + if (pressed) tr("İyiyim düğmesine basıldı.") else tr("telefon kullanıldı ({0}).", why))
        val told = stage >= STAGE_CALL
        when {
            told && pressed -> Notifier.send(ctx, tr("✓ Şimdi \"İYİYİM\" düğmesine bastı."))
            told -> Notifier.send(ctx, tr("✓ Telefon tekrar kullanılıyor."))
            prefs.checkInReason == REASON_INACTIVITY -> Unit // aileye bir şey gitmemişti
            pressed -> Notifier.send(ctx, tr("✓ \"İyi misiniz?\" diye soruldu, \"İYİYİM\" düğmesine bastı."))
            else -> Notifier.send(ctx, tr("✓ \"İyi misiniz?\" sorusunda düğmeye basmadı ama telefonunu kullanıyor."))
        }
    }

    /** Yeniden açılan telefonun ekran kilidi ilk kez açıldı: başında biri var. */
    fun onUnlocked(ctx: Context) = finishOk(ctx, pressed = false, why = tr("ekran kilidi açıldı"))

    /** Aileye haber gittikten sonra telefon kullanıldıysa bildir (30 dakikalık kontrolde bakılır). */
    fun checkUsedAfterAlert(ctx: Context) {
        val prefs = Prefs(ctx)
        if (prefs.checkInStage != STAGE_ALERTED) return
        val use = CareMonitor.humanUseSince(ctx, prefs.checkInAlertedAt + 5_000L) ?: return
        finishOk(ctx, pressed = false, why = use)
    }

    // ---------------- Deneme ----------------

    /** Ekranı ve sesi gösterir, kimseye mesaj göndermez. */
    fun test(ctx: Context) {
        ctx.startActivity(
            Intent(ctx, CheckInActivity::class.java)
                .putExtra(CheckInActivity.EXTRA_TEST, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    /** Gerçek akışın hızlısı: 1 dakika sonra başlar, sorular 1 dakika arayla gelir, mesaj ve arama gerçekten gider. */
    fun startRealTest(ctx: Context) {
        reset(ctx)
        setClock(ctx, System.currentTimeMillis() + 60_000L, broadcast(ctx, 44, ACTION_TEST))
    }

    /** Süren kontrolü sessizce bırakır. */
    private fun reset(ctx: Context) {
        Prefs(ctx).checkInStage = 0
        cancelUi(ctx)
    }

    private fun gap(prefs: Prefs) = if (prefs.checkInFast) TEST_GAP_MS else GAP_MS

    fun gapMinutes(ctx: Context) = gap(Prefs(ctx)) / 60_000L

    private fun best(a: Location?, b: Location?): Location? = when {
        a == null -> b
        b == null -> a
        else -> if (a.time >= b.time) a else b
    }

    // ---------------- Ekran, bildirim ve alarmlar ----------------

    private fun showAttempt(ctx: Context, n: Int) {
        val now = System.currentTimeMillis()
        // Sonraki adım önce kurulur: ekran açılırken bir şey ters giderse zincir kopmasın
        val delay = if (n >= ATTEMPTS) RING_MS + 15_000L else RING_MS + gap(Prefs(ctx))
        scheduleStep(ctx, now + delay)
        Prefs(ctx).addOwnWindow(now - 2_000L, now + RING_MS + 15_000L)
        Prefs(ctx).addEvent(tr("\"İyi misiniz?\" {0}. kez soruldu.", n))
        // Önceki soru ekranı hâlâ duruyorsa kapansın; yenisi ekranı baştan uyandırsın
        if (n > 1) {
            CheckInActivity.closeAll()
            try {
                Thread.sleep(700L)
            } catch (e: InterruptedException) {
            }
        }
        ask(
            ctx, tr("İyi misiniz?"), tr("İyiyseniz \"İyiyim\" düğmesine basın."), RING_MS,
            Intent(ctx, CheckInActivity::class.java).putExtra(CheckInActivity.EXTRA_ATTEMPT, n),
        )
    }

    private fun showCallCountdown(ctx: Context) {
        val now = System.currentTimeMillis()
        // Asıl aramayı ekran başlatır; ekran açılamadıysa bu alarm
        scheduleStep(ctx, now + CALL_COUNTDOWN_MS + 8_000L)
        Prefs(ctx).addOwnWindow(now - 2_000L, now + CALL_COUNTDOWN_MS + 20_000L)
        ask(
            ctx, tr("Yakınlarınız aranacak"), tr("İyiyseniz \"İyiyim\" düğmesine basın, aranmasın."), CALL_COUNTDOWN_MS,
            Intent(ctx, CheckInActivity::class.java).putExtra(CheckInActivity.EXTRA_CALL, true),
        )
    }

    /** Tam ekran soru. Ekran açılırsa sesi o çalar ve bildirimi kaldırır; açılamazsa bildirim kendisi çalar. */
    @Suppress("DEPRECATION", "WakelockTimeout")
    private fun ask(ctx: Context, title: String, text: String, durationMs: Long, open: Intent) {
        CareMonitor.markSystemWake(ctx)
        try {
            ctx.getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "guvenlihat:checkin")?.acquire(15_000L)
        } catch (e: Exception) {
        }
        createChannels(ctx)
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val openPi = PendingIntent.getActivity(ctx, 40, open, FLAGS)
        val b = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(ctx, CH_ASK).setTimeoutAfter(durationMs)
        } else {
            Notification.Builder(ctx).setPriority(Notification.PRIORITY_MAX).setSound(soundUri(ctx), alarmAttributes())
        }
        b.setSmallIcon(R.drawable.ic_heart)
            .setContentTitle(title)
            .setContentText(text)
            .setCategory(Notification.CATEGORY_ALARM)
            .setOngoing(true)
            .setContentIntent(openPi)
            .setFullScreenIntent(openPi, true)
            .addAction(Notification.Action.Builder(null, tr("İYİYİM"), broadcast(ctx, 41, ACTION_OK)).build())
        val n = b.build()
        n.flags = n.flags or Notification.FLAG_INSISTENT
        try {
            ctx.getSystemService(NotificationManager::class.java)?.notify(NOTIF_ID, n)
        } catch (e: Exception) {
        }
        try {
            ctx.startActivity(open)
        } catch (e: Exception) {
            // Arka plandan açılamazsa tam ekran bildirim devreye girer
        }
    }

    /** Soru ekranı açıldı: aynı anda bildirimin sesi de çalmasın. */
    fun onScreenShown(ctx: Context) {
        ctx.getSystemService(NotificationManager::class.java)?.cancel(NOTIF_ID)
    }

    @Suppress("DEPRECATION")
    private fun showQuietNotice(ctx: Context, title: String) {
        CareMonitor.markSystemWake(ctx)
        createChannels(ctx)
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(ctx, CH_QUIET) else Notification.Builder(ctx)
        val ok = broadcast(ctx, 41, ACTION_OK)
        b.setSmallIcon(R.drawable.ic_heart)
            .setContentTitle(title)
            .setContentText(tr("İyiyseniz buraya dokunun."))
            .setContentIntent(ok)
            .addAction(Notification.Action.Builder(null, tr("İYİYİM"), ok).build())
        try {
            ctx.getSystemService(NotificationManager::class.java)?.notify(NOTIF_ID, b.build())
        } catch (e: Exception) {
        }
    }

    private fun broadcast(ctx: Context, code: Int, action: String): PendingIntent =
        PendingIntent.getBroadcast(ctx, code, Intent(ctx, CheckInReceiver::class.java).setAction(action), FLAGS)

    /**
     * Soru sürerken iki zamanlayıcı birden: (1) çalar saat alarmı, Android bunu pil için ertelemez;
     * (2) işlemciyi uyanık tutup uygulama içinden sayma. 26 Ara Xiaomi denemesinde sıradan "tam zamanlı"
     * alarmlar gecikti, 5 dakikalık akış 20 dakika sürdü. Hangisi önce gelirse adımı o yürütür.
     */
    private fun scheduleStep(ctx: Context, at: Long) {
        Prefs(ctx).checkInNextAt = at
        setClock(ctx, at, broadcast(ctx, 42, ACTION_STEP))
        val app = ctx.applicationContext
        val wait = (at - System.currentTimeMillis()).coerceAtLeast(0L)
        stopInnerTimer()
        try {
            stepLock = app.getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "guvenlihat:checkinstep")?.apply {
                    setReferenceCounted(false)
                    acquire(wait + 20_000L)
                }
        } catch (e: Exception) {
        }
        main.postAtTime({ Thread { onStep(app) {} }.start() }, stepToken, SystemClock.uptimeMillis() + wait + 1_000L)
    }

    private val main = Handler(Looper.getMainLooper())
    private val stepToken = Any()
    private var stepLock: PowerManager.WakeLock? = null

    private fun stopInnerTimer() {
        main.removeCallbacksAndMessages(stepToken)
        try {
            if (stepLock?.isHeld == true) stepLock?.release()
        } catch (e: Exception) {
        }
        stepLock = null
    }

    private fun setClock(ctx: Context, at: Long, pi: PendingIntent) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        try {
            val show = PendingIntent.getActivity(ctx, 45, Intent(ctx, MainActivity::class.java), FLAGS)
            am.setAlarmClock(AlarmManager.AlarmClockInfo(at, show), pi)
        } catch (e: Exception) {
            setExact(ctx, at, pi)
        }
    }

    private fun setExact(ctx: Context, at: Long, pi: PendingIntent) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        try {
            if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            }
        } catch (e: Exception) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }

    private fun cancelUi(ctx: Context) {
        stopInnerTimer()
        ctx.getSystemService(AlarmManager::class.java)?.cancel(broadcast(ctx, 42, ACTION_STEP))
        ctx.getSystemService(AlarmManager::class.java)?.cancel(broadcast(ctx, 47, ACTION_RETRY))
        ctx.getSystemService(NotificationManager::class.java)?.cancel(NOTIF_ID)
        CheckInActivity.closeAll()
    }

    private fun soundUri(ctx: Context) = try {
        RingtoneManager.getActualDefaultRingtoneUri(ctx, RingtoneManager.TYPE_ALARM)
    } catch (e: Exception) {
        null // ekran kilidi açılmadan okunamayabilir
    } ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)

    private fun alarmAttributes() = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    private fun createChannels(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        val ask = NotificationChannel(CH_ASK, tr("İyi misiniz? sorusu"), NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(soundUri(ctx), alarmAttributes())
            enableVibration(true)
            setBypassDnd(true)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        val quiet = NotificationChannel(CH_QUIET, tr("İyi misiniz? hatırlatması"), NotificationManager.IMPORTANCE_LOW).apply {
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannels(listOf(ask, quiet))
    }

    fun onReceive(app: Context, action: String?, done: () -> Unit) {
        when (action) {
            ACTION_OK -> confirmOk(app)
            ACTION_DAILY -> onDaily(app)
            ACTION_RETRY -> onRetry(app)
            ACTION_TEST -> start(app, REASON_TEST, tr("🧪 DENEME: \"İyi misiniz?\" sorusuna cevap verilmedi."), fast = true)
            ACTION_STEP -> {
                onStep(app, done)
                return
            }
        }
        done()
    }
}

/** Dışarıya kapalı alıcı: deneme adımları, günlük soru ve bildirimdeki "İYİYİM". */
class CheckInReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val pending = goAsync()
        val finish = {
            try {
                pending.finish()
            } catch (e: Exception) {
            }
        }
        Thread {
            try {
                CheckIn.onReceive(app, intent.action) { finish() }
            } catch (e: Exception) {
                Prefs(app).addEvent(tr("\"İyi misiniz?\" hatası: {0}", e.javaClass.simpleName))
                finish()
            }
        }.start()
    }
}
