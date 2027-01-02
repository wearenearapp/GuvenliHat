package com.guvenlihat

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.CallLog
import android.graphics.Color
import android.os.Build
import android.view.MotionEvent
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout

/**
 * Yaşlı kişinin gördüğü ana ekran.
 * Üstte başlık ve durum, ortada kaydırılabilir "Yakınlarım", altta her zaman görünen menü.
 */
class MainActivity : BaseActivity() {

    companion object {
        /** Yakınlarım'da en fazla kaç kişi görünsün (güvenli kişiler dahil) */
        private const val MAX_PEOPLE = 6
        private const val FREQUENT_DAYS = 60
        private const val RC_LIGHT = 41
        private const val RC_NOTES = 42
        private const val MAX_BLOCKED = 10
    }

    private lateinit var header: LinearLayout
    private lateinit var content: LinearLayout
    private lateinit var bottomBar: LinearLayout
    private val handler = Handler(Looper.getMainLooper())

    /** "Arama bekliyorum" geri sayımını tazeler. */
    private val ticker = object : Runnable {
        override fun run() {
            if (Prefs(this@MainActivity).relaxUntil != 0L) build()
            handler.postDelayed(this, 30_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Ui.BG)

        header = Ui.column(this, 16)
        root.addView(header)

        content = Ui.column(this, 16)
        content.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), Ui.dp(this, 16))
        val scroll = Ui.scroll(this, content)
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        bottomBar = Ui.row(this)
        bottomBar.setBackgroundColor(Ui.CARD)
        val p = Ui.dp(this, 8)
        bottomBar.setPadding(p, p, p, p)
        val divider = View(this)
        divider.setBackgroundColor(Ui.BORDER)
        root.addView(divider, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 1)))
        root.addView(bottomBar)

        setContentView(root)
        Ui.edgeToEdge(this, root)
    }

    override fun onResume() {
        super.onResume()
        val first = Prefs(this)
        first.initSetupState()
        if (first.consentAt == 0L) {
            if (Demo.on && first.language.isEmpty()) {
                askLanguage()
            } else if (!BuildConfig.LEGACY && !first.ownerConfirmed && !Setup.isDefaultDialer(this)) {
                if (!relativeChosen) askWhosePhone()
            } else {
                showConsent()
            }
        }
        DailyCheck.check(this, note = false)
        CareMonitor.markActive(this)
        ContactsWatcher.checkInBackground(this)
        build()
        handler.postDelayed(ticker, 30_000)
    }

    override fun onPause() {
        handler.removeCallbacks(ticker)
        super.onPause()
    }

    private fun build() {
        if (Light.mode(this)) {
            buildLight()
            return
        }
        bottomBar.visibility = View.VISIBLE
        buildHeader()
        buildContent()
        buildBottomBar()
    }

    // ---------------- Hafif başlangıç (Light.kt) ----------------

    private var lightAskedAt = 0L

    private fun askLight() {
        lightAskedAt = android.os.SystemClock.elapsedRealtime()
        Light.request(this, RC_LIGHT)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        // İki kez reddedilince Android pencereyi artık göstermez, hemen döner: ayar sayfası açılır
        if (requestCode == RC_LIGHT && !Setup.hasScreeningRole(this) &&
            android.os.SystemClock.elapsedRealtime() - lightAskedAt < 700L
        ) Setup.openDefaultApps(this)
    }

    /** Telefon uygulaması olmadan yalnız koruma: rehber, tuşlar ve Yardım yoktur, telefonun kendi uygulaması kullanılır. */
    private fun buildLight() {
        val prefs = Prefs(this)
        val on = Setup.hasScreeningRole(this)
        bottomBar.visibility = View.GONE
        header.removeAllViews()
        content.removeAllViews()
        if (on) Light.clearNote(this)

        header.addView(Ui.label(this, BuildConfig.APP_NAME, 30f, Ui.TEXT, bold = true).apply { setPadding(0, 0, 0, 0) })
        header.addView(Ui.label(this, if (on) tr("✓ Koruma Açık") else tr("Kurulum bekliyor"), 19f, if (on) Ui.GREEN else Ui.AMBER, bold = true))
        if (!on) {
            if (prefs.consentAt > 0L) header.addView(Ui.button(this, tr("Kuruluma devam et"), Ui.GREEN, 22f) { askLight() })
            return
        }

        relaxCard(prefs)

        val blocked = Light.list(this)
        // Aynı anda tek soru: önce telefonda bildirim, fayda görülünce aileye haber (tam koruma)
        if (Build.VERSION.SDK_INT >= 33 && !PhoneUtils.has(this, Manifest.permission.POST_NOTIFICATIONS) &&
            prefs.stepState("light_note").isEmpty()
        ) {
            question(tr("Bir arama engellenince haber verelim mi?"), "light_note") {
                prefs.setStepState("light_note", "asked")
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), RC_NOTES)
            }
        } else if (prefs.stepState("notify_ask").isEmpty() && Light.timeForFull(this)) {
            question(tr("Bir arama engellenince ailenize haber verelim mi?"), "notify_ask") {
                startActivity(Intent(this, SettingsActivity::class.java))
            }
        }

        if (blocked.isEmpty()) return
        content.addView(Ui.label(this, tr("🛡 Şimdiye kadar {0} arama engellendi", WeeklyReport.totalBlocked(this)), 19f, Ui.GREEN_DARK, bold = true))
        for ((number, time) in blocked.take(MAX_BLOCKED)) content.addView(blockedRow(number, time))
    }

    private fun question(text: String, step: String, onYes: () -> Unit) {
        val box = Ui.column(this, 14)
        box.background = Ui.cardBackground(this, Ui.GREEN_TINT, Ui.GREEN_TINT)
        box.addView(Ui.label(this, text, 20f, Ui.TEXT, bold = true))
        box.addView(Ui.button(this, tr("Evet, haber verin"), Ui.GREEN, 22f) { onYes() })
        val later = Ui.label(this, tr("Şimdi değil"), 18f, Ui.SECONDARY)
        later.gravity = Gravity.CENTER
        later.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 12))
        later.setOnClickListener {
            Prefs(this).setStepState(step, "later")
            build()
        }
        box.addView(later)
        content.addView(box)
    }

    /** Engellenen numara. Geri arama düğmesi bilerek yok; tanıdıksa telefonun kendi rehberine eklenir ve artık çalar. */
    private fun blockedRow(number: String, time: Long): View {
        val box = Ui.column(this, 12)
        box.background = Ui.cardBackground(this, Ui.CARD, Ui.BORDER)
        val whenText = java.text.SimpleDateFormat(tr("d MMMM HH:mm"), L.locale).format(java.util.Date(time))
        box.addView(Ui.label(this, number, 21f, Ui.TEXT, bold = true))
        box.addView(Ui.label(this, whenText, 17f, Ui.SECONDARY).apply { setPadding(0, 0, 0, 0) })
        val add = Ui.label(this, tr("Tanıyorum, rehbere ekle"), 18f, Ui.GREEN_DARK)
        add.paintFlags = add.paintFlags or android.graphics.Paint.UNDERLINE_TEXT_FLAG
        add.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 8))
        add.setOnClickListener {
            val i = Intent(Intent.ACTION_INSERT, android.provider.ContactsContract.Contacts.CONTENT_URI)
                .putExtra(android.provider.ContactsContract.Intents.Insert.PHONE, number)
            try {
                startActivity(i)
            } catch (e: Exception) {
            }
        }
        box.addView(add)
        box.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = Ui.dp(this@MainActivity, 8) }
        return box
    }

    // ---------------- Üst kısım ----------------

    private fun buildHeader() {
        header.removeAllViews()
        val row = Ui.row(this)
        val titles = LinearLayout(this)
        titles.orientation = LinearLayout.VERTICAL
        titles.addView(Ui.label(this, BuildConfig.APP_NAME, 30f, Ui.TEXT, bold = true).apply { setPadding(0, 0, 0, 0) })
        val ok = Setup.isDefaultDialer(this) && PhoneUtils.hasContactsPermission(this)
        // İlk kurulumda kırmızı uyarı korkutmasın; kırmızı yalnızca açık koruma sonradan kapanırsa
        val fresh = !BuildConfig.LEGACY && !Prefs(this).setupDone
        titles.addView(
            Ui.label(
                this, if (ok) tr("✓ Koruma Açık") else if (fresh) tr("Kurulum bekliyor") else tr("⚠ Kurulum Tamamlanmadı"),
                19f, if (ok) Ui.GREEN else if (fresh) Ui.AMBER else Ui.RED, bold = true,
            ),
        )
        row.addView(titles, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val family = Ui.label(this, tr("⚙ Aile"), 17f, Ui.SECONDARY)
        family.background = Ui.cardBackground(this, Ui.BG, Ui.BORDER)
        val p = Ui.dp(this, 10)
        family.setPadding(p, Ui.dp(this, 6), p, Ui.dp(this, 6))
        family.setOnClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }
        row.addView(family)
        header.addView(row)
        val prefs = Prefs(this)
        if (!BuildConfig.LEGACY && !prefs.setupDone && prefs.consentAt > 0L) {
            header.addView(Ui.button(this, tr("Kuruluma devam et"), Ui.GREEN, 22f) {
                startActivity(Intent(this, SettingsActivity::class.java))
            })
        } else if (!ok && !fresh) {
            header.addView(Ui.button(this, tr("Kuruluma devam et"), Ui.GREEN, 22f) {
                // Koruma yeniden açılırken PIN gerekmez; kapatmak için gerekir
                if (!Setup.isDefaultDialer(this)) Setup.requestDefaultDialer(this, 31)
                else Setup.askOrOpen(this, android.Manifest.permission.READ_CONTACTS)
            })
        }

    }

    // ---------------- Orta kısım ----------------

    private fun buildContent() {
        content.removeAllViews()
        val prefs = Prefs(this)

        migrationNotice()
        notifyQuestion(prefs)

        // Yardım düğmesi ve "yanlışlıkla bastım" seçeneği
        if (prefs.helpButtonEnabled) {
            val since = System.currentTimeMillis() - prefs.helpSentAt
            if (since in 0 until 10 * 60_000L) {
                val box = Ui.label(this, tr("🆘 Yardım çağrısı gönderildi.\nYakınlarınıza haber verildi."), 20f, Ui.RED_DARK, bold = true)
                val p = Ui.dp(this, 14)
                box.setPadding(p, p, p, p)
                box.background = Ui.cardBackground(this, Ui.RED_TINT, Ui.RED, 2)
                content.addView(box)
                content.addView(Ui.button(this, tr("Yanlışlıkla bastım, sorun yok"), Ui.GRAY, 20f) { cancelHelp() })
            } else {
                content.addView(helpButton())
            }
        }

        if (CallManager.hasCalls()) {
            content.addView(Ui.button(this, tr("Görüşmeye Dön"), Ui.GREEN, 26f) {
                startActivity(Intent(this, InCallActivity::class.java))
            })
        }

        relaxCard(prefs)

        // Koruma sessiz çalışır; işe yaradığı burada görünsün
        val blocked = WeeklyReport.totalBlocked(this)
        if (blocked > 0) {
            content.addView(Ui.label(this, tr("🛡 Şimdiye kadar {0} arama engellendi", blocked), 19f, Ui.GREEN_DARK, bold = true))
        }

        // Yardım ve Arama Bekliyorum'un altında: küçük telefonda onları ekranın dışına itmesin
        iconReminder(prefs)

        content.addView(Ui.label(this, tr("Yakınlarım"), 20f, Ui.SECONDARY, bold = true).apply {
            setPadding(0, Ui.dp(this@MainActivity, 10), 0, Ui.dp(this@MainActivity, 4))
        })

        val people = people(prefs)
        if (people.isEmpty()) {
            val add = Ui.button(this, tr("Yakınlarınızı ekleyin"), Ui.GREEN, 19f) { startActivity(Intent(this, SettingsActivity::class.java)) }
            Ui.soften(add, Ui.GREEN_TINT, Ui.GREEN_DARK)
            content.addView(add)
            return
        }
        // İkişerli kartlar
        people.chunked(2).forEach { pair ->
            val row = Ui.row(this)
            pair.forEach { person -> row.addView(personCard(person)) }
            if (pair.size == 1) {
                val empty = View(this)
                row.addView(empty, LinearLayout.LayoutParams(0, 1, 1f))
            }
            content.addView(row)
        }
    }

    private fun relaxCard(prefs: Prefs) {
        // "Arama bekliyorum": hastane, kargo gibi tanınmayan bir aramayı beklerken filtreyi geçici aç
        if (prefs.filterUnknown) {
            if (!prefs.relaxActive && prefs.relaxUntil != 0L) prefs.relaxUntil = 0L
            if (prefs.relaxActive) {
                val left = (prefs.relaxUntil - System.currentTimeMillis()) / 60_000L + 1
                val box = Ui.label(
                    this, tr("⏳ Rehberde kayıtlı olmayan numaralar da arayabilir.\nKalan süre: {0} dakika", left), 21f, Ui.TEXT, bold = true,
                )
                val p = Ui.dp(this, 14)
                box.setPadding(p, p, p, p)
                box.background = Ui.cardBackground(this, Ui.YELLOW, Ui.YELLOW)
                content.addView(box)
                content.addView(Ui.button(this, tr("Beklemeyi Bitir"), Ui.RED, 22f) {
                    CallManager.stopRelax(this)
                    build()
                })
            } else {
                content.addView(
                    Ui.soften(Ui.button(this, tr("⏳  Arama Bekliyorum"), Ui.AMBER, 22f) { askRelax() }, Ui.AMBER_TINT, Ui.AMBER),
                )
            }
        }
    }

    /** Güvenli Hat -> WeAreNear geçiş kartı (eski uygulamada her zaman, yenisinde eskisi duruyorsa). */
    /** 0.10.8 öncesi kuranlarda haber verme kapalı kalmış olabilir: bir kez sorulur, "Şimdi değil" denirse bir daha çıkmaz. */
    private fun notifyQuestion(prefs: Prefs) {
        if (BuildConfig.LEGACY || !prefs.setupDone || prefs.notifyMethod != NotifyMethod.NONE) return
        if (!Setup.isDefaultDialer(this) || prefs.stepState("notify_ask").isNotEmpty()) return
        val box = Ui.column(this, 14)
        box.background = Ui.cardBackground(this, Ui.GREEN_TINT, Ui.GREEN_TINT)
        box.addView(Ui.label(this, tr("Bir arama engellenince ailenize haber verelim mi?"), 20f, Ui.TEXT, bold = true))
        box.addView(Ui.button(this, tr("Evet, haber verin"), Ui.GREEN, 22f) {
            startActivity(Intent(this, SettingsActivity::class.java).putExtra(SettingsActivity.EXTRA_ENABLE_NOTIFY, true))
        })
        val later = Ui.label(this, tr("Şimdi değil"), 18f, Ui.SECONDARY)
        later.gravity = Gravity.CENTER
        later.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 12))
        later.setOnClickListener {
            prefs.setStepState("notify_ask", "later")
            build()
        }
        box.addView(later)
        content.addView(box)
    }

    /** Simgeyi yerine koyma, kurulumu uzatmasın diye buradadır; yalnız adım adım kurulumdan geçenlerde bir kez çıkar. */
    private fun iconReminder(prefs: Prefs) {
        if (BuildConfig.LEGACY || !prefs.setupDone || !Setup.isDefaultDialer(this)) return
        if (prefs.stepState("icon").isNotEmpty() || prefs.stepState("why").isEmpty()) return
        val box = Ui.column(this, 14)
        box.background = Ui.cardBackground(this, Ui.GREEN_TINT, Ui.GREEN_TINT)
        box.addView(Ui.label(this, tr("Simgeyi yerine koyun"), 20f, Ui.TEXT, bold = true))
        box.addView(
            Ui.label(
                this,
                tr("El alışkanlığıyla hep aynı yere dokunulur. Ana ekranda eski Telefon simgesini kaldırın, yerine {0}'ı koyun.\n\nEski uygulama \"varsayılan yapılsın mı?\" derse \"Hayır\" deyin.", BuildConfig.APP_NAME),
                18f,
            ),
        )
        box.addView(Ui.button(this, tr("✓ Yaptım"), Ui.GREEN, 22f) {
            prefs.setStepState("icon", "done")
            build()
        })
        content.addView(box)
    }

    private fun migrationNotice() {
        val newInstalled = Migration.isInstalled(this, Migration.NEW_PACKAGE)
        val text: String
        val buttons = mutableListOf<View>()
        if (BuildConfig.LEGACY) {
            if (!newInstalled) {
                text = tr("🎉 Güvenli Hat'ın yeni adı: WeAreNear\n\nSize gönderilen WeAreNear dosyasını kurun. Kurana kadar bu uygulama sizi korumaya devam eder.")
            } else if (Setup.isDefaultDialer(this)) {
                text = tr("✅ WeAreNear kuruldu.\n\nŞimdi WeAreNear uygulamasını açıp kurulumu tamamlayın. Kurulum bitince bu eski uygulamayı kaldırabilirsiniz.")
                buttons += Ui.button(this, tr("WeAreNear'ı Aç"), Ui.GREEN, 22f) { Migration.launch(this, Migration.NEW_PACKAGE) }
            } else {
                text = tr("✅ Artık WeAreNear sizi koruyor.\n\nBu eski uygulamayı kaldırabilirsiniz.")
                buttons += Ui.button(this, tr("WeAreNear'ı Aç"), Ui.GREEN, 22f) { Migration.launch(this, Migration.NEW_PACKAGE) }
                buttons += Ui.button(this, tr("Eski Uygulamayı Kaldır"), Ui.GRAY, 20f) {
                    Migration.openAppDetails(this, Migration.OLD_PACKAGE)
                }
            }
        } else if (Migration.oldAppStillInstalled(this) && Setup.isDefaultDialer(this)) {
            text = tr("Eski Güvenli Hat uygulaması hâlâ telefonda. Artık gerek yok, kaldırabilirsiniz.")
            buttons += Ui.button(this, tr("Eski Uygulamayı Kaldır"), Ui.GRAY, 20f) {
                Migration.openAppDetails(this, Migration.OLD_PACKAGE)
            }
        } else {
            return
        }
        val box = Ui.label(this, text, 19f, Ui.GREEN_DARK, bold = true)
        val p = Ui.dp(this, 14)
        box.setPadding(p, p, p, p)
        box.background = Ui.cardBackground(this, Ui.GREEN_TINT, Ui.GREEN, 2)
        content.addView(box)
        buttons.forEach { content.addView(it) }
    }

    private data class Person(val name: String, val number: String, val safe: Boolean)

    /** Önce güvenli kişiler, sonra son 2 ayda en sık konuşulan rehber kişileri. */
    private fun people(prefs: Prefs): List<Person> {
        val out = mutableListOf<Person>()
        val seen = HashSet<String>()
        prefs.safeContacts.forEach {
            if (seen.add(PhoneUtils.key(it.number))) out.add(Person(it.name, it.number, true))
        }
        if (Demo.on) {
            if (prefs.setupDone) Demo.people.forEach { if (seen.add(PhoneUtils.key(it.number))) out.add(Person(it.name, it.number, false)) }
            return out
        }
        if (out.size >= MAX_PEOPLE || !PhoneUtils.has(this, Manifest.permission.READ_CALL_LOG)) return out

        val counts = LinkedHashMap<String, Int>()
        val numbers = HashMap<String, String>()
        try {
            val since = System.currentTimeMillis() - FREQUENT_DAYS * 24L * 60 * 60_000L
            contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.TYPE),
                CallLog.Calls.DATE + " > ?", arrayOf(since.toString()), null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val number = c.getString(0) ?: continue
                    val type = c.getInt(1)
                    if (type != CallLog.Calls.INCOMING_TYPE && type != CallLog.Calls.OUTGOING_TYPE) continue
                    val k = PhoneUtils.key(number)
                    if (k.length < 7 || k in seen) continue
                    counts[k] = (counts[k] ?: 0) + 1
                    numbers.putIfAbsent(k, number)
                }
            }
        } catch (e: Exception) {
        }
        for ((k, _) in counts.entries.sortedByDescending { it.value }) {
            if (out.size >= MAX_PEOPLE) break
            val number = numbers[k] ?: continue
            val name = PhoneUtils.contactName(this, number) ?: continue // sadece rehberdeki isimli kişiler
            seen.add(k)
            out.add(Person(name, number, false))
        }
        return out
    }

    private fun personCard(person: Person): View {
        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL
        card.gravity = Gravity.CENTER_HORIZONTAL
        card.background = if (person.safe) {
            Ui.cardBackground(this, Ui.CARD, Ui.GREEN, 2)
        } else {
            Ui.cardBackground(this, Ui.CARD, Ui.BORDER, 1)
        }
        val p = Ui.dp(this, 10)
        card.setPadding(p, Ui.dp(this, 14), p, Ui.dp(this, 12))

        val avatar = Ui.avatar(
            this, person.name, PhoneUtils.photoUri(this, person.number), 64,
            if (person.safe) Ui.GREEN_TINT else Ui.BLUE_TINT,
            if (person.safe) Ui.GREEN_DARK else Ui.BLUE_DARK,
        )
        card.addView(avatar)
        val name = Ui.label(this, person.name, 21f, Ui.TEXT, bold = true)
        name.gravity = Gravity.CENTER
        name.maxLines = 2
        card.addView(name)
        if (person.safe) {
            val tag = Ui.label(this, tr("🛡 Güvenli"), 16f, Ui.GREEN)
            tag.setPadding(0, 0, 0, 0)
            Ui.fitOneLine(tag)
            card.addView(tag)
        }
        card.isClickable = true
        card.setOnClickListener {
            Ui.ask(this, tr("Arama"), tr("{0} aransın mı?", person.name), yes = tr("Ara")) {
                PhoneUtils.placeCall(this, person.number)
            }
        }
        val m = Ui.dp(this, 5)
        card.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            setMargins(m, m, m, m)
        }
        return card
    }

    // ---------------- İlk açılış: bilgilendirme ve onay ----------------

    private var consentShowing = false

    /** Bu açılışta "Benim, yakınıma kuracağım" seçildi: paylaşımdan dönünce soru tekrar sorulmasın. */
    private var relativeChosen = false

    /** İlk açılış: dil seçimi. Başlık ve dil adları çevrilmez; herkes kendi dilini bayrağından ve adından bulur. */
    private fun askLanguage() {
        if (consentShowing) return
        consentShowing = true
        val box = Ui.column(this, 20)
        box.addView(Ui.label(this, "🌐 Choose your language", 23f, bold = true))
        val dialog = android.app.AlertDialog.Builder(this).setView(Ui.scroll(this, box)).setCancelable(false).create()
        // Telefonun dili listedeyse en üstte dursun
        val phone = java.util.Locale.getDefault().language
        val m = Ui.dp(this, 4)
        for (pair in L.LANGS.sortedByDescending { it.code == phone }.chunked(2)) {
            val row = Ui.row(this)
            for (l in pair) {
                val color = if (l.code == L.code) Ui.GREEN else Ui.GRAY
                val b = Ui.button(this, "${l.flag}  ${l.name}", color, 17f) {
                    dialog.dismiss()
                    consentShowing = false
                    L.choose(this, l.code)
                    recreate()
                }
                b.minHeight = Ui.dp(this, 60)
                b.setPadding(m, m, m, m)
                row.addView(b, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(m, m, m, m) })
            }
            box.addView(row)
        }
        dialog.show()
        Ui.lightDialog(dialog)
    }

    /**
     * Reklamı gören evlat uygulamayı çoğu zaman kendi telefonuna yükler. İlk açılışta sorulur:
     * korunacak kişinin telefonuysa normal kurulum; değilse annesine link gönderme ya da
     * ziyaret günü için takvim hatırlatması önerilir (kendi telefonu varsayılan yapılmaz).
     */
    private fun askWhosePhone() {
        if (consentShowing) return
        consentShowing = true
        val box = Ui.column(this, 20)
        box.addView(Ui.label(this, tr("Hangi telefonu koruyalım?"), 25f, bold = true))
        box.addView(Ui.label(this, tr("{0}, korunacak telefona kurulur.", BuildConfig.APP_NAME), 19f))
        val dialog = android.app.AlertDialog.Builder(this).setView(Ui.scroll(this, box)).setCancelable(false).create()
        box.addView(Ui.button(this, tr("Bu telefonu"), Ui.GREEN, 21f) {
            dialog.dismiss()
            consentShowing = false
            Prefs(this).ownerConfirmed = true
            showConsent()
        })
        box.addView(Ui.button(this, tr("Yakınımın telefonunu"), Ui.GRAY, 19f) {
            dialog.dismiss()
            consentShowing = false
            relativeChosen = true
            showInstallForRelative()
        })
        dialog.show()
        Ui.lightDialog(dialog)
    }

    private fun showInstallForRelative() {
        consentShowing = true
        android.app.AlertDialog.Builder(this)
            .setTitle(tr("Yakınınızın telefonuna kurun"))
            .setMessage(
                tr("Kurulum yaklaşık 5 dakika sürer ve yakınınızın telefonunda yapılır.\n\n• Linki ona gönderin, ziyaretinizde birlikte kurun.\n• Ya da ziyaret gününüz için takvime hatırlatma ekleyin.\n\nKurulum rehberleri: wearenear.app"),
            )
            .setCancelable(true)
            .setOnCancelListener {
                consentShowing = false
                if (Demo.on) askWhosePhone()
            }
            .setPositiveButton(tr("Linki gönder")) { _, _ ->
                consentShowing = false
                // Gösterim sürümünde tıkanıp kalmasın: arkada ilk soru yine dursun
                if (Demo.on) askWhosePhone()
                shareToRelative()
            }
            .setNegativeButton(tr("Takvime hatırlatma")) { _, _ ->
                consentShowing = false
                if (Demo.on) askWhosePhone()
                addVisitReminder()
            }
            .setNeutralButton(tr("Yine de bu telefonda kur")) { _, _ ->
                consentShowing = false
                Prefs(this).ownerConfirmed = true
                showConsent()
            }
            .showLight()
    }

    private fun shareToRelative() {
        val url = "https://play.google.com/store/apps/details?id=app.wearenear" +
            "&referrer=utm_source%3Duygulama%26utm_medium%3Dyakinina_gonder"
        val text = tr("WeAreNear'ı telefonuna kuralım: rehberde kayıtlı olmayan numaralar seni arayamayacak, şüpheli bir durumda bana haber gelecek. Ücretsiz ve reklamsız. Bu linke dokunup Yükle'ye basman yeterli, ayarlarını birlikte yaparız: {0}", url)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        try {
            startActivity(Intent.createChooser(send, tr("Gönder")))
        } catch (e: Exception) {
            Ui.info(this, tr("Gönderilemedi"), tr("Paylaşılacak uygulama bulunamadı."))
        }
    }

    /** Önümüzdeki Cumartesi 11:00 için takvim etkinliği taslağı açar (izin gerekmez). */
    private fun addVisitReminder() {
        val cal = java.util.Calendar.getInstance()
        var add = (java.util.Calendar.SATURDAY - cal.get(java.util.Calendar.DAY_OF_WEEK) + 7) % 7
        if (add == 0) add = 7
        cal.add(java.util.Calendar.DAY_OF_YEAR, add)
        cal.set(java.util.Calendar.HOUR_OF_DAY, 11)
        cal.set(java.util.Calendar.MINUTE, 0)
        cal.set(java.util.Calendar.SECOND, 0)
        val start = cal.timeInMillis
        val intent = Intent(Intent.ACTION_INSERT)
            .setData(android.provider.CalendarContract.Events.CONTENT_URI)
            .putExtra(android.provider.CalendarContract.Events.TITLE, tr("Yakınımın telefonuna WeAreNear'ı kur"))
            .putExtra(
                android.provider.CalendarContract.Events.DESCRIPTION,
                tr("Yaklaşık 5 dakika. Google Play'de WeAreNear. Kurulum rehberleri: https://wearenear.app"),
            )
            .putExtra(android.provider.CalendarContract.EXTRA_EVENT_BEGIN_TIME, start)
            .putExtra(android.provider.CalendarContract.EXTRA_EVENT_END_TIME, start + 30 * 60_000L)
        try {
            startActivity(intent)
        } catch (e: Exception) {
            Ui.info(this, tr("Takvim açılamadı"), tr("Telefonunuzda takvim uygulaması bulunamadı."))
        }
    }

    /**
     * Korunan kişinin telefonunda kısa karşılama: 5 saniyede okunsun, korkutmasın (kullanıcı kararı, 27 Ara).
     * Google Play'in "belirgin açıklama" şartı (kime ne gittiği) burada değil, haber gidecek kişinin
     * seçildiği "contact" adımındadır (SettingsActivity.setupSteps); oradan silinmemeli.
     */
    private fun showConsent() {
        if (consentShowing) return
        consentShowing = true
        val lines = listOf(
            "✓" to tr("Kayıtlı olmayan numaralar arayamaz"),
            "📦" to tr("Kargo beklerken tek düğmeyle açarsınız"),
            "❤️" to tr("Bir sorun olursa yakınınızın haberi olur"),
            "✓" to tr("İstediğiniz an kapatabilirsiniz"),
        ).filter { it.first != "❤️" || !Light.mode(this) }
        val box = Ui.column(this, 16)
        box.addView(Ui.label(this, tr("Sizi yalnızca rehberinizdekiler arayabilir"), 22f, Ui.GREEN_DARK, bold = true))
        val body = Ui.column(this, 0)
        for ((icon, text) in lines) {
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.setPadding(0, Ui.dp(this, 5), 0, Ui.dp(this, 5))
            // ✓ düz yazı: renkli simge hali Android 8-9'da gri çıkıyor
            val mark = Ui.label(this, icon, 23f, Ui.GREEN, bold = true)
            mark.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            row.addView(mark, LinearLayout.LayoutParams(Ui.dp(this, 44), LinearLayout.LayoutParams.WRAP_CONTENT))
            row.addView(Ui.label(this, text, 19f), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            body.addView(row)
        }
        // Yazı büyütülmüş telefonda satırlar kayar; düğmeler hep ekranda kalır
        box.addView(
            Ui.scroll(this, body),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
        )
        val dialog = android.app.AlertDialog.Builder(this).setView(box).setCancelable(false).create()
        if (Light.mode(this)) {
            box.addView(Ui.label(this, tr("Çıkan pencerede {0}'ı seçin, \"Varsayılan olarak ayarla\"ya dokunun.", getString(R.string.app_name)), 18f, Ui.SECONDARY))
        }
        box.addView(Ui.button(this, tr("Başlayalım"), Ui.GREEN, 22f) {
            dialog.dismiss()
            consentShowing = false
            Prefs(this).consentAt = System.currentTimeMillis()
            build()
            // Kurulum yarım kalmasın: kabul edilince doğrudan adım adım kuruluma geç
            if (Light.mode(this)) {
                askLight()
            } else if (!BuildConfig.LEGACY && !Prefs(this).setupDone) {
                startActivity(Intent(this, SettingsActivity::class.java))
            }
        })
        val no = Ui.label(this, tr("Şimdi değil"), 17f, Ui.SECONDARY)
        no.gravity = Gravity.CENTER
        no.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 12))
        no.setOnClickListener {
            dialog.dismiss()
            consentShowing = false
            if (Demo.on) showConsent()
            Ui.info(
                this, tr("Dilediğiniz zaman başlayabilirsiniz"),
                tr("Uygulamayı yeniden açtığınızda buradan devam edersiniz."),
            )
        }
        box.addView(no)
        dialog.show()
        Ui.lightDialog(dialog)
    }

    // ---------------- Yardım (SOS) ----------------

    /**
     * Sevimli ama dikkat çekici kırmızı kart: beyaz dairede kalp, büyük "Yardım" yazısı.
     * Yanlışlıkla basılmasın diye 3 saniye basılı tutulur; bu sırada kart soldan sağa dolar.
     */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun helpButton(): View {
        val frame = FrameLayout(this)
        // En az 96 dp; yazı uzunsa ya da telefonun yazı boyu büyükse kart yazıya göre uzar, satır kesilmez
        val minH = Ui.dp(this, 96)
        frame.minimumHeight = minH
        frame.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            setMargins(0, Ui.dp(this@MainActivity, 6), 0, Ui.dp(this@MainActivity, 6))
        }
        frame.background = GradientDrawable().apply {
            setColor(Ui.RED)
            cornerRadius = Ui.dp(this@MainActivity, 20).toFloat()
        }
        frame.clipToOutline = true

        // Basılı tutarken dolan koyu katman
        val fill = View(this)
        fill.setBackgroundColor(Ui.RED_DARK)
        frame.addView(fill, FrameLayout.LayoutParams(0, 0))

        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        val p = Ui.dp(this, 16)
        row.setPadding(p, Ui.dp(this, 10), p, Ui.dp(this, 10))

        val circle = FrameLayout(this)
        circle.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.WHITE)
        }
        val heart = ImageView(this)
        heart.setImageResource(R.drawable.ic_heart)
        heart.setColorFilter(Ui.RED)
        val hs = Ui.dp(this, 34)
        circle.addView(heart, FrameLayout.LayoutParams(hs, hs, Gravity.CENTER))
        val cs = Ui.dp(this, 62)
        row.addView(circle, LinearLayout.LayoutParams(cs, cs).apply { marginEnd = Ui.dp(this@MainActivity, 16) })

        val texts = LinearLayout(this)
        texts.orientation = LinearLayout.VERTICAL
        val title = Ui.label(this, tr("Yardım"), 30f, Color.WHITE, bold = true)
        title.setPadding(0, 0, 0, 0)
        val hint = Ui.label(this, tr("3 saniye basılı tutun"), 17f, Color.WHITE)
        hint.setPadding(0, 0, 0, 0)
        texts.addView(title)
        texts.addView(hint)
        // Yazı alanı sabit kalsın: basılı tutarken yazı değişince satır oynamasın (sağdan sola dillerde de)
        row.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        frame.addView(row, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL))

        // Süre saatle ölçülür, animasyonla değil: telefonda "animasyonları kaldır" açıksa animasyon anında biter
        // ve tek dokunuş yardım çağırırdı (28 Ara 2026, sanal telefonda görüldü).
        val holdMs = 3000L
        var startedAt = 0L
        val tick = object : Runnable {
            override fun run() {
                if (startedAt == 0L) return
                val passed = android.os.SystemClock.elapsedRealtime() - startedAt
                fill.layoutParams = fill.layoutParams.apply {
                    width = (frame.width * minOf(passed, holdMs) / holdMs).toInt()
                    height = frame.height
                }
                if (passed >= holdMs) {
                    startedAt = 0L
                    hint.text = tr("Gönderiliyor")
                    triggerHelp()
                    return
                }
                val left = 3 - (passed / 1000).toInt()
                val text = tr("Bırakmayın... {0}", left)
                if (hint.text.toString() != text) hint.text = text
                frame.postDelayed(this, 33)
            }
        }
        val reset = {
            if (startedAt != 0L) {
                startedAt = 0L
                frame.removeCallbacks(tick)
                fill.layoutParams = fill.layoutParams.apply { width = 0; height = 0 }
                frame.minimumHeight = minH
                hint.text = tr("3 saniye basılı tutun")
            }
        }
        frame.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    // Basılıyken yazı kısalınca kart küçülmesin
                    frame.minimumHeight = maxOf(minH, frame.height)
                    startedAt = android.os.SystemClock.elapsedRealtime()
                    frame.removeCallbacks(tick)
                    frame.post(tick)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> reset()
            }
            true
        }
        // Ekran değişirse yarım kalan basış yardım çağırmasın
        frame.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) {
                startedAt = 0L
            }
        })
        frame.contentDescription = tr("Yardım düğmesi. Yardım çağırmak için 3 saniye basılı tutun.")
        return frame
    }

    private fun triggerHelp() {
        val prefs = Prefs(this)
        prefs.helpSentAt = System.currentTimeMillis()
        try {
            @Suppress("DEPRECATION")
            val vib = getSystemService(android.os.Vibrator::class.java)
            if (Build.VERSION.SDK_INT >= 26) {
                vib?.vibrate(android.os.VibrationEffect.createOneShot(400, android.os.VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vib?.vibrate(400)
            }
        } catch (e: Exception) {
        }
        WeeklyReport.count(this, WeeklyReport.HELP)
        val first = prefs.safeContacts.firstOrNull()
        // Konum yalnızca konum özelliği olan sürümde ve izin varsa gönderilir; Play sürümünde
        // konum izni yok, "konum gelecek" deyip ardından "konum alınamadı" yazmak aileyi yanıltır.
        val withLocation = BuildConfig.CARE_FEATURES && CareMonitor.hasLocationPermission(this)
        val battery = CareMonitor.batteryText(this)
        Notifier.send(
            this,
            tr("🆘 YARDIM İSTEDİ! Telefonundaki Yardım düğmesine bastı.") +
                (if (first != null) tr(" {0} aranıyor.", first.name) else "") +
                (if (withLocation) tr(" Konum birkaç saniye içinde gelecek.") else if (battery.isNotEmpty()) " $battery" else ""),
            userInitiated = true,
        )
        if (withLocation) {
            val app = applicationContext
            CareMonitor.getLocation(app) { loc ->
                Notifier.send(
                    app, tr("🆘 Yardım isteyenin konumu: ") + CareMonitor.locationText(loc) + " " + CareMonitor.batteryText(app),
                    userInitiated = true,
                )
            }
        }
        CallManager.startHelp(this)
        build()
    }

    private fun cancelHelp() {
        val prefs = Prefs(this)
        prefs.helpSentAt = 0L
        CallManager.cancelHelp()
        Notifier.send(this, tr("✓ Yardım düğmesine yanlışlıkla basılmış, sorun yok."), userInitiated = true)
        build()
    }

    // ---------------- Alt menü (her zaman görünür) ----------------

    private fun buildBottomBar() {
        bottomBar.removeAllViews()
        val missed = Prefs(this).missedCount
        // Her düğmenin kendi yumuşak rengi var: yaşlılar rengiyle de hatırlasın
        bottomBar.addView(
            navTile(R.drawable.ic_nav_contacts, tr("Rehber"), Ui.BLUE_TINT, Ui.BLUE, 0) {
                startActivity(Intent(this, ContactsActivity::class.java))
            },
        )
        bottomBar.addView(
            navTile(R.drawable.ic_nav_history, tr("Aramalar"), Ui.PURPLE_TINT, Ui.PURPLE, missed) {
                startActivity(Intent(this, RecentsActivity::class.java))
            },
        )
        bottomBar.addView(
            navTile(R.drawable.ic_nav_dialpad, tr("Tuşlar"), Ui.AMBER_TINT, Ui.AMBER, 0) {
                startActivity(Intent(this, DialpadActivity::class.java))
            },
        )
    }

    /** Alt menü kartı: renkli daire içinde ikon, altında kısa ad, gerekirse köşede sayı rozeti. */
    private fun navTile(icon: Int, label: String, tint: Int, color: Int, badge: Int, onClick: () -> Unit): View {
        val frame = FrameLayout(this)
        val m = Ui.dp(this, 4)
        frame.layoutParams = LinearLayout.LayoutParams(0, Ui.dp(this, 104), 1f).apply { setMargins(m, m, m, m) }
        frame.background = if (badge > 0) {
            Ui.cardBackground(this, Ui.CARD, Ui.ORANGE, 2)
        } else {
            Ui.cardBackground(this, Ui.CARD, Ui.BORDER, 1)
        }
        frame.isClickable = true
        frame.setOnClickListener { onClick() }

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.gravity = Gravity.CENTER

        val circle = FrameLayout(this)
        circle.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(tint)
        }
        val circleSize = Ui.dp(this, 54)
        val iv = ImageView(this)
        iv.setImageResource(icon)
        iv.setColorFilter(color)
        val iconSize = Ui.dp(this, 32)
        circle.addView(iv, FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER))
        col.addView(circle, LinearLayout.LayoutParams(circleSize, circleSize))

        val text = Ui.label(this, label, 18f, Ui.TEXT, bold = true)
        text.setPadding(0, Ui.dp(this, 4), 0, 0)
        text.gravity = Gravity.CENTER
        Ui.fitOneLine(text)
        col.addView(
            text,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { setMargins(Ui.dp(this@MainActivity, 3), 0, Ui.dp(this@MainActivity, 3), 0) },
        )
        frame.addView(
            col,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER,
            ),
        )

        if (badge > 0) {
            val b = Ui.label(this, if (badge > 9) "9+" else badge.toString(), 15f, Color.WHITE, bold = true)
            b.gravity = Gravity.CENTER
            b.setPadding(0, 0, 0, 0)
            b.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Ui.ORANGE)
            }
            val bs = Ui.dp(this, 28)
            frame.addView(
                b,
                FrameLayout.LayoutParams(bs, bs, Gravity.TOP or Gravity.END).apply {
                    setMargins(0, Ui.dp(this@MainActivity, 6), Ui.dp(this@MainActivity, 6), 0)
                },
            )
        }
        return frame
    }

    private fun askRelax() {
        val options = listOf(15, 30, 45, 60).map { m ->
            Triple<String, Int, () -> Unit>(tr("{0} Dakika", m), Ui.BLUE) {
                CallManager.startRelax(this, m)
                build()
            }
        }
        Ui.actions(
            this,
            tr("Hastane ya da kargo gibi bir arama mı bekliyorsunuz?"),
            options,
            note = if (Light.mode(this)) tr("Seçtiğiniz süre boyunca rehberde kayıtlı olmayanlar da arayabilir.")
            else tr("Seçtiğiniz süre boyunca rehberde kayıtlı olmayanlar da arayabilir. Ailenize haber verilir."),
            twoColumns = true,
        )
    }
}
