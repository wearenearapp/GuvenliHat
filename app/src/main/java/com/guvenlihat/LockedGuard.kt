package com.guvenlihat

import android.content.Context
import android.os.Build
import android.os.UserManager
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID

/**
 * Telefon yeniden açılıp ekran kilidi daha hiç açılmamışken koruma.
 *
 * O sırada rehber ve ayarlar şifreli olduğu için okunamaz. Kilit açıkken rehberdeki numaraların yalnızca
 * özetleri (isim yok, numaranın kendisi yok) telefonun kilitliyken de okunabilen bölümüne yazılır; süzgeç
 * gelen numarayı bununla karşılaştırır. Liste okunamazsa arama ENGELLENMEZ: ailenin araması kaçmasın.
 * Kayıtlı aramada telefonun kendi arama ekranı çıkar. Aileye haber kilit açılınca gider.
 */
object LockedGuard {

    private const val FILE = "kilit_oncesi"
    private const val MAX_PENDING = 30

    fun unlocked(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 24 || ctx.getSystemService(UserManager::class.java)?.isUserUnlocked != false

    private fun sp(ctx: Context) = ctx.applicationContext.createDeviceProtectedStorageContext()
        .getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private fun digest(salt: String, key: String): String =
        MessageDigest.getInstance("SHA-256").digest((salt + key).toByteArray()).take(10).joinToString("") { "%02x".format(it) }

    /** Rehberin tamamı okunduğunda çağrılır; okunamadıysa çağrılmaz, eski liste kalır. */
    fun saveNumbers(ctx: Context, keys: Set<String>) {
        if (Demo.on || !unlocked(ctx)) return
        try {
            val sp = sp(ctx)
            val salt = sp.getString("salt", null) ?: UUID.randomUUID().toString()
            val all = (keys + Prefs(ctx).safeContacts.map { PhoneUtils.key(it.number) }).filter { it.isNotEmpty() }
            sp.edit().putString("salt", salt).putInt("digits", PhoneUtils.keyLength)
                .putStringSet("known", all.map { digest(salt, it) }.toSet()).apply()
            saveSettings(ctx)
        } catch (e: Exception) {
        }
    }

    fun saveSettings(ctx: Context) {
        if (Demo.on || !unlocked(ctx)) return
        try {
            val p = Prefs(ctx)
            sp(ctx).edit().putBoolean("on", p.filterUnknown && !Migration.retired(ctx))
                .putLong("relax", p.relaxUntil).putLong("emergency", p.lastEmergencyCallAt).apply()
        } catch (e: Exception) {
        }
    }

    /** Ekran kilidi açılmadan gelen arama engellensin mi? Emin olunamayan her durumda hayır. */
    fun shouldBlock(ctx: Context, number: String?): Boolean = try {
        val sp = sp(ctx)
        val known = sp.getStringSet("known", null)
        val salt = sp.getString("salt", null)
        val now = System.currentTimeMillis()
        if (!sp.getBoolean("on", false) || known.isNullOrEmpty() || salt == null ||
            sp.getLong("relax", 0L) > now || now - sp.getLong("emergency", 0L) < CallManager.EMERGENCY_GRACE_MS
        ) {
            false
        } else {
            val digits = number?.filter { it.isDigit() } ?: ""
            // Gizli numara engellenir; kısa numaralarda (servis, acil) emin olunamaz
            digits.isEmpty() || (digits.length >= 7 && digest(salt, digits.takeLast(sp.getInt("digits", 10))) !in known)
        }
    } catch (e: Exception) {
        false
    }

    fun remember(ctx: Context, number: String?) {
        try {
            val sp = sp(ctx)
            val list = JSONArray(sp.getString("pending", "[]"))
            if (list.length() < MAX_PENDING) list.put(JSONObject().put("n", number ?: "").put("t", System.currentTimeMillis()))
            sp.edit().putString("pending", list.toString()).commit()
        } catch (e: Exception) {
        }
    }

    /** Kilit açılınca: o arada engellenenler aileye bildirilir. */
    @Synchronized
    fun reportPending(ctx: Context) {
        if (Demo.on || !unlocked(ctx)) return
        try {
            val sp = sp(ctx)
            val list = JSONArray(sp.getString("pending", "[]"))
            if (list.length() == 0) return
            sp.edit().remove("pending").commit()
            for (i in 0 until list.length()) {
                val e = list.getJSONObject(i)
                CallManager.reportBlocked(
                    ctx, e.optString("n").ifEmpty { null }, CallManager.REASON_UNKNOWN, e.optLong("t", System.currentTimeMillis()),
                )
            }
        } catch (e: Exception) {
        }
    }
}
