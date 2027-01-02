package com.guvenlihat

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.os.Build
import org.json.JSONArray

/**
 * Hafif başlangıç (Android 11+): uygulama önce yalnızca "arama süzme" görevini alır. Telefon uygulaması olmaz,
 * hiçbir izin istemez. Rehber izni yokken Android rehberdeki kişilerin aramasını süzgece hiç göndermez
 * (CallScreeningService.onScreenCall belgesi): gelen her numara rehberde kayıtlı değildir.
 * Android 10 bu kurala uymuyor, rehberdekileri de gönderiyor (sanal telefon, 2 Oca 2027): orada eski kurulum geçerlidir.
 * Android 13+ bildirim iznini bu görevle birlikte kendisi verir, ayrıca sorulmaz.
 * Gizli numaralar da gönderilmez; onları yalnızca tam koruma engeller.
 */
object Light {

    private const val KEY = "light_blocked"
    private const val CHANNEL = "blocked_v1"
    private const val NOTE_ID = 1005
    private const val MAX = 50
    private const val DAYS_FOR_FULL = 3

    /** Hafif başlangıç bu telefonda geçerli mi? Telefon uygulaması olunca (tam koruma) biter. */
    fun mode(ctx: Context): Boolean {
        if (!BuildConfig.LIGHT || Demo.on || Build.VERSION.SDK_INT < 30) return false
        if (Setup.isDefaultDialer(ctx) || Prefs(ctx).wasDefaultDialer) return false
        return try {
            ctx.getSystemService(RoleManager::class.java)?.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING) == true
        } catch (e: Exception) {
            false
        }
    }

    fun active(ctx: Context): Boolean = mode(ctx) && Setup.hasScreeningRole(ctx)

    fun request(act: Activity, code: Int) {
        if (Build.VERSION.SDK_INT < 29) return
        try {
            val rm = act.getSystemService(RoleManager::class.java)
            @Suppress("DEPRECATION")
            act.startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING), code)
        } catch (e: Exception) {
            Setup.openDefaultApps(act)
        }
    }

    // ---------- Engellenen aramalar: yalnızca bu telefonda durur ----------

    private fun raw(ctx: Context): JSONArray = try {
        JSONArray(Prefs(ctx).getRaw(KEY) ?: "[]")
    } catch (e: Exception) {
        JSONArray()
    }

    /** Yeniden eskiye: numara, zaman. */
    fun list(ctx: Context): List<Pair<String, Long>> {
        val arr = raw(ctx)
        return (0 until arr.length()).mapNotNull { i -> arr.optJSONArray(i)?.let { it.optString(0) to it.optLong(1) } }
    }

    @Synchronized
    fun record(ctx: Context, number: String?, time: Long, text: String) {
        val arr = JSONArray().put(JSONArray().put(number ?: "").put(time))
        val old = raw(ctx)
        for (i in 0 until minOf(old.length(), MAX - 1)) arr.put(old.get(i))
        Prefs(ctx).putRaw(KEY, arr.toString())
        notify(ctx, text)
    }

    private fun notify(ctx: Context, text: String) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        // Sessiz: engellenen arama telefonu yine rahatsız etmesin
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, tr("Engellenen aramalar"), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
        )
        val pi = PendingIntent.getActivity(
            ctx, 24, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_call)
            .setContentTitle(BuildConfig.APP_NAME)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        try {
            nm.notify(NOTE_ID, n)
        } catch (e: Exception) {
        }
    }

    fun clearNote(ctx: Context) {
        ctx.getSystemService(NotificationManager::class.java)?.cancel(NOTE_ID)
    }

    /** Tam koruma ancak fayda görülünce önerilir: ilk engellenen aramadan ya da birkaç günden sonra. */
    fun timeForFull(ctx: Context): Boolean {
        val since = System.currentTimeMillis() - Prefs(ctx).consentAt
        return list(ctx).isNotEmpty() || since > DAYS_FOR_FULL * 24L * 60 * 60_000L
    }
}
