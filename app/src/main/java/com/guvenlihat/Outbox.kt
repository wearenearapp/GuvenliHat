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
    const val ACTION_SENT = "com.guvenlihat.SMS_SENT"
    private const val KEY = "outbox"
    private const val MAX_RETRY = 5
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
    fun add(ctx: Context, text: String, at: Long, to: String? = null, retry: Int = 0) {
        val prefs = Prefs(ctx)
        val list = load(prefs)
        if (list.length() >= MAX) list.remove(0)
        list.put(JSONObject().put("m", text).put("t", at).put("to", to ?: "").put("r", retry))
        prefs.putRawNow(KEY, list.toString())
        prefs.putRawNow("$KEY.n", "0")
        if (retry == 0) prefs.addEvent(tr("Şebeke yok: mesaj bekliyor, şebeke gelince gidecek."))
        schedule(ctx, if (retry == 0) 30_000L else 60_000L)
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
            retryNow = o.optInt("r")
            val error = Notifier.sendNow(ctx, o.optString("m"), o.optLong("t"), o.optString("to").ifEmpty { null })
            retryNow = 0
            if (error != null) prefs.addEvent(tr("Bildirim gönderilemedi: {0}", error))
        }
    }

    @Volatile
    private var retryNow = 0
    private val codes = java.util.concurrent.atomic.AtomicInteger((System.currentTimeMillis() % 1_000_000).toInt() + 1000)

    /** Her SMS parçası için "gitti mi" cevabı. Bakım özellikleri olmayan sürümde null (cevap istenmez). */
    fun receipts(ctx: Context, parts: Int, text: String, at: Long, to: String): ArrayList<PendingIntent>? {
        if (!BuildConfig.CARE_FEATURES) return null
        val list = ArrayList<PendingIntent>()
        for (i in 0 until parts) {
            val i2 = Intent(ctx, CareReceiver::class.java).setAction(ACTION_SENT)
                .putExtra("m", text).putExtra("t", at).putExtra("to", to).putExtra("r", retryNow).putExtra("last", i == parts - 1)
            list.add(PendingIntent.getBroadcast(ctx, codes.incrementAndGet(), i2, PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE))
        }
        return list
    }

    /** Şebekenin cevabı: gitmediyse aynı kişiye en çok 5 kez daha denenir. */
    fun onSent(ctx: Context, intent: Intent, result: Int) {
        if (!intent.getBooleanExtra("last", true)) return
        val to = intent.getStringExtra("to") ?: return
        val prefs = Prefs(ctx)
        val shown = prefs.safeContacts.firstOrNull { it.number == to }?.name ?: to
        if (result == android.app.Activity.RESULT_OK) {
            prefs.addEvent(tr("✉ SMS gitti: {0}", shown))
            return
        }
        val retry = intent.getIntExtra("r", 0) + 1
        prefs.addEvent(tr("✉ SMS gitmedi: {0} (kod {1})", shown, result))
        if (retry <= MAX_RETRY) add(ctx, intent.getStringExtra("m") ?: return, intent.getLongExtra("t", 0L), to, retry)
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
