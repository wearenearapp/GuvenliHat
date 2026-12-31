package com.guvenlihat

import android.Manifest
import android.app.AlarmManager
import android.app.AppOpsManager
import android.app.PendingIntent
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.provider.CallLog
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Bakım modülü (isteğe bağlı, varsayılanda kapalı):
 *  - Hareketsizlik uyarısı: belirlenen süre telefon hiç kullanılmazsa aileye haber verir
 *    (uyku saatleri sayılmaz).
 *  - Aralıklı konum: belirlenen saatler arasında düzenli olarak konum ve pil bilgisi gönderir.
 * Her 30 dakikada bir alarmla uyanır; sürekli çalışan bir servis yoktur (pil dostu).
 */
object CareMonitor {

    private const val ACTION_TICK = "com.guvenlihat.CARE_TICK"
    private const val TICK_MS = 30 * 60_000L
    private const val HOUR = 60 * 60_000L
    const val QUICK_MS = 5 * 60_000L

    // ---------------- Planlama ----------------

    fun isActive(prefs: Prefs) = prefs.careOn || prefs.lowBatteryAlert || prefs.checkInStage > 0

    /** Bir sonraki kontrolü kurar (gerekmiyorsa iptal eder). */
    fun schedule(ctx: Context) {
        if (Demo.on) return
        WeeklyReport.schedule(ctx)
        DailyCheck.schedule(ctx)
        CheckIn.schedule(ctx)
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val pi = tickIntent(ctx)
        if (!isActive(Prefs(ctx)) || Migration.retired(ctx)) {
            am.cancel(pi)
            am.cancel(exactIntent(ctx))
            return
        }
        // 5 dakikalık deneme: süre dolar dolmaz bakılsın (telefon kullanıldıkça ileri kayar)
        if (Prefs(ctx).inactivityQuick) {
            val now = System.currentTimeMillis()
            // Soru sürerken ya da aileye haber gittikten sonra: telefon yeniden kullanıldı mı diye dakikada bir bak
            val at = if (Prefs(ctx).checkInStage > 0) now + 60_000L
            else maxOf(Prefs(ctx).lastActivityAt + QUICK_MS + 2_000L, now + 5_000L)
            try {
                // Çalar saat alarmı: Android ve Xiaomi pil için ertelemez
                val show = PendingIntent.getActivity(ctx, 46, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
                am.setAlarmClock(AlarmManager.AlarmClockInfo(at, show), quickIntent(ctx))
            } catch (e: Exception) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, quickIntent(ctx))
            }
        } else {
            am.cancel(quickIntent(ctx))
        }
        // Düzenli kontrol (hareketsizlik, pil, aralıklı konum): esnek alarm, pil dostu
        try {
            am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + TICK_MS, pi)
        } catch (e: Exception) {
            am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + TICK_MS, pi)
        }
        // "Belirli saatlerde" konum: o saat için ayrı, TAM zamanlı alarm (Doze/Xiaomi geciktirmesin)
        val exactPi = exactIntent(ctx)
        val next = nextScheduledTime(Prefs(ctx), System.currentTimeMillis())
        if (next == null) {
            am.cancel(exactPi)
        } else {
            val at = next + 5_000L
            try {
                if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, exactPi)
                } else {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, exactPi)
                }
            } catch (e: Exception) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, exactPi)
            }
        }
    }

    private fun quickIntent(ctx: Context): PendingIntent =
        PendingIntent.getBroadcast(
            ctx, 12, Intent(ctx, CareReceiver::class.java).setAction(ACTION_TICK).putExtra("quick", true),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun exactIntent(ctx: Context): PendingIntent =
        PendingIntent.getBroadcast(
            ctx, 11, Intent(ctx, CareReceiver::class.java).setAction(ACTION_TICK).putExtra("exact", true),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun tickIntent(ctx: Context): PendingIntent =
        PendingIntent.getBroadcast(
            ctx, 10, Intent(ctx, CareReceiver::class.java).setAction(ACTION_TICK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    /** Uygulama içinde bir şey yapıldığında (ekran açıldı, arama) çağrılır. */
    fun markActive(ctx: Context) {
        val prefs = Prefs(ctx)
        val now = System.currentTimeMillis()
        // Soru ekranımız kapanınca alttaki ekranın öne gelmesi kullanım değildir
        if (!prefs.inOwnWindow(now)) {
            prefs.lastActivityAt = now
            prefs.lastUseNote = tr("uygulama ya da görüşme")
        }
        prefs.lastAliveAt = now
    }

    // ---------------- Her 30 dakikada bir ----------------

    fun onTick(ctx: Context, done: () -> Unit) {
        schedule(ctx)
        Outbox.resume(ctx)
        if (Migration.retired(ctx)) {
            done()
            return
        }
        val prefs = Prefs(ctx)
        val now = System.currentTimeMillis()
        prefs.lastTickAt = now
        val batteryAlert = checkBattery(ctx, prefs)
        CheckIn.checkUsedAfterAlert(ctx)

        if (prefs.inactivityQuick) checkQuick(ctx, prefs, now)
        var inactivityAlert = checkInactivity(ctx, prefs, now)
        val locationDue = isLocationDue(prefs, now)

        // Önce telefonda sesli "İyi misiniz?" sor; aileye ancak 3 kez cevapsız kalırsa haber gider (CheckIn)
        if (inactivityAlert != null && prefs.checkInEnabled) {
            prefs.inactivityAlerted = false // aileye henüz bir şey gitmedi: "tekrar kullanılıyor" mesajı da gitmesin
            CheckIn.start(ctx, CheckIn.REASON_INACTIVITY, inactivityAlert)
            inactivityAlert = null
        }

        // Pil haberine konum yalnızca bakım özelliklerinden biri açıksa eklenir
        val batteryWithLocation = batteryAlert != null && BuildConfig.CARE_FEATURES && prefs.careOn && hasLocationPermission(ctx)
        if (batteryAlert != null && !batteryWithLocation) Notifier.send(ctx, batteryAlert)

        if (inactivityAlert == null && !locationDue && !batteryWithLocation) {
            done()
            return
        }
        getLocation(ctx) { loc ->
            val extra = locationText(loc) + " " + batteryText(ctx)
            if (inactivityAlert != null) Notifier.send(ctx, "$inactivityAlert $extra")
            if (batteryWithLocation) Notifier.send(ctx, "$batteryAlert ${locationText(loc)}")
            if (locationDue) {
                prefs.lastLocationSentAt = now
                val time = SimpleDateFormat("HH:mm", L.locale).format(Date(now))
                Notifier.send(ctx, tr("📍 Konum ({0}): {1}", time, extra))
                showSharedNotice(ctx, time)
            }
            done()
        }
    }

    // ---------------- Düşük pil ----------------

    /** Pil %15 ve altına düşüp şarja takılmadıysa bir kez uyarı metni döner; şarja takılınca ya da %30'u geçince sıfırlanır. */
    private fun checkBattery(ctx: Context, prefs: Prefs): String? {
        if (!prefs.lowBatteryAlert) return null
        val bm = ctx.getSystemService(BatteryManager::class.java) ?: return null
        val level = try {
            bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        } catch (e: Exception) {
            -1
        }
        if (level !in 0..100) return null
        val charging = try {
            bm.isCharging
        } catch (e: Exception) {
            false
        }
        if (charging || level >= 30) {
            prefs.lowBatteryAlerted = false
            return null
        }
        if (level <= 15 && !prefs.lowBatteryAlerted) {
            prefs.lowBatteryAlerted = true
            return tr("🔋 Telefonun pili %{0} ve şarja takılı değil. Kapanmadan önce arayıp şarja takmasını hatırlatın.", level)
        }
        return null
    }

    /** Telefon yeniden açıldığında aileye haber ver. */
    fun onBoot(ctx: Context) {
        checkBoot(ctx)
        Outbox.resume(ctx)
        schedule(ctx)
    }

    /**
     * Telefon yeniden açıldıysa aileye bir kez haber verir. Yalnızca sistemin "açıldı" haberine güvenilmez:
     * Xiaomi, otomatik başlatma kapalıyken onu iletmiyor. Uygulama her uyandığında açılış sırasına kendisi bakar.
     */
    @Synchronized
    fun checkBoot(ctx: Context) {
        if (Demo.on) return
        val prefs = Prefs(ctx)
        val count = android.provider.Settings.Global.getInt(ctx.contentResolver, android.provider.Settings.Global.BOOT_COUNT, 0)
        val seen = prefs.bootSeen
        if (seen == count) return
        prefs.bootSeen = count
        if (seen == -1) return // ilk kurulum ya da güncelleme
        if (prefs.bootAlert && !Migration.retired(ctx)) {
            val last = prefs.lastAliveAt
            val lastText = if (last > 0) {
                tr(" Kapanmadan önce en son ") + SimpleDateFormat(tr("d MMMM HH:mm"), L.locale).format(Date(last)) +
                    tr(" civarında çalışıyordu.")
            } else {
                ""
            }
            val locked = if (LockedGuard.unlocked(ctx)) "" else tr(" Ekran kilidi henüz açılmadı.")
            Notifier.send(ctx, (tr("📱 Telefon yeniden açıldı.{0} {1}", lastText, batteryText(ctx)).trim() + locked))
        }
        prefs.lastAliveAt = System.currentTimeMillis()
        CheckIn.onBoot(ctx)
    }

    // ---------------- Hareketsizlik ----------------

    /** Kısa deneme: 5 dakika kullanılmadıysa soruyu başlatır; uyku saatine bakmaz. */
    private fun checkQuick(ctx: Context, prefs: Prefs, now: Long) {
        if (now > prefs.quickUntil) {
            prefs.inactivityQuick = false
            prefs.addEvent(tr("5 dakikalık hareketsizlik denemesi kapandı (2 saat doldu)."))
            schedule(ctx)
            return
        }
        if (prefs.checkInStage > 0) return
        val last = lastActivity(ctx, prefs, now)
        if (now - last < QUICK_MS) {
            schedule(ctx) // telefon kullanılmış: süre baştan
            return
        }
        prefs.addEvent(tr("Son kullanım {0}: {1}", SimpleDateFormat("HH:mm:ss", L.locale).format(Date(last)), prefs.lastUseNote))
        CheckIn.start(ctx, CheckIn.REASON_INACTIVITY, tr("🧪 DENEME, HAREKETSİZLİK: Telefon 5 dakikadır kullanılmadı."), fast = true)
        schedule(ctx)
    }

    /** Uyarı gerekiyorsa mesaj metni, yoksa null. "Tekrar hareket var" mesajını kendisi gönderir. */
    private fun checkInactivity(ctx: Context, prefs: Prefs, now: Long): String? {
        val hours = prefs.inactivityHours
        if (hours <= 0) return null
        val last = lastActivity(ctx, prefs, now)
        if (last <= 0L) {
            prefs.lastActivityAt = now // ilk çalışma: başlangıç noktası
            return null
        }
        val awake = awakeMillis(last, now, prefs.sleepStart, prefs.sleepEnd)
        if (awake < hours * HOUR) {
            if (prefs.inactivityAlerted) {
                prefs.inactivityAlerted = false
                Notifier.send(ctx, tr("✓ Telefon tekrar kullanılıyor, hareketsizlik uyarısı kapandı."))
            }
            return null
        }
        // Uyku saatlerinde kimseyi uyandırma; sabah ilk kontrolde gönderilir
        if (inHours(hourOf(now), prefs.sleepStart, prefs.sleepEnd)) return null
        if (prefs.inactivityAlerted) return null
        prefs.inactivityAlerted = true
        val lastText = SimpleDateFormat(tr("d MMMM HH:mm"), L.locale).format(Date(last))
        return tr("⚠ HAREKETSİZLİK: Telefon {0} saattir (uyku saatleri hariç) hiç kullanılmadı. Son hareket: {1}. Lütfen arayıp kontrol edin.", hours, lastText)
    }

    /** Son kullanım zamanı: ekran açılması, uygulama kullanımı ve aramalardan en yenisi. */
    fun lastActivity(ctx: Context, prefs: Prefs, now: Long): Long {
        var last = prefs.lastActivityAt
        if (hasUsageAccess(ctx)) {
            try {
                val usm = ctx.getSystemService(UsageStatsManager::class.java)
                val from = maxOf(last, now - 3 * 24 * HOUR)
                val events = usm?.queryEvents(from, now)
                val e = UsageEvents.Event()
                val wakes = prefs.systemWakes()
                val home = homePackages(ctx) + "com.android.systemui"
                while (events != null && events.hasNextEvent()) {
                    events.getNextEvent(e)
                    if (!isUserEvent(e.eventType)) continue
                    // Kendi açtığımız "İyi misiniz?" ekranı kullanım sayılmaz
                    if (e.packageName == ctx.packageName && e.className?.endsWith("CheckInActivity") == true) continue
                    if (prefs.inOwnWindow(e.timeStamp)) continue
                    // Sadece ekranın yanması, gelen arama ya da kendi bildirimimiz yüzünden olduysa sayma
                    if (isScreenOnOnly(e.eventType) && wakes.any { e.timeStamp - it in -5_000L..120_000L }) continue
                    // Ana ekranın öne gelmesi ve görüşme ekranımız tek başına dokunuş değildir
                    @Suppress("DEPRECATION")
                    if (e.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND &&
                        (e.packageName in home || e.className?.endsWith("InCallActivity") == true)
                    ) continue
                    if (e.timeStamp > last) {
                        last = e.timeStamp
                        prefs.lastUseNote = "${eventName(e.eventType)} ${e.packageName ?: ""}".trim()
                    }
                }
            } catch (ex: Exception) {
            }
        }
        if (PhoneUtils.has(ctx, Manifest.permission.READ_CALL_LOG)) {
            try {
                ctx.contentResolver.query(
                    CallLog.Calls.CONTENT_URI,
                    arrayOf(CallLog.Calls.DATE, CallLog.Calls.DURATION, CallLog.Calls.TYPE),
                    null, null, CallLog.Calls.DATE + " DESC",
                )?.use { c ->
                    var n = 0
                    while (c.moveToNext() && n < 20) {
                        n++
                        val type = c.getInt(2)
                        if (prefs.inOwnWindow(c.getLong(0))) continue // otomatik aramayı kişi yapmadı
                        if (type == CallLog.Calls.INCOMING_TYPE || type == CallLog.Calls.OUTGOING_TYPE) {
                            val end = c.getLong(0) + c.getLong(1) * 1000L
                            if (end > last) {
                                last = end
                                prefs.lastUseNote = tr("telefon görüşmesi")
                            }
                            break
                        }
                    }
                }
            } catch (ex: Exception) {
            }
        }
        if (last > prefs.lastActivityAt) prefs.lastActivityAt = last
        return last
    }

    /**
     * "İyi misiniz?" sorulurken: [since] anından sonra telefonu gerçekten birinin kullandığının kanıtı (yoksa null).
     * Burada yanılmak aileye haber gitmemesi demektir; bu yüzden ekranın yanması, ana ekranın öne gelmesi ve
     * kendi ekranlarımız sayılmaz (26 Ara Xiaomi denemesi: soru ekranı kapanınca ana ekran açılıyordu).
     */
    fun humanUseSince(ctx: Context, since: Long): String? {
        val prefs = Prefs(ctx)
        val now = System.currentTimeMillis()
        if (hasUsageAccess(ctx)) {
            try {
                val skip = homePackages(ctx) + setOf(ctx.packageName, "android", "com.android.systemui")
                val events = ctx.getSystemService(UsageStatsManager::class.java)?.queryEvents(since, now)
                val e = UsageEvents.Event()
                while (events != null && events.hasNextEvent()) {
                    events.getNextEvent(e)
                    if (e.timeStamp <= since || prefs.inOwnWindow(e.timeStamp)) continue
                    val time = SimpleDateFormat("HH:mm:ss", L.locale).format(Date(e.timeStamp))
                    if (Build.VERSION.SDK_INT >= 28 && e.eventType == UsageEvents.Event.KEYGUARD_HIDDEN) {
                        return tr("ekran kilidi açıldı") + " $time"
                    }
                    @Suppress("DEPRECATION")
                    if (e.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND && e.packageName !in skip) {
                        return tr("{0} açıldı", e.packageName) + " $time"
                    }
                }
            } catch (ex: Exception) {
            }
        }
        if (PhoneUtils.has(ctx, Manifest.permission.READ_CALL_LOG)) {
            try {
                ctx.contentResolver.query(
                    CallLog.Calls.CONTENT_URI, arrayOf(CallLog.Calls.DATE, CallLog.Calls.TYPE, CallLog.Calls.DURATION),
                    CallLog.Calls.DATE + " > ?", arrayOf(since.toString()), CallLog.Calls.DATE + " DESC",
                )?.use { c ->
                    while (c.moveToNext()) {
                        val type = c.getInt(1)
                        val answered = type == CallLog.Calls.INCOMING_TYPE && c.getLong(2) > 0
                        if ((answered || type == CallLog.Calls.OUTGOING_TYPE) && !prefs.inOwnWindow(c.getLong(0))) {
                            return tr("telefon görüşmesi")
                        }
                    }
                }
            } catch (ex: Exception) {
            }
        }
        return null
    }

    private fun homePackages(ctx: Context): Set<String> = try {
        ctx.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .map { it.activityInfo.packageName }.toSet()
    } catch (e: Exception) {
        emptySet()
    } + setOf("com.miui.home", "com.sec.android.app.launcher", "com.mi.android.globallauncher")

    private fun isUserEvent(type: Int): Boolean {
        @Suppress("DEPRECATION")
        if (type == UsageEvents.Event.MOVE_TO_FOREGROUND) return true
        if (type == UsageEvents.Event.USER_INTERACTION) return true
        if (Build.VERSION.SDK_INT >= 28 &&
            (type == UsageEvents.Event.SCREEN_INTERACTIVE || type == UsageEvents.Event.KEYGUARD_HIDDEN)
        ) return true
        return false
    }

    private fun eventName(type: Int): String = when (type) {
        1 -> tr("açılan uygulama:")
        7 -> tr("dokunma:")
        15 -> tr("ekran yandı")
        18 -> tr("kilit açıldı")
        else -> "olay $type"
    }

    private fun isScreenOnOnly(type: Int): Boolean =
        Build.VERSION.SDK_INT >= 28 && type == UsageEvents.Event.SCREEN_INTERACTIVE

    /** Kullanıcı dokunmadan telefonun uyanabileceği bir an (hareketsizlik hesabında yok sayılır). */
    fun markSystemWake(ctx: Context) {
        Prefs(ctx).addSystemWake(System.currentTimeMillis())
    }

    /** Yeniden açıldıktan sonra ekran kilidi ilk kez açıldı. Kilidi olmayan telefonda bunu kimse yapmaz, sayılmaz. */
    fun onFirstUnlock(ctx: Context) {
        val prefs = Prefs(ctx)
        val secure = try {
            ctx.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceSecure == true
        } catch (e: Exception) {
            false
        }
        if (!secure || !prefs.careOn && prefs.checkInStage == 0) return
        prefs.lastActivityAt = System.currentTimeMillis()
        prefs.lastUseNote = tr("kilit açıldı")
        CheckIn.onUnlocked(ctx)
    }

    @Suppress("DEPRECATION")
    fun hasUsageAccess(ctx: Context): Boolean = try {
        val ops = ctx.getSystemService(AppOpsManager::class.java)
        val mode = if (Build.VERSION.SDK_INT >= 29) {
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        } else {
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        }
        mode == AppOpsManager.MODE_ALLOWED
    } catch (e: Exception) {
        false
    }

    /** İki zaman arasında uyku saatlerine denk gelmeyen süre (5 dakikalık adımlarla). */
    fun awakeMillis(start: Long, end: Long, sleepStart: Int, sleepEnd: Int): Long {
        if (end <= start) return 0L
        val step = 5 * 60_000L
        val cal = Calendar.getInstance()
        var t = start
        var total = 0L
        while (t < end) {
            cal.timeInMillis = t
            if (!inHours(cal.get(Calendar.HOUR_OF_DAY), sleepStart, sleepEnd)) total += minOf(step, end - t)
            t += step
        }
        return total
    }

    fun hourOf(time: Long): Int = Calendar.getInstance().apply { timeInMillis = time }.get(Calendar.HOUR_OF_DAY)

    /** Saat [start, end) aralığında mı? Gece yarısını aşan aralıkları da anlar (22→8). start == end: aralık yok. */
    fun inHours(hour: Int, start: Int, end: Int): Boolean = when {
        start == end -> false
        start < end -> hour in start until end
        else -> hour >= start || hour < end
    }

    // ---------------- Konum ----------------

    /** Bugün (veya yarın) saat h:00'ın zaman damgası. */
    private fun atHour(now: Long, h: Int, dayOffset: Int = 0): Long =
        Calendar.getInstance().apply {
            timeInMillis = now
            add(Calendar.DAY_OF_YEAR, dayOffset)
            set(Calendar.HOUR_OF_DAY, h)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    /** "Belirli saatlerde" modunda bir sonraki gönderim zamanı. */
    private fun nextScheduledTime(prefs: Prefs, now: Long): Long? {
        if (!prefs.locationEnabled || !prefs.locationAtTimes) return null
        val hours = prefs.locationTimes
        if (hours.isEmpty()) return null
        return hours.map { atHour(now, it) }.filter { it > now }.minOrNull() ?: atHour(now, hours.first(), 1)
    }

    private fun isLocationDue(prefs: Prefs, now: Long): Boolean {
        if (!prefs.locationEnabled) return false
        if (prefs.locationAtTimes) {
            // Seçilen saat geldiyse ve o saatten beri gönderilmediyse (en fazla 2 saat geç kalınabilir)
            return prefs.locationTimes.any { h ->
                val t = atHour(now, h)
                now >= t && now - t < 2 * HOUR && prefs.lastLocationSentAt < t
            }
        }
        val h = hourOf(now)
        // start == end "bütün gün" demek
        if (prefs.locationStart != prefs.locationEnd && !inHours(h, prefs.locationStart, prefs.locationEnd)) return false
        // 10 dakika tolerans: 30 dakikalık kontrol aralığı kaymasın
        return now - prefs.lastLocationSentAt >= prefs.locationIntervalHours * HOUR - 10 * 60_000L
    }

    fun hasLocationPermission(ctx: Context) =
        PhoneUtils.has(ctx, Manifest.permission.ACCESS_FINE_LOCATION) ||
            PhoneUtils.has(ctx, Manifest.permission.ACCESS_COARSE_LOCATION)

    fun hasBackgroundLocation(ctx: Context) =
        Build.VERSION.SDK_INT < 29 || PhoneUtils.has(ctx, Manifest.permission.ACCESS_BACKGROUND_LOCATION)

    /** Güncel konumu dener (en çok ~9 sn), olmazsa bilinen son konumu verir. */
    @Suppress("MissingPermission", "DEPRECATION")
    fun getLocation(ctx: Context, cb: (Location?) -> Unit) {
        if (!hasLocationPermission(ctx)) {
            cb(null)
            return
        }
        val lm = ctx.getSystemService(LocationManager::class.java)
        if (lm == null) {
            cb(null)
            return
        }
        val candidates = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 31) candidates.add(LocationManager.FUSED_PROVIDER)
        candidates.add(LocationManager.NETWORK_PROVIDER)
        candidates.add(LocationManager.GPS_PROVIDER)
        val providers = candidates.filter {
            try {
                lm.isProviderEnabled(it)
            } catch (e: Exception) {
                false
            }
        }
        val lastKnown = providers.mapNotNull {
            try {
                lm.getLastKnownLocation(it)
            } catch (e: Exception) {
                null
            }
        }.maxByOrNull { it.time }
        if (providers.isEmpty()) {
            cb(lastKnown)
            return
        }

        val finished = AtomicBoolean(false)
        val main = Handler(Looper.getMainLooper())
        val finish: (Location?) -> Unit = { loc ->
            if (finished.compareAndSet(false, true)) cb(loc ?: lastKnown)
        }
        main.postDelayed({ finish(null) }, 9_000)
        val provider = providers.first()
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                lm.getCurrentLocation(provider, null, ctx.mainExecutor) { loc -> finish(loc) }
            } else {
                main.post {
                    try {
                        lm.requestSingleUpdate(provider, object : LocationListener {
                            override fun onLocationChanged(location: Location) = finish(location)
                            override fun onStatusChanged(p: String?, status: Int, extras: Bundle?) {}
                            override fun onProviderEnabled(p: String) {}
                            override fun onProviderDisabled(p: String) = finish(null)
                        }, Looper.getMainLooper())
                    } catch (e: Exception) {
                        finish(null)
                    }
                }
            }
        } catch (e: Exception) {
            finish(null)
        }
    }

    /**
     * Şeffaflık: konum her gönderildiğinde korunan kişinin telefonunda sessiz bir bildirim.
     * Ses, titreşim yok, ekranı uyandırmaz; yenisi eskisinin yerine geçer.
     */
    @Suppress("DEPRECATION")
    private fun showSharedNotice(ctx: Context, time: String) {
        val nm = ctx.getSystemService(android.app.NotificationManager::class.java) ?: return
        markSystemWake(ctx)
        val open = PendingIntent.getActivity(
            ctx, 5, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val b = if (Build.VERSION.SDK_INT >= 26) {
            android.app.Notification.Builder(ctx, CallNotification.CH_CARE)
        } else {
            android.app.Notification.Builder(ctx).setPriority(android.app.Notification.PRIORITY_LOW)
        }
        b.setSmallIcon(R.drawable.ic_location)
            .setContentTitle(tr("📍 Konumunuz yakınlarınıza gönderildi"))
            .setContentText(tr("Saat {0}. Aileniz ayarlardan bunu kapatabilir.", time))
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setContentIntent(open)
        try {
            nm.notify(1003, b.build())
        } catch (e: Exception) {
        }
    }

    fun locationText(loc: Location?): String {
        if (loc == null) return tr("Konum alınamadı (telefonun konumu kapalı olabilir).")
        val lat = String.format(Locale.US, "%.5f", loc.latitude)
        val lng = String.format(Locale.US, "%.5f", loc.longitude)
        val age = (System.currentTimeMillis() - loc.time) / 60_000L
        val details = listOfNotNull(
            if (loc.hasAccuracy()) tr("yaklaşık {0} m", loc.accuracy.toInt()) else null,
            if (age >= 15) tr("{0} dk önceki konum", age) else null,
        ).joinToString(", ")
        val suffix = if (details.isEmpty()) "" else " ($details)"
        return tr("Harita: https://maps.google.com/?q={0},{1}{2}", lat, lng, suffix)
    }

    fun batteryText(ctx: Context): String = try {
        val level = ctx.getSystemService(BatteryManager::class.java)?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
        if (level in 0..100) tr("Pil: %{0}.", level) else ""
    } catch (e: Exception) {
        ""
    }

    /** Ayarlardaki "Şimdi gönder" düğmesi. */
    fun sendLocationNow(ctx: Context) {
        val app = ctx.applicationContext
        getLocation(app) { loc ->
            Notifier.send(app, tr("📍 Konum (elle istendi): ") + locationText(loc) + " " + batteryText(app))
            showSharedNotice(app, SimpleDateFormat("HH:mm", L.locale).format(Date()))
        }
    }
}

/** 30 dakikalık kontrol alarmı; telefon açılınca ve uygulama güncellenince planı yeniden kurar. */
class CareReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        when (intent.action) {
            "com.guvenlihat.CARE_TICK" -> {
                val pending = goAsync()
                Thread {
                    try {
                        CareMonitor.onTick(app) {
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
            WeeklyReport.ACTION -> {
                val pending = goAsync()
                Thread {
                    try {
                        WeeklyReport.sendNow(app)
                    } catch (e: Exception) {
                    } finally {
                        try {
                            pending.finish()
                        } catch (ignored: Exception) {
                        }
                    }
                }.start()
            }
            // Ekran kilidi açılmadan telefon uygulaması doğru sorulamaz; kilit açılınca yeniden kurulur
            DailyCheck.ACTION -> if (LockedGuard.unlocked(app)) {
                val pending = goAsync()
                Thread {
                    try {
                        DailyCheck.run(app)
                    } catch (e: Exception) {
                    } finally {
                        try {
                            pending.finish()
                        } catch (ignored: Exception) {
                        }
                    }
                }.start()
            }
            Outbox.ACTION_SENT -> Outbox.onSent(app, intent, resultCode)
            Outbox.ACTION -> {
                val pending = goAsync()
                Thread {
                    try {
                        Outbox.flush(app)
                    } catch (e: Exception) {
                    } finally {
                        try {
                            pending.finish()
                        } catch (ignored: Exception) {
                        }
                    }
                }.start()
            }
            Intent.ACTION_LOCKED_BOOT_COMPLETED -> if (BuildConfig.CARE_FEATURES) CareMonitor.onBoot(app)
            Intent.ACTION_BOOT_COMPLETED -> {
                CareMonitor.onBoot(app)
                // Bu haber ancak kilit açılınca gelir
                if (BuildConfig.CARE_FEATURES) CareMonitor.onFirstUnlock(app)
            }
            else -> CareMonitor.schedule(app) // MY_PACKAGE_REPLACED
        }
    }
}
