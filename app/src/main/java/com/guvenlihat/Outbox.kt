package com.guvenlihat

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.telephony.ServiceState
import android.telephony.TelephonyManager
import org.json.JSONArray
import org.json.JSONObject

/**
 * Şebeke yokken gönderilen SMS sessizce kaybolur (telefon yeni açılmıştır, çekmiyordur, SIM kilidi girilmemiştir).
 * Böyle bir anda mesaj burada bekler; dakikada bir şebekeye bakılır, gelince gider.
 * Yalnızca bakım özellikleri olan sürümde kullanılır.
 */
object Outbox {

    const val ACTION = "com.guvenlihat.OUTBOX"
    private const val KEY = "outbox"
    private const val MAX = 20
    /** SIM hazır olduğu hâlde şebeke bu kadar denemede görünmezse yine de gönderilir (Wi-Fi üzerinden SMS olabilir). */
    private const val FORCE_AFTER = 10

    private enum class Net { READY, NO_SERVICE, NO_SIM }

    @Suppress("MissingPermission")
    private fun net(ctx: Context): Net = try {
        val tm = ctx.getSystemService(TelephonyManager::class.java)
        when {
            tm == null -> Net.READY
            tm.simState != TelephonyManager.SIM_STATE_READY -> Net.NO_SIM
            Build.VERSION.SDK_INT < 26 -> Net.READY
            (tm.serviceState?.state ?: ServiceState.STATE_IN_SERVICE) != ServiceState.STATE_IN_SERVICE -> Net.NO_SERVICE
            else -> Net.READY
        }
    } catch (e: Exception) {
        Net.READY
    }

    fun shouldWait(ctx: Context): Boolean =
        BuildConfig.CARE_FEATURES && !Demo.on && Prefs(ctx).notifyMethod == NotifyMethod.SMS && net(ctx) != Net.READY

    @Synchronized
    fun add(ctx: Context, text: String, at: Long) {
        val prefs = Prefs(ctx)
        val list = load(prefs)
        if (list.length() >= MAX) list.remove(0)
        list.put(JSONObject().put("m", text).put("t", at))
        prefs.putRawNow(KEY, list.toString())
        prefs.putRawNow("$KEY.n", "0")
        prefs.addEvent(tr("Şebeke yok: mesaj bekliyor, şebeke gelince gidecek."))
        schedule(ctx, 30_000L)
    }

    private fun load(prefs: Prefs): JSONArray = try {
        JSONArray(prefs.getRaw(KEY) ?: "[]")
    } catch (e: Exception) {
        JSONArray()
    }

    /** Bekleyen mesaj varsa alarmı yeniden kurar (telefon kapanıp açılınca alarmlar silinir). */
    fun resume(ctx: Context) {
        if (BuildConfig.CARE_FEATURES && load(Prefs(ctx)).length() > 0) schedule(ctx, 20_000L)
    }

    @Synchronized
    fun flush(ctx: Context) {
        val prefs = Prefs(ctx)
        val list = load(prefs)
        if (list.length() == 0) return
        val n = (prefs.getRaw("$KEY.n")?.toIntOrNull() ?: 0) + 1
        val net = net(ctx)
        if (net == Net.NO_SIM || (net == Net.NO_SERVICE && n < FORCE_AFTER)) {
            prefs.putRawNow("$KEY.n", n.toString())
            // Uzun sürerse pili yormadan: ilk 10 dakika dakikada bir, sonra 10 dakikada bir
            schedule(ctx, if (n < FORCE_AFTER) 60_000L else 10 * 60_000L)
            return
        }
        prefs.putRawNow(KEY, "[]")
        for (i in 0 until list.length()) {
            val o = list.getJSONObject(i)
            val error = Notifier.sendNow(ctx, o.optString("m"), o.optLong("t"))
            if (error != null) prefs.addEvent(tr("Bildirim gönderilemedi: {0}", error))
        }
    }

    private fun schedule(ctx: Context, delay: Long) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val at = System.currentTimeMillis() + delay
        val pi = PendingIntent.getBroadcast(
            ctx, 24, Intent(ctx, CareReceiver::class.java).setAction(ACTION),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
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
}
