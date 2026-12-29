package com.guvenlihat

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Build
import android.text.InputType
import android.widget.EditText

/**
 * Testçilerden destek: "Sorun bildir" ve "Geri bildirim gönder".
 * Sunucu yok: telefonun e-posta / WhatsApp uygulaması açılır, kişi göndermeden önce
 * içeriği görür. Olay geçmişindeki telefon numaraları maskelenir.
 */
object Support {

    /** Destek e-posta adresi (e-posta seçilirse alıcıya hazır yazılır; WhatsApp da seçilebilir). */
    const val EMAIL = "destek@wearenear.app"

    val FEEDBACK_QUESTIONS get() = listOf(
        tr("1) Kurulumu kim yaptı, yaklaşık kaç dakika sürdü?"),
        tr("2) Kurulum ne kadar kolaydı? (1 = çok zor, 5 = çok kolay)"),
        tr("3) Kurulumda en çok nerede zorlandınız?"),
        tr("4) Korunan kişi uygulamayı rahat kullanabiliyor mu? (1-5) Nerede zorlanıyor?"),
        tr("5) Engellenmesi gerekirken geçen şüpheli bir arama oldu mu? Olduysa anlatın."),
        tr("6) Yanlışlıkla engellenen önemli bir arama oldu mu? (hastane, kargo, banka vb.)"),
        tr("7) Süre sınırı hiç devreye girdi mi? Korunan kişi bunu nasıl karşıladı?"),
        tr("8) Aileye giden bildirimler zamanında geldi mi?"),
        tr("9) Pil çabuk bitme, uygulamanın kendiliğinden kapanması gibi bir sorun oldu mu?"),
        tr("10) En çok işinize yarayan özellik hangisi?"),
        tr("11) Neyi değiştirmek ya da eklemek isterdiniz?"),
        tr("12) Uygulamayı bir tanıdığınıza önerir misiniz? (0 = asla, 10 = kesinlikle)"),
    )

    /** Önce "ne oldu?" diye sorar, sonra rapor hazırlayıp gönderme ekranını açar. */
    fun reportProblem(act: Activity) {
        val box = Ui.column(act, 20)
        box.addView(Ui.label(act, tr("Ne oldu? Kısaca yazın. Telefon bilgisi ve son olaylar otomatik eklenecek."), 18f))
        val input = EditText(act)
        input.hint = tr("Örn: Kargo araması engellendi")
        input.textSize = 20f
        input.minLines = 3
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        box.addView(input)
        AlertDialog.Builder(act)
            .setTitle(tr("Sorun bildir"))
            .setView(box)
            .setPositiveButton(tr("Devam")) { _, _ ->
                val body = tr("SORUN:\n") + input.text.toString().trim().ifEmpty { tr("(açıklama yazılmadı)") } +
                    "\n\n" + diagnostics(act)
                share(act, tr("{0} sorun bildirimi", BuildConfig.APP_NAME), body)
            }
            .setNegativeButton(tr("Vazgeç"), null)
            .showLight()
    }

    fun sendFeedback(act: Activity) {
        val body = tr("Lütfen her sorunun altına cevabınızı yazın.\n\n") +
            FEEDBACK_QUESTIONS.joinToString(tr("\n\nCevap: \n\n")) + tr("\n\nCevap: \n\n--- Otomatik eklenen bilgiler ---\n") + deviceInfo(act)
        share(act, tr("{0} geri bildirim", BuildConfig.APP_NAME), body)
    }

    private fun share(act: Activity, subject: String, body: String) {
        val prefs = Prefs(act)
        val i = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, "$subject (${prefs.whoName})")
            .putExtra(Intent.EXTRA_TEXT, body)
        if (EMAIL.isNotBlank()) i.putExtra(Intent.EXTRA_EMAIL, arrayOf(EMAIL))
        try {
            act.startActivity(Intent.createChooser(i, tr("Nasıl gönderilsin?")))
        } catch (e: Exception) {
            Ui.info(act, tr("Gönderilemedi"), tr("Telefonda e-posta veya mesaj uygulaması bulunamadı."))
        }
    }

    private fun appVersion(act: Activity): String = try {
        @Suppress("DEPRECATION")
        act.packageManager.getPackageInfo(act.packageName, 0).versionName ?: "?"
    } catch (e: Exception) {
        "?"
    }

    private fun deviceInfo(act: Activity): String = if (Demo.on) "" else
        "Telefon: ${Build.MANUFACTURER} ${Build.MODEL}\n" +
            "Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n" +
            "Sistem: ${Build.DISPLAY}\n" +
            "${BuildConfig.APP_NAME}: ${appVersion(act)} (${BuildConfig.VERSION_CODE})\n"

    private fun yesNo(b: Boolean) = if (b) "Evet" else "HAYIR"

    /** Sistem uygulamayı ne zaman, neden başlattı ve kapattı? Yeniden başlatma sonrası uyanmama sorununu anlamak için. */
    private fun processHistory(ctx: android.content.Context): String {
        val am = ctx.getSystemService(android.app.ActivityManager::class.java) ?: return ""
        val f = java.text.SimpleDateFormat("dd.MM HH:mm:ss", java.util.Locale.US)
        val sb = StringBuilder("\n--- Başlama kaydı ---\n")
        val now = System.currentTimeMillis()
        sb.append("Telefon açıldı: ${f.format(java.util.Date(now - android.os.SystemClock.elapsedRealtime()))}\n")
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                am.getHistoricalProcessExitReasons(null, 0, 12).forEach {
                    sb.append("Kapandı ${f.format(java.util.Date(it.timestamp))}: neden ${it.reason}, ${it.description ?: ""}\n")
                }
            }
            if (Build.VERSION.SDK_INT >= 35) {
                am.getHistoricalProcessStartReasons(12).forEach {
                    val at = it.startupTimestamps[android.app.ApplicationStartInfo.START_TIMESTAMP_LAUNCH]
                    val ago = at?.let { t -> f.format(java.util.Date(now - (System.nanoTime() - t) / 1_000_000)) } ?: "?"
                    sb.append("Başladı $ago: neden ${it.reason}, durdurulmuştu ${yesNo(it.wasForceStopped())}\n")
                }
            }
        } catch (e: Exception) {
            sb.append("okunamadı: ${e.javaClass.simpleName}\n")
        }
        return sb.toString()
    }

    /** Telefon, kurulum durumu, ayarlar ve maskelenmiş son olaylar. */
    fun diagnostics(act: Activity): String {
        if (Demo.on) return ""
        val prefs = Prefs(act)
        val missing = Setup.missingPermissions(act, prefs)
        val sb = StringBuilder()
        sb.append("--- Telefon ---\n").append(deviceInfo(act))
        sb.append("\n--- Kurulum ---\n")
        sb.append("Korunan kişinin onayı: ${yesNo(prefs.consentAt > 0L)}\n")
        sb.append("Varsayılan telefon uygulaması: ${yesNo(Setup.isDefaultDialer(act))}\n")
        sb.append("Eksik izinler: ${if (missing.isEmpty()) "yok" else missing.joinToString { it.substringAfterLast('.') }}\n")
        sb.append("Sessiz engelleme: ${yesNo(Setup.hasScreeningRole(act))}\n")
        sb.append("Pil kısıtlaması kaldırıldı: ${yesNo(Setup.batteryOk(act))} (optimizasyon dışı: ${yesNo(Setup.isIgnoringBattery(act))})\n")
        sb.append("\n--- Ayarlar ---\n")
        sb.append("Süre sınırı: ${prefs.limitMinutes} dk (${prefs.limitMode.name})\n")
        sb.append("Kesilen numara engeli: ${prefs.redialBlockMinutes} dk\n")
        sb.append("Rehberde kayıtlı olmayan filtresi: ${yesNo(prefs.filterUnknown)}\n")
        sb.append("Arama bekliyorum açık: ${yesNo(prefs.relaxActive)}\n")
        sb.append("Bildirim yöntemi: ${prefs.notifyMethod.name}\n")
        sb.append("Güvenli kişi sayısı: ${prefs.safeContacts.size}\n")
        sb.append("Sesli okuma: ${yesNo(prefs.announceCaller)}\n")
        sb.append("Yardım düğmesi: ${yesNo(prefs.helpButtonEnabled)}, düşük pil: ${yesNo(prefs.lowBatteryAlert)}, açılış: ${yesNo(prefs.bootAlert)}\n")
        sb.append("Hareketsizlik uyarısı: ${if (prefs.inactivityHours > 0) "${prefs.inactivityHours} saat" else "kapalı"} (uyku ${prefs.sleepStart}-${prefs.sleepEnd})\n")
        sb.append("Kullanım erişimi: ${yesNo(CareMonitor.hasUsageAccess(act))}\n")
        val locMode = if (prefs.locationAtTimes) "saatler: ${prefs.locationTimes.joinToString(",")}" else "${prefs.locationIntervalHours} saatte bir, ${prefs.locationStart}-${prefs.locationEnd}"
        sb.append("Konum paylaşımı: ${if (prefs.locationEnabled) locMode else "kapalı"}\n")
        sb.append("Konum izni: ${yesNo(CareMonitor.hasLocationPermission(act))}, arka plan: ${yesNo(CareMonitor.hasBackgroundLocation(act))}\n")
        sb.append(processHistory(act))
        sb.append("\n--- Son olaylar (numaralar gizlendi) ---\n")
        prefs.events().take(40).forEach { sb.append(mask(it)).append('\n') }
        return sb.toString()
    }

    /** 0599 000 00 00 → 0599***00 (kişisel veriyi korumak için). */
    fun mask(text: String): String =
        // Önünde rakam, iki nokta ya da nokta olan eşleşmez (saat "10:39" numaraya karışmasın)
        Regex("(?<![\\d:.])\\+?\\d[\\d ]{6,}\\d").replace(text) { m ->
            val d = m.value.filter { it.isDigit() || it == '+' }
            if (d.length < 7) m.value else d.take(if (d.startsWith("+")) 6 else 4) + "***" + d.takeLast(2)
        }
}
