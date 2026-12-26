package com.guvenlihat

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.CallLog
import android.provider.CalendarContract
import android.widget.Toast

/**
 * Gösterim sürümü (dil deneme APK'sı): ekranlar baştan sona gezilir, hiçbir şey yapılmaz.
 * Manifestinde tek bir izin yoktur; izinler ve rol pencereleri verilmiş gibi davranılır,
 * kişiler ve aramalar uydurmadır. Yayın sürümünde [on] hep false'tur.
 */
object Demo {
    val on: Boolean get() = BuildConfig.LANG_TEST

    private const val DIALER = "demo_dialer"
    private const val SCREENING = "demo_screening"
    private const val PERMS = "demo_perms"
    private const val SMS = "demo_sms"
    private const val STARTED = "demo_started"

    class Person(val name: String, val number: String)
    class Call(val number: String, val type: Int, val minutesAgo: Int)

    private class Words(val notice: String, val police: String, vararg val names: String)

    private val words = mapOf(
        "en" to Words("Preview only: nothing is changed on this phone.", "Police station", "Emma (daughter)", "James (son)", "Lily (grandchild)", "Neighbor Carol"),
        "de" to Words("Nur Vorschau: Auf diesem Telefon wird nichts geändert.", "Polizeiwache", "Anna (Tochter)", "Lukas (Sohn)", "Mia (Enkelin)", "Nachbarin Helga"),
        "fr" to Words("Simple aperçu : rien n'est modifié sur ce téléphone.", "Commissariat", "Emma (fille)", "Louis (fils)", "Léa (petite-fille)", "Voisine Monique"),
        "es" to Words("Solo es una vista previa: no se cambia nada en este teléfono.", "Comisaría", "Lucía (hija)", "Pablo (hijo)", "Sofía (nieta)", "Vecina Carmen"),
        "it" to Words("Solo anteprima: su questo telefono non viene modificato nulla.", "Polizia", "Giulia (figlia)", "Marco (figlio)", "Sofia (nipote)", "Vicina Carla"),
        "pt" to Words("Apenas pré-visualização: nada é alterado neste telefone.", "Esquadra da Polícia", "Ana (filha)", "João (filho)", "Inês (neta)", "Vizinha Rosa"),
        "ar" to Words("معاينة فقط: لا يتغير أي شيء في هذا الهاتف.", "مركز الشرطة", "سارة (ابنتي)", "أحمد (ابني)", "ليلى (حفيدتي)", "جارتي فاطمة"),
        "ur" to Words("صرف جھلک: اس فون میں کچھ تبدیل نہیں ہوتا۔", "پولیس اسٹیشن", "عائشہ (بیٹی)", "احمد (بیٹا)", "زینب (پوتی)", "پڑوسن فاطمہ"),
        "hi" to Words("केवल झलक: इस फ़ोन में कुछ नहीं बदलता।", "पुलिस थाना", "प्रिया (बेटी)", "राहुल (बेटा)", "अनन्या (पोती)", "पड़ोसन सुनीता"),
        "bn" to Words("শুধু নমুনা: এই ফোনে কিছুই বদলায় না।", "থানা", "মিতা (মেয়ে)", "রাহাত (ছেলে)", "তিথি (নাতনি)", "প্রতিবেশী ফাতেমা"),
        "ja" to Words("表示の確認用です。この電話の設定は何も変わりません。", "警察署", "美咲（娘）", "健太（息子）", "さくら（孫）", "お隣の田中さん"),
        "ko" to Words("화면 확인용입니다. 이 휴대폰에서는 아무것도 바뀌지 않습니다.", "경찰서", "지민 (딸)", "민준 (아들)", "서연 (손녀)", "옆집 순자"),
        "tr" to Words("Yalnızca gösterim: bu telefonda hiçbir şey değişmez.", "Polis Merkezi", "Ayşe (Kızım)", "Mehmet (Oğlum)", "Zeynep Torunum", "Komşu Fatma"),
    )

    private val w: Words get() = words[L.code] ?: words.getValue("en")

    /** Gerçekte var olmayan numaralar. */
    val people: List<Person> get() = w.names.mapIndexed { i, n -> Person(n, "000 555 01 0${i + 1}") }

    private const val UNKNOWN = "000 555 01 42"

    val calls: List<Call>
        get() = listOf(
            Call(people[0].number, CallLog.Calls.INCOMING_TYPE, 5),
            Call(UNKNOWN, CallLog.Calls.OUTGOING_TYPE, 12),
            Call(people[3].number, CallLog.Calls.MISSED_TYPE, 25),
            Call(people[1].number, CallLog.Calls.OUTGOING_TYPE, 24 * 60),
            Call(people[2].number, CallLog.Calls.REJECTED_TYPE, 24 * 60 + 40),
            Call("", CallLog.Calls.MISSED_TYPE, 3 * 24 * 60),
        )

    fun nameOf(number: String?): String? {
        val k = PhoneUtils.key(number)
        return if (k.isEmpty()) null else people.firstOrNull { PhoneUtils.key(it.number) == k }?.name
    }

    /** Aileye giden mesajların örnekleri: "Son olaylar" bölümünde okunur. */
    fun messages(): List<String> = listOf(
        tr("Rehberde kayıtlı olmayan {0} numarası aradı, arama engellendi.", UNKNOWN),
        tr("Rehbere yeni kişi eklendi: {0} ({1}). Bu numara 24 saat boyunca yeni kişi gibi takip edilecek.", w.police, UNKNOWN),
        tr("{0} ile {1} dakika konuştu, görüşme otomatik KESİLDİ. Dolandırıcılık olabilir, lütfen hemen arayın!", w.police, 10),
        tr("Az önce görüşmesi kesilen {0} numarası tekrar aradı, engellendi.", UNKNOWN),
        tr("🆘 YARDIM İSTEDİ! Telefonundaki Yardım düğmesine bastı."),
    )

    // ---------------- Verilmiş gibi yapılan izinler ----------------

    private fun flag(ctx: Context, key: String) = Prefs(ctx).getRaw(key) == "1"

    fun isDialer(ctx: Context) = flag(ctx, DIALER)
    fun hasScreening(ctx: Context) = flag(ctx, SCREENING)
    fun has(ctx: Context, permission: String) = flag(ctx, if (permission == Manifest.permission.SEND_SMS) SMS else PERMS)

    fun grantDialer(act: Activity) = grant(act, DIALER)
    fun grantScreening(act: Activity) = grant(act, SCREENING)
    fun grantPermissions(act: Activity, permissions: Array<String>) {
        for (p in permissions) Prefs(act).putRaw(if (p == Manifest.permission.SEND_SMS) SMS else PERMS, "1")
        notice(act)
    }

    private fun grant(act: Activity, key: String) {
        Prefs(act).putRaw(key, "1")
        notice(act)
    }

    fun notice(ctx: Context) = Toast.makeText(ctx, w.notice, Toast.LENGTH_SHORT).show()

    // ---------------- Baştan başlama ----------------

    /** Eski deneme sürümünün üzerine kurulduysa onun kayıtları silinir. */
    fun prepare(ctx: Context) {
        val prefs = Prefs(ctx)
        if (prefs.getRaw(STARTED) == null) reset(prefs, "")
    }

    private fun reset(prefs: Prefs, language: String) {
        prefs.clearAll()
        prefs.language = language
        prefs.putRaw(STARTED, "1")
    }

    /** Dil seçilince her şey silinir ve kurulum o dilde ilk ekrandan başlar. */
    fun restart(act: Activity, language: String) {
        reset(Prefs(act), language)
        L.choose(act, language)
        act.startActivity(
            Intent(act, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )
    }

    /**
     * Başka uygulamaya giden her istek burada durur. Gönderilecek bir metin varsa
     * çevirisi okunabilsin diye pencerede gösterilir. @return true: istek durduruldu
     */
    fun intercept(act: Activity, intent: Intent?): Boolean {
        if (!on || intent == null || intent.component?.packageName == act.packageName) return false
        @Suppress("DEPRECATION")
        val inner = if (intent.action == Intent.ACTION_CHOOSER) intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: intent else intent
        val title = inner.getStringExtra(Intent.EXTRA_SUBJECT) ?: inner.getStringExtra(CalendarContract.Events.TITLE) ?: ""
        val text = inner.getStringExtra(Intent.EXTRA_TEXT) ?: inner.getStringExtra(CalendarContract.Events.DESCRIPTION)
        if (text != null) Ui.info(act, title, text)
        notice(act)
        return true
    }
}

/** Bütün ekranların atası: gösterim sürümünde uygulamanın dışına çıkılmaz. */
abstract class BaseActivity : Activity() {
    @Suppress("DEPRECATION")
    @Deprecated("Deprecated in Java")
    override fun startActivityForResult(intent: Intent, requestCode: Int, options: Bundle?) {
        if (Demo.intercept(this, intent)) return
        super.startActivityForResult(intent, requestCode, options)
    }
}
