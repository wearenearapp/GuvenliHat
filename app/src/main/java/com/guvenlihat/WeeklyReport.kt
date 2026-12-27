package com.guvenlihat

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/**
 * Haftalık özet: her Pazar 19:00'da aileye o haftanın kısa özeti gider
 * (kaç arama engellendi, kaç görüşme kesildi, koruma durumu).
 * Sayaçlar olay anında artırılır; özet gönderilince sıfırlanır.
 */
object WeeklyReport {

    const val ACTION = "com.guvenlihat.WEEKLY_REPORT"
    private const val KEY = "weekly_stats"
    private const val TOTAL = "blocked_total"

    const val BLOCKED = "blocked"          // bilinmeyen/gizli arama engellendi
    const val CUT = "cut"                  // uzun görüşme otomatik kesildi
    const val HELP = "help"                // Yardım düğmesi
    const val OUT_UNKNOWN = "out_unknown"  // rehberde olmayan bir numarayı aradı

    @Synchronized
    fun count(ctx: Context, what: String, number: String? = null) {
        val prefs = Prefs(ctx)
        if (what == BLOCKED) prefs.putRaw(TOTAL, (totalBlocked(ctx) + 1).toString())
        val o = load(prefs)
        o.put(what, o.optInt(what, 0) + 1)
        if (what == BLOCKED) {
            val nums = o.optJSONArray("nums") ?: JSONArray()
            val k = PhoneUtils.key(number).ifEmpty { "gizli" }
            val seen = (0 until nums.length()).any { nums.optString(it) == k }
            if (!seen && nums.length() < 200) nums.put(k)
            o.put("nums", nums)
        }
        prefs.putRaw(KEY, o.toString())
    }

    private fun load(prefs: Prefs): JSONObject = try {
        JSONObject(prefs.getRaw(KEY) ?: "{}")
    } catch (e: Exception) {
        JSONObject()
    }

    /** Baştan beri engellenen arama sayısı; eski sürümden gelende bu haftanın sayısından başlar. */
    fun totalBlocked(ctx: Context): Int {
        val prefs = Prefs(ctx)
        return prefs.getRaw(TOTAL)?.toIntOrNull() ?: load(prefs).optInt(BLOCKED, 0)
    }

    /** Özet metni (SMS'te en fazla 2 parça olacak kadar kısa). */
    fun text(ctx: Context): String {
        val prefs = Prefs(ctx)
        val o = load(prefs)
        val blocked = o.optInt(BLOCKED, 0)
        val distinct = o.optJSONArray("nums")?.length() ?: 0
        val cut = o.optInt(CUT, 0)
        val help = o.optInt(HELP, 0)
        val out = o.optInt(OUT_UNKNOWN, 0)
        val sb = StringBuilder(tr("📊 Haftalık özet: "))
        sb.append(
            if (blocked == 0) tr("Bu hafta engellenen arama yok.")
            else tr("Rehberde kayıtlı olmayan numaralardan {0} arama engellendi", blocked) + (if (distinct > 1) tr(" ({0} farklı numara).", distinct) else "."),
        )
        if (cut > 0) sb.append(tr(" {0} uzun görüşme otomatik kesildi.", cut))
        if (out > 0) sb.append(tr(" Rehberde kayıtlı olmayan numaraları {0} kez aradı.", out))
        if (help > 0) sb.append(tr(" Yardım düğmesine {0} kez basıldı.", help))
        val problems = mutableListOf<String>()
        if (!Setup.isDefaultDialer(ctx)) problems.add(tr("aramaları WeAreNear karşılamıyor"))
        if (Setup.missingPermissions(ctx, prefs).isNotEmpty()) problems.add(tr("bazı izinler kapalı"))
        if (!Setup.batteryOk(ctx)) problems.add(tr("pil kısıtlaması açık"))
        if (problems.isEmpty()) sb.append(tr(" ✓ Koruma açık, her şey yolunda."))
        else sb.append(tr(" ⚠ Dikkat: ") + problems.joinToString(", ") + tr(". Telefonu kontrol edin."))
        // Öneri satırı yalnızca her şey yolundaysa ve SMS 2 parçayı (134 karakter) aşmayacaksa eklenir.
        val invite = tr(" Bir yakınınıza önerin: wearenear.app")
        if (problems.isEmpty() && sb.length + invite.length <= 134) sb.append(invite)
        return sb.toString()
    }

    /** Özeti gönderir, sayaçları sıfırlar, bir sonrakini kurar. */
    fun sendNow(ctx: Context) {
        val prefs = Prefs(ctx)
        if (prefs.weeklyReport && !Migration.retired(ctx)) {
            Notifier.send(ctx, text(ctx), throttleKey = "weekly_report", throttleMs = 3 * 24 * 60 * 60_000L)
            prefs.putRaw(KEY, "{}")
        }
        schedule(ctx)
    }

    /** Bir sonraki Pazar 19:00 (geçtiyse sonraki hafta). */
    fun nextAt(now: Long): Long {
        val c = Calendar.getInstance()
        c.timeInMillis = now
        c.set(Calendar.HOUR_OF_DAY, 19); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
        while (c.get(Calendar.DAY_OF_WEEK) != Calendar.SUNDAY || c.timeInMillis <= now) c.add(Calendar.DAY_OF_YEAR, 1)
        return c.timeInMillis
    }

    fun schedule(ctx: Context) {
        if (Demo.on) return
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getBroadcast(
            ctx, 21, Intent(ctx, CareReceiver::class.java).setAction(ACTION),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        if (!Prefs(ctx).weeklyReport || Migration.retired(ctx)) {
            am.cancel(pi); return
        }
        // Tam saat gerekmez; birkaç dakika gecikme sorun değil (pil dostu).
        try {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nextAt(System.currentTimeMillis()), pi)
        } catch (e: Exception) {
            am.set(AlarmManager.RTC_WAKEUP, nextAt(System.currentTimeMillis()), pi)
        }
    }
}
