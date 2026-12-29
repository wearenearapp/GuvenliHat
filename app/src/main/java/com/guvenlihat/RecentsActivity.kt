package com.guvenlihat

import android.Manifest
import android.app.Activity
import android.os.Bundle
import android.net.Uri
import android.provider.CallLog
import android.widget.LinearLayout
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date

/**
 * Son aramalar. Kırmızı sadece rehberde olmayan (şüpheli) numaralar için kullanılır.
 * Sistemin engellediği aramalar burada gösterilmez:
 * yaşlı kişi dolandırıcıyı merak edip geri aramasın (aile bunları bildirimle görür).
 */
class RecentsActivity : BaseActivity() {

    private lateinit var list: LinearLayout

    /** Her yüklemeye bir numara: eski (yavaş) yükleme yenisinin üstüne yazmasın. */
    private var loadGen = 0

    private class Row(
        val number: String, val title: String, val type: Int, val time: Long,
        val known: Boolean, val photo: Uri?,
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = Ui.column(this, 16)
        root.setBackgroundColor(Ui.BG)
        root.addView(Ui.label(this, tr("Son Aramalar"), 30f, Ui.TEXT, bold = true))

        list = Ui.column(this, 0)
        val scroll = Ui.scroll(this, list)
        scroll.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        root.addView(scroll)
        root.addView(Ui.button(this, tr("Geri"), Ui.GRAY, 20f) { finish() })
        setContentView(root)
        Ui.edgeToEdge(this, root)
    }

    override fun onResume() {
        super.onResume()
        // Liste görüldü: cevapsız sayısını ve simgedeki rozeti sıfırla
        MissedCalls.clear(this)
        if (!PhoneUtils.has(this, Manifest.permission.READ_CALL_LOG)) {
            list.removeAllViews()
            list.addView(Ui.label(this, tr("Aramalarınızı burada görmek için izin verin."), 22f, Ui.SECONDARY))
            list.addView(Ui.button(this, tr("İzin ver"), Ui.GREEN) { Setup.askOrOpen(this, Manifest.permission.READ_CALL_LOG) })
            return
        }
        // Arama kaydı ve rehber sorguları yavaş telefonlarda birkaç saniye sürebiliyor.
        // Ekran hemen açılsın diye liste arka planda hazırlanır.
        // İlk açılışta "Yükleniyor…" görünür; geri dönüşlerde eski liste yenisi gelene kadar kalır.
        if (list.childCount == 0) list.addView(Ui.label(this, tr("Yükleniyor…"), 22f, Ui.SECONDARY))
        val gen = ++loadGen
        val app = applicationContext
        Thread {
            val rows = load(app)
            runOnUiThread {
                if (gen != loadGen || isFinishing || isDestroyed) return@runOnUiThread
                show(rows)
            }
        }.start()
    }

    private fun whenText(time: Long): String {
        val now = Calendar.getInstance()
        val then = Calendar.getInstance().apply { timeInMillis = time }
        val sameYear = now.get(Calendar.YEAR) == then.get(Calendar.YEAR)
        val dayDiff = now.get(Calendar.DAY_OF_YEAR) - then.get(Calendar.DAY_OF_YEAR)
        val loc = L.locale
        val hour = SimpleDateFormat("HH:mm", loc).format(Date(time))
        return when {
            sameYear && dayDiff == 0 -> tr("Bugün {0}", hour)
            sameYear && dayDiff == 1 -> tr("Dün {0}", hour)
            else -> SimpleDateFormat(tr("d MMMM HH:mm"), loc).format(Date(time))
        }
    }

    /** Arka planda: arama kaydını okur, her numara için rehberi bir kez sorar. */
    private fun load(ctx: android.content.Context): List<Row> {
        val rows = ArrayList<Row>()
        if (Demo.on) {
            val now = System.currentTimeMillis()
            for (c in Demo.calls) {
                val name = Demo.nameOf(c.number)
                rows.add(Row(c.number, name ?: c.number.ifBlank { tr("Gizli Numara") }, c.type, now - c.minutesAgo * 60_000L, name != null, null))
            }
            return rows
        }
        val prefs = Prefs(ctx)
        val blocked = prefs.blockedCalls()
        val cache = HashMap<String, Triple<String?, Boolean, Uri?>>()
        try {
            ctx.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME, CallLog.Calls.TYPE, CallLog.Calls.DATE),
                null, null, CallLog.Calls.DATE + " DESC",
            )?.use { c ->
                while (c.moveToNext() && rows.size < 60) {
                    val number = c.getString(0) ?: ""
                    val type = c.getInt(2)
                    if (type == CallLog.Calls.BLOCKED_TYPE) continue
                    // Samsung engellenen aramayı "cevapsız" yazıyor: kendi kaydımızla eşleşen gösterilmez
                    if (type != CallLog.Calls.INCOMING_TYPE && type != CallLog.Calls.OUTGOING_TYPE &&
                        PhoneUtils.key(number).let { k -> blocked.any { it.first == k && Math.abs(it.second - c.getLong(3)) < 60_000L } }
                    ) continue
                    // İsimsiz kayıtlarda isim alanı numaranın kendisi olabilir: harf yoksa isim sayma
                    val cached = c.getString(1)?.takeIf { n -> n.any { it.isLetter() } }
                    val info = cache.getOrPut(PhoneUtils.key(number).ifEmpty { number }) {
                        val name = PhoneUtils.contactName(ctx, number) ?: PhoneUtils.safeName(prefs, number)
                        val known = name != null || PhoneUtils.isKnown(ctx, number) == true
                        Triple(name, known, if (known) PhoneUtils.photoUri(ctx, number) else null)
                    }
                    val name = cached ?: info.first
                    val known = cached != null || info.second
                    if (type == CallLog.Calls.REJECTED_TYPE && !known) continue
                    rows.add(Row(number, name ?: number.ifBlank { tr("Gizli Numara") }, type, c.getLong(3), known, info.third))
                }
            }
        } catch (e: Exception) {
        }
        return rows
    }

    private fun show(rows: List<Row>) {
        list.removeAllViews()
        for (r in rows) {
            val typeText = when (r.type) {
                CallLog.Calls.INCOMING_TYPE -> tr("↙ Gelen")
                CallLog.Calls.OUTGOING_TYPE -> tr("↗ Giden")
                CallLog.Calls.MISSED_TYPE -> tr("✕ Cevapsız")
                CallLog.Calls.REJECTED_TYPE -> tr("✕ Reddedildi")
                else -> ""
            }
            val time = whenText(r.time)
            val number = r.number
            val onClick = { if (number.isNotBlank()) CallFlow.start(this, number) }
            val item = if (!r.known) {
                // Şüpheli: kırmızı zemin ve uyarı
                Ui.listItem(
                    this,
                    Ui.avatar(this, "?", null, 52, Ui.RED_TINT, Ui.RED).also {
                        (it as? android.widget.TextView)?.text = "!"
                    },
                    r.title, tr("⚠ Rehberde Kayıtlı Değil · {0} · {1}", typeText, time),
                    titleColor = Ui.RED_DARK, subColor = Ui.RED,
                    fill = Ui.RED_TINT, stroke = Ui.RED, strokeDp = 2, onClick = onClick,
                )
            } else {
                val missed = r.type == CallLog.Calls.MISSED_TYPE
                Ui.listItem(
                    this,
                    Ui.avatar(this, r.title, r.photo, 52, Ui.BLUE_TINT, Ui.BLUE_DARK),
                    r.title, "$typeText · $time",
                    subColor = if (missed) Ui.ORANGE else Ui.SECONDARY, onClick = onClick,
                )
            }
            list.addView(item)
        }
        if (rows.isEmpty()) list.addView(Ui.label(this, tr("Kayıt yok."), 22f, Ui.SECONDARY))
    }
}
