package com.guvenlihat

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import java.util.Calendar

/**
 * Koruma sessizce kapanırsa (başka bir telefon uygulaması varsayılan yapılırsa) günde bir kontrol fark eder:
 * telefonda bir bildirim çıkar, aileye bir mesaj gider. Koruma yeniden açılana kadar ikisi de tekrarlanmaz.
 */
object DailyCheck {

    const val ACTION = "com.guvenlihat.DAILY_CHECK"
    private const val SENT = "role_lost_sent"
    private const val SHOWN = "role_lost_shown"
    private const val NOTE_ID = 1004

    fun run(ctx: Context) {
        check(ctx, note = true)
        schedule(ctx)
    }

    /** @param note telefonda da bildirim çıksın mı (uygulama zaten açıkken gerekmez) */
    @Synchronized
    fun check(ctx: Context, note: Boolean) {
        if (Demo.on || Migration.retired(ctx)) return
        val prefs = Prefs(ctx)
        if (Setup.isDefaultDialer(ctx)) {
            prefs.wasDefaultDialer = true
            if (prefs.getRaw(SENT) == "1" || prefs.getRaw(SHOWN) == "1") {
                prefs.putRaw(SENT, "")
                prefs.putRaw(SHOWN, "")
                ctx.getSystemService(NotificationManager::class.java)?.cancel(NOTE_ID)
            }
            return
        }
        if (!prefs.wasDefaultDialer) return
        if (note && prefs.getRaw(SHOWN) != "1") {
            showNote(ctx)
            prefs.putRaw(SHOWN, "1")
        }
        // Android, telefon uygulaması değişince SMS iznini geri alabilir; o zaman izin gelene kadar beklenir
        val canSend = prefs.notifyMethod.usesTelegram ||
            (prefs.notifyMethod.usesSms && PhoneUtils.has(ctx, Manifest.permission.SEND_SMS))
        if (canSend && prefs.getRaw(SENT) != "1") {
            prefs.putRaw(SENT, "1")
            Notifier.send(
                ctx, tr("Koruma şu an kapalı: aramaları artık {0} karşılamıyor. Lütfen telefona bir bakın.", BuildConfig.APP_NAME),
            )
        }
    }

    @Suppress("DEPRECATION")
    private fun showNote(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        val pi = PendingIntent.getActivity(
            ctx, 23, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        CallNotification.createChannels(ctx)
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(ctx, CallNotification.CH_PROTECTION) else Notification.Builder(ctx)
        b.setSmallIcon(R.drawable.ic_call)
            .setContentTitle(tr("Koruma şu an kapalı"))
            .setContentText(tr("Yeniden açmak için dokunun."))
            .setAutoCancel(true)
            .setContentIntent(pi)
        try {
            nm.notify(NOTE_ID, b.build())
        } catch (e: Exception) {
        }
    }

    /** Her gün 12:00 civarı; tam saat gerekmez, pil dostu alarm. */
    fun schedule(ctx: Context) {
        if (Demo.on) return
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getBroadcast(
            ctx, 22, Intent(ctx, CareReceiver::class.java).setAction(ACTION),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        if (Migration.retired(ctx)) {
            am.cancel(pi)
            return
        }
        val c = Calendar.getInstance()
        c.set(Calendar.HOUR_OF_DAY, 12); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
        if (c.timeInMillis <= System.currentTimeMillis()) c.add(Calendar.DAY_OF_YEAR, 1)
        try {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, c.timeInMillis, pi)
        } catch (e: Exception) {
            am.set(AlarmManager.RTC_WAKEUP, c.timeInMillis, pi)
        }
    }
}
