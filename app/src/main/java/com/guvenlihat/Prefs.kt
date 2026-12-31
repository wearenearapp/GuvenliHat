package com.guvenlihat

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date

data class SafeContact(val name: String, val number: String)

/** TELEGRAM_SMS: önce internetten Telegram, gitmezse (internet kapalı vb.) SMS. */
enum class NotifyMethod {
    NONE, SMS, TELEGRAM, TELEGRAM_SMS;

    val usesSms get() = this == SMS || this == TELEGRAM_SMS
    val usesTelegram get() = this == TELEGRAM || this == TELEGRAM_SMS
}

/** Süre sınırının hangi aramalara uygulanacağı. */
enum class LimitMode { UNKNOWN_ONLY, ALL_EXCEPT_SAFE }

/** Tüm ayarlar ve küçük kalıcı veriler. */
class Prefs(context: Context) {

    private val app: Context = context.applicationContext

    private val sp: SharedPreferences = storage(context.applicationContext).getSharedPreferences(FILE, Context.MODE_PRIVATE)

    companion object {
        private const val FILE = "guvenli_hat"

        @Volatile
        private var moved = false

        /**
         * Bakım özellikleri olan sürümde ayarlar, ekran kilidi hiç açılmamışken de okunabilen bölümde durur:
         * telefon gece kendiliğinden yeniden açılırsa hareketsizlik takibi ve mesajlar çalışsın.
         */
        private fun storage(app: Context): Context {
            if (!BuildConfig.CARE_FEATURES || android.os.Build.VERSION.SDK_INT < 24) return app
            val open = app.createDeviceProtectedStorageContext()
            if (!moved && LockedGuard.unlocked(app)) {
                synchronized(this) {
                    if (!moved) {
                        try {
                            // Eski deneme sürümünden gelen ayarlar bir kez taşınır
                            if (java.io.File(app.dataDir, "shared_prefs/$FILE.xml").exists()) open.moveSharedPreferencesFrom(app, FILE)
                        } catch (e: Exception) {
                        }
                        moved = true
                    }
                }
            }
            return open
        }
    }

    /** Hemen diske yazar (süreç kapanmadan önce kalıcı olması gereken değerler). */
    fun putRawNow(key: String, value: String) = sp.edit().putString(key, value).commit().let { }

    /** Seçilen uygulama dili ("" = henüz seçilmedi). Yazma hemen biter: ekran yeniden kurulmadan okunabilsin. */
    var language: String
        get() = sp.getString("language", "") ?: ""
        set(value) {
            sp.edit().putString("language", value).commit()
        }

    /** Bildirimlerde görünen ad, örn. "Annem". */
    var protectedName: String
        get() = sp.getString("protected_name", "") ?: ""
        set(value) = sp.edit().putString("protected_name", value.trim()).apply()

    val whoName: String get() = protectedName.ifBlank { tr("Korunan kişi") }

    /** 0 = kapalı */
    var limitMinutes: Int
        get() = sp.getInt("limit_minutes", 10)
        set(value) = sp.edit().putInt("limit_minutes", value).apply()

    var limitMode: LimitMode
        get() = enumOr(sp.getString("limit_mode", null), LimitMode.UNKNOWN_ONLY)
        set(value) = sp.edit().putString("limit_mode", value.name).apply()

    var redialBlockMinutes: Int
        get() = sp.getInt("redial_block_minutes", 60)
        set(value) = sp.edit().putInt("redial_block_minutes", value).apply()

    var filterUnknown: Boolean
        get() = sp.getBoolean("filter_unknown", true)
        set(value) {
            sp.edit().putBoolean("filter_unknown", value).apply()
            LockedGuard.saveSettings(app)
        }

    var notifyMethod: NotifyMethod
        get() = enumOr(sp.getString("notify_method", null), NotifyMethod.NONE)
        set(value) = sp.edit().putString("notify_method", value.name).apply()

    var telegramToken: String
        get() = sp.getString("tg_token", "") ?: ""
        set(value) = sp.edit().putString("tg_token", value.trim()).apply()

    var telegramChatId: String
        get() = sp.getString("tg_chat_id", "") ?: ""
        set(value) = sp.edit().putString("tg_chat_id", value.trim()).apply()

    var telegramChatTitle: String
        get() = sp.getString("tg_chat_title", "") ?: ""
        set(value) = sp.edit().putString("tg_chat_title", value).apply()

    var lastEmergencyCallAt: Long
        get() = sp.getLong("last_emergency", 0L)
        set(value) {
            sp.edit().putLong("last_emergency", value).apply()
            LockedGuard.saveSettings(app)
        }

    /** İlk açılışta bilgilendirme ve onay ekranı kabul edildi mi (zaman damgası, 0 = hayır) */
    var consentAt: Long
        get() = sp.getLong("consent_at", 0L)
        set(value) = sp.edit().putLong("consent_at", value).apply()

    /** İlk açılışta "Bu telefon kimin?" sorusuna "korunacak kişinin" ya da "yine de burada kur" denildi mi */
    var ownerConfirmed: Boolean
        get() = sp.getBoolean("owner_confirmed", false)
        set(value) = sp.edit().putBoolean("owner_confirmed", value).apply()

    // ---------- Adım adım kurulum ----------

    /** Adım adım kurulum bitti mi? Bitene kadar Aile ekranı ayar listesi yerine sıradaki adımı gösterir. */
    var setupDone: Boolean
        get() = sp.getBoolean("setup_done", false)
        set(value) = sp.edit().putBoolean("setup_done", value).apply()

    /** Güncellemeden önce kurulumu bitirmiş telefonlarda adımlar baştan sorulmasın (bir kez karar verilir). */
    fun initSetupState() {
        if (!sp.contains("setup_done")) setupDone = wasDefaultDialer
    }

    /** Durumu telefondan okunamayan adımlar (Xiaomi ayarları, deneme mesajı) için "yaptım" ya da "geç" kaydı. */
    fun stepState(id: String): String = sp.getString("step_$id", "") ?: ""

    fun setStepState(id: String, state: String) = sp.edit().putString("step_$id", state).apply()

    // ---------- Güvenlik uyarıları ----------

    var helpButtonEnabled: Boolean
        get() = sp.getBoolean("help_button", true)
        set(value) = sp.edit().putBoolean("help_button", value).apply()

    var helpSentAt: Long
        get() = sp.getLong("help_sent_at", 0L)
        set(value) = sp.edit().putLong("help_sent_at", value).apply()

    /** Her Pazar 19:00'da aileye haftalık özet. */
    var weeklyReport: Boolean
        get() = sp.getBoolean("weekly_report", true)
        set(value) = sp.edit().putBoolean("weekly_report", value).apply()

    /** Yalnızca gösterim sürümü: dil değişince her şey baştan başlasın. */
    fun clearAll() {
        sp.edit().clear().commit()
    }

    fun getRaw(key: String): String? = sp.getString(key, null)
    fun putRaw(key: String, value: String) = sp.edit().putString(key, value).apply()

    var lowBatteryAlert: Boolean
        get() = sp.getBoolean("low_battery_alert", true)
        set(value) = sp.edit().putBoolean("low_battery_alert", value).apply()

    var lowBatteryAlerted: Boolean
        get() = sp.getBoolean("low_battery_alerted", false)
        set(value) = sp.edit().putBoolean("low_battery_alerted", value).apply()

    var bootAlert: Boolean
        get() = sp.getBoolean("boot_alert", true)
        set(value) = sp.edit().putBoolean("boot_alert", value).apply()

    /** Aileye haber verilen son açılışın sistemdeki sırası (-1 = henüz bakılmadı). */
    var bootSeen: Int
        get() = sp.getInt("boot_seen", -1)
        set(value) {
            sp.edit().putInt("boot_seen", value).commit()
        }

    /** Telefonun çalıştığı bilinen son an (kapanış, arama, düzenli kontrol). */
    var lastAliveAt: Long
        get() = maxOf(sp.getLong("last_alive", 0L), lastTickAt)
        set(value) {
            sp.edit().putLong("last_alive", value).commit()
        }

    var lastTickAt: Long
        get() = sp.getLong("last_tick_at", 0L)
        set(value) = sp.edit().putLong("last_tick_at", value).apply()

    // ---------- Bakım modülü: hareketsizlik ve konum ----------

    /** 0 = kapalı */
    var inactivityHours: Int
        get() = sp.getInt("inactivity_hours", 0)
        set(value) = sp.edit().putInt("inactivity_hours", value).apply()

    var sleepStart: Int
        get() = sp.getInt("sleep_start", 22)
        set(value) = sp.edit().putInt("sleep_start", value).apply()

    var sleepEnd: Int
        get() = sp.getInt("sleep_end", 8)
        set(value) = sp.edit().putInt("sleep_end", value).apply()

    var inactivityAlerted: Boolean
        get() = sp.getBoolean("inactivity_alerted", false)
        set(value) = sp.edit().putBoolean("inactivity_alerted", value).apply()

    var lastActivityAt: Long
        get() = sp.getLong("last_activity_at", 0L)
        set(value) = sp.edit().putLong("last_activity_at", value).apply()

    /** Hareketsizlikte önce telefonda sesli "İyi misiniz?" sorulsun mu (varsayılan: evet). */
    var checkInEnabled: Boolean
        get() = sp.getBoolean("checkin_enabled", true)
        set(value) = sp.edit().putBoolean("checkin_enabled", value).apply()

    /** "İyi misiniz?" sesi: 0 = alarm sesi, 1 = zil sesi */
    var checkInSound: Int
        get() = sp.getInt("checkin_sound", 0)
        set(value) = sp.edit().putInt("checkin_sound", value).apply()

    /** 0: kontrol yok; 1..3: kaçıncı deneme */
    var checkInStage: Int
        get() = sp.getInt("checkin_stage", 0)
        set(value) = sp.edit().putInt("checkin_stage", value).commit().let { }

    var checkInStartedAt: Long
        get() = sp.getLong("checkin_started_at", 0L)
        set(value) = sp.edit().putLong("checkin_started_at", value).apply()

    /** Otomatik aramanın kaçıncı turu (1 ya da 2). */
    var checkInRound: Int
        get() = sp.getInt("checkin_round", 1)
        set(value) = sp.edit().putInt("checkin_round", value).commit().let { }

    /** Sıradaki adımın zamanı: iki ayrı zamanlayıcı aynı adımı iki kez yürütmesin. */
    var checkInNextAt: Long
        get() = sp.getLong("checkin_next_at", 0L)
        set(value) = sp.edit().putLong("checkin_next_at", value).commit().let { }

    var checkInAlertText: String?
        get() = sp.getString("checkin_alert_text", null)
        set(value) = sp.edit().putString("checkin_alert_text", value).apply()

    /** Son kullanım neye dayanıyor (Son olaylar'da gösterilir, telefonda kalır). */
    var lastUseNote: String
        get() = sp.getString("last_use_note", "") ?: ""
        set(value) = sp.edit().putString("last_use_note", value).apply()

    /** Kısa deneme: 5 dakika hareketsizlik yeter. Unutulup kalmasın diye 2 saat sonra kendiliğinden kapanır. */
    var quickUntil: Long
        get() = sp.getLong("quick_until", 0L)
        set(value) = sp.edit().putLong("quick_until", value).apply()

    var inactivityQuick: Boolean
        get() = sp.getBoolean("inactivity_quick", false)
        set(value) = sp.edit().putBoolean("inactivity_quick", value).commit().let { }

    /** Sorular 5 yerine 1 dakika arayla gelsin (denemelerde). */
    var checkInFast: Boolean
        get() = sp.getBoolean("checkin_fast", false)
        set(value) = sp.edit().putBoolean("checkin_fast", value).apply()

    /** Kontrol neden başladı: CheckIn.REASON_* */
    var checkInReason: String
        get() = sp.getString("checkin_reason", "") ?: ""
        set(value) = sp.edit().putString("checkin_reason", value).apply()

    /** Aileye "cevap vermedi" haberi gittiği an. */
    var checkInAlertedAt: Long
        get() = sp.getLong("checkin_alerted_at", 0L)
        set(value) = sp.edit().putLong("checkin_alerted_at", value).apply()

    /** Her gün sorulacak saat; -1 = kapalı */
    var dailyCheckHour: Int
        get() = sp.getInt("daily_check_hour", -1)
        set(value) = sp.edit().putInt("daily_check_hour", value).apply()

    var lastDailyCheckAt: Long
        get() = sp.getLong("last_daily_check", 0L)
        set(value) = sp.edit().putLong("last_daily_check", value).apply()

    /** Cevap gelmezse güvenli kişiler hoparlör açık sırayla aransın mı (korunan kişinin onayıyla açılır). */
    var checkInAutoCall: Boolean
        get() = sp.getBoolean("checkin_auto_call", false)
        set(value) = sp.edit().putBoolean("checkin_auto_call", value).apply()

    /** Bakım özelliklerinden en az biri açık mı? */
    val careOn: Boolean get() = inactivityHours > 0 || inactivityQuick || dailyCheckHour >= 0 || locationEnabled

    /**
     * Telefonu bizim kullandığımız zaman aralıkları (soru ekranı, otomatik arama). Bu aralıktaki olaylar
     * "kullanıldı" sayılmaz; yoksa kilitsiz telefonda kendi ekranımızın kapanması "iyi" sanılır.
     */
    @Synchronized
    fun addOwnWindow(start: Long, end: Long) {
        val list = (ownWindows().filter { start - it.second < 3 * 24 * 60 * 60_000L } + (start to end)).takeLast(40)
        saveOwnWindows(list)
    }

    /** Son aralık beklenenden erken bitti (otomatik arama tamamlandı). */
    @Synchronized
    fun endLastOwnWindow(end: Long) {
        val list = ownWindows()
        val last = list.lastOrNull() ?: return
        if (last.second > end) saveOwnWindows(list.dropLast(1) + (last.first to end))
    }

    fun inOwnWindow(time: Long): Boolean = ownWindows().any { time in it.first..it.second }

    fun ownWindows(): List<Pair<Long, Long>> =
        (sp.getString("own_windows", "") ?: "").split(";").mapNotNull { w ->
            val a = w.split("-")
            val s = a.getOrNull(0)?.toLongOrNull()
            val e = a.getOrNull(1)?.toLongOrNull()
            if (s != null && e != null) s to e else null
        }

    private fun saveOwnWindows(list: List<Pair<Long, Long>>) {
        sp.edit().putString("own_windows", list.joinToString(";") { "${it.first}-${it.second}" }).commit()
    }

    /** Kontrol ekranı açıkken (uygulama ön plandayken) alınan konum: arka plan izni yoksa yedek. */
    fun setCheckInLocation(loc: android.location.Location) {
        sp.edit()
            .putString("checkin_loc", "${loc.latitude},${loc.longitude},${loc.time},${if (loc.hasAccuracy()) loc.accuracy else -1f}")
            .apply()
    }

    fun checkInLocation(): android.location.Location? {
        val parts = sp.getString("checkin_loc", null)?.split(",") ?: return null
        if (parts.size < 4) return null
        return try {
            android.location.Location("checkin").apply {
                latitude = parts[0].toDouble()
                longitude = parts[1].toDouble()
                time = parts[2].toLong()
                val acc = parts[3].toFloat()
                if (acc >= 0f) accuracy = acc
            }
        } catch (e: Exception) {
            null
        }
    }

    /** Telefonun kullanıcı dokunmadan uyandığı anlar (gelen arama, kendi bildirimlerimiz). */
    @Synchronized
    fun addSystemWake(time: Long) {
        val arr = try { JSONArray(sp.getString("system_wakes", "[]")) } catch (e: Exception) { JSONArray() }
        val list = (0 until arr.length()).map { arr.optLong(it) }.filter { time - it < 3 * 24 * 60 * 60_000L } + time
        val out = JSONArray()
        list.takeLast(60).forEach { out.put(it) }
        sp.edit().putString("system_wakes", out.toString()).apply()
    }

    fun systemWakes(): List<Long> {
        val arr = try { JSONArray(sp.getString("system_wakes", "[]")) } catch (e: Exception) { JSONArray() }
        return (0 until arr.length()).map { arr.optLong(it) }
    }

    var locationEnabled: Boolean
        get() = sp.getBoolean("location_enabled", false)
        set(value) = sp.edit().putBoolean("location_enabled", value).apply()

    /** true: belirli saatlerde (locationTimes), false: belirli aralıklarla */
    var locationAtTimes: Boolean
        get() = sp.getBoolean("location_at_times", false)
        set(value) = sp.edit().putBoolean("location_at_times", value).apply()

    /** Konumun gönderileceği saatler (0–23), örn. [9, 14, 17] */
    var locationTimes: List<Int>
        get() = (sp.getString("location_times", "9,14,18") ?: "")
            .split(",").mapNotNull { it.trim().toIntOrNull() }.filter { it in 0..23 }.distinct().sorted()
        set(value) = sp.edit().putString("location_times", value.distinct().sorted().joinToString(",")).apply()

    var locationIntervalHours: Int
        get() = sp.getInt("location_interval", 2)
        set(value) = sp.edit().putInt("location_interval", value).apply()

    /** start == end: bütün gün */
    var locationStart: Int
        get() = sp.getInt("location_start", 9)
        set(value) = sp.edit().putInt("location_start", value).apply()

    var locationEnd: Int
        get() = sp.getInt("location_end", 21)
        set(value) = sp.edit().putInt("location_end", value).apply()

    var lastLocationSentAt: Long
        get() = sp.getLong("last_location_sent", 0L)
        set(value) = sp.edit().putLong("last_location_sent", value).apply()

    /** Gelen aramada arayanın adını sesli oku */
    var announceCaller: Boolean
        get() = sp.getBoolean("announce_caller", false)
        set(value) = sp.edit().putBoolean("announce_caller", value).apply()

    /** "Arama bekliyorum": bu zamana kadar bilinmeyen aramalar engellenmez. */
    var relaxUntil: Long
        get() = sp.getLong("relax_until", 0L)
        set(value) {
            sp.edit().putLong("relax_until", value).apply()
            LockedGuard.saveSettings(app)
        }

    val relaxActive: Boolean get() = relaxUntil > System.currentTimeMillis()

    var missedCount: Int
        get() = sp.getInt("missed_count", 0)
        set(value) = sp.edit().putInt("missed_count", value).apply()

    var missedLastName: String
        get() = sp.getString("missed_last_name", "") ?: ""
        set(value) = sp.edit().putString("missed_last_name", value).apply()

    /** Rehberin son görülen hali (ContactsWatcher kullanır). */
    var contactSnapshot: String?
        get() = sp.getString("contact_snapshot", null)
        set(value) = sp.edit().putString("contact_snapshot", value).apply()

    var wasDefaultDialer: Boolean
        get() = sp.getBoolean("was_default_dialer", false)
        set(value) = sp.edit().putBoolean("was_default_dialer", value).apply()

    /** Uzun görüşme kesilince sırayla aranacak kişiler (en çok 3). */
    var safeContacts: List<SafeContact>
        get() {
            val raw = sp.getString("safe_contacts", null) ?: return emptyList()
            return try {
                val arr = JSONArray(raw)
                (0 until arr.length()).map { i ->
                    val o = arr.getJSONObject(i)
                    SafeContact(o.optString("name"), o.optString("number"))
                }
            } catch (e: Exception) {
                emptyList()
            }
        }
        set(value) {
            val arr = JSONArray()
            value.forEach { arr.put(JSONObject().put("name", it.name).put("number", it.number)) }
            sp.edit().putString("safe_contacts", arr.toString()).apply()
        }

    // ---------- PIN ----------

    val hasPin: Boolean get() = !sp.getString("pin_hash", null).isNullOrEmpty()

    fun setPin(pin: String) = sp.edit().putString("pin_hash", hash(pin)).apply()

    fun checkPin(pin: String): Boolean = sp.getString("pin_hash", null) == hash(pin)

    private fun hash(pin: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(("guvenlihat:$pin").toByteArray())
        return digest.joinToString("") { String.format("%02x", it) }
    }

    // ---------- Kesilen numaranın geri aranma engeli ----------

    fun blockRedial(numberKey: String, minutes: Int) {
        if (numberKey.isEmpty()) return
        val o = jsonObject("redial_blocks")
        o.put(numberKey, System.currentTimeMillis() + minutes * 60_000L)
        sp.edit().putString("redial_blocks", o.toString()).apply()
    }

    /** Engel bitiş zamanı; engel yoksa 0. */
    fun redialBlockedUntil(numberKey: String): Long {
        if (numberKey.isEmpty()) return 0L
        val until = jsonObject("redial_blocks").optLong(numberKey, 0L)
        return if (until > System.currentTimeMillis()) until else 0L
    }

    // ---------- Olay geçmişi ----------

    @Synchronized
    fun addEvent(text: String) {
        val stamp = SimpleDateFormat("dd.MM HH:mm", L.locale).format(Date())
        val list = mutableListOf("$stamp  $text")
        list.addAll(events())
        val out = JSONArray()
        list.take(50).forEach { out.put(it) }
        sp.edit().putString("events", out.toString()).apply()
    }

    fun events(): List<String> {
        val arr = try {
            JSONArray(sp.getString("events", "[]"))
        } catch (e: Exception) {
            JSONArray()
        }
        return (0 until arr.length()).map { arr.optString(it) }
    }

    // ---------- Engellenen aramalar ----------

    /** Engellenen aramanın numarası ve saati: bazı telefonlar (Samsung) bunu kayda "cevapsız" diye yazıyor. */
    @Synchronized
    fun addBlocked(number: String?, time: Long) {
        val arr = JSONArray().put(JSONArray().put(PhoneUtils.key(number)).put(time))
        val old = blockedRaw()
        for (i in 0 until minOf(old.length(), 99)) arr.put(old.get(i))
        sp.edit().putString("blocked_calls", arr.toString()).commit()
    }

    private fun blockedRaw(): JSONArray = try {
        JSONArray(sp.getString("blocked_calls", "[]"))
    } catch (e: Exception) {
        JSONArray()
    }

    fun blockedCalls(): List<Pair<String, Long>> = blockedRaw().let { a ->
        (0 until a.length()).mapNotNull { a.optJSONArray(it)?.let { e -> e.optString(0) to e.optLong(1) } }
    }

    // ---------- Bildirim sıklığı sınırı ----------

    /** Aynı anahtar için [windowMs] içinde ikinci kez true dönmez. */
    @Synchronized
    fun shouldNotify(key: String, windowMs: Long): Boolean {
        val now = System.currentTimeMillis()
        val last = sp.getLong("thr_$key", 0L)
        if (now - last < windowMs) return false
        sp.edit().putLong("thr_$key", now).apply()
        return true
    }

    private fun jsonObject(key: String): JSONObject = try {
        JSONObject(sp.getString(key, "{}") ?: "{}")
    } catch (e: Exception) {
        JSONObject()
    }

    private inline fun <reified T : Enum<T>> enumOr(name: String?, default: T): T =
        if (name == null) default else runCatching { enumValueOf<T>(name) }.getOrDefault(default)
}
