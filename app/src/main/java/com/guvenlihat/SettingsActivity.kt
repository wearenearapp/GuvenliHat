package com.guvenlihat

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Switch
import android.widget.Toast

/** PIN korumalı aile ayarları ve kurulum sihirbazı. */
class SettingsActivity : Activity() {

    companion object {
        private const val SHARE_URL =
            "https://play.google.com/store/apps/details?id=app.wearenear&referrer=utm_source%3Duygulama%26utm_medium%3Dpaylas"
        private const val RC_DIALER = 10
        private const val RC_SCREENING = 11
        private const val RC_PERMS = 12
        private const val RC_PICK = 13
        private const val RC_SMS_TEST = 14

        const val EXTRA_ENABLE_NOTIFY = "enable_notify"

        /** Hareketsizlik seçeneklerinde "5 dakika" */
        private const val QUICK = -5

        private const val STEP_DONE = "done"
        private const val STEP_SKIPPED = "skipped"

        /** SMS okuma izni (READ_SMS) istenmediği sürece doğru; eklenirse değişmeli. */
        private const val SMS_ONLY_SENDS = "Uygulama yalnızca mesaj gönderir, gelen mesajlarınızı okuyamaz."
    }

    private lateinit var prefs: Prefs
    private lateinit var root: LinearLayout
    private var unlocked = false
    private var wrongPins = 0
    private var nameField: EditText? = null
    private var tokenField: EditText? = null
    private var pinFields: Pair<EditText, EditText>? = null

    /** Adım adım kurulum bitmeden bütün ayarlar görülmek istendi. */
    private var showAllSettings = false

    /** Ayar sayfası açılan son elle yapılacak adım: "Yaptım" düğmesi ancak ondan sonra çıkar. */
    private var openedStep = ""

    /** Seçim yapılmadan dönüldü: telefon "erişim reddedildi" demiş olabilir (24 Ara: HyperOS), kısıtlı ayar açılmalı. */
    private var dialerDenied = false

    /** "İyi misiniz? ve konum" sayfası açık. */
    private var showCare = false

    /** Kurulum bu açılışta bitti: paylaşımdan dönünce ayar listesi değil yine "Koruma açık" ekranı görünsün. */
    private var showWizardEnd = false

    /** Ana ekrandaki "haber verelim mi?" sorusundan gelindi: PIN'den sonra kişi seçimi ve SMS izni sırayla istenir. */
    private var notifyPending = false
    private var notifyPicked = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        prefs.initSetupState()
        root = Ui.column(this, 16)
        val sc = Ui.scroll(this, root)
        setContentView(sc)
        Ui.edgeToEdge(this, sc)
        if (prefs.stepState("summary") == "sending") prefs.setStepState("summary", "")
        unlocked = savedInstanceState?.getBoolean("unlocked") == true
        showAllSettings = savedInstanceState?.getBoolean("show_all") == true
        showCare = savedInstanceState?.getBoolean("show_care") == true
        openedStep = savedInstanceState?.getString("opened_step") ?: ""
        notifyPending = savedInstanceState?.getBoolean("notify_pending") ?: intent.getBooleanExtra(EXTRA_ENABLE_NOTIFY, false)
        notifyPicked = savedInstanceState?.getBoolean("notify_picked") == true
        // İlk kurulumda PIN sona yakın istenir; PIN yokken korunacak ayar da yoktur
        if (!BuildConfig.LEGACY && !prefs.hasPin && !prefs.setupDone) unlocked = true
        if (!unlocked) showPinGate()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("unlocked", unlocked)
        outState.putBoolean("show_all", showAllSettings)
        outState.putString("opened_step", openedStep)
        outState.putBoolean("show_care", showCare)
        outState.putBoolean("notify_pending", notifyPending)
        outState.putBoolean("notify_picked", notifyPicked)
    }

    override fun onResume() {
        super.onResume()
        if (unlocked) build()
    }

    override fun onPause() {
        saveFields()
        CareMonitor.schedule(this)
        super.onPause()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    // ---------------- PIN ----------------

    private fun pinField(hint: String): EditText {
        val e = EditText(this)
        e.hint = hint
        e.textSize = 26f
        e.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        return e
    }

    private fun showPinGate() {
        root.removeAllViews()
        if (!prefs.hasPin) {
            root.addView(Ui.label(this, "Aile PIN'i oluşturun", 28f, bold = true))
            root.addView(
                Ui.label(
                    this,
                    "Ayarlara yabancılar giremesin diye en az 4 rakam belirleyin. Yalnızca siz bilin.",
                    18f, Ui.GRAY,
                ),
            )
            val p1 = pinField("Yeni PIN")
            val p2 = pinField("PIN tekrar")
            root.addView(p1)
            root.addView(p2)
            root.addView(Ui.button(this, "PIN'i kaydet", Ui.GREEN) {
                val a = p1.text.toString()
                when {
                    a.length < 4 -> toast("PIN en az 4 rakam olmalı")
                    a != p2.text.toString() -> toast("PIN'ler aynı değil")
                    else -> {
                        prefs.setPin(a)
                        unlocked = true
                        build()
                    }
                }
            })
        } else {
            root.addView(Ui.label(this, "Aile PIN'i", 28f, bold = true))
            val p = pinField("PIN")
            root.addView(p)
            root.addView(Ui.button(this, "Giriş", Ui.GREEN) {
                if (prefs.checkPin(p.text.toString())) {
                    unlocked = true
                    Notifier.send(this, "${BuildConfig.APP_NAME} ayarları açıldı.", throttleKey = "settings_open", throttleMs = 30 * 60_000L)
                    build()
                } else {
                    wrongPins++
                    p.setText("")
                    toast("Yanlış PIN")
                    if (wrongPins == 3) Notifier.send(this, "Ayarlara 3 kez yanlış PIN girildi.")
                }
            })
        }
        root.addView(Ui.button(this, "Geri", Ui.GRAY, 20f) { finish() })
    }

    // ---------------- Ayarlar ----------------

    private fun saveFields() {
        nameField?.let { prefs.protectedName = it.text.toString() }
        tokenField?.let {
            val t = it.text.toString().trim()
            if (t != prefs.telegramToken) {
                prefs.telegramToken = t
                prefs.telegramChatId = ""
                prefs.telegramChatTitle = ""
            }
        }
    }

    /** Kurulumu yapan kişi, uygulamayı aile grubuna tek dokunuşla önerebilsin (veri toplanmaz, Android paylaş menüsü). */
    private fun shareInvite() {
        val text = "Ailemizin büyüğünün telefonuna WeAreNear'ı kurdum. Rehberde kayıtlı olmayan numaralar artık onu arayamıyor, " +
            "şüpheli bir arama olursa bize anında haber geliyor. Ücretsiz ve reklamsız, kurulumu yaklaşık 10 dakika. " +
            "Siz de kendi büyüklerinize kurun: " + SHARE_URL
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        try {
            startActivity(Intent.createChooser(send, "Paylaş"))
        } catch (e: Exception) {
            toast("Paylaşılacak uygulama bulunamadı")
        }
    }

    /** Kurulumda takılan aile üyesi: Instagram'dan yazsın ya da teknik bilgiyle e-posta göndersin. */
    private fun askForSetupHelp() {
        AlertDialog.Builder(this)
            .setTitle("Kurulumda yardım")
            .setMessage(
                "Hangi adımda takıldığınızı yazın, size yardımcı olalım.\n\n" +
                    "Instagram: @wearenear.app\nE-posta: ${Support.EMAIL}",
            )
            .setPositiveButton("Instagram'dan yaz") { _, _ ->
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://ig.me/m/wearenear.app")))
                } catch (e: Exception) {
                    Support.reportProblem(this)
                }
            }
            .setNegativeButton("E-posta gönder") { _, _ -> Support.reportProblem(this) }
            .setNeutralButton("Vazgeç", null)
            .showLight()
    }

    /** Uygulama kaç gündür bu telefonda (ilk kurulumdan beri). Bilinmiyorsa 0. */
    private fun daysSinceInstall(): Long = try {
        @Suppress("DEPRECATION")
        val first = packageManager.getPackageInfo(packageName, 0).firstInstallTime
        (System.currentTimeMillis() - first) / (24L * 60 * 60 * 1000)
    } catch (e: Exception) {
        0L
    }

    /** Google Play'deki değerlendirme sayfasını açar (kütüphane yok, veri toplanmaz). */
    private fun openStoreReview() {
        val market = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=app.wearenear"))
        val web = Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=app.wearenear"))
        try {
            startActivity(market)
        } catch (e: Exception) {
            try {
                startActivity(web)
            } catch (e2: Exception) {
                toast("Google Play açılamadı")
            }
        }
    }

    private fun section(title: String) {
        root.addView(Ui.label(this, " ", 10f))
        root.addView(Ui.label(this, title, 24f, Ui.GREEN, bold = true))
    }

    /** Açıklama metni: sola yaslı, satır aralığı biraz açık (daha rahat okunur). */
    private fun note(text: String) {
        val t = Ui.label(this, text, 17f, Ui.SECONDARY)
        t.setLineSpacing(0f, 1.2f)
        t.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 8))
        root.addView(t)
    }

    private fun statusRow(title: String, ok: Boolean, buttonText: String, onFix: () -> Unit) {
        root.addView(Ui.label(this, (if (ok) "✓ " else "✗ ") + title, 20f, if (ok) Ui.GREEN else Ui.RED, bold = true))
        if (!ok) root.addView(Ui.button(this, buttonText, Ui.GREEN, 20f, onFix))
    }

    /** Yeşil dolu = asıl iş; diğerleri yumuşak zeminli, ekran renk karmaşasına dönmesin. */
    private fun smallButton(text: String, color: Int = Ui.BLUE, onClick: () -> Unit) {
        val b = Ui.button(this, text, color, 18f, onClick)
        when (color) {
            Ui.BLUE -> Ui.soften(b, Ui.GREEN_TINT, Ui.GREEN_DARK)
            Ui.ORANGE -> Ui.soften(b, Ui.AMBER_TINT, Ui.AMBER)
            Ui.RED -> Ui.soften(b, Ui.RED_TINT, Ui.RED_DARK)
        }
        root.addView(b)
    }

    /** Uzun seçenek listesi yerine tek düğme: şu anki değer yazar, dokununca liste açılır. */
    private fun pickOne(title: String, options: List<Pair<Int, String>>, selected: Int, onPick: (Int) -> Unit) {
        root.addView(Ui.label(this, title, 20f, bold = true))
        val current = options.firstOrNull { it.first == selected }?.second ?: "$selected dakika"
        smallButton("$current   ▾") {
            AlertDialog.Builder(this)
                .setTitle(title)
                .setSingleChoiceItems(options.map { it.second }.toTypedArray(), options.indexOfFirst { it.first == selected }) { d, i ->
                    onPick(options[i].first)
                    d.dismiss()
                    build()
                }
                .setNegativeButton("Vazgeç", null)
                .showLight()
        }
    }

    private fun <T> choice(options: List<Pair<T, String>>, selected: T, onPick: (T) -> Unit) {
        val group = RadioGroup(this)
        for ((value, text) in options) {
            val rb = RadioButton(this)
            rb.id = View.generateViewId()
            rb.text = text
            rb.textSize = 20f
            rb.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6))
            group.addView(rb)
            if (value == selected) group.check(rb.id)
            rb.setOnClickListener { onPick(value) }
        }
        root.addView(group)
    }

    // ---------------- Adım adım kurulum ----------------

    /** @param manual telefonun durumu okunamayan adım: kullanıcı ayarı açıp "Yaptım" der */
    private class Step(
        val id: String,
        val title: String,
        val text: String,
        val button: String,
        val done: Boolean,
        val manual: Boolean = false,
        val fallback: Pair<String, () -> Unit>? = null,
        /** Açılacak telefon sayfasında neyin nasıl görünmesi gerektiği (yalnızca örnek görüntü) */
        val example: List<String> = emptyList(),
        /** Elle yapılan adımda onay düğmesi: telefonda görülecek sonuç */
        val confirm: String = "✓ Yaptım",
        val action: () -> Unit,
    )

    /** SMS izni burada değil, "Aileye haber gitsin" adımında istenir. */
    private fun missingBasics() = Setup.missingPermissions(this, prefs).filter { it != Manifest.permission.SEND_SMS }

    private fun setupSteps(): List<Step> {
        val app = BuildConfig.APP_NAME
        val steps = mutableListOf<Step>()
        if (prefs.consentAt == 0L) {
            steps += Step("consent", "Önce kısa bir bilgi", "Uygulamanın ne yaptığını okuyup kabul edin.", "Göster", false) {
                startActivity(Intent(this, MainActivity::class.java))
            }
        }
        // Üç sistem penceresi (telefon uygulaması, arayan kimliği, izinler) tek adım: biri bitince diğeri kendiliğinden açılır
        val missing = missingBasics()
        // İlk sistem penceresinden önce: Android orada kamera ve mikrofonu da sayabiliyor, neden istendiği önceden bilinsin
        steps += Step(
            "why", "Sizi korumak için birkaç izin gerekiyor", "", "Devam et",
            Setup.isDefaultDialer(this) && missing.isEmpty(),
        ) { closeStep("why", STEP_DONE) }
        steps += when {
            !Setup.isDefaultDialer(this) && dialerDenied -> Step(
                "dialer", "Önce bir düğmeyi açın",
                "Telefonunuz \"Erişim reddedildi\" dediyse: açılan sayfada en alta inin, bu düğmeyi açıp geri dönün. " +
                    "(Bazı telefonlarda sağ üstteki ⋮ menüsündedir.)",
                "Sayfayı aç", false, example = listOf("Kısıtlanan ayarlara izin ver"),
            ) {
                dialerDenied = false
                Setup.openAppDetails(this)
            }
            !Setup.isDefaultDialer(this) -> Step(
                "dialer", "Korumayı başlatın", "Çıkan iki pencerede de $app'ı seçin, \"Varsayılan olarak ayarla\"ya dokunun.", "Başlat", false,
                fallback = "Pencere çıkmadı" to { Setup.openDefaultApps(this) },
            ) { Setup.requestDefaultDialer(this, RC_DIALER) }
            !Setup.hasScreeningRole(this) -> Step(
                "dialer", "Bir onay daha", "Çıkan pencerede yine $app'ı seçin. Rehberde kayıtlı olmayan aramalarda telefon hiç çalmaz.",
                "Devam et", false,
            ) { Setup.requestScreeningRole(this, RC_SCREENING) }
            else -> Step(
                "dialer", "İzin verin", "Çıkan her soruda \"İzin ver\"e dokunun.", "Devam et", missing.isEmpty(),
                fallback = "Pencere çıkmadı" to { Setup.openAppDetails(this) },
            ) { requestPermissions(missing.toTypedArray(), RC_PERMS) }
        }
        steps += Step(
            "contact", "Kime haber verelim?", "Bir sorun olunca bu kişiyi arar, mesaj atarız. Genellikle sizsiniz.",
            "Rehberden seç", prefs.safeContacts.isNotEmpty(),
        ) {
            if (!PhoneUtils.hasContactsPermission(this)) {
                requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), RC_PERMS)
                return@Step
            }
            startActivityForResult(
                Intent(this, ContactsActivity::class.java).putExtra(ContactsActivity.EXTRA_PICK, true), RC_PICK,
            )
        }
        val target = prefs.safeContacts.joinToString(", ") { it.name }.ifBlank { "Güvenli kişi" }
        val bySms = !prefs.notifyMethod.usesTelegram
        val canSms = PhoneUtils.has(this, Manifest.permission.SEND_SMS)
        // Haber verme varsayılan olarak açılır; kişi seçilince ve izin varsa kendiliğinden SMS'e geçer
        if (prefs.notifyMethod == NotifyMethod.NONE && prefs.safeContacts.isNotEmpty() && canSms) {
            prefs.notifyMethod = NotifyMethod.SMS
        }
        steps += if (prefs.safeContacts.isEmpty() && bySms) {
            // Haber gidecek kimse yokken sorulmaz; adım sayısı ortada değişmesin diye yine de sayılır
            Step("test", "Aileye haber gitsin", "", "", true) {}
        } else if (bySms && !canSms) {
            Step(
                "test", "Aileye haber gitsin", "Bir sorun olunca seçtiğiniz kişiye mesaj gitsin. $SMS_ONLY_SENDS", "İzin ver", false,
                fallback = "Pencere çıkmadı" to { Setup.openAppDetails(this) },
            ) { requestPermissions(arrayOf(Manifest.permission.SEND_SMS), RC_SMS_TEST) }
        } else {
            Step(
                "test", "✓ Aileye haber açık",
                if (prefs.stepState("sms_sent") == STEP_DONE) {
                    "Deneme mesajı gönderildi. $target telefonuna baksın."
                } else {
                    "Bir sorun olunca $target mesaj alır." + if (bySms) " $SMS_ONLY_SENDS Mesajlar bu telefonun SMS paketinden gider." else ""
                },
                "Diğer ayarlara geç", false,
            ) { closeStep("test", STEP_DONE) }
        }
        if (Setup.isXiaomi()) {
            steps += Step(
                "autostart", "Koruma hep açık kalsın",
                "Açılan listede $app'ın düğmesini açıp geri dönün. Liste harf sırasında, $app sonlara doğru. Şöyle görünmeli:",
                "Otomatik başlatmayı aç", false, manual = true, example = listOf(app),
                confirm = "✓ Düğme mavi oldu",
            ) {
                toast("Listede aşağı inin, $app'ı açın")
                Setup.openXiaomiAutostart(this)
            }
            steps += Step(
                "lockscreen", "Kilit ekranında görünsün",
                "Arama ve uyarılar kilit ekranında da gelsin diye bu iki satırda \"Kabul et\" ya da \"Her zaman izin ver\"i seçin, " +
                    "geri dönün. Önce \"Diğer izinler\" çıkarsa ona dokunun.",
                "İzinleri aç", false, manual = true,
                confirm = "✓ İkisi de yeşil",
                example = listOf("Kilit ekranında görüntüle", "Arka planda çalışırken … pencere"),
            ) {
                toast("İki satıra da izin verin, geri dönün")
                Setup.openXiaomiPermissions(this)
            }
        }
        // Simge adımından önce: o adımda ana ekrana çıkılır, dönülmezse PIN'siz kalmasın
        steps += Step(
            "pin", "Ayarları kilitleyelim",
            "Ayarlara yabancılar giremesin diye en az 4 rakamlı bir PIN belirleyin. Yalnızca siz bilin.",
            "Kaydet", prefs.hasPin,
        ) { savePinFromStep() }
        steps += Step(
            "icon", "Son adım: simgeyi yerine koyun",
            "El alışkanlığıyla hep aynı yere dokunulur. Ana ekranda eski Telefon simgesini kaldırın, yerine $app'ı koyun.\n\n" +
                "Eski uygulama \"varsayılan yapılsın mı?\" derse \"Hayır\" deyin.",
            "✓ Yaptım", false,
        ) { closeStep("icon", STEP_DONE) }
        return steps
    }

    private fun isStepClosed(s: Step): Boolean = s.done || prefs.stepState(s.id).isNotEmpty()

    /** Kaçıncı adımda olunduğunu gösteren ince çubuklar. */
    private fun progressBar(index: Int, total: Int): View {
        val row = Ui.row(this)
        for (i in 0 until total) {
            val v = View(this)
            v.background = Ui.background(if (i <= index) Ui.GREEN else Ui.BORDER, Ui.dp(this, 4).toFloat())
            row.addView(v, LinearLayout.LayoutParams(0, Ui.dp(this, 8), 1f).apply { setMargins(Ui.dp(this@SettingsActivity, 3), 0, Ui.dp(this@SettingsActivity, 3), 0) })
        }
        return row
    }

    /** Uzun ayar listesi yerine tek seferde tek adım: yazıyı oku, düğmeye bas, dönünce sıradaki gelsin. */
    private fun buildWizard() {
        val steps = setupSteps()
        val index = steps.indexOfFirst { !isStepClosed(it) }
        if (index < 0) {
            buildWizardEnd(steps)
            return
        }
        val step = steps[index]
        root.addView(progressBar(index, steps.size))

        val card = Ui.column(this, 18)
        card.background = Ui.cardBackground(this)
        card.addView(Ui.label(this, "Adım ${index + 1} / ${steps.size}", 16f, Ui.GREEN, bold = true))
        card.addView(Ui.label(this, step.title, 26f, bold = true))
        if (step.text.isNotEmpty()) {
            val body = Ui.label(this, step.text, 19f)
            body.setLineSpacing(0f, 1.2f)
            card.addView(body)
        }
        if (step.id == "why") addPermissionReasons(card)
        if (step.id == "contact") {
            card.addView(Ui.label(this, "Bu telefonu kim kullanıyor?", 17f, Ui.SECONDARY))
            val nf = EditText(this)
            nf.setText(prefs.protectedName)
            nf.hint = "Annem"
            nf.textSize = 22f
            nf.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            nameField = nf
            card.addView(nf)
        }
        if (step.id == "pin") {
            val p1 = pinField("PIN")
            val p2 = pinField("PIN tekrar")
            card.addView(p1)
            card.addView(p2)
            pinFields = p1 to p2
        }
        if (step.example.isNotEmpty()) card.addView(exampleRows(step.example, isSwitch = step.id != "lockscreen"))
        root.addView(
            card,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                setMargins(0, Ui.dp(this@SettingsActivity, 14), 0, Ui.dp(this@SettingsActivity, 10))
            },
        )

        val tried = openedStep == step.id
        val open = {
            openedStep = step.id
            step.action()
        }
        val smsReady = step.id == "test" && prefs.notifyMethod != NotifyMethod.NONE &&
            (prefs.notifyMethod.usesTelegram || PhoneUtils.has(this, Manifest.permission.SEND_SMS))
        if (smsReady) {
            root.addView(Ui.button(this, step.button, Ui.GREEN) { step.action() })
            smallButton(if (prefs.stepState("sms_sent") == STEP_DONE) "Gelmedi, tekrar gönder" else if (prefs.notifyMethod.usesTelegram) "Deneme mesajı gönder" else "Deneme SMS'i gönder") {
                enableAndTest()
            }
        } else if (step.manual && tried) {
            // "Yaptım" yerine görülecek sonucu yazar: ayarı açmadan dönen kişi neyin eksik olduğunu fark etsin
            root.addView(Ui.button(this, step.confirm, Ui.GREEN) { closeStep(step.id, STEP_DONE) })
            smallButton("Olmadı, tekrar aç", Ui.GRAY) { open() }
        } else {
            root.addView(Ui.button(this, step.button, Ui.GREEN) { open() })
            if (step.id == "dialer" && dialerDenied) smallButton("Uyarı çıkmadı, tekrar dene") {
                dialerDenied = false
                Setup.requestDefaultDialer(this, RC_DIALER)
            }
            if (step.id == "contact") smallButton("Numarayı yaz") { addSafeManually() }
            // PIN atlanmaz: dolandırıcı telefonda yönlendirse bile ayarları kapattıramasın
            if (step.id != "pin" && step.id != "why") smallButton("Diğer ayarlara geç", Ui.GRAY) { closeStep(step.id, STEP_SKIPPED) }
        }

        // Yedek yollar ancak bir kez denenip olmadıysa görünür
        if (tried) step.fallback?.let { (text, action) -> link(text) { action() } }
        if (tried && Build.VERSION.SDK_INT >= 33 && !Setup.installedFromPlay(this) && step.id == "test") {
            note(
                "\"Erişim reddedildi\" çıkarsa: Uygulama bilgisi sayfasında sağ üstteki ⋮ menüsünden " +
                    "\"Kısıtlanmış ayarlara izin ver\"i seçin, sonra buraya dönüp tekrar deneyin.",
            )
            link("Uygulama bilgisini aç") { Setup.openAppDetails(this) }
        }
        link("Takıldınız mı? Bize yazın") { askForSetupHelp() }
    }

    /** İzinlerin nedeni. Mikrofon, kamera ya da galeri izni eklenirse son satır değişmeli. */
    private fun addPermissionReasons(card: LinearLayout) {
        val reasons = listOf(
            "Kişiler" to "Rehberinizde olmayan numaraları engellemek için",
            "Telefon ve arama kaydı" to "Arama yapmanız ve son aramalarınızı görmeniz için",
            "Bildirimler" to "Önemli bir durumda haberiniz olması için",
        )
        for ((name, why) in reasons) {
            val title = Ui.label(this, name, 19f, bold = true)
            title.setPadding(0, Ui.dp(this, 12), 0, 0)
            card.addView(title)
            card.addView(Ui.label(this, why, 18f))
        }
        val promises = listOf("Bilgileriniz sizinle aileniz arasında kalır", "Mikrofon, kamera ve galeri kullanılmaz")
        promises.forEachIndexed { i, text ->
            val t = Ui.label(this, "✓ $text", 18f, Ui.GREEN_DARK, bold = true)
            if (i == 0) t.setPadding(0, Ui.dp(this, 18), 0, Ui.dp(this, 4))
            card.addView(t)
        }
    }

    /** Düğme kadar yer kaplamayan, altı çizili ikincil bağlantı. */
    private fun link(text: String, onClick: () -> Unit) {
        val t = Ui.label(this, text, 17f, Ui.GREEN_DARK)
        t.paintFlags = t.paintFlags or android.graphics.Paint.UNDERLINE_TEXT_FLAG
        t.gravity = android.view.Gravity.CENTER
        t.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 14))
        t.setOnClickListener { onClick() }
        root.addView(t)
    }

    /** Telefonun kendi sayfasında görülecek satırların örneği: adı + açık düğme ya da yeşil tik. Dokunulmaz. */
    private fun exampleRows(names: List<String>, isSwitch: Boolean): View {
        val box = Ui.column(this, 12)
        box.background = Ui.cardBackground(this, Ui.GREEN_TINT, Ui.GREEN_TINT)
        for (name in names) {
            val row = Ui.row(this)
            row.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6))
            row.addView(
                Ui.label(this, name, 17f, Ui.TEXT, bold = true),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
            )
            if (isSwitch) {
                @Suppress("DEPRECATION")
                val sw = Switch(this)
                sw.isChecked = true
                sw.isClickable = false
                sw.isFocusable = false
                // Telefonun kendi sayfasındaki gibi mavi
                sw.thumbTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.WHITE)
                sw.trackTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor("#2F6FED"))
                sw.trackTintMode = android.graphics.PorterDuff.Mode.SRC_IN
                row.addView(sw)
            } else {
                row.addView(Ui.label(this, "✓", 20f, Ui.GREEN, bold = true))
            }
            box.addView(row)
        }
        box.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = Ui.dp(this@SettingsActivity, 10) }
        return box
    }

    private fun savePinFromStep() {
        val (p1, p2) = pinFields ?: return
        val pin = p1.text.toString()
        when {
            pin.length < 4 -> toast("En az 4 rakam girin")
            pin != p2.text.toString() -> toast("İki PIN aynı değil")
            else -> {
                prefs.setPin(pin)
                getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                    ?.hideSoftInputFromWindow(p1.windowToken, 0)
                pinFields = null
                build()
                scrollToTop()
            }
        }
    }

    private fun closeStep(id: String, state: String) {
        prefs.setStepState(id, state)
        build()
        scrollToTop()
    }

    private fun scrollToTop() {
        (root.parent as? android.widget.ScrollView)?.scrollTo(0, 0)
    }

    private fun buildWizardEnd(steps: List<Step>) {
        val on = Setup.isDefaultDialer(this) && PhoneUtils.hasContactsPermission(this)
        root.addView(
            Ui.label(this, if (on) "✓ Koruma açık" else "Koruma henüz açık değil", 30f, if (on) Ui.GREEN else Ui.RED, bold = true),
        )
        val skipped = steps.filter { !it.done && prefs.stepState(it.id) == STEP_SKIPPED }
        if (skipped.isEmpty() && on) {
            // Hiç eksik yok: ana ekranda "Kuruluma devam et" kalmasın, ayrıca düğmeye basmak gerekmesin
            prefs.setupDone = true
            showWizardEnd = true
            note("Her şey hazır.")
            summaryRow(emptyList())
        } else if (skipped.isNotEmpty()) {
            note("Eksik kalanlar:")
            skipped.forEach { root.addView(Ui.label(this, "– " + it.title.removePrefix("Son adım: "), 19f, Ui.AMBER)) }
            root.addView(Ui.button(this, "Şimdi tamamla", Ui.GREEN) {
                skipped.forEach { prefs.setStepState(it.id, "") }
                openedStep = ""
                build()
                scrollToTop()
            })
        }
        if (on) {
            val ok = Ui.button(this, "Tamam", Ui.GREEN) {
                prefs.setupDone = true
                sendSummary(skipped.map { it.title.removePrefix("Son adım: ") })
                finish()
            }
            if (skipped.isNotEmpty()) Ui.soften(ok, Ui.CARD, Ui.TEXT, Ui.BORDER)
            root.addView(ok)
            if (BuildConfig.CARE_FEATURES) smallButton("❤ İyi misiniz? ve konum", Ui.GREEN) {
                showCare = true
                build()
                scrollToTop()
            }
            smallButton("📤 Aile grubuna paylaş") { shareInvite() }
            askHowItWent()
        }
        smallButton("Ayarları kontrol et", Ui.GRAY) {
            showAllSettings = true
            showWizardEnd = false
            build()
            scrollToTop()
        }
    }

    /** Bir kez sorulur. Cevap telefonda kalır; "Takıldım" yalnızca yardım penceresini açar. */
    private fun askHowItWent() {
        if (prefs.stepState("feedback").isNotEmpty()) return
        note("Kurulum nasıl geçti?")
        smallButton("👍 Kolaydı") {
            prefs.setStepState("feedback", "easy")
            toast("Teşekkür ederiz")
            build()
        }
        smallButton("🙋 Takıldım") {
            prefs.setStepState("feedback", "stuck")
            build()
            askForSetupHelp()
        }
    }

    /** Bitiş ekranında: aileye giden "kurulum tamamlandı" mesajının durumu. */
    private fun summaryRow(missing: List<String>) {
        if (prefs.notifyMethod == NotifyMethod.NONE) return
        sendSummary(missing)
        val who = if (prefs.notifyMethod.usesTelegram) "Aile grubuna" else "Güvenli kişilere (${prefs.safeContacts.joinToString(", ") { it.name }})"
        when (prefs.stepState("summary")) {
            STEP_DONE -> note("$who \"Kurulum tamamlandı\" mesajı gönderildi. Mesaj geldiyse her şey çalışıyor.")
            "failed" -> {
                note("$who mesaj gönderilemedi.")
                smallButton("Tekrar gönder") {
                    prefs.setStepState("summary", "")
                    sendSummary(missing)
                    toast("Gönderiliyor...")
                }
            }
            else -> note("$who \"Kurulum tamamlandı\" mesajı gönderiliyor...")
        }
    }

    /** Kurulum bitince güvenli kişilere bir kez özet mesaj gider; gelmesi kurulumun sağlaması olur. */
    private fun sendSummary(missing: List<String>) {
        if (prefs.notifyMethod == NotifyMethod.NONE || prefs.stepState("summary").isNotEmpty()) return
        prefs.setStepState("summary", "sending")
        val text = if (missing.isEmpty()) {
            "Kurulum tamamlandı, koruma açık ✓" +
                (if (prefs.filterUnknown) " Rehberde kayıtlı olmayan aramalar engellenir." else "") +
                " Bir sorun olursa size haber gelir."
        } else {
            "Koruma açık. Eksik kalan: " + missing.joinToString(", ")
        }
        val app = applicationContext
        Thread {
            val err = Notifier.sendNow(app, text)
            Prefs(app).setStepState("summary", if (err == null) STEP_DONE else "failed")
            if (err != null) Prefs(app).addEvent("Kurulum özeti gönderilemedi: $err")
            runOnUiThread { if (!isFinishing && !isDestroyed && showWizardEnd) build() }
        }.start()
    }

    /** Aileye bildirim hiç seçilmediyse SMS'i açar, gerekirse SMS iznini ister ve deneme mesajı yollar. */
    private fun enableAndTest() {
        val method = prefs.notifyMethod
        if ((method == NotifyMethod.NONE || method.usesSms) && !PhoneUtils.has(this, Manifest.permission.SEND_SMS)) {
            requestPermissions(arrayOf(Manifest.permission.SEND_SMS), RC_SMS_TEST)
            return
        }
        // İzin verilmeden SMS seçilmez; yoksa bildirim açık görünür ama hiçbir mesaj gitmez
        if (method == NotifyMethod.NONE) prefs.notifyMethod = NotifyMethod.SMS
        toast("Gönderiliyor...")
        val app = applicationContext
        Thread {
            val err = Notifier.sendNow(app, "Deneme mesajı. Bildirimler çalışıyor ✓")
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (err == null) {
                    prefs.setStepState("sms_sent", STEP_DONE)
                    toast("Gönderildi ✓")
                    build()
                } else {
                    Ui.info(this, "Mesaj gönderilemedi", err)
                }
            }
        }.start()
    }

    /** Haber vermeyi açar: kişi yoksa önce rehberden seçtirir. Seçmeden dönülürse ısrar edilmez. */
    private fun continueNotify() {
        if (!notifyPending || isFinishing) return
        if (prefs.notifyMethod != NotifyMethod.NONE) {
            notifyPending = false
        } else if (prefs.safeContacts.isNotEmpty()) {
            notifyPending = false
            enableAndTest()
        } else if (notifyPicked) {
            notifyPending = false
        } else {
            notifyPicked = true
            toast("Haber gidecek kişiyi seçin")
            startActivityForResult(
                Intent(this, ContactsActivity::class.java).putExtra(ContactsActivity.EXTRA_PICK, true), RC_PICK,
            )
        }
    }

    private fun build() {
        if (notifyPending) root.post { continueNotify() }
        saveFields()
        nameField = null
        tokenField = null
        root.removeAllViews()
        if (Setup.isDefaultDialer(this)) prefs.wasDefaultDialer = true

        if (showCare && BuildConfig.CARE_FEATURES) {
            buildCare()
            return
        }

        if (!BuildConfig.LEGACY && !showAllSettings && (!prefs.setupDone || showWizardEnd)) {
            buildWizard()
            return
        }

        root.addView(Ui.label(this, "Aile Ayarları", 30f, bold = true))
        if (!BuildConfig.LEGACY && !prefs.setupDone) {
            smallButton("Adım adım kuruluma dön", Ui.GREEN) {
                showAllSettings = false
                build()
                scrollToTop()
            }
        }

        if (BuildConfig.CARE_FEATURES) smallButton("❤ İyi misiniz? ve konum", Ui.GREEN) {
            showCare = true
            build()
            scrollToTop()
        }

        // 1. Kurulum: yalnızca eksik olanlar gösterilir
        section("1. Kurulum")
        val missing = Setup.missingPermissions(this, prefs)
        val isDialer = Setup.isDefaultDialer(this)
        val allOk = isDialer && missing.isEmpty() && prefs.consentAt > 0L && Setup.hasScreeningRole(this) &&
            Setup.batteryOk(this) && prefs.safeContacts.isNotEmpty() && prefs.notifyMethod != NotifyMethod.NONE
        if (!isDialer) {
            statusRow("Varsayılan telefon uygulaması", false, "${BuildConfig.APP_NAME}'ı seç") {
                Setup.requestDefaultDialer(this, RC_DIALER)
            }
            smallButton("Pencere çıkmadı, ayarı aç", Ui.GRAY) { Setup.openDefaultApps(this) }
        }
        if (prefs.consentAt == 0L) {
            statusRow("Korunan kişinin onayı", false, "Göster") { startActivity(Intent(this, MainActivity::class.java)) }
        }
        if (missing.isNotEmpty()) {
            statusRow("İzinler", false, "İzinleri ver") { requestPermissions(missing.toTypedArray(), RC_PERMS) }
            smallButton("Pencere çıkmadı, izinleri aç", Ui.GRAY) { Setup.openAppDetails(this) }
        }
        if (!Setup.hasScreeningRole(this)) {
            statusRow("Telefon çalmadan engelleme", false, "Aç") { Setup.requestScreeningRole(this, RC_SCREENING) }
        }
        if (!Setup.batteryOk(this)) {
            statusRow("Pil kısıtlaması", false, "Kısıtlamayı kaldır") {
                toast("Listede ${BuildConfig.APP_NAME} uygulamasını bulun ve \"Kısıtlama yok\" / \"Optimize etme\" seçin")
                Setup.requestIgnoreBattery(this)
            }
        }
        if (prefs.safeContacts.isEmpty()) {
            root.addView(Ui.label(this, "✗ Güvenli kişi eklenmedi (aşağıda, 3. bölüm)", 20f, Ui.RED, bold = true))
        } else if (prefs.notifyMethod == NotifyMethod.NONE) {
            statusRow("Aileye bildirim kapalı", false, "SMS bildirimini aç ve dene") { enableAndTest() }
        }
        if (Build.VERSION.SDK_INT >= 33 && !Setup.installedFromPlay(this) && (!isDialer || missing.isNotEmpty())) {
            note(
                "\"Erişim reddedildi\" çıkarsa: Uygulama bilgisi sayfasında sağ üstteki ⋮ menüsünden " +
                    "\"Kısıtlanmış ayarlara izin ver\"i seçin.",
            )
            smallButton("Uygulama bilgisini aç", Ui.GRAY) { Setup.openAppDetails(this) }
        }
        if (allOk) root.addView(Ui.label(this, "✓ Kurulum tamam, koruma açık", 20f, Ui.GREEN, bold = true))
        if (Setup.isXiaomi() && !BuildConfig.LEGACY && prefs.setupDone) {
            smallButton("Xiaomi ayarlarını adım adım aç", Ui.GRAY) {
                prefs.setStepState("autostart", "")
                prefs.setStepState("lockscreen", "")
                prefs.setStepState("contact", STEP_DONE)
                prefs.setStepState("test", STEP_DONE)
                prefs.setStepState("icon", STEP_DONE)
                prefs.setupDone = false
                showAllSettings = false
                showWizardEnd = false
                openedStep = ""
                build()
                scrollToTop()
            }
        } else if (Setup.isXiaomi() && BuildConfig.LEGACY) {
            smallButton("Otomatik başlatmayı aç", Ui.GRAY) { Setup.openXiaomiAutostart(this) }
            smallButton("Kilit ekranı izinlerini aç", Ui.GRAY) { Setup.openXiaomiPermissions(this) }
        }
        if (allOk) {
            smallButton("📤 Aile grubuna paylaş") { shareInvite() }
            // Değerlendirme isteği: ancak birkaç gün kullanıldıktan sonra, yalnızca PIN'li aile ekranında.
            if (!BuildConfig.LEGACY && daysSinceInstall() >= 3) {
                note("Memnunsanız Google Play'e birkaç kelime yazmanız, başka ailelerin de bizi bulmasını sağlar.")
                smallButton("⭐ Google Play'de değerlendirin") { openStoreReview() }
            }
        }

        // 2. Korunan kişi
        section("2. Korunan kişi")
        note("Bildirimlerde görünecek ad (ör. Annem):")
        val nf = EditText(this)
        nf.setText(prefs.protectedName)
        nf.hint = "Annem"
        nf.textSize = 22f
        nf.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
        nameField = nf
        root.addView(nf)

        // 3. Güvenli kişiler
        section("3. Güvenli kişiler")
        note("Uzun görüşme kesildiğinde bu kişiler sırayla aranır. SMS bildirimi de bu kişilere gider. Aramaları asla kesilmez.")
        val safe = prefs.safeContacts
        if (safe.isEmpty()) root.addView(Ui.label(this, "Henüz kimse eklenmedi.", 20f, Ui.RED))
        safe.forEachIndexed { i, c ->
            val row = Ui.row(this)
            row.addView(Ui.weighted(Ui.label(this, "${i + 1}. ${c.name}\n${c.number}", 20f), weight = 3f))
            row.addView(Ui.weighted(Ui.soften(Ui.button(this, "Sil", Ui.RED, 18f) {
                prefs.safeContacts = prefs.safeContacts.filterIndexed { j, _ -> j != i }
                build()
            }, Ui.RED_TINT, Ui.RED_DARK)))
            root.addView(row)
        }
        if (safe.size < 3) {
            smallButton("Rehberden ekle") {
                startActivityForResult(
                    Intent(this, ContactsActivity::class.java).putExtra(ContactsActivity.EXTRA_PICK, true), RC_PICK,
                )
            }
            smallButton("Numara yazarak ekle") { addSafeManually() }
        }

        // 4. Süre sınırı
        section("4. Görüşme süre sınırı")
        note(
            "Rehberde kayıtlı olmayan bir numarayla görüşme bu süreyi geçerse kesilir. " +
                "Güvenli kişiler sırayla aranır ve aileye haber verilir.",
        )
        pickOne(
            "Görüşme en fazla ne kadar sürsün?",
            listOf(
                0 to "Sınır yok", 1 to "1 dakika (sadece deneme için)", 5 to "5 dakika", 10 to "10 dakika (önerilen)",
                15 to "15 dakika", 20 to "20 dakika", 30 to "30 dakika",
            ),
            prefs.limitMinutes,
        ) { prefs.limitMinutes = it }
        root.addView(Ui.label(this, "Kimlere uygulansın?", 20f, bold = true))
        choice(
            listOf(
                LimitMode.UNKNOWN_ONLY to "Sadece rehberde kayıtlı olmayan numaralar (önerilen)",
                LimitMode.ALL_EXCEPT_SAFE to "Güvenli kişiler dışında herkes",
            ),
            prefs.limitMode,
        ) { prefs.limitMode = it }
        pickOne(
            "Kesilen numara ne kadar süre engellensin?",
            listOf(
                1 to "1 dakika (deneme için)", 5 to "5 dakika", 10 to "10 dakika", 15 to "15 dakika",
                30 to "30 dakika", 60 to "1 saat (önerilen)", 180 to "3 saat", 1440 to "1 gün",
            ),
            prefs.redialBlockMinutes,
        ) { prefs.redialBlockMinutes = it }
        note("Dolandırıcılar kesilen hattı genelde hemen geri arar; kısa süreler bu yüzden daha az korur.")

        // 5. Filtre
        section("5. Rehberde kayıtlı olmayan numaralar")
        @Suppress("DEPRECATION")
        val sw = Switch(this)
        sw.text = "Rehberde kayıtlı olmayan ve gizli numaralar çalmasın"
        sw.textSize = 20f
        sw.isChecked = prefs.filterUnknown
        sw.setOnCheckedChangeListener { _, checked -> prefs.filterUnknown = checked }
        root.addView(sw)
        note("Engellenen arama telefonda çalmaz, aileye bildirilir. 112 vb. arandıktan sonra 1 saat filtre kendiliğinden gevşer (geri arama için).")

        // Sesli okuma
        section("Sesli okuma")
        @Suppress("DEPRECATION")
        val tts = Switch(this)
        tts.text = "Gelen aramada arayanın adını sesli söyle (\"Ayşe arıyor\")"
        tts.textSize = 20f
        tts.isChecked = prefs.announceCaller
        tts.setOnCheckedChangeListener { _, checked ->
            prefs.announceCaller = checked
            if (checked) CallerAnnouncer.init(this)
        }
        root.addView(tts)
        note("Telefon sessizdeyken okumaz. Ses, zil sesi seviyesinde çıkar.")
        smallButton("Sesi dene") { testVoice() }

        // 6. Bildirim
        section("6. Aileye bildirim")
        choice(
            listOf(
                NotifyMethod.NONE to "Kapalı",
                NotifyMethod.SMS to "SMS (güvenli kişilere)",
                NotifyMethod.TELEGRAM to "Telegram (aile grubuna)",
                NotifyMethod.TELEGRAM_SMS to "Telegram, internet yoksa SMS (önerilen)",
            ),
            prefs.notifyMethod,
        ) {
            prefs.notifyMethod = it
            root.post { build() }
        }
        val method = prefs.notifyMethod
        if (method == NotifyMethod.TELEGRAM_SMS) {
            note("Mesaj önce internetten Telegram'a gönderilir. İnternet kapalıysa ya da gitmezse aynı mesaj SMS ile güvenli kişilere gider.")
        }
        if (method.usesSms) {
            note(
                "SMS'ler korunan kişinin hattından gönderilir. Paketinde SMS yoksa operatör " +
                    "ücret alabilir. Aynı numara için 10 dakikada bir mesaj gider.",
            )
            if (!PhoneUtils.has(this, Manifest.permission.SEND_SMS)) {
                smallButton("SMS iznini ver") { requestPermissions(arrayOf(Manifest.permission.SEND_SMS), RC_PERMS) }
            }
        }
        if (method.usesTelegram) {
            note(
                "1) Telegram'da @BotFather'a yazın, /newbot ile bir bot oluşturun ve verdiği token'ı aşağıya yapıştırın.\n" +
                    "2) Bir aile grubu kurun, botu gruba ekleyin ve grupta /start yazın.\n" +
                    "3) 'Aile grubunu bul' düğmesine basın.",
            )
            val tf = EditText(this)
            tf.setText(prefs.telegramToken)
            tf.hint = "Bot token (123456:ABC...)"
            tf.textSize = 18f
            tf.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            tokenField = tf
            root.addView(tf)
            val chat = prefs.telegramChatTitle.ifBlank { prefs.telegramChatId }
            root.addView(
                Ui.label(
                    this, if (chat.isBlank()) "Grup seçilmedi" else "Seçili: $chat", 20f,
                    if (chat.isBlank()) Ui.RED else Ui.GREEN, bold = true,
                ),
            )
            smallButton("Aile grubunu bul") { findTelegramChats() }
        }
        if (prefs.notifyMethod != NotifyMethod.NONE) {
            smallButton("Deneme mesajı gönder", Ui.GREEN) { sendTest() }
        }

        // Güvenlik uyarıları
        section("Yardım düğmesi ve uyarılar")
        fun switchRow(text: String, value: Boolean, onChange: (Boolean) -> Unit) {
            @Suppress("DEPRECATION")
            val sw = Switch(this)
            sw.text = text
            sw.textSize = 20f
            sw.isChecked = value
            sw.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6))
            sw.setOnCheckedChangeListener { _, c -> onChange(c) }
            root.addView(sw)
        }
        switchRow("Ana ekranda Yardım düğmesi", prefs.helpButtonEnabled) { prefs.helpButtonEnabled = it }
        note("3 saniye basılı tutulunca güvenli kişiler sırayla aranır, hepsine ${if (BuildConfig.CARE_FEATURES) "konumlu " else ""}\"Yardım istedi\" mesajı gider. Yanlışlıkla basılırsa ana ekrandan iptal edilebilir.")
        switchRow("Düşük pil uyarısı (%15)", prefs.lowBatteryAlert) {
            prefs.lowBatteryAlert = it
            CareMonitor.schedule(this)
        }
        switchRow("Telefon yeniden açılınca haber ver", prefs.bootAlert) { prefs.bootAlert = it }
        switchRow("Haftalık özet (her Pazar 19:00)", prefs.weeklyReport) {
            prefs.weeklyReport = it
            WeeklyReport.schedule(this)
        }
        note("Haftada bir kez kısa bir mesaj: kaç arama engellendi, kaç görüşme kesildi ve koruma açık mı.")
        smallButton("Haftalık özeti şimdi gönder", Ui.GREEN) {
            Thread { Notifier.send(applicationContext, WeeklyReport.text(applicationContext)) }.start()
            android.widget.Toast.makeText(this, "Haftalık özet gönderiliyor.", android.widget.Toast.LENGTH_SHORT).show()
        }

        section("İpuçları")
        note("WhatsApp aramaları: WhatsApp > Ayarlar > Gizlilik > Aramalar > 'Bilinmeyen arayanları sessize al' seçeneğini açın.")
        smallButton("WhatsApp'ı aç", Ui.GRAY) { if (!Setup.openWhatsApp(this)) toast("WhatsApp bulunamadı") }
        note("Cevapsız arama sayısı simgede görünsün isterseniz bildirim ayarlarında 'Uygulama simgesi işaretleri'ni açın.")
        smallButton("Bildirim ayarlarını aç", Ui.GRAY) { Setup.openNotificationSettings(this) }

        // Destek (deneme sürecinde testçiler için)
        section("Destek")
        note("Bir sorun olursa ya da görüşünüzü iletmek isterseniz: telefon bilgisi ve son olaylar otomatik eklenir, telefon numaraları gizlenir. Göndermeden önce içeriği görebilirsiniz. Destek adresi: " + Support.EMAIL)
        if (!BuildConfig.LEGACY) smallButton("🙋 Kurulumda takıldım") { askForSetupHelp() }
        smallButton("Sorun bildir", Ui.ORANGE) { Support.reportProblem(this) }
        smallButton("Geri bildirim gönder (anket)") { Support.sendFeedback(this) }

        // 7. PIN
        section("7. PIN")
        smallButton("PIN'i değiştir") { changePin() }

        // 8. Olaylar
        section("8. Son olaylar")
        val events = prefs.events()
        if (events.isEmpty()) note("Henüz olay yok.")
        events.take(30).forEach { root.addView(Ui.label(this, it, 15f)) }

        root.addView(Ui.label(this, " ", 10f))
        root.addView(Ui.button(this, "Kaydet ve çık", Ui.GREEN) {
            saveFields()
            finish()
        })
    }

    /** "İyi misiniz?", hareketsizlik ve konum: ayrı sayfa (yalnızca bakım özellikleri olan sürümde). */
    private fun buildCare() {
        smallButton("‹ Aile Ayarları", Ui.GRAY) { closeCare() }
        root.addView(Ui.label(this, "İyi misiniz?", 30f, bold = true))
        note("Hepsi isteğe bağlıdır. Açmadan önce telefonu kullanan kişiye anlatın ve onayını alın.")
        if (prefs.notifyMethod == NotifyMethod.NONE || prefs.safeContacts.isEmpty()) {
            root.addView(Ui.label(this, "✗ Haber gidecek kişi yok ya da aileye bildirim kapalı", 20f, Ui.RED, bold = true))
            note("Önce Aile Ayarları'nda güvenli kişi ekleyin ve SMS bildirimini açın.")
        }

        section("Her gün sor")
        note("Telefon her gün seçtiğiniz saatte \"İyi misiniz?\" diye sorar. \"İYİYİM\" düğmesine basınca size haber gelir.")
        val hour = prefs.dailyCheckHour
        smallButton(if (hour < 0) "Kapalı   ▾" else String.format(java.util.Locale.US, "Her gün %02d:00   ▾", hour)) { pickDailyHour() }

        section("Hareketsizlik")
        note("Telefon bu süre boyunca hiç kullanılmazsa \"İyi misiniz?\" diye sorulur. Uyku saatleri sayılmaz, gece kimse uyandırılmaz.")
        choice(
            listOf(
                0 to "Kapalı", QUICK to "5 dakika (kısa deneme, bir kez çalışır)", 1 to "1 saat (sadece deneme için)",
                6 to "6 saat", 12 to "12 saat", 24 to "24 saat",
            ),
            if (prefs.inactivityQuick) QUICK else prefs.inactivityHours,
        ) {
            prefs.inactivityQuick = it == QUICK
            if (it == QUICK) {
                prefs.lastActivityAt = System.currentTimeMillis()
                careChanged()
                return@choice
            }
            if (prefs.inactivityHours == 0 && it > 0) {
                prefs.lastActivityAt = System.currentTimeMillis()
                prefs.inactivityAlerted = false
            }
            prefs.inactivityHours = it
            careChanged()
        }
        if (prefs.inactivityQuick) {
            note("Telefonu kilitleyip bırakın. 5 dakika dokunulmazsa soru başlar, 1 dakika arayla 3 kez sorulur. Cevap vermezseniz güvenli kişilere gerçekten mesaj gider.")
        }
        if (prefs.inactivityHours > 0 && !prefs.inactivityQuick) {
            smallButton("Uyku saatleri: ${hourRange(prefs.sleepStart, prefs.sleepEnd, "yok")}  (değiştir)", Ui.GRAY) {
                pickHours("Uyku saatleri", listOf(21 to 7, 22 to 7, 22 to 8, 23 to 8, 23 to 9), "Uyku saati yok") { st, en ->
                    prefs.sleepStart = st
                    prefs.sleepEnd = en
                    build()
                }
            }
        }
        if (prefs.inactivityHours > 0 || prefs.inactivityQuick) {
            statusRow("Telefon kullanımını görme izni", CareMonitor.hasUsageAccess(this), "İzin ver (Kullanım erişimi)") {
                Setup.openUsageAccess(this)
            }
            if (!CareMonitor.hasUsageAccess(this)) {
                note("Açılan listede ${BuildConfig.APP_NAME} uygulamasını bulup izni açın. Bu izin olmadan telefon kullanılsa bile \"kullanılmadı\" sanılabilir.")
            }
        }

        section("Cevap gelmezse")
        note("Telefon 5 dakika arayla 3 kez sorar (yaklaşık 12 dakika), her seferinde 60 saniye çalar. Sessizdeyken de duyulur. Hâlâ cevap yoksa güvenli kişilere konum ve pil bilgisiyle mesaj gider.")
        choice(listOf(0 to "Alarm sesiyle çalsın", 1 to "Zil sesiyle çalsın"), prefs.checkInSound) { prefs.checkInSound = it }
        @Suppress("DEPRECATION")
        val call = Switch(this)
        call.text = "Mesajdan sonra güvenli kişileri hoparlör açık ara"
        call.textSize = 20f
        call.isChecked = prefs.checkInAutoCall
        call.setOnCheckedChangeListener { _, checked -> if (checked) askAutoCallConsent() else { prefs.checkInAutoCall = false } }
        root.addView(call)
        note("Aramadan önce ekranda 20 saniye \"İYİYİM, ARAMA\" düğmesi görünür. Açan olmazsa sıradaki güvenli kişi aranır. 112 kendiliğinden aranmaz.")
        if (prefs.checkInAutoCall && !Setup.isDefaultDialer(this)) {
            statusRow("Arama için varsayılan telefon uygulaması", false, "${BuildConfig.APP_NAME}'yi seç") {
                Setup.requestDefaultDialer(this, RC_DIALER)
            }
        }

        section("Konum")
        @Suppress("DEPRECATION")
        val loc = Switch(this)
        loc.text = "Konumu düzenli olarak güvenli kişilere gönder"
        loc.textSize = 20f
        loc.isChecked = prefs.locationEnabled
        loc.setOnCheckedChangeListener { _, checked ->
            prefs.locationEnabled = checked
            if (checked) {
                prefs.lastLocationSentAt = 0L
                prefs.lowBatteryAlert = true
            }
            CareMonitor.schedule(this)
            if (checked && !CareMonitor.hasLocationPermission(this)) {
                requestPermissions(
                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), RC_PERMS,
                )
            }
            root.post { build() }
        }
        root.addView(loc)
        if (prefs.locationEnabled) {
            note("Seçilen saatler arasında konum (harita linki) ve pil seviyesi gönderilir. Her gönderimde korunan kişinin telefonunda sessiz bir \"Konumunuz yakınlarınıza gönderildi\" bildirimi çıkar.")
            root.addView(Ui.label(this, "Ne zaman gönderilsin?", 18f, bold = true))
            choice(
                listOf(false to "Belirli aralıklarla (örn. 2 saatte bir)", true to "Belirli saatlerde (örn. 14:00 ve 17:00)"),
                prefs.locationAtTimes,
            ) {
                prefs.locationAtTimes = it
                CareMonitor.schedule(this)
                root.post { build() }
            }
            if (prefs.locationAtTimes) {
                val times = prefs.locationTimes
                val label = if (times.isEmpty()) "seçilmedi" else times.joinToString(", ") { String.format(java.util.Locale.US, "%02d:00", it) }
                smallButton("Saatler: $label  (değiştir)", Ui.GRAY) { pickTimes() }
                note("Konum seçilen saatten sonraki birkaç dakika içinde gönderilir (en geç yarım saat).")
            } else {
                choice(
                    listOf(1 to "Saatte bir", 2 to "2 saatte bir", 3 to "3 saatte bir", 6 to "6 saatte bir"),
                    prefs.locationIntervalHours,
                ) { prefs.locationIntervalHours = it }
                smallButton("Gönderim saatleri: ${hourRange(prefs.locationStart, prefs.locationEnd, "bütün gün")}  (değiştir)", Ui.GRAY) {
                    pickHours("Gönderim saatleri", listOf(8 to 20, 9 to 21, 7 to 22), "Bütün gün") { st, en ->
                        prefs.locationStart = st
                        prefs.locationEnd = en
                        build()
                    }
                }
            }
            smallButton("Konumu şimdi gönder (deneme)", Ui.GREEN) {
                CareMonitor.sendLocationNow(this)
                toast("Konum alınıyor ve gönderiliyor...")
            }
        }

        if (prefs.careOn) carePermissions()

        section("Deneyin")
        smallButton("Soru ekranını göster (mesaj gitmez)", Ui.GREEN) { CheckIn.test(this) }
        smallButton("Gerçek deneme başlat", Ui.ORANGE) { askRealTest() }
        note("Gerçek denemede 1 dakika sonra soru başlar ve 1 dakika arayla 3 kez sorulur. Cevap vermezseniz güvenli kişilere gerçekten mesaj gider, arama açıksa gerçekten aranırlar.")
        root.addView(Ui.button(this, "Tamam", Ui.GREEN) { closeCare() })
    }

    private fun closeCare() {
        showCare = false
        build()
        scrollToTop()
    }

    /** Bakım özelliklerinden biri açılınca düşük pil haberi de kendiliğinden açılır. */
    private fun careChanged() {
        if (prefs.careOn) prefs.lowBatteryAlert = true
        CareMonitor.schedule(this)
        root.post { build() }
    }

    private fun pickDailyHour() {
        val hours = listOf(-1) + (7..22)
        AlertDialog.Builder(this)
            .setTitle("Her gün saat kaçta sorulsun?")
            .setSingleChoiceItems(
                hours.map { if (it < 0) "Kapalı" else String.format(java.util.Locale.US, "%02d:00", it) }.toTypedArray(),
                hours.indexOf(prefs.dailyCheckHour),
            ) { d, i ->
                prefs.dailyCheckHour = hours[i]
                prefs.lastDailyCheckAt = 0L
                d.dismiss()
                careChanged()
            }
            .setNegativeButton("Vazgeç", null)
            .showLight()
    }

    /** Hoparlör odanın sesini de duyurur: telefonu kullanan kişi baştan bilsin ve kabul etsin. */
    private fun askAutoCallConsent() {
        AlertDialog.Builder(this)
            .setTitle("Telefonu kullanan kişiye okuyun")
            .setMessage(
                "\"İyi misiniz?\" sorusuna cevap vermezseniz bu telefon yakınlarınızı kendiliğinden arar ve hoparlörü açar.\n\n" +
                    "Yakınınız o sırada odadaki sesleri de duyar.\n\n" +
                    "Aramadan önce ekranda büyük \"İYİYİM, ARAMA\" düğmesi çıkar; basarsanız kimse aranmaz.",
            )
            .setPositiveButton("Anladı, kabul ediyor") { _, _ ->
                prefs.checkInAutoCall = true
                prefs.addEvent("Hoparlörlü otomatik arama açıldı (onay alındı).")
                build()
            }
            .setNegativeButton("Vazgeç") { _, _ -> build() }
            .setOnCancelListener { build() }
            .showLight()
    }

    private fun askRealTest() {
        Ui.ask(
            this, "Gerçek deneme",
            "1 dakika sonra başlar. Telefonu kilitleyip masaya bırakın ve hiç dokunmayın.\n\nYaklaşık 6 dakika sonra güvenli kişilere gerçekten mesaj gider" +
                (if (prefs.checkInAutoCall) " ve aranırlar" else "") + ". Onlara önceden haber verin.",
            yes = "Başlat",
        ) {
            CheckIn.startRealTest(this)
            toast("1 dakika sonra başlıyor. Telefonu kilitleyin.")
        }
    }

    /** Soru ekranının zamanında açılması ve mesaja konum eklenmesi için gerekenler. */
    private fun carePermissions() {
        section("İzinler")
        statusRow("Konum izni", CareMonitor.hasLocationPermission(this), "İzin ver") {
            requestPermissions(
                arrayOf(Manifest.permission.ACCESS_FINE_        section("Konum")
        @Suppress("DEPRECATION")
        val loc = Switch(this)
        loc.text = "Konumu düzenli olarak güvenli kişilere gönder"
        loc.textSize = 20f
        loc.isChecked = prefs.locationEnabled
        loc.setOnCheckedChangeListener { _, checked ->
            prefs.locationEnabled = checked
            if (checked) {
                prefs.lastLocationSentAt = 0L
                prefs.lowBatteryAlert = true
            }
            CareMonitor.schedule(this)
            if (checked && !CareMonitor.hasLocationPermission(this)) {
                requestPermissions(
                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), RC_PERMS,
                )
            }
            root.post { build() }
        }
        root.addView(loc)
        if (prefs.locationEnabled) {
            note("Seçilen saatler arasında konum (harita linki) ve pil seviyesi gönderilir. Her gönderimde korunan kişinin telefonunda sessiz bir \"Konumunuz yakınlarınıza gönderildi\" bildirimi çıkar.")
            root.addView(Ui.label(this, "Ne zaman gönderilsin?", 18f, bold = true))
            choice(
                listOf(false to "Belirli aralıklarla (örn. 2 saatte bir)", true to "Belirli saatlerde (örn. 14:00 ve 17:00)"),
                prefs.locationAtTimes,
            ) {
                prefs.locationAtTimes = it
                CareMonitor.schedule(this)
                root.post { build() }
            }
            if (prefs.locationAtTimes) {
                val times = prefs.locationTimes
                val label = if (times.isEmpty()) "seçilmedi" else times.joinToString(", ") { String.format(java.util.Locale.US, "%02d:00", it) }
                smallButton("Saatler: $label  (değiştir)", Ui.GRAY) { pickTimes() }
                note("Konum seçilen saatten sonraki birkaç dakika içinde gönderilir (en geç yarım saat).")
            } else {
                choice(
                    listOf(1 to "Saatte bir", 2 to "2 saatte bir", 3 to "3 saatte bir", 6 to "6 saatte bir"),
                    prefs.locationIntervalHours,
                ) { prefs.locationIntervalHours = it }
                smallButton("Gönderim saatleri: ${hourRange(prefs.locationStart, prefs.locationEnd, "bütün gün")}  (değiştir)", Ui.GRAY) {
                    pickHours("Gönderim saatleri", listOf(8 to 20, 9 to 21, 7 to 22), "Bütün gün") { st, en ->
                        prefs.locationStart = st
                        prefs.locationEnd = en
                        build()
                    }
                }
            }
            smallButton("Konumu şimdi gönder (deneme)", Ui.GREEN) {
                CareMonitor.sendLocationNow(this)
                toast("Konum alınıyor ve gönderiliyor...")
            }
        }ATION, Manifest.permission.ACCESS_COARSE_        section("Konum")
        @Suppress("DEPRECATION")
        val loc = Switch(this)
        loc.text = "Konumu düzenli olarak güvenli kişilere gönder"
        loc.textSize = 20f
        loc.isChecked = prefs.locationEnabled
        loc.setOnCheckedChangeListener { _, checked ->
            prefs.locationEnabled = checked
            if (checked) {
                prefs.lastLocationSentAt = 0L
                prefs.lowBatteryAlert = true
            }
            CareMonitor.schedule(this)
            if (checked && !CareMonitor.hasLocationPermission(this)) {
                requestPermissions(
                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), RC_PERMS,
                )
            }
            root.post { build() }
        }
        root.addView(loc)
        if (prefs.locationEnabled) {
            note("Seçilen saatler arasında konum (harita linki) ve pil seviyesi gönderilir. Her gönderimde korunan kişinin telefonunda sessiz bir \"Konumunuz yakınlarınıza gönderildi\" bildirimi çıkar.")
            root.addView(Ui.label(this, "Ne zaman gönderilsin?", 18f, bold = true))
            choice(
                listOf(false to "Belirli aralıklarla (örn. 2 saatte bir)", true to "Belirli saatlerde (örn. 14:00 ve 17:00)"),
                prefs.locationAtTimes,
            ) {
                prefs.locationAtTimes = it
                CareMonitor.schedule(this)
                root.post { build() }
            }
            if (prefs.locationAtTimes) {
                val times = prefs.locationTimes
                val label = if (times.isEmpty()) "seçilmedi" else times.joinToString(", ") { String.format(java.util.Locale.US, "%02d:00", it) }
                smallButton("Saatler: $label  (değiştir)", Ui.GRAY) { pickTimes() }
                note("Konum seçilen saatten sonraki birkaç dakika içinde gönderilir (en geç yarım saat).")
            } else {
                choice(
                    listOf(1 to "Saatte bir", 2 to "2 saatte bir", 3 to "3 saatte bir", 6 to "6 saatte bir"),
                    prefs.locationIntervalHours,
                ) { prefs.locationIntervalHours = it }
                smallButton("Gönderim saatleri: ${hourRange(prefs.locationStart, prefs.locationEnd, "bütün gün")}  (değiştir)", Ui.GRAY) {
                    pickHours("Gönderim saatleri", listOf(8 to 20, 9 to 21, 7 to 22), "Bütün gün") { st, en ->
                        prefs.locationStart = st
                        prefs.locationEnd = en
                        build()
                    }
                }
            }
            smallButton("Konumu şimdi gönder (deneme)", Ui.GREEN) {
                CareMonitor.sendLocationNow(this)
                toast("Konum alınıyor ve gönderiliyor...")
            }
        }ATION), RC_PERMS,
            )
        }
        if (CareMonitor.hasLocationPermission(this)) {
            statusRow("Konum: \"Her zaman izin ver\"", CareMonitor.hasBackgroundLocation(this), "Her zaman izin ver") {
                requestBackgroundLocation()
            }
        }
        if (Build.VERSION.SDK_INT >= 34) {
            val ok = getSystemService(android.app.NotificationManager::class.java)?.canUseFullScreenIntent() == true
            statusRow("Soruyu tam ekran gösterme", ok, "İzin ver") {
                openSetting(android.provider.Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT)
            }
        }
        if (Build.VERSION.SDK_INT >= 31) {
            val ok = getSystemService(android.app.AlarmManager::class.java)?.canScheduleExactAlarms() == true
            statusRow("Tam saatinde sorma", ok, "İzin ver") {
                openSetting(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
            }
        }
        if (Setup.isXiaomi()) {
            note("Xiaomi: açılan sayfada \"Kilit ekranında göster\" ve \"Arka planda çalışırken yeni pencereler aç\" izinlerini açın. Yoksa soru ekranı kilitliyken görünmeyebilir.")
            smallButton("Xiaomi izinlerini aç") { Setup.openXiaomiPermissions(this) }
        }
    }

    private fun openSetting(action: String) {
        try {
            startActivity(Intent(action, Uri.parse("package:$packageName")))
        } catch (e: Exception) {
            Setup.openAppDetails(this)
        }
    }

    private fun hourRange(start: Int, end: Int, none: String): String =
        if (start == end) none else String.format(java.util.Locale.US, "%02d:00 – %02d:00", start, end)

    private fun pickHours(title: String, options: List<Pair<Int, Int>>, noneLabel: String, onPick: (Int, Int) -> Unit) {
        val items = options.map { (st, en) ->
            Triple<String, Int, () -> Unit>(hourRange(st, en, noneLabel), Ui.BLUE) { onPick(st, en) }
        } + Triple<String, Int, () -> Unit>(noneLabel, Ui.GRAY) { onPick(0, 0) }
        Ui.actions(this, title, items)
    }

    /** Konumun gönderileceği saatleri çoklu seçimle belirle (06:00–23:00). */
    private fun pickTimes() {
        val hours = (6..23).toList()
        val labels = hours.map { String.format(java.util.Locale.US, "%02d:00", it) }.toTypedArray()
        val current = prefs.locationTimes
        val checked = BooleanArray(hours.size) { hours[it] in current }
        AlertDialog.Builder(this)
            .setTitle("Hangi saatlerde gönderilsin?")
            .setMultiChoiceItems(labels, checked) { _, which, isChecked -> checked[which] = isChecked }
            .setPositiveButton("Kaydet") { _, _ ->
                prefs.locationTimes = hours.filterIndexed { i, _ -> checked[i] }
                CareMonitor.schedule(this)
                build()
            }
            .setNegativeButton("Vazgeç", null)
            .showLight()
    }

    private fun requestBackgroundLocation() {
        if (Build.VERSION.SDK_INT < 29) return
        if (Build.VERSION.SDK_INT >= 30) {
            toast("Açılan ekranda \"Her zaman izin ver\" seçeneğini seçin")
        }
        try {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), RC_PERMS)
        } catch (e: Exception) {
            Setup.openAppDetails(this)
        }
    }

    private fun addSafeManually() {
        val box = Ui.column(this, 20)
        val name = EditText(this)
        name.hint = "Ad (ör. Ayşe)"
        name.textSize = 22f
        val num = EditText(this)
        num.hint = "Numara (05xx...)"
        num.textSize = 22f
        num.inputType = InputType.TYPE_CLASS_PHONE
        box.addView(name)
        box.addView(num)
        AlertDialog.Builder(this)
            .setTitle("Güvenli kişi ekle")
            .setView(box)
            .setPositiveButton("Ekle") { _, _ ->
                val n = name.text.toString().trim()
                val p = num.text.toString().trim()
                if (n.isEmpty() || PhoneUtils.key(p).length < 7) {
                    toast("Ad ve numara gerekli")
                } else {
                    prefs.safeContacts = prefs.safeContacts + SafeContact(n, p)
                    build()
                }
            }
            .setNegativeButton("Vazgeç", null)
            .showLight()
    }

    private fun changePin() {
        val box = Ui.column(this, 20)
        val p = pinField("Yeni PIN (en az 4 rakam)")
        box.addView(p)
        AlertDialog.Builder(this)
            .setTitle("PIN'i değiştir")
            .setView(box)
            .setPositiveButton("Kaydet") { _, _ ->
                val v = p.text.toString()
                if (v.length < 4) toast("PIN en az 4 rakam olmalı") else {
                    prefs.setPin(v)
                    toast("PIN değişti")
                }
            }
            .setNegativeButton("Vazgeç", null)
            .showLight()
    }

    private fun findTelegramChats() {
        saveFields()
        val token = prefs.telegramToken
        if (token.isBlank()) {
            toast("Önce bot token'ını girin")
            return
        }
        toast("Aranıyor...")
        Thread {
            val result = runCatching { Notifier.findTelegramChats(token) }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                result.onSuccess { chats ->
                    if (chats.isEmpty()) {
                        Ui.info(
                            this, "Grup bulunamadı",
                            "Botu gruba ekleyip grupta /start yazın, sonra tekrar deneyin.",
                        )
                    } else {
                        AlertDialog.Builder(this)
                            .setTitle("Bildirimler nereye gitsin?")
                            .setItems(chats.map { it.second }.toTypedArray()) { _, i ->
                                prefs.telegramChatId = chats[i].first
                                prefs.telegramChatTitle = chats[i].second
                                build()
                            }
                            .showLight()
                    }
                }
                result.onFailure { Ui.info(this, "Hata", it.message ?: "Bağlantı hatası") }
            }
        }.start()
    }

    private fun testVoice() {
        CallerAnnouncer.say(this, "Ayşe arıyor")
        // Motor hazırlanırken biraz bekleyip Türkçe ses olup olmadığına bak
        root.postDelayed({
            if (CallerAnnouncer.turkishReady == false) {
                Ui.info(
                    this, "Türkçe ses bulunamadı",
                    "Telefonda Türkçe metin okuma sesi yok. Play Store'dan \"Google Konuşma Hizmetleri\" " +
                        "uygulamasını yükleyin veya güncelleyin, sonra tekrar deneyin.",
                )
            }
        }, 2500)
    }

    private fun sendTest() {
        saveFields()
        toast("Gönderiliyor...")
        val app = applicationContext
        Thread {
            val err = Notifier.sendNow(app, "Deneme mesajı. Bildirimler çalışıyor ✓")
            runOnUiThread { toast(err ?: "Gönderildi ✓") }
        }.start()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == RC_PICK && resultCode == RESULT_OK && data != null) {
            val n = data.getStringExtra(ContactsActivity.RESULT_NAME) ?: return
            val p = data.getStringExtra(ContactsActivity.RESULT_NUMBER) ?: return
            if (!PhoneUtils.isSafe(prefs, p) && prefs.safeContacts.size < 3) {
                prefs.safeContacts = prefs.safeContacts + SafeContact(n, p)
            }
        }
        if (requestCode == RC_DIALER) {
            // 24 Ara HyperOS denemesi: Play'den kurulumda engel çıkmıyor; bu ekran yalnızca dosyadan kuranlara
            dialerDenied = Build.VERSION.SDK_INT >= 33 && !Setup.isDefaultDialer(this) && !Setup.installedFromPlay(this)
        }
        // Adım adım kurulumda sistem pencereleri art arda açılsın; reddedilirse adım ekranda kalır
        if (unlocked && !BuildConfig.LEGACY && !prefs.setupDone && !showAllSettings && Setup.isDefaultDialer(this)) {
            if (requestCode == RC_DIALER && !Setup.hasScreeningRole(this)) {
                Setup.requestScreeningRole(this, RC_SCREENING)
            } else if (requestCode == RC_DIALER || (requestCode == RC_SCREENING && Setup.hasScreeningRole(this))) {
                val missing = missingBasics()
                if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), RC_PERMS)
            }
        }
        // build() onResume'da yeniden çalışır
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == RC_SMS_TEST && unlocked) {
            if (PhoneUtils.has(this, Manifest.permission.SEND_SMS)) {
                // Adım adım kurulumda ekran kendini yeniler; ayar listesinde istenen deneme mesajı gönderilir
                if (prefs.setupDone || showAllSettings) enableAndTest()
            } else {
                Ui.info(
                    this, "SMS izni verilmedi",
                    "İzin penceresi çıkmadıysa: Uygulama bilgisi > İzinler > SMS yolundan izin verip tekrar deneyin.",
                )
            }
        }
        if (unlocked) build()
    }
}
