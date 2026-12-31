package com.guvenlihat

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Switch
import android.widget.Toast

/** PIN korumalı aile ayarları ve kurulum sihirbazı. */
class SettingsActivity : BaseActivity() {

    companion object {
        private const val SHARE_URL =
            "https://play.google.com/store/apps/details?id=app.wearenear&referrer=utm_source%3Duygulama%26utm_medium%3Dpaylas"
        private const val RC_DIALER = 10
        private const val RC_PERMS = 12
        private const val RC_PICK_PHONE = 33
        private const val RC_PICK_PERM = 34
        private const val RC_PICK = 13
        private const val RC_SMS_TEST = 14

        const val EXTRA_ENABLE_NOTIFY = "enable_notify"

        /** Hareketsizlik seçeneklerinde "5 dakika" */

        private const val STEP_DONE = "done"
        private const val STEP_SKIPPED = "skipped"

        /** SMS okuma izni (READ_SMS) istenmediği sürece doğru; eklenirse değişmeli. */
        private val SMS_ONLY_SENDS get() = tr("Bu izin yalnızca mesaj göndermek içindir.")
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
    private var showCareTests = false
    /** Telefonun kişi ekranının açıldığı an: hemen kapanırsa o telefonda çalışmıyordur. */
    private var pickOpenedAt = 0L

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

    private fun askPermissions(permissions: Array<String>, code: Int) {
        if (Demo.on) {
            Demo.grantPermissions(this, permissions)
            build()
        } else {
            requestPermissions(permissions, code)
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    // ---------------- PIN ----------------

    private fun pinField(hint: String): EditText {
        val e = EditText(this)
        e.hint = hint
        e.textSize = 26f
        e.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        // Şifre alanı sabit genişlikli yazı ve soldan sağa düzen kullanır; Arapçada ipucu ters sırada çıkıyordu
        e.typeface = android.graphics.Typeface.DEFAULT
        if (L.rtl) {
            // Şifre alanında textDirection dinlenmez; sıra işaretle, hizalama sağa sabitlenerek verilir
            e.hint = "\u2067$hint\u2069"
            e.gravity = Gravity.RIGHT or Gravity.CENTER_VERTICAL
        }
        return e
    }

    private fun showPinGate() {
        root.removeAllViews()
        if (!prefs.hasPin) {
            root.addView(Ui.label(this, tr("Aile PIN'i oluşturun"), 28f, bold = true))
            root.addView(
                Ui.label(
                    this,
                    tr("Ayarlar yanlışlıkla değişmesin diye en az 4 rakamlı bir PIN belirleyin. Yalnızca siz bilin."),
                    18f, Ui.GRAY,
                ),
            )
            val p1 = pinField(tr("Yeni PIN"))
            val p2 = pinField(tr("PIN tekrar"))
            root.addView(p1)
            root.addView(p2)
            root.addView(Ui.button(this, tr("PIN'i kaydet"), Ui.GREEN) {
                val a = p1.text.toString()
                when {
                    a.length < 4 -> toast(tr("PIN en az 4 rakam olmalı"))
                    a != p2.text.toString() -> toast(tr("PIN'ler aynı değil"))
                    else -> {
                        prefs.setPin(a)
                        unlocked = true
                        build()
                    }
                }
            })
        } else {
            root.addView(Ui.label(this, tr("Aile PIN'i"), 28f, bold = true))
            val p = pinField(tr("PIN"))
            root.addView(p)
            root.addView(Ui.button(this, tr("Giriş"), Ui.GREEN) {
                if (Demo.on || prefs.checkPin(p.text.toString())) {
                    unlocked = true
                    Notifier.send(this, tr("{0} ayarları açıldı.", BuildConfig.APP_NAME), throttleKey = "settings_open", throttleMs = 30 * 60_000L)
                    build()
                } else {
                    wrongPins++
                    p.setText("")
                    toast(tr("Yanlış PIN"))
                    if (wrongPins == 3) Notifier.send(this, tr("Ayarlara 3 kez yanlış PIN girildi."))
                }
            })
        }
        root.addView(Ui.button(this, tr("Geri"), Ui.GRAY, 20f) { finish() })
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
        val text = tr("Telefonuma WeAreNear'ı kurdum. Artık beni yalnızca rehberimdekiler arayabiliyor. Ücretsiz ve reklamsız, kurulumu yaklaşık 5 dakika. Siz de kurun: ") + SHARE_URL
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        try {
            startActivity(Intent.createChooser(send, tr("Paylaş")))
        } catch (e: Exception) {
            toast(tr("Paylaşılacak uygulama bulunamadı"))
        }
    }

    /** Kurulumda takılan aile üyesi: Instagram'dan yazsın ya da teknik bilgiyle e-posta göndersin. */
    private fun askForSetupHelp() {
        AlertDialog.Builder(this)
            .setTitle(tr("Kurulumda yardım"))
            .setMessage(
                tr("Hangi adımda takıldığınızı yazın, size yardımcı olalım.\n\nInstagram: @wearenear.app\nE-posta: {0}", Support.EMAIL),
            )
            .setPositiveButton(tr("Instagram'dan yaz")) { _, _ ->
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://ig.me/m/wearenear.app")))
                } catch (e: Exception) {
                    Support.reportProblem(this)
                }
            }
            .setNegativeButton(tr("E-posta gönder")) { _, _ -> Support.reportProblem(this) }
            .setNeutralButton(tr("Vazgeç"), null)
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
                toast(tr("Google Play açılamadı"))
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
        if (!ok) root.addView(Ui.button(this, buttonText, Ui.GREEN, 20f) {
            onFix()
            if (Demo.on) build()
        })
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
                .setNegativeButton(tr("Vazgeç"), null)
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
        val confirm: String = tr("✓ Yaptım"),
        val action: () -> Unit,
    )

    /** SMS izni burada değil, haber gidecek kişi seçilince istenir. */
    private fun missingBasics() = Setup.missingPermissions(this, prefs).filter { it != Manifest.permission.SEND_SMS }

    private fun setupSteps(): List<Step> {
        val app = BuildConfig.APP_NAME
        val steps = mutableListOf<Step>()
        if (prefs.consentAt == 0L) {
            steps += Step("consent", tr("Önce kısa bir bilgi"), tr("Uygulamanın ne yaptığını okuyup kabul edin."), tr("Göster"), false) {
                startActivity(Intent(this, MainActivity::class.java))
            }
        }
        // İki sistem penceresi (telefon uygulaması, izinler) tek adım: biri bitince diğeri kendiliğinden açılır
        val missing = missingBasics()
        // İlk sistem penceresinden önce: Android orada kamera ve mikrofonu da sayabiliyor, neden istendiği önceden bilinsin
        steps += Step(
            "why", tr("Koruma için birkaç izin"), tr("Rehberinizdekiler sizi arayabilsin diye"), tr("Devam et"),
            Setup.isDefaultDialer(this) && missing.isEmpty(),
        ) {
            closeStep("why", STEP_DONE)
        }
        val bySms = !prefs.notifyMethod.usesTelegram
        val canSms = PhoneUtils.has(this, Manifest.permission.SEND_SMS)
        // Haber verme varsayılan olarak açılır; kişi seçilince ve izin varsa kendiliğinden SMS'e geçer
        if (prefs.notifyMethod == NotifyMethod.NONE && prefs.safeContacts.isNotEmpty() && canSms) {
            prefs.notifyMethod = NotifyMethod.SMS
        }
        // Bu adım izin pencerelerinden ÖNCE gelir: açıklama izinden önce okunmalı (Google Play şartı). Kişi, izin istemeyen
        // sistem ekranından seçilir. SMS izni koruma başlayınca kendiliğinden gelir; gelmezse adım ikinci hâliyle geri döner.
        steps += if (prefs.safeContacts.isEmpty()) {
            // Google Play belirgin açıklama şartı: neyin kime gittiği burada yazar, "Kabul ediyorum" ile onaylanır. SİLİNMEZ.
            Step(
                "contact", tr("Kime haber verelim?"),
                tr("Oğlunuz, kızınız ya da güvendiğiniz bir yakınınız olabilir.\n\nRehberde kayıtlı olmayan numaralarla aramalar, rehbere eklenen kişiler ve Yardım çağrıları bu kişiye SMS ile bildirilir."),
                tr("Kabul ediyorum, rehberden seç"), false,
            ) {
                if (Demo.on || PhoneUtils.hasContactsPermission(this)) {
                    startActivityForResult(
                        Intent(this, ContactsActivity::class.java).putExtra(ContactsActivity.EXTRA_PICK, true), RC_PICK,
                    )
                } else {
                    pickFromPhone()
                }
            }
        } else {
            Step(
                "contact", tr("Aileye haber gitsin"), tr("Önemli bir durumda seçtiğiniz kişiye SMS gider. {0}", SMS_ONLY_SENDS), tr("İzin ver"),
                !bySms || canSms || !Setup.isDefaultDialer(this),
                fallback = tr("Pencere çıkmadı") to { Setup.openAppDetails(this) },
            ) { askPermissions(arrayOf(Manifest.permission.SEND_SMS), RC_SMS_TEST) }
        }
        steps += when {
            !Setup.isDefaultDialer(this) && dialerDenied -> Step(
                "dialer", tr("Önce bir düğmeyi açın"),
                tr("Telefonunuz \"Erişim reddedildi\" dediyse: açılan sayfada en alta inin, bu düğmeyi açıp geri dönün. (Bazı telefonlarda sağ üstteki ⋮ menüsündedir.)"),
                tr("Sayfayı aç"), false, example = listOf(tr("Kısıtlanan ayarlara izin ver")),
            ) {
                dialerDenied = false
                Setup.openAppDetails(this)
            }
            !Setup.isDefaultDialer(this) -> Step(
                "dialer", tr("Korumayı başlatın"), dialerText(app), tr("Başlat"), false,
                fallback = tr("Pencere çıkmadı") to { Setup.openDefaultApps(this) },
            ) { Setup.requestDefaultDialer(this, RC_DIALER) }
            else -> Step(
                "dialer", tr("İzin verin"), tr("Çıkan her soruda \"İzin ver\"e dokunun."), tr("Devam et"), missing.isEmpty(),
                fallback = tr("Pencere çıkmadı") to { Setup.openAppDetails(this) },
            ) { askPermissions(missing.toTypedArray(), RC_PERMS) }
        }
        if (Setup.isXiaomi()) {
            // Otomatik başlatma adımı yok: liste çok uzun, WeAreNear bulunamıyor. Kapalıyken de engelleme ve SMS çalışıyor (28 Ara denemesi).
            steps += Step(
                "lockscreen", tr("Kilit ekranında görünsün"),
                tr("Arama ve uyarılar kilit ekranında da gelsin diye bu iki satırda \"Kabul et\" ya da \"Her zaman izin ver\"i seçin, geri dönün. Önce \"Diğer izinler\" çıkarsa ona dokunun."),
                tr("İzinleri aç"), false, manual = true,
                confirm = tr("✓ İzin verildi"),
                example = listOf(tr("Kilit ekranında görüntüle"), tr("Arka planda çalışırken … pencere")),
            ) {
                toast(tr("İki satıra da izin verin, geri dönün"))
                Setup.openXiaomiPermissions(this)
            }
        }
        // Simgeyi yerine koyma artık ana ekranda hatırlatılır (MainActivity.iconReminder)
        steps += Step(
            "pin", tr("Ayarları kilitleyelim"),
            tr("Ayarlar yanlışlıkla değişmesin diye en az 4 rakamlı bir PIN belirleyin. Yalnızca siz bilin."),
            tr("Kaydet"), prefs.hasPin,
        ) { savePinFromStep() }
        return steps
    }

    /** Android 10'dan önce tek pencere çıkar, seçilecek satır yoktur ve düğmenin adı farklıdır. */
    private fun dialerText(app: String): String = if (Build.VERSION.SDK_INT >= 29) {
        tr("{0} aramaları süzebilmek için telefon uygulamanız olur. Rehberiniz ve aramalarınız yerinde kalır.\n\nÇıkan pencerede {0}'ı seçin, \"Varsayılan olarak ayarla\"ya dokunun.", app)
    } else {
        tr("{0} aramaları süzebilmek için telefon uygulamanız olur. Rehberiniz ve aramalarınız yerinde kalır.\n\nÇıkan pencerede \"Varsayılan\" yazan düğmeye dokunun.", app)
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
        // İzinlerin nedeni bir iş değil, kısa bir giriş: adım sayılmaz
        val numbered = steps.filter { it.id != "why" }
        val no = numbered.indexOf(step)
        if (no >= 0) root.addView(progressBar(no, numbered.size))

        val card = Ui.column(this, 18)
        card.background = Ui.cardBackground(this)
        if (no >= 0) card.addView(Ui.label(this, tr("Adım {0} / {1}", no + 1, numbered.size), 16f, Ui.GREEN, bold = true))
        card.addView(Ui.label(this, step.title, 26f, bold = true))
        if (step.text.isNotEmpty()) {
            val body = Ui.label(this, step.text, 19f)
            body.setLineSpacing(0f, 1.2f)
            card.addView(body)
        }
        if (step.id == "why") {
            val promise = Ui.label(this, "✓ " + tr("Bilgileriniz sizinle aileniz arasında kalır"), 19f, Ui.GREEN_DARK, bold = true)
            promise.setPadding(0, Ui.dp(this, 18), 0, Ui.dp(this, 4))
            card.addView(promise)
        }
        val picking = step.id == "contact" && prefs.safeContacts.isEmpty()
        if (picking) {
            card.addView(Ui.label(this, tr("Adınız"), 17f, Ui.SECONDARY))
            val nf = EditText(this)
            nf.setText(prefs.protectedName)
            nf.textSize = 22f
            nf.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            nameField = nf
            card.addView(nf)
        }
        if (step.id == "pin") {
            val p1 = pinField(tr("PIN"))
            val p2 = pinField(tr("PIN tekrar"))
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
            // Gösterimde telefon sayfası açılmaz, dönüşte yenilenmez: ekran burada yenilenir
            if (Demo.on && step.id != "pin") build()
        }
        if (step.manual && tried) {
            // "Yaptım" yerine görülecek sonucu yazar: ayarı açmadan dönen kişi neyin eksik olduğunu fark etsin
            root.addView(Ui.button(this, step.confirm, Ui.GREEN) { closeStep(step.id, STEP_DONE) })
            smallButton(tr("Olmadı, tekrar aç"), Ui.GRAY) { open() }
        } else {
            root.addView(Ui.button(this, step.button, Ui.GREEN) { open() })
            if (step.id == "dialer" && dialerDenied) smallButton(tr("Uyarı çıkmadı, tekrar dene")) {
                dialerDenied = false
                Setup.requestDefaultDialer(this, RC_DIALER)
            }
            if (picking) smallButton(tr("Numarayı yaz")) { addSafeManually() }
            // PIN atlanmaz: dolandırıcı telefonda yönlendirse bile ayarları kapattıramasın
            if (step.id != "pin" && step.id != "why") smallButton(tr("Diğer ayarlara geç"), Ui.GRAY) { closeStep(step.id, STEP_SKIPPED) }
        }

        // Yedek yollar ancak bir kez denenip olmadıysa görünür
        if (tried) step.fallback?.let { (text, action) -> link(text) { action() } }
        if (tried && Build.VERSION.SDK_INT >= 33 && !Setup.installedFromPlay(this) && step.id == "contact" && !picking) {
            note(
                tr("\"Erişim reddedildi\" çıkarsa: Uygulama bilgisi sayfasında sağ üstteki ⋮ menüsünden \"Kısıtlanmış ayarlara izin ver\"i seçin, sonra buraya dönüp tekrar deneyin."),
            )
            link(tr("Uygulama bilgisini aç")) { Setup.openAppDetails(this) }
        }
        link(tr("Takıldınız mı? Bize yazın")) { askForSetupHelp() }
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
            pin.length < 4 -> toast(tr("En az 4 rakam girin"))
            pin != p2.text.toString() -> toast(tr("İki PIN aynı değil"))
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
            Ui.label(this, if (on) tr("✓ Koruma açık") else tr("Koruma henüz açık değil"), 30f, if (on) Ui.GREEN else Ui.RED, bold = true),
        )
        val skipped = steps.filter { !it.done && prefs.stepState(it.id) == STEP_SKIPPED }
        if (skipped.isEmpty() && on) {
            // Hiç eksik yok: ana ekranda "Kuruluma devam et" kalmasın, ayrıca düğmeye basmak gerekmesin
            prefs.setupDone = true
            showWizardEnd = true
            note(tr("Her şey hazır. Artık yalnızca rehberdeki kişiler arayabilir."))
            summaryRow(emptyList())
        } else if (skipped.isNotEmpty()) {
            note(tr("Eksik kalanlar:"))
            skipped.forEach { root.addView(Ui.label(this, "– " + it.title.removePrefix(tr("Son adım: ")), 19f, Ui.AMBER)) }
            root.addView(Ui.button(this, tr("Şimdi tamamla"), Ui.GREEN) {
                skipped.forEach { prefs.setStepState(it.id, "") }
                openedStep = ""
                build()
                scrollToTop()
            })
        }
        if (on) {
            val ok = Ui.button(this, tr("Tamam"), Ui.GREEN) {
                prefs.setupDone = true
                sendSummary(skipped.map { it.title.removePrefix(tr("Son adım: ")) })
                finish()
            }
            if (skipped.isNotEmpty()) Ui.soften(ok, Ui.CARD, Ui.TEXT, Ui.BORDER)
            root.addView(ok)
            if (BuildConfig.CARE_FEATURES) smallButton(tr("⚙ Hareketsizlik ve konum ayarları"), Ui.GREEN) {
                showCare = true
                build()
                scrollToTop()
            }
            smallButton(tr("📤 Aile grubuna paylaş")) { shareInvite() }
            askHowItWent()
        }
        smallButton(tr("Ayarları kontrol et"), Ui.GRAY) {
            showAllSettings = true
            showWizardEnd = false
            build()
            scrollToTop()
        }
    }

    /** Bir kez sorulur. Cevap telefonda kalır; "Takıldım" yalnızca yardım penceresini açar. */
    private fun askHowItWent() {
        if (prefs.stepState("feedback").isNotEmpty()) return
        note(tr("Kurulum nasıl geçti?"))
        smallButton(tr("👍 Kolaydı")) {
            prefs.setStepState("feedback", "easy")
            toast(tr("Teşekkür ederiz"))
            build()
        }
        smallButton(tr("🙋 Takıldım")) {
            prefs.setStepState("feedback", "stuck")
            build()
            askForSetupHelp()
        }
    }

    /** Bitiş ekranında: aileye giden "kurulum tamamlandı" mesajının durumu. */
    private fun summaryRow(missing: List<String>) {
        if (prefs.notifyMethod == NotifyMethod.NONE) return
        sendSummary(missing)
        val who = if (prefs.notifyMethod.usesTelegram) tr("Aile grubuna") else tr("Güvenli kişilere ({0})", prefs.safeContacts.joinToString(", ") { it.name })
        when (prefs.stepState("summary")) {
            STEP_DONE -> note(tr("{0} \"Kurulum tamamlandı\" mesajı gönderildi. Mesaj geldiyse her şey çalışıyor.", who) + if (prefs.notifyMethod.usesTelegram) "" else " " + tr(" {0} Mesajlar bu telefonun SMS paketinden gider.", "").trim())
            "failed" -> {
                note(tr("{0} mesaj gönderilemedi.", who))
                smallButton(tr("Tekrar gönder")) {
                    prefs.setStepState("summary", "")
                    sendSummary(missing)
                    toast(tr("Gönderiliyor..."))
                }
            }
            else -> note(tr("{0} \"Kurulum tamamlandı\" mesajı gönderiliyor...", who))
        }
    }

    /** Kurulum bitince güvenli kişilere bir kez özet mesaj gider; gelmesi kurulumun sağlaması olur. */
    private fun sendSummary(missing: List<String>) {
        if (prefs.notifyMethod == NotifyMethod.NONE || prefs.stepState("summary").isNotEmpty()) return
        prefs.setStepState("summary", "sending")
        val text = if (missing.isEmpty()) {
            tr("Kurulum tamamlandı, koruma açık ✓") +
                (if (prefs.filterUnknown) tr(" Rehberde kayıtlı olmayan aramalar engellenir.") else "") +
                tr(" Bir sorun olursa size haber gelir.")
        } else {
            tr("Koruma açık. Eksik kalan: ") + missing.joinToString(", ")
        }
        val app = applicationContext
        Thread {
            val err = Notifier.sendNow(app, text)
            Prefs(app).setStepState("summary", if (err == null) STEP_DONE else "failed")
            if (err != null) Prefs(app).addEvent(tr("Kurulum özeti gönderilemedi: {0}", err))
            runOnUiThread { if (!isFinishing && !isDestroyed && showWizardEnd) build() }
        }.start()
    }

    /** Aileye bildirim hiç seçilmediyse SMS'i açar, gerekirse SMS iznini ister ve deneme mesajı yollar. */
    private fun enableAndTest() {
        val method = prefs.notifyMethod
        if ((method == NotifyMethod.NONE || method.usesSms) && !PhoneUtils.has(this, Manifest.permission.SEND_SMS)) {
            askPermissions(arrayOf(Manifest.permission.SEND_SMS), RC_SMS_TEST)
            return
        }
        // İzin verilmeden SMS seçilmez; yoksa bildirim açık görünür ama hiçbir mesaj gitmez
        if (method == NotifyMethod.NONE) prefs.notifyMethod = NotifyMethod.SMS
        toast(tr("Gönderiliyor..."))
        val app = applicationContext
        Thread {
            val err = Notifier.sendNow(app, tr("Deneme mesajı. Bildirimler çalışıyor ✓"))
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (err == null) {
                    prefs.setStepState("sms_sent", STEP_DONE)
                    toast(tr("Gönderildi ✓"))
                    build()
                } else {
                    Ui.info(this, tr("Mesaj gönderilemedi"), err)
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
            toast(tr("Haber gidecek kişiyi seçin"))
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

        root.addView(Ui.label(this, tr("Aile Ayarları"), 30f, bold = true))
        if (!BuildConfig.LEGACY && !prefs.setupDone) {
            smallButton(tr("Adım adım kuruluma dön"), Ui.GREEN) {
                showAllSettings = false
                build()
                scrollToTop()
            }
        }

        // Gösterimde diller arasında hızlı geçilsin: dil seçimi en üstte
        if (Demo.on) languageSection()
        if (BuildConfig.CARE_FEATURES) smallButton(tr("⚙ Hareketsizlik ve konum ayarları"), Ui.GREEN) {
            showCare = true
            build()
            scrollToTop()
        }

        // 1. Kurulum: yalnızca eksik olanlar gösterilir
        section(tr("1. Kurulum"))
        val missing = Setup.missingPermissions(this, prefs)
        val isDialer = Setup.isDefaultDialer(this)
        val allOk = isDialer && missing.isEmpty() && prefs.consentAt > 0L &&
            Setup.batteryOk(this) && prefs.safeContacts.isNotEmpty() && prefs.notifyMethod != NotifyMethod.NONE
        if (!isDialer) {
            statusRow(tr("Aramaları {0} karşılasın", BuildConfig.APP_NAME), false, tr("{0}'ı seç", BuildConfig.APP_NAME)) {
                Setup.requestDefaultDialer(this, RC_DIALER)
            }
            smallButton(tr("Pencere çıkmadı, ayarı aç"), Ui.GRAY) { Setup.openDefaultApps(this) }
        }
        if (prefs.consentAt == 0L) {
            statusRow(tr("Korunan kişinin onayı"), false, tr("Göster")) { startActivity(Intent(this, MainActivity::class.java)) }
        }
        if (missing.isNotEmpty()) {
            statusRow(tr("İzinler"), false, tr("İzinleri ver")) { askPermissions(missing.toTypedArray(), RC_PERMS) }
            smallButton(tr("Pencere çıkmadı, izinleri aç"), Ui.GRAY) { Setup.openAppDetails(this) }
        }
        if (!Setup.batteryOk(this)) {
            statusRow(tr("Pil kısıtlaması"), false, tr("Kısıtlamayı kaldır")) {
                toast(tr("Listede {0} uygulamasını bulun ve \"Kısıtlama yok\" / \"Optimize etme\" seçin", BuildConfig.APP_NAME))
                Setup.requestIgnoreBattery(this)
            }
        }
        if (prefs.safeContacts.isEmpty()) {
            root.addView(Ui.label(this, tr("✗ Güvenli kişi eklenmedi (aşağıda, 3. bölüm)"), 20f, Ui.RED, bold = true))
        } else if (prefs.notifyMethod == NotifyMethod.NONE) {
            statusRow(tr("Aileye bildirim kapalı"), false, tr("SMS bildirimini aç ve dene")) { enableAndTest() }
        }
        if (Build.VERSION.SDK_INT >= 33 && !Setup.installedFromPlay(this) && (!isDialer || missing.isNotEmpty())) {
            note(
                tr("\"Erişim reddedildi\" çıkarsa: Uygulama bilgisi sayfasında sağ üstteki ⋮ menüsünden \"Kısıtlanmış ayarlara izin ver\"i seçin."),
            )
            smallButton(tr("Uygulama bilgisini aç"), Ui.GRAY) { Setup.openAppDetails(this) }
        }
        if (allOk) root.addView(Ui.label(this, tr("✓ Kurulum tamam, koruma açık"), 20f, Ui.GREEN, bold = true))
        if (Setup.isXiaomi() && !BuildConfig.LEGACY && prefs.setupDone) {
            smallButton(tr("Xiaomi ayarlarını adım adım aç"), Ui.GRAY) {
                prefs.setStepState("lockscreen", "")
                prefs.setStepState("contact", STEP_DONE)
                prefs.setStepState("icon", STEP_DONE)
                prefs.setupDone = false
                showAllSettings = false
                showWizardEnd = false
                openedStep = ""
                build()
                scrollToTop()
            }
        } else if (Setup.isXiaomi() && BuildConfig.LEGACY) {
            smallButton(tr("Otomatik başlatmayı aç"), Ui.GRAY) { Setup.openXiaomiAutostart(this) }
            smallButton(tr("Kilit ekranı izinlerini aç"), Ui.GRAY) { Setup.openXiaomiPermissions(this) }
        }
        if (allOk) {
            smallButton(tr("📤 Aile grubuna paylaş")) { shareInvite() }
            // Değerlendirme isteği: ancak birkaç gün kullanıldıktan sonra, yalnızca PIN'li aile ekranında.
            if (!BuildConfig.LEGACY && (Demo.on || daysSinceInstall() >= 3)) {
                note(tr("Memnunsanız Google Play'e birkaç kelime yazmanız, başka ailelerin de bizi bulmasını sağlar."))
                smallButton(tr("⭐ Google Play'de değerlendirin")) { openStoreReview() }
            }
        }

        // 2. Korunan kişi
        section(tr("2. Adınız"))
        val nf = EditText(this)
        nf.setText(prefs.protectedName)
        nf.textSize = 22f
        nf.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
        nameField = nf
        root.addView(nf)

        // 3. Güvenli kişiler
        section(tr("3. Güvenli kişiler"))
        note(tr("Uzun görüşme kesildiğinde bu kişiler sırayla aranır. SMS bildirimi de bu kişilere gider. Aramaları asla kesilmez."))
        val safe = prefs.safeContacts
        if (safe.isEmpty()) root.addView(Ui.label(this, tr("Henüz kimse eklenmedi."), 20f, Ui.RED))
        safe.forEachIndexed { i, c ->
            val row = Ui.row(this)
            row.addView(Ui.weighted(Ui.label(this, "${i + 1}. ${c.name}\n${c.number}", 20f)))
            // Düğme yazısı kadar geniş: uzun dillerde "Sil" karşılığı ortadan bölünmesin
            val del = Ui.soften(Ui.button(this, tr("Sil"), Ui.RED, 18f) {
                prefs.safeContacts = prefs.safeContacts.filterIndexed { j, _ -> j != i }
                build()
            }, Ui.RED_TINT, Ui.RED_DARK)
            del.maxLines = 1
            row.addView(del, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            root.addView(row)
        }
        if (safe.size < 3) {
            smallButton(tr("Rehberden ekle")) {
                startActivityForResult(
                    Intent(this, ContactsActivity::class.java).putExtra(ContactsActivity.EXTRA_PICK, true), RC_PICK,
                )
            }
            smallButton(tr("Numara yazarak ekle")) { addSafeManually() }
        }

        // 4. Süre sınırı
        section(tr("4. Görüşme süre sınırı"))
        note(
            tr("Rehberde kayıtlı olmayan bir numarayla görüşme bu süreyi geçerse kesilir. Güvenli kişiler sırayla aranır ve aileye haber verilir."),
        )
        pickOne(
            tr("Görüşme en fazla ne kadar sürsün?"),
            listOf(
                0 to tr("Sınır yok"), 1 to tr("1 dakika (sadece deneme için)"), 5 to tr("5 dakika"), 10 to tr("10 dakika (önerilen)"),
                15 to tr("15 dakika"), 20 to tr("20 dakika"), 30 to tr("30 dakika"),
            ),
            prefs.limitMinutes,
        ) { prefs.limitMinutes = it }
        root.addView(Ui.label(this, tr("Kimlere uygulansın?"), 20f, bold = true))
        choice(
            listOf(
                LimitMode.UNKNOWN_ONLY to tr("Sadece rehberde kayıtlı olmayan numaralar (önerilen)"),
                LimitMode.ALL_EXCEPT_SAFE to tr("Güvenli kişiler dışında herkes"),
            ),
            prefs.limitMode,
        ) { prefs.limitMode = it }
        pickOne(
            tr("Kesilen numara ne kadar süre engellensin?"),
            listOf(
                1 to tr("1 dakika (deneme için)"), 5 to tr("5 dakika"), 10 to tr("10 dakika"), 15 to tr("15 dakika"),
                30 to tr("30 dakika"), 60 to tr("1 saat (önerilen)"), 180 to tr("3 saat"), 1440 to tr("1 gün"),
            ),
            prefs.redialBlockMinutes,
        ) { prefs.redialBlockMinutes = it }
        note(tr("Dolandırıcılar kesilen hattı genelde hemen geri arar; kısa süreler bu yüzden daha az korur."))

        // 5. Filtre
        section(tr("5. Rehberde kayıtlı olmayan numaralar"))
        @Suppress("DEPRECATION")
        val sw = Switch(this)
        sw.text = tr("Rehberde kayıtlı olmayan ve gizli numaralar çalmasın")
        sw.textSize = 20f
        sw.isChecked = prefs.filterUnknown
        sw.setOnCheckedChangeListener { _, checked -> prefs.filterUnknown = checked }
        root.addView(sw)
        note(tr("Engellenen arama telefonda çalmaz, aileye bildirilir. 112 vb. arandıktan sonra 1 saat filtre kendiliğinden gevşer (geri arama için)."))

        // Sesli okuma
        section(tr("Sesli okuma"))
        @Suppress("DEPRECATION")
        val tts = Switch(this)
        tts.text = tr("Gelen aramada arayanın adını sesli söyle (\"Ayşe arıyor\")")
        tts.textSize = 20f
        tts.isChecked = prefs.announceCaller
        tts.setOnCheckedChangeListener { _, checked ->
            prefs.announceCaller = checked
            if (checked) CallerAnnouncer.init(this)
        }
        root.addView(tts)
        note(tr("Telefon sessizdeyken okumaz. Ses, zil sesi seviyesinde çıkar."))
        smallButton(tr("Sesi dene")) { testVoice() }

        // 6. Bildirim
        section(tr("6. Aileye bildirim"))
        choice(
            listOf(
                NotifyMethod.NONE to tr("Kapalı"),
                NotifyMethod.SMS to tr("SMS (güvenli kişilere)"),
                NotifyMethod.TELEGRAM to tr("Telegram (aile grubuna)"),
                NotifyMethod.TELEGRAM_SMS to tr("Telegram, internet yoksa SMS (önerilen)"),
            ),
            prefs.notifyMethod,
        ) {
            prefs.notifyMethod = it
            root.post { build() }
        }
        val method = prefs.notifyMethod
        if (method == NotifyMethod.TELEGRAM_SMS) {
            note(tr("Mesaj önce internetten Telegram'a gönderilir. İnternet kapalıysa ya da gitmezse aynı mesaj SMS ile güvenli kişilere gider."))
        }
        if (method.usesSms) {
            note(
                tr("SMS'ler korunan kişinin hattından gönderilir. Paketinde SMS yoksa operatör ücret alabilir. Aynı numara için 10 dakikada bir mesaj gider."),
            )
            if (!PhoneUtils.has(this, Manifest.permission.SEND_SMS)) {
                smallButton(tr("SMS iznini ver")) { askPermissions(arrayOf(Manifest.permission.SEND_SMS), RC_PERMS) }
            }
        }
        if (method.usesTelegram) {
            note(
                tr("1) Telegram'da @BotFather'a yazın, /newbot ile bir bot oluşturun ve verdiği token'ı aşağıya yapıştırın.\n2) Bir aile grubu kurun, botu gruba ekleyin ve grupta /start yazın.\n3) 'Aile grubunu bul' düğmesine basın."),
            )
            val tf = EditText(this)
            tf.setText(prefs.telegramToken)
            tf.hint = tr("Bot token (123456:ABC...)")
            tf.textSize = 18f
            tf.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            tokenField = tf
            root.addView(tf)
            val chat = prefs.telegramChatTitle.ifBlank { prefs.telegramChatId }
            root.addView(
                Ui.label(
                    this, if (chat.isBlank()) tr("Grup seçilmedi") else tr("Seçili: {0}", chat), 20f,
                    if (chat.isBlank()) Ui.RED else Ui.GREEN, bold = true,
                ),
            )
            smallButton(tr("Aile grubunu bul")) { findTelegramChats() }
        }
        if (prefs.notifyMethod != NotifyMethod.NONE) {
            smallButton(tr("Deneme mesajı gönder"), Ui.GREEN) { sendTest() }
        }

        // Güvenlik uyarıları
        section(tr("Yardım düğmesi ve uyarılar"))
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
        switchRow(tr("Ana ekranda Yardım düğmesi"), prefs.helpButtonEnabled) { prefs.helpButtonEnabled = it }
        note(tr("3 saniye basılı tutulunca güvenli kişiler sırayla aranır, hepsine {0}\"Yardım istedi\" mesajı gider. Yanlışlıkla basılırsa ana ekrandan iptal edilebilir.", if (BuildConfig.CARE_FEATURES) tr("konumlu ") else ""))
        switchRow(tr("Düşük pil uyarısı (%15)"), prefs.lowBatteryAlert) {
            prefs.lowBatteryAlert = it
            CareMonitor.schedule(this)
        }
        switchRow(tr("Telefon yeniden açılınca haber ver"), prefs.bootAlert) { prefs.bootAlert = it }
        switchRow(tr("Haftalık özet (her Pazar 19:00)"), prefs.weeklyReport) {
            prefs.weeklyReport = it
            WeeklyReport.schedule(this)
        }
        note(tr("Haftada bir kez kısa bir mesaj: kaç arama engellendi, kaç görüşme kesildi ve koruma açık mı."))
        smallButton(tr("Haftalık özeti şimdi gönder"), Ui.GREEN) {
            Thread { Notifier.send(applicationContext, WeeklyReport.text(applicationContext)) }.start()
            android.widget.Toast.makeText(this, tr("Haftalık özet gönderiliyor."), android.widget.Toast.LENGTH_SHORT).show()
        }

        section(tr("İpuçları"))
        note(tr("WhatsApp aramaları: WhatsApp > Ayarlar > Gizlilik > Aramalar > 'Bilinmeyen arayanları sessize al' seçeneğini açın."))
        smallButton(tr("WhatsApp'ı aç"), Ui.GRAY) { if (!Setup.openWhatsApp(this)) toast(tr("WhatsApp bulunamadı")) }
        note(tr("Cevapsız arama sayısı simgede görünsün isterseniz bildirim ayarlarında 'Uygulama simgesi işaretleri'ni açın."))
        smallButton(tr("Bildirim ayarlarını aç"), Ui.GRAY) { Setup.openNotificationSettings(this) }

        // Dil: başlık iki dilde, yanlış dil seçen de bulabilsin

        // Destek (deneme sürecinde testçiler için)
        section(tr("Destek"))
        note(tr("Bir sorun olursa ya da görüşünüzü iletmek isterseniz: telefon bilgisi ve son olaylar otomatik eklenir, telefon numaraları gizlenir. Göndermeden önce içeriği görebilirsiniz. Destek adresi: ") + Support.EMAIL)
        if (!BuildConfig.LEGACY) smallButton(tr("🙋 Kurulumda takıldım")) { askForSetupHelp() }
        smallButton(tr("Sorun bildir"), Ui.ORANGE) { Support.reportProblem(this) }
        smallButton(tr("Geri bildirim gönder (anket)")) { Support.sendFeedback(this) }

        // 7. PIN
        section(tr("7. PIN"))
        smallButton(tr("PIN'i değiştir")) { changePin() }

        // 8. Olaylar
        section(tr("8. Son olaylar"))
        val events = if (Demo.on) Demo.messages() + prefs.events() else prefs.events()
        if (events.isEmpty()) note(tr("Henüz olay yok."))
        events.take(30).forEach { root.addView(Ui.label(this, it, 15f)) }

        root.addView(Ui.label(this, " ", 10f))
        root.addView(Ui.button(this, tr("Kaydet ve çık"), Ui.GREEN) {
            saveFields()
            finish()
        })
    }

    /** "İyi misiniz?", hareketsizlik ve konum: ayrı sayfa (yalnızca bakım özellikleri olan sürümde). */
    private fun buildCare() {
        smallButton(tr("‹ Aile Ayarları"), Ui.GRAY) { closeCare() }
        root.addView(Ui.label(this, tr("Hareketsizlik ve konum ayarları"), 28f, bold = true))
        note(tr("Hepsi isteğe bağlıdır. Açmadan önce telefonu kullanan kişiye anlatın ve onayını alın."))
        if (prefs.notifyMethod == NotifyMethod.NONE || prefs.safeContacts.isEmpty()) {
            root.addView(Ui.label(this, tr("✗ Haber gidecek kişi yok ya da aileye bildirim kapalı"), 20f, Ui.RED, bold = true))
            note(tr("Önce Aile Ayarları'nda güvenli kişi ekleyin ve SMS bildirimini açın."))
        }

        val watch = prefs.inactivityHours > 0
        card {
            careSwitch(tr("Hareketsizlik"), watch) { on ->
                if (on) {
                    prefs.lastActivityAt = System.currentTimeMillis()
                    prefs.inactivityAlerted = false
                }
                prefs.inactivityHours = if (on) 12 else 0
                careChanged()
            }
            note(tr("Telefon hiç kullanılmazsa \"İyi misiniz?\" diye sorar. Cevap gelmezse güvenli kişilere mesaj gider."))
            if (watch) {
                field(tr("Kaç saat kullanılmazsa sorulsun?"))
                stepper(tr("{0} saat", prefs.inactivityHours), prefs.inactivityHours, 1..24) {
                    prefs.inactivityHours = it
                    prefs.inactivityAlerted = false
                    careChanged()
                }
                field(tr("Uyku saatleri"))
                hourPair(
                    tr("Yatış"), prefs.sleepStart, tr("Kalkış"), prefs.sleepEnd,
                    { prefs.sleepStart = it }, { prefs.sleepEnd = it },
                )
                note(
                    if (prefs.sleepStart == prefs.sleepEnd) tr("Yatış ve kalkış aynı: uyku saati yok, gece de sorulur.")
                    else tr("Bu saatler arasında sorulmaz ve süreye sayılmaz."),
                )
            }
        }

        card {
            careSwitch(tr("Konum gönderme"), prefs.locationEnabled) { on ->
                prefs.locationEnabled = on
                if (on) {
                    prefs.lastLocationSentAt = 0L
                    prefs.lowBatteryAlert = true
                }
                CareMonitor.schedule(this)
                root.post { build() }
            }
            note(tr("Telefonun yeri ve pil durumu güvenli kişilere mesajla gider."))
            if (prefs.locationEnabled) {
                choice(
                    listOf(false to tr("Düzenli aralıklarla"), true to tr("Seçtiğim saatlerde")),
                    prefs.locationAtTimes,
                ) {
                    prefs.locationAtTimes = it
                    CareMonitor.schedule(this)
                    root.post { build() }
                }
                if (prefs.locationAtTimes) {
                    val times = prefs.locationTimes
                    val label = if (times.isEmpty()) tr("Saat seçin") else times.joinToString("   ") { clock(it) }
                    smallButton("$label   ▾") { pickTimes() }
                    note(tr("Her gün bu saatlerde gider."))
                } else {
                    field(tr("Kaç saatte bir gönderilsin?"))
                    stepper(tr("{0} saatte bir", prefs.locationIntervalHours), prefs.locationIntervalHours, 1..12) {
                        prefs.locationIntervalHours = it
                        CareMonitor.schedule(this)
                        root.post { build() }
                    }
                    field(tr("Hangi saatler arasında?"))
                    hourPair(
                        tr("Başlangıç"), prefs.locationStart, tr("Bitiş"), prefs.locationEnd,
                        { prefs.locationStart = it }, { prefs.locationEnd = it },
                    )
                    note(
                        if (prefs.locationStart == prefs.locationEnd) tr("Başlangıç ve bitiş aynı: gece gündüz gönderilir.")
                        else tr("Bu saatler dışında gönderilmez."),
                    )
                }
            }
        }

        card {
            val hour = prefs.dailyCheckHour
            careSwitch(tr("Her gün sor"), hour >= 0) { on ->
                prefs.dailyCheckHour = if (on) 10 else -1
                prefs.lastDailyCheckAt = 0L
                careChanged()
            }
            note(tr("Telefon her gün aynı saatte \"İyi misiniz?\" diye sorar. \"İYİYİM\" düğmesine basılınca size haber gelir."))
            if (hour >= 0) {
                field(tr("Saat kaçta sorulsun?"))
                smallButton("${clock(hour)}   ▾") {
                    pickHour(tr("Saat kaçta sorulsun?"), hour) {
                        prefs.dailyCheckHour = it
                        prefs.lastDailyCheckAt = 0L
                        careChanged()
                    }
                }
            }
        }

        if (watch || prefs.dailyCheckHour >= 0 || prefs.inactivityQuick) card {
            careSwitch(tr("Cevap gelmezse ara"), prefs.checkInAutoCall) { on ->
                if (on) askAutoCallConsent() else prefs.checkInAutoCall = false
            }
            note(tr("Mesajdan sonra güvenli kişileri hoparlör açık arar. 112 kendiliğinden aranmaz."))
        }

        if (prefs.careOn) carePermissions()
        careTests()
        root.addView(Ui.button(this, tr("Tamam"), Ui.GREEN) { closeCare() })
    }

    /** Bir ayarı kendi beyaz kutusunda toplar: hangi seçenek hangi ayarın, ilk bakışta belli olsun. */
    private fun card(content: () -> Unit) {
        val outer = root
        val box = Ui.column(this, 16)
        box.background = Ui.cardBackground(this, Ui.CARD, Ui.BORDER, 1)
        outer.addView(
            box,
            android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { setMargins(0, Ui.dp(this@SettingsActivity, 8), 0, Ui.dp(this@SettingsActivity, 8)) },
        )
        root = box
        try {
            content()
        } finally {
            root = outer
        }
    }

    private fun careSwitch(title: String, value: Boolean, onChange: (Boolean) -> Unit) {
        @Suppress("DEPRECATION")
        val sw = Switch(this)
        sw.text = title
        sw.textSize = 23f
        sw.setTypeface(sw.typeface, android.graphics.Typeface.BOLD)
        sw.setTextColor(Ui.GREEN)
        sw.isChecked = value
        sw.setOnCheckedChangeListener { _, checked -> onChange(checked) }
        root.addView(sw)
    }

    private fun field(text: String) {
        val t = Ui.label(this, text, 19f, bold = true)
        t.setPadding(0, Ui.dp(this, 10), 0, 0)
        root.addView(t)
    }

    /** Büyük − ve + düğmeleri: listede aramadan istenen saat ayarlanır. */
    private fun stepper(text: String, value: Int, range: IntRange, onPick: (Int) -> Unit) {
        val row = Ui.row(this)
        fun side(sign: String, spoken: String, next: Int) {
            val b = Ui.button(this, sign, Ui.GREEN, 26f) { if (next in range) onPick(next) }
            Ui.soften(b, Ui.GREEN_TINT, Ui.GREEN_DARK)
            b.setPadding(0, 0, 0, 0)
            b.contentDescription = spoken
            b.isEnabled = next in range
            b.alpha = if (next in range) 1f else 0.35f
            row.addView(b, android.widget.LinearLayout.LayoutParams(Ui.dp(this, 76), Ui.dp(this, 64)))
        }
        side("−", tr("Azalt"), value - 1)
        val mid = Ui.label(this, text, 23f, bold = true)
        mid.gravity = android.view.Gravity.CENTER
        row.addView(Ui.weighted(mid))
        side("+", tr("Artır"), value + 1)
        root.addView(row)
    }

    private fun clock(hour: Int): String = String.format(java.util.Locale.US, "%02d:00", hour)

    /** Yan yana iki saat düğmesi (yatış ve kalkış, başlangıç ve bitiş). */
    private fun hourPair(a: String, from: Int, b: String, to: Int, setFrom: (Int) -> Unit, setTo: (Int) -> Unit) {
        val row = Ui.row(this)
        fun one(title: String, value: Int, set: (Int) -> Unit) {
            val btn = Ui.button(this, "$title\n${clock(value)}   ▾", Ui.GREEN, 20f) {
                pickHour(title, value) {
                    set(it)
                    CareMonitor.schedule(this)
                    root.post { build() }
                }
            }
            Ui.soften(btn, Ui.GREEN_TINT, Ui.GREEN_DARK)
            row.addView(Ui.weighted(btn))
        }
        one(a, from, setFrom)
        one(b, to, setTo)
        root.addView(row)
    }

    /** Günün 24 saatinden biri; açılınca seçili saat görünür. */
    private fun pickHour(title: String, selected: Int, onPick: (Int) -> Unit) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setSingleChoiceItems((0..23).map { clock(it) }.toTypedArray(), selected) { d, i ->
                d.dismiss()
                onPick(i)
            }
            .setNegativeButton(tr("Vazgeç"), null)
            .showLight()
    }

    /** Kurulumda gerekmeyen deneme düğmeleri kapalı durur, sayfayı kalabalıklaştırmaz. */
    private fun careTests() {
        if (!showCareTests && !prefs.inactivityQuick) {
            link(tr("Deneme düğmelerini göster")) {
                showCareTests = true
                build()
            }
            return
        }
        section(tr("Deneyin"))
        smallButton(tr("Soru ekranını göster (mesaj gitmez)")) { CheckIn.test(this) }
        if (prefs.locationEnabled) smallButton(tr("Konumu şimdi gönder (deneme)")) {
            CareMonitor.sendLocationNow(this)
            toast(tr("Konum alınıyor ve gönderiliyor..."))
        }
        smallButton(if (prefs.inactivityQuick) tr("5 dakikalık denemeyi kapat") else tr("5 dakika (kısa deneme)"), Ui.ORANGE) {
            prefs.inactivityQuick = !prefs.inactivityQuick
            if (prefs.inactivityQuick) {
                prefs.quickUntil = System.currentTimeMillis() + 2 * 60 * 60_000L
                prefs.lastActivityAt = System.currentTimeMillis()
            }
            careChanged()
        }
        if (prefs.inactivityQuick) {
            note(tr("Telefonu kilitleyip bırakın. 5 dakika dokunulmazsa soru başlar, 1 dakika arayla 3 kez sorulur. İYİYİM derseniz 5 dakika baştan sayılır. Cevap vermezseniz güvenli kişilere gerçekten mesaj gider. 2 saat sonra kendiliğinden kapanır."))
        }
        smallButton(tr("Gerçek deneme başlat"), Ui.ORANGE) { askRealTest() }
        note(tr("Gerçek denemede 1 dakika sonra soru başlar ve 1 dakika arayla 3 kez sorulur. Cevap vermezseniz güvenli kişilere gerçekten mesaj gider, arama açıksa gerçekten aranırlar."))
    }

    private fun closeCare() {
        showCare = false
        showCareTests = false
        build()
        scrollToTop()
    }

    /** Bakım özelliklerinden biri açılınca düşük pil haberi de kendiliğinden açılır. */
    private fun careChanged() {
        if (prefs.careOn) prefs.lowBatteryAlert = true
        CareMonitor.schedule(this)
        root.post { build() }
    }

    /** Hoparlör odanın sesini de duyurur: telefonu kullanan kişi baştan bilsin ve kabul etsin. */
    private fun askAutoCallConsent() {
        AlertDialog.Builder(this)
            .setTitle(tr("Telefonu kullanan kişiye okuyun"))
            .setMessage(
                tr("\"İyi misiniz?\" sorusuna cevap vermezseniz bu telefon yakınlarınızı kendiliğinden arar ve hoparlörü açar.\n\nYakınınız o sırada odadaki sesleri de duyar.\n\nAramadan önce ekranda büyük \"İYİYİM\" düğmesi çıkar; basarsanız kimse aranmaz."),
            )
            .setPositiveButton(tr("Anladı, kabul ediyor")) { _, _ ->
                prefs.checkInAutoCall = true
                prefs.addEvent(tr("Hoparlörlü otomatik arama açıldı (onay alındı)."))
                build()
            }
            .setNegativeButton(tr("Vazgeç")) { _, _ -> build() }
            .setOnCancelListener { build() }
            .showLight()
    }

    private fun askRealTest() {
        Ui.ask(
            this, tr("Gerçek deneme"),
            if (prefs.checkInAutoCall) {
                tr("1 dakika sonra başlar. Telefonu kilitleyip masaya bırakın ve hiç dokunmayın.\n\nYaklaşık 6 dakika sonra güvenli kişilere gerçekten mesaj gider ve aranırlar. Onlara önceden haber verin.")
            } else {
                tr("1 dakika sonra başlar. Telefonu kilitleyip masaya bırakın ve hiç dokunmayın.\n\nYaklaşık 6 dakika sonra güvenli kişilere gerçekten mesaj gider. Onlara önceden haber verin.")
            },
            yes = tr("Başlat"),
        ) {
            CheckIn.startRealTest(this)
            toast(tr("1 dakika sonra başlıyor. Telefonu kilitleyin."))
        }
    }

    /** Açılan ayarlar için gereken izinler. Hepsi birden değil, yalnızca sıradaki gösterilir. */
    private fun carePermissions() {
        class Need(val title: String, val why: String, val button: String, val ok: Boolean, val fix: () -> Unit)
        val needs = mutableListOf<Need>()
        val asks = prefs.inactivityHours > 0 || prefs.inactivityQuick || prefs.dailyCheckHour >= 0
        if (prefs.inactivityHours > 0 || prefs.inactivityQuick) needs += Need(
            tr("Telefon kullanımını görme izni"),
            tr("Açılan listede {0} uygulamasını bulup izni açın. Bu izin olmadan telefon kullanılsa bile \"kullanılmadı\" sanılabilir.", BuildConfig.APP_NAME),
            tr("İzin ver (Kullanım erişimi)"), CareMonitor.hasUsageAccess(this),
        ) { Setup.openUsageAccess(this) }
        needs += Need(tr("Konum izni"), tr("Mesajda telefonun yeri de görünsün diye."), tr("İzin ver"), CareMonitor.hasLocationPermission(this)) {
            askPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), RC_PERMS)
        }
        needs += Need(
            tr("Konum: \"Her zaman izin ver\""), tr("Açılan ekranda \"Her zaman izin ver\" seçeneğini seçin"), tr("Her zaman izin ver"),
            CareMonitor.hasBackgroundLocation(this),
        ) { requestBackgroundLocation() }
        if (asks && Build.VERSION.SDK_INT >= 34) needs += Need(
            tr("Soruyu tam ekran gösterme"), tr("Soru, ekran kilitliyken de görünsün diye."), tr("İzin ver"),
            getSystemService(android.app.NotificationManager::class.java)?.canUseFullScreenIntent() == true,
        ) { openSetting(android.provider.Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT) }
        if (Build.VERSION.SDK_INT >= 31) needs += Need(
            tr("Tam saatinde çalışma"), tr("Telefon uykudayken de gecikmesin diye."), tr("İzin ver"),
            getSystemService(android.app.AlarmManager::class.java)?.canScheduleExactAlarms() == true,
        ) { openSetting(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM) }
        // Xiaomi bu iznin durumunu göstermez: sayfa bir kez açılınca tamam sayılır
        if (asks && Setup.isXiaomi()) needs += Need(
            tr("Xiaomi izinleri"),
            tr("Xiaomi: açılan sayfada \"Kilit ekranında göster\" ve \"Arka planda çalışırken yeni pencereler aç\" izinlerini açın. Yoksa soru ekranı kilitliyken görünmeyebilir."),
            tr("Xiaomi izinlerini aç"), prefs.stepState("care_xiaomi").isNotEmpty(),
        ) {
            prefs.setStepState("care_xiaomi", "opened")
            Setup.openXiaomiPermissions(this)
        }
        if (prefs.checkInAutoCall) needs += Need(
            tr("Aramaları {0} karşılasın", BuildConfig.APP_NAME), "", tr("{0}'ı seç", BuildConfig.APP_NAME), Setup.isDefaultDialer(this),
        ) { Setup.requestDefaultDialer(this, RC_DIALER) }

        section(tr("İzinler"))
        val missing = needs.filter { !it.ok }
        if (missing.isEmpty()) {
            root.addView(Ui.label(this, tr("✓ Bütün izinler tamam"), 20f, Ui.GREEN, bold = true))
            if (asks && Setup.isXiaomi()) smallButton(tr("Xiaomi izinlerini aç"), Ui.GRAY) { Setup.openXiaomiPermissions(this) }
        } else {
            root.addView(Ui.label(this, tr("{0} izin eksik. Sırayla verin:", missing.size), 20f, Ui.RED, bold = true))
            val n = missing.first()
            field(n.title)
            if (n.why.isNotEmpty()) note(n.why)
            root.addView(Ui.button(this, n.button, Ui.GREEN, 20f) { n.fix() })
        }
        note(tr("SIM kart PIN soruyorsa kapatın; telefon yeniden açılınca PIN girilmeden mesaj gidemez."))
    }

    private fun openSetting(action: String) {
        try {
            startActivity(Intent(action, Uri.parse("package:$packageName")))
        } catch (e: Exception) {
            Setup.openAppDetails(this)
        }
    }

    private fun languageSection() {
        section("🌐 Language / Dil")
        smallButton("${L.current.flag}   ${L.current.name}   ▾") { pickLanguage() }
    }

    private fun pickLanguage() {
        AlertDialog.Builder(this)
            .setTitle("🌐 Language / Dil")
            .setItems(L.LANGS.map { "${it.flag}   ${it.name}" }.toTypedArray()) { _, i ->
                if (Demo.on) {
                    nameField = null
                    tokenField = null
                    Demo.restart(this, L.LANGS[i].code)
                    return@setItems
                }
                saveFields()
                L.choose(this, L.LANGS[i].code)
                recreate()
            }
            .setNegativeButton(tr("Vazgeç"), null)
            .showLight()
    }

    /** Konumun gönderileceği saatleri çoklu seçimle belirle (06:00–23:00). */
    private fun pickTimes() {
        val hours = (0..23).toList()
        val labels = hours.map { String.format(java.util.Locale.US, "%02d:00", it) }.toTypedArray()
        val current = prefs.locationTimes
        val checked = BooleanArray(hours.size) { hours[it] in current }
        AlertDialog.Builder(this)
            .setTitle(tr("Hangi saatlerde gönderilsin?"))
            .setMultiChoiceItems(labels, checked) { _, which, isChecked -> checked[which] = isChecked }
            .setPositiveButton(tr("Kaydet")) { _, _ ->
                prefs.locationTimes = hours.filterIndexed { i, _ -> checked[i] }
                CareMonitor.schedule(this)
                build()
            }
            .setNegativeButton(tr("Vazgeç"), null)
            .showLight()
    }

    private fun requestBackgroundLocation() {
        if (Build.VERSION.SDK_INT < 29) return
        if (Build.VERSION.SDK_INT >= 30) {
            toast(tr("Açılan ekranda \"Her zaman izin ver\" seçeneğini seçin"))
        }
        try {
            askPermissions(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), RC_PERMS)
        } catch (e: Exception) {
            Setup.openAppDetails(this)
        }
    }

    /**
     * Telefonun kendi kişi ekranı: rehber izni gerekmez, yalnızca seçilen numara okunur.
     * Rehber uygulaması adıyla açılır; yoksa Xiaomi "hangisiyle açılsın?" diye sorup Dosya Yöneticisi'ni öneriyor (28 Ara denemesi).
     * Bilinen rehber uygulaması yoksa rehber izni istenip kendi listemiz açılır.
     */
    private fun pickFromPhone() {
        val pick = Intent(Intent.ACTION_PICK, android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI)
        for (pkg in listOf("com.samsung.android.app.contacts", "com.android.contacts", "com.google.android.contacts")) {
            val i = Intent(pick).setPackage(pkg)
            // Önce var mı diye bakılır: olmayan uygulamayı açmayı denemek Android'den "vazgeçildi" cevabı da getirir
            if (packageManager.resolveActivity(i, 0) == null) continue
            try {
                pickOpenedAt = android.os.SystemClock.elapsedRealtime()
                startActivityForResult(i, RC_PICK_PHONE)
                return
            } catch (e: Exception) {
                pickOpenedAt = 0L
            }
        }
        askPermissions(arrayOf(Manifest.permission.READ_CONTACTS), RC_PICK_PERM)
    }

    /** Telefonun kişi ekranı numarayı veremediyse: rehber izni istenir, kişi kendi listemizden seçilir. */
    private fun pickFromOwnList(why: String) {
        android.util.Log.w("WeAreNear", "Kişi ekranı: $why")
        if (BuildConfig.CARE_FEATURES) prefs.addEvent("Kişi ekranı: $why")
        askPermissions(arrayOf(Manifest.permission.READ_CONTACTS), RC_PICK_PERM)
    }

    private fun readPicked(uri: android.net.Uri) {
        val col = android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER
        val name = android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME
        val picked = try {
            contentResolver.query(uri, arrayOf(name, col), null, null, null)?.use { c ->
                if (c.moveToFirst()) (c.getString(0) ?: "") to (c.getString(1) ?: "") else null
            }
        } catch (e: Exception) {
            null
        }
        // Bazı telefonlar numara yerine kişinin kendisini döndürür; o kayıttan numara okunamaz
        if (picked == null || PhoneUtils.key(picked.second).length < 7) {
            pickFromOwnList("numara okunamadı (${uri.authority}${uri.path?.replace(Regex("[0-9]+"), "#")?.take(60)})")
            return
        }
        val (n, p) = picked
        if (!PhoneUtils.isSafe(prefs, p) && prefs.safeContacts.size < 3) {
            prefs.safeContacts = prefs.safeContacts + SafeContact(n.ifBlank { p }, p)
        }
        askSmsAfterPick()
    }

    /** Adım adım kurulumda kişi seçilince SMS izni hemen sorulur; ayrı adım gerekmez. */
    private fun askSmsAfterPick() {
        if (!unlocked || BuildConfig.LEGACY || prefs.setupDone || showAllSettings || prefs.safeContacts.isEmpty()) return
        prefs.addEvent(tr("Korunan kişi bilgilendirme ekranını kabul etti."))
        // SMS izni yalnızca telefon uygulaması olduktan sonra istenir (Google Play kuralı)
        if (prefs.notifyMethod.usesTelegram || !Setup.isDefaultDialer(this) || PhoneUtils.has(this, Manifest.permission.SEND_SMS)) return
        askPermissions(arrayOf(Manifest.permission.SEND_SMS), RC_SMS_TEST)
    }

    private fun addSafeManually() {
        val box = Ui.column(this, 20)
        val name = EditText(this)
        name.hint = tr("Ad (ör. Ayşe)")
        name.textSize = 22f
        val num = EditText(this)
        num.hint = tr("Numara (05xx...)")
        num.textSize = 22f
        num.inputType = InputType.TYPE_CLASS_PHONE
        box.addView(name)
        box.addView(num)
        AlertDialog.Builder(this)
            .setTitle(tr("Güvenli kişi ekle"))
            .setView(box)
            .setPositiveButton(tr("Ekle")) { _, _ ->
                val n = name.text.toString().trim()
                val p = num.text.toString().trim()
                if (n.isEmpty() || PhoneUtils.key(p).length < 7) {
                    toast(tr("Ad ve numara gerekli"))
                } else {
                    prefs.safeContacts = prefs.safeContacts + SafeContact(n, p)
                    build()
                    askSmsAfterPick()
                }
            }
            .setNegativeButton(tr("Vazgeç"), null)
            .showLight()
    }

    private fun changePin() {
        val box = Ui.column(this, 20)
        val p = pinField(tr("Yeni PIN (en az 4 rakam)"))
        box.addView(p)
        AlertDialog.Builder(this)
            .setTitle(tr("PIN'i değiştir"))
            .setView(box)
            .setPositiveButton(tr("Kaydet")) { _, _ ->
                val v = p.text.toString()
                if (v.length < 4) toast(tr("PIN en az 4 rakam olmalı")) else {
                    prefs.setPin(v)
                    toast(tr("PIN değişti"))
                }
            }
            .setNegativeButton(tr("Vazgeç"), null)
            .showLight()
    }

    private fun findTelegramChats() {
        saveFields()
        val token = prefs.telegramToken
        if (token.isBlank()) {
            toast(tr("Önce bot token'ını girin"))
            return
        }
        toast(tr("Aranıyor..."))
        Thread {
            val result = runCatching { Notifier.findTelegramChats(token) }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                result.onSuccess { chats ->
                    if (chats.isEmpty()) {
                        Ui.info(
                            this, tr("Grup bulunamadı"),
                            tr("Botu gruba ekleyip grupta /start yazın, sonra tekrar deneyin."),
                        )
                    } else {
                        AlertDialog.Builder(this)
                            .setTitle(tr("Bildirimler nereye gitsin?"))
                            .setItems(chats.map { it.second }.toTypedArray()) { _, i ->
                                prefs.telegramChatId = chats[i].first
                                prefs.telegramChatTitle = chats[i].second
                                build()
                            }
                            .showLight()
                    }
                }
                result.onFailure { Ui.info(this, tr("Hata"), it.message ?: tr("Bağlantı hatası")) }
            }
        }.start()
    }

    private fun testVoice() {
        if (Demo.on) return Demo.notice(this)
        CallerAnnouncer.say(this, tr("Ayşe arıyor"))
        // Motor hazırlanırken biraz bekleyip Türkçe ses olup olmadığına bak
        root.postDelayed({
            if (CallerAnnouncer.turkishReady == false) {
                Ui.info(
                    this, tr("Türkçe ses bulunamadı"),
                    tr("Telefonda Türkçe metin okuma sesi yok. Play Store'dan \"Google Konuşma Hizmetleri\" uygulamasını yükleyin veya güncelleyin, sonra tekrar deneyin."),
                )
            }
        }, 2500)
    }

    private fun sendTest() {
        saveFields()
        toast(tr("Gönderiliyor..."))
        val app = applicationContext
        Thread {
            val err = Notifier.sendNow(app, tr("Deneme mesajı. Bildirimler çalışıyor ✓"))
            runOnUiThread { toast(err ?: tr("Gönderildi ✓")) }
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
            askSmsAfterPick()
        }
        if (requestCode == RC_PICK_PHONE) {
            val uri = data?.data ?: data?.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            if (resultCode == RESULT_OK) {
                if (uri != null) readPicked(uri) else pickFromOwnList("seçim boş döndü")
            } else if (android.os.SystemClock.elapsedRealtime() - pickOpenedAt < 1200L) {
                pickFromOwnList("ekran açılmadan kapandı")
            }
        }
        if (requestCode == RC_DIALER) {
            // 24 Ara HyperOS denemesi: Play'den kurulumda engel çıkmıyor; bu ekran yalnızca dosyadan kuranlara
            dialerDenied = Build.VERSION.SDK_INT >= 33 && !Setup.isDefaultDialer(this) && !Setup.installedFromPlay(this)
        }
        // Adım adım kurulumda sistem pencereleri art arda açılsın; reddedilirse adım ekranda kalır
        if (unlocked && !BuildConfig.LEGACY && !prefs.setupDone && !showAllSettings && Setup.isDefaultDialer(this)) {
            // Arayan kimliği penceresi sorulmaz: Android süzgeci varsayılan telefon uygulamasından da çağırır
            if (requestCode == RC_DIALER) {
                val missing = missingBasics()
                if (missing.isNotEmpty()) askPermissions(missing.toTypedArray(), RC_PERMS)
            }
        }
        // build() onResume'da yeniden çalışır
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == RC_PICK_PERM && unlocked) {
            if (PhoneUtils.hasContactsPermission(this)) {
                startActivityForResult(
                    Intent(this, ContactsActivity::class.java).putExtra(ContactsActivity.EXTRA_PICK, true), RC_PICK,
                )
            } else {
                addSafeManually() // izin verilmedi: numara elle yazılabilsin
            }
        }
        if (requestCode == RC_SMS_TEST && unlocked) {
            if (PhoneUtils.has(this, Manifest.permission.SEND_SMS)) {
                // Adım adım kurulumda ekran kendini yeniler; ayar listesinde istenen deneme mesajı gönderilir
                if (prefs.setupDone || showAllSettings) enableAndTest()
            } else {
                Ui.info(
                    this, tr("SMS izni verilmedi"),
                    tr("İzin penceresi çıkmadıysa: Uygulama bilgisi > İzinler > SMS yolundan izin verip tekrar deneyin."),
                )
            }
        }
        if (unlocked) build()
    }
}
