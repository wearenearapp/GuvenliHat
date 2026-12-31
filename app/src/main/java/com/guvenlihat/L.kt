package com.guvenlihat

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.view.View
import org.json.JSONObject
import java.util.Locale

/**
 * Uygulama dili. Kodda metinler Türkçe durur ve tr("...") ile sarılır; karşılıkları
 * assets/lang/<kod>.json içindedir (anahtar = Türkçe metin). Karşılığı olmayan metin önce
 * İngilizceye, o da yoksa Türkçeye düşer. Aynı Türkçe sözcük iki anlama geliyorsa anahtarın
 * sonuna "§not" eklenir; not ekranda görünmez.
 */
object L {
    class Lang(val code: String, val flag: String, val name: String, val country: String)

    /** Seçim ekranındaki sıra. Dil adları kendi dilinde yazılır, çevrilmez. */
    val LANGS = listOf(
        Lang("en", "🇬🇧", "English", "GB"),
        Lang("de", "🇩🇪", "Deutsch", "DE"),
        Lang("fr", "🇫🇷", "Français", "FR"),
        Lang("es", "🇪🇸", "Español", "ES"),
        Lang("it", "🇮🇹", "Italiano", "IT"),
        Lang("pt", "🇵🇹", "Português", "PT"),
        Lang("ar", "🇸🇦", "العربية", "SA"),
        Lang("ur", "🇵🇰", "اردو", "PK"),
        Lang("hi", "🇮🇳", "हिन्दी", "IN"),
        Lang("bn", "🇧🇩", "বাংলা", "BD"),
        Lang("ja", "🇯🇵", "日本語", "JP"),
        Lang("ko", "🇰🇷", "한국어", "KR"),
        Lang("tr", "🇹🇷", "Türkçe", "TR"),
    )

    @Volatile
    var code: String = "tr"
        private set

    @Volatile
    private var table: Map<String, String> = emptyMap()

    @Volatile
    private var fallback: Map<String, String> = emptyMap()

    private val PLACEHOLDER = Regex("\\{(\\d)\\}")
    private val NUMBER_LIKE = Regex("[+\\d][\\d ()./-]{4,}")

    /** Yayındaki diller. Öbürleri çevirileri bilen biri okuyunca eklenir (yalnız gösterim sürümünde görünürler). */
    private val RELEASED = setOf("tr", "en", "ar", "de", "fr", "es", "it", "pt")

    /** Kayıtlı değer: uygulama telefonun dilini izler. */
    private const val AUTO = "auto"

    val current: Lang get() = LANGS.firstOrNull { it.code == code } ?: LANGS.last()
    val rtl: Boolean get() = code == "ar" || code == "ur"

    /** Tarih ve saatler: Arapça, Urduca, Hintçe ve Bengalcede de 0-9 rakamları kullanılsın. */
    val locale: Locale
        get() = if (rtl || code == "hi" || code == "bn") Locale.forLanguageTag("$code-${current.country}-u-nu-latn") else Locale(code, current.country)

    fun init(app: Application) {
        load(app, startLanguage(app))
        app.registerComponentCallbacks(object : android.content.ComponentCallbacks {
            // Telefonun dili uygulama açıkken değişirse koruma mesajları da yeni dilde gitsin
            override fun onConfigurationChanged(c: android.content.res.Configuration) {
                if (Demo.on || Prefs(app).language != AUTO) return
                val next = forPhone(app, c.locales[0])
                if (next == code) return
                load(app, next)
                CallNotification.createChannels(app)
                if (Prefs(app).announceCaller) CallerAnnouncer.reload(app)
            }

            @Deprecated("Deprecated in Java")
            override fun onLowMemory() {}
        })
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(a: Activity, state: Bundle?) = apply(a)
            override fun onActivityStarted(a: Activity) {}
            override fun onActivityResumed(a: Activity) {}
            override fun onActivityPaused(a: Activity) {}
            override fun onActivityStopped(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, s: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
    }

    /**
     * Yeni kurulan uygulama telefonun dilini izler. Uygulamayı önceden Türkçe kurmuş olan
     * güncellemeden sonra da Türkçe kalır.
     */
    private fun startLanguage(ctx: Context): String {
        if (BuildConfig.LEGACY) return "tr"
        val prefs = Prefs(ctx)
        if (Demo.on) return prefs.language.ifEmpty { "en" }
        if (prefs.language.isEmpty()) prefs.language = if (prefs.consentAt > 0L) "tr" else AUTO
        return if (prefs.language == AUTO) forPhone(ctx, Locale.getDefault()) else prefs.language
    }

    /** Yayındaki dillerden biri telefonda seçiliyse o dil; başka dillerde Türkiye hattı varsa (ya da hat yoksa) Türkçe, yoksa İngilizce. */
    private fun forPhone(ctx: Context, locale: Locale): String {
        val phone = locale.language
        if (phone in RELEASED) return phone
        val sim = PhoneUtils.simCountry(ctx)
        return if (sim.isEmpty() || sim == "tr") "tr" else "en"
    }

    fun choose(ctx: Context, newCode: String) {
        Prefs(ctx).language = newCode
        load(ctx, newCode)
        if (Demo.on) return
        CallNotification.createChannels(ctx)
        if (Prefs(ctx).announceCaller) CallerAnnouncer.reload(ctx)
    }

    private fun load(ctx: Context, newCode: String) {
        table = read(ctx, newCode)
        fallback = if (newCode == "tr" || newCode == "en") emptyMap() else read(ctx, "en")
        code = newCode
    }

    private fun read(ctx: Context, c: String): Map<String, String> {
        if (c == "tr") return emptyMap()
        return try {
            val json = JSONObject(ctx.assets.open("lang/$c.json").bufferedReader().use { it.readText() })
            val out = HashMap<String, String>(json.length() * 2)
            for (k in json.keys()) out[k] = json.getString(k)
            out
        } catch (e: Exception) {
            emptyMap()
        }
    }

    /** Yazı yönü ve sistem parçaları (takvim, pencere düzeni) seçilen dile uysun. */
    @Suppress("DEPRECATION")
    private fun apply(a: Activity) {
        try {
            val conf = android.content.res.Configuration(a.resources.configuration)
            conf.setLocale(locale)
            conf.setLayoutDirection(locale)
            a.resources.updateConfiguration(conf, a.resources.displayMetrics)
            a.window.decorView.layoutDirection = if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        } catch (e: Exception) {
        }
    }

    private val NUMBER_IN_TEXT = Regex("\\+?\\d[\\d ()/-]{5,}\\d")

    /** Sağdan sola yazıda boşluklu telefon numarasının öbekleri ters dizilmesin. */
    fun isolateNumbers(s: String): String =
        if (rtl && '\u2066' !in s) NUMBER_IN_TEXT.replace(s) { "\u2066${it.value}\u2069" } else s

    fun text(key: String, args: Array<out Any?>): String {
        val raw = table[key] ?: fallback[key] ?: key.substringBefore('§')
        if (args.isEmpty()) return raw
        return PLACEHOLDER.replace(raw) { m ->
            val v = args.getOrNull(m.groupValues[1].toInt())?.toString() ?: ""
            // Sağdan sola yazıda telefon numarasının basamakları yer değiştirmesin
            if (rtl && NUMBER_LIKE.matches(v)) "\u2066$v\u2069" else v
        }
    }
}

/** Türkçe metnin seçili dildeki karşılığı. {0}, {1}... yerine sırayla args gelir. */
fun tr(key: String, vararg args: Any?): String = L.text(key, args)
