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
import android.os.Build
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * "İyi misiniz?" kontrolü (yalnızca tam sürüm, hareketsizlik uyarısı açıkken):
 *  1. Hareketsizlik süresi dolunca telefon seçilen sesle çalar, ekranda büyük "İyi misiniz?"
 *     sorusu ve "İYİYİM" düğmesi çıkar, soru sesli de okunur. 60 saniye sürer.
 *  2. Cevap yoksa 5 dakika arayla toplam 3 kez tekrarlanır (~12–13 dakika).
 *  3. Yine cevap yoksa güvenli kişilere konum ve pil bilgisiyle haber gider.
 * Arada telefon kullanılırsa (ekran kilidi açılır, arama yapılır) kontrol kendiliğinden biter.
 * Gece (uyku saatlerinde) başlamaz; bunu CareMonitor zaten engeller.
 */
object CheckIn {

    const val ATTEMPTS = 3
    const val RING_MS = 60_000L
    const val GAP_MS = 5 * 60_000L

    const val ACTION_STEP = "com.guvenlihat.CHECKIN_STEP"
    const val ACTION_OK = "com.guvenlihat.CHECKIN_OK"
    const val CH_CHECKIN = "checkin_v1"
    private const val NOTIF_ID = 1004
    private const val FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

    // ---------------- Durum ----------------

    fun isRunning(ctx: Context) = Prefs(ctx).checkInStage > 0

    /** Hareketsizlik süresi doldu: kontrolü başlat. [alertText] 3 deneme cevapsız kalırsa gönderilecek metin. */
    fun start(ctx: Context, alertText: String) {
        val prefs = Prefs(ctx)
        if (prefs.checkInStage > 0) return
        prefs.checkInStage = 1
        prefs.checkInStartedAt = System.currentTimeMillis()
        prefs.checkInAlertText = alertText
        prefs.addEvent("Hareketsizlik: \"İyi misiniz?\" kontrolü başladı.")
        showAttempt(ctx, 1)
    }

    /** Alarm: bir sonraki deneme ya da (son denemeden sonra) aileye haber. */
    fun onStep(ctx: Context, done: () -> Unit) {
        val prefs = Prefs(ctx)
        val stage = prefs.checkInStage
        if (stage <= 0) {
            done()
            return
        }
        // Denemeler arasında telefon kullanıldıysa iyi demektir
        if (usedSinceStart(ctx, prefs)) {
            finishOk(ctx, "telefon kullanıldı")
            done()
            return
        }
        if (stage < ATTEMPTS) {
            prefs.checkInStage = stage + 1
            showAttempt(ctx, stage + 1)
            done()
            return
        }
        // Üç deneme de cevapsız: aileye haber
        cancelUi(ctx)
        val text = prefs.checkInAlertText ?: "⚠ HAREKETSİZLİK: Telefon uzun süredir kullanılmadı."
        prefs.checkInStage = 0
        prefs.inactivityAlerted = true
        val started = SimpleDateFormat("HH:mm", Locale("tr")).format(Date(prefs.checkInStartedAt))
        val full = "$text \"İyi misiniz?\" sorusuna $started'dan beri $ATTEMPTS kez sesli olarak soruldu, cevap verilmedi. " +
            "Lütfen hemen arayın."
        CareMonitor.getLocation(ctx) { fresh ->
            val loc = best(fresh, prefs.checkInLocation())
            Notifier.send(ctx, "$full ${CareMonitor.locationText(loc)} ${CareMonitor.batteryText(ctx)}".trim())
            done()
        }
    }

    /** Telefon kontrol sırasında kapanıp açıldıysa alarmlar silinmiştir: kaldığı yerden devam. */
    fun onBoot(ctx: Context) {
        if (Prefs(ctx).checkInStage > 0) scheduleStep(ctx, System.currentTimeMillis() + 60_000L)
    }

    /** "İYİYİM" düğmesi (ekrandan ya da bildirimden). */
    fun confirmOk(ctx: Context) = finishOk(ctx, "\"İyiyim\" düğmesine basıldı")

    private fun finishOk(ctx: Context, why: String) {
        val prefs = Prefs(ctx)
        if (prefs.checkInStage <= 0) return
        prefs.checkInStage = 0
        prefs.inactivityAlerted = false
        CareMonitor.markActive(ctx)
        cancelUi(ctx)
        prefs.addEvent("Hareketsizlik kontrolü bitti: $why.")
    }

    /** Ayarlardaki deneme düğmesi: ekranı ve sesi gösterir, kimseye mesaj göndermez. */
    fun test(ctx: Context) {
        ctx.startActivity(
            Intent(ctx, CheckInActivity::class.java)
                .putExtra(CheckInActivity.EXTRA_TEST, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    private fun usedSinceStart(ctx: Context, prefs: Prefs): Boolean {
        val started = prefs.checkInStartedAt
        val last = CareMonitor.lastActivity(ctx, prefs, System.currentTimeMillis())
        return last > started + 5_000L
    }

    private fun best(a: Location?, b: Location?): Location? = when {
        a == null -> b
        b == null -> a
        else -> if (a.time >= b.time) a else b
    }

    // ---------------- Ekran, bildirim ve alarmlar ----------------

    @Suppress("DEPRECATION")
    private fun showAttempt(ctx: Context, n: Int) {
        // Bizim açtığımız ekran "kullanım" sayılmasın
        CareMonitor.markSystemWake(ctx)
        createChannel(ctx)
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val open = Intent(ctx, CheckInActivity::class.java)
            .putExtra(CheckInActivity.EXTRA_ATTEMPT, n)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val openPi = PendingIntent.getActivity(ctx, 40, open, FLAGS)
        val okPi = PendingIntent.getBroadcast(
            ctx, 41, Intent(ctx, CheckInReceiver::class.java).setAction(ACTION_OK), FLAGS,
        )
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(ctx, CH_CHECKIN) else Notification.Builder(ctx)
            .setPriority(Notification.PRIORITY_MAX)
        b.setSmallIcon(R.drawable.ic_heart)
            .setContentTitle("İyi misiniz?")
            .setContentText("İyiyseniz \"İyiyim\" düğmesine basın.")
            .setCategory(Notification.CATEGORY_ALARM)
            .setOngoing(true)
            .setContentIntent(openPi)
            .setFullScreenIntent(openPi, true)
            .addAction(Notification.Action.Builder(0, "İYİYİM", okPi).build())
        try {
            nm?.notify(NOTIF_ID, b.build())
        } catch (e: Exception) {
        }
        // Bildirim tam ekran açılmazsa (ekran açık ve kilitsizse) doğrudan açmayı dene
        try {
            ctx.startActivity(open)
        } catch (e: Exception) {
        }
        // Sonraki adım: son denemede 60 sn sonra haber, öncekilerde 60 sn + 5 dk sonra yeni deneme
        val delay = if (n >= ATTEMPTS) RING_MS + 15_000L else RING_MS + GAP_MS
        scheduleStep(ctx, System.currentTimeMillis() + delay)
    }

    private fun stepIntent(ctx: Context): PendingIntent =
        PendingIntent.getBroadcast(ctx, 42, Intent(ctx, CheckInReceiver::class.java).setAction(ACTION_STEP), FLAGS)

    fun scheduleStep(ctx: Context, at: Long) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val pi = stepIntent(ctx)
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
        ctx.getSystemService(AlarmManager::class.java)?.cancel(stepIntent(ctx))
        ctx.getSystemService(NotificationManager::class.java)?.cancel(NOTIF_ID)
        CheckInActivity.closeAll()
    }

    fun createChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        // Sesi ekran kendisi çalar (seçilen ton + sesli soru); kanal sessiz ama en yüksek önemde
        val ch = NotificationChannel(CH_CHECKIN, "İyi misiniz? kontrolü", NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(null, null)
            enableVibration(false)
            setBypassDnd(true)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannel(ch)
    }
}

/** Dışarıya kapalı alıcı: deneme adımları ve bildirimdeki "İYİYİM". */
class CheckInReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        when (intent.action) {
            CheckIn.ACTION_OK -> CheckIn.confirmOk(app)
            CheckIn.ACTION_STEP -> {
                val pending = goAsync()
                Thread {
                    try {
                        CheckIn.onStep(app) {
                            try {
                                pending.finish()
                            } catch (e: Exception) {
                            }
                        }
                    } catch (e: Exception) {
                        try {
                            pending.finish()
                        } catch (ignored: Exception) {
                        }
                    }
                }.start()
            }
        }
    }
}
