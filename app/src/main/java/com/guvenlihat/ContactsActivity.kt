package com.guvenlihat

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast

/**
 * Büyük yazılı rehber: arama, kişi ekleme, düzenleme ve silme.
 * Ekleme ve düzenleme telefonun kendi Kişiler ekranında yapılır; her değişiklik
 * ContactsWatcher tarafından aileye bildirilir.
 * EXTRA_PICK ile açılırsa sadece kişi seçip geri döner (ayarlar için).
 */
class ContactsActivity : BaseActivity() {

    companion object {
        const val EXTRA_PICK = "pick"
        const val RESULT_NAME = "name"
        const val RESULT_NUMBER = "number"
    }

    private data class Entry(val name: String, val number: String, val contactId: Long, val lookupKey: String?) {
        /** İsimsiz kayıtlarda isim alanı numaranın kendisidir */
        val hasName: Boolean get() = name.any { it.isLetter() }
        val title: String get() = if (hasName) name else number
    }

    private var all = listOf<Entry>()
    private lateinit var list: LinearLayout
    private lateinit var search: EditText
    private var pickMode = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pickMode = intent.getBooleanExtra(EXTRA_PICK, false)

        val root = Ui.column(this, 16)
        root.setBackgroundColor(Ui.BG)
        root.addView(Ui.label(this, if (pickMode) tr("Kişi Seçin") else tr("Rehber"), 30f, Ui.TEXT, bold = true))

        if (!pickMode) {
            root.addView(Ui.button(this, tr("+  Yeni Kişi Ekle"), Ui.GREEN, 24f) { addContact() })
        }

        search = EditText(this)
        search.hint = tr("İsim ile ara...")
        search.textSize = 24f
        search.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
        root.addView(search)

        list = Ui.column(this, 0)
        val scroll = Ui.scroll(this, list)
        scroll.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        root.addView(scroll)
        root.addView(Ui.button(this, tr("Geri"), Ui.GRAY, 20f) { finish() })
        setContentView(root)
        Ui.edgeToEdge(this, root)

        search.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) = render(s?.toString() ?: "")
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        })
    }

    override fun onResume() {
        super.onResume()
        // Kişiler ekranından dönünce listeyi yenile ve değişiklikleri aileye bildir
        if (PhoneUtils.hasContactsPermission(this)) {
            all = load()
            ContactsWatcher.checkInBackground(this)
        }
        render(search.text.toString())
    }

    private fun load(): List<Entry> {
        if (Demo.on) return Demo.people.mapIndexed { i, p -> Entry(p.name, p.number, i.toLong(), null) }
        val out = mutableListOf<Entry>()
        val seen = HashSet<String>()
        try {
            contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER,
                    ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                    ContactsContract.CommonDataKinds.Phone.LOOKUP_KEY,
                ),
                null, null,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " COLLATE LOCALIZED ASC",
            )?.use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(0) ?: continue
                    val number = c.getString(1) ?: continue
                    if (seen.add(name + "|" + PhoneUtils.key(number))) {
                        out.add(Entry(name, number, c.getLong(2), c.getString(3)))
                    }
                }
            }
        } catch (e: Exception) {
        }
        // İsimsiz (sadece numarayla kayıtlı) kişiler listenin sonuna
        return out.sortedBy { !it.hasName }
    }

    /** Karşılaştırma için sade hâl: Türkçe küçük harf, ç/ğ/ı/ö/ş/ü yerine düz harf, işaretler boşluk. */
    private fun plain(s: String): String {
        val lower = s.lowercase(L.locale)
        val sb = StringBuilder()
        for (ch in lower) {
            sb.append(
                when (ch) {
                    'ç' -> 'c'; 'ğ' -> 'g'; 'ı' -> 'i'; 'ö' -> 'o'; 'ş' -> 's'; 'ü' -> 'u'; 'â' -> 'a'
                    else -> if (ch.isLetterOrDigit()) ch else ' '
                },
            )
        }
        return sb.toString().trim().replace(Regex(" +"), " ")
    }

    /**
     * Önce adı yazılanla BAŞLAYANLAR, sonra soyadı ya da ikinci adı başlayanlar. Harfin adın ortasında
     * geçmesi sayılmaz ("B" yazınca Abdullah çıkmasın). Rakam yazılırsa numarada aranır.
     */
    private fun search(query: String): List<Entry> {
        val raw = query.trim()
        if (raw.isEmpty()) return all
        val digits = raw.filter { it.isDigit() }
        if (digits.isNotEmpty() && raw.none { it.isLetter() }) {
            return all.filter { e -> e.number.filter { it.isDigit() }.contains(digits) }
        }
        val q = plain(raw)
        if (q.isEmpty()) return emptyList()
        val first = mutableListOf<Entry>()
        val rest = mutableListOf<Entry>()
        for (e in all) {
            val n = plain(e.name)
            if (n.startsWith(q)) first.add(e) else if (n.contains(" $q")) rest.add(e)
        }
        return first + rest
    }

    private fun render(query: String) {
        list.removeAllViews()
        if (!PhoneUtils.hasContactsPermission(this)) {
            list.addView(Ui.label(this, tr("Rehberinizi burada görmek için izin verin."), 22f, Ui.SECONDARY))
            list.addView(Ui.button(this, tr("İzin ver"), Ui.GREEN) { Setup.askOrOpen(this, Manifest.permission.READ_CONTACTS) })
            return
        }
        val shown = search(query).take(300)
        if (shown.isEmpty()) {
            list.addView(Ui.label(this, tr("Kişi bulunamadı."), 22f, Ui.GRAY))
            return
        }
        for (e in shown) {
            // Uzun listede hız için fotoğraf yerine baş harf rozeti
            val avatar = Ui.avatar(this, e.title, null, 52, Ui.BLUE_TINT, Ui.BLUE_DARK)
            val item = if (e.hasName) {
                Ui.listItem(this, avatar, e.name, e.number) { onTap(e) }
            } else {
                Ui.listItem(this, avatar, e.number, tr("İsimsiz Kayıt")) { onTap(e) }
            }
            list.addView(item)
        }
    }

    private fun onTap(e: Entry) {
        if (pickMode) {
            setResult(RESULT_OK, Intent().putExtra(RESULT_NAME, e.name).putExtra(RESULT_NUMBER, e.number))
            finish()
            return
        }
        Ui.actions(
            this, if (e.hasName) "${e.name}\n${e.number}" else e.number,
            listOf(
                Triple(tr("📞  Ara"), Ui.GREEN) { CallFlow.start(this, e.number) },
                Triple(tr("✏️  Düzenle"), Ui.BLUE) { editContact(e) },
                Triple(tr("🗑  Sil"), Ui.RED) { confirmDelete(e) },
            ),
        )
    }

    private fun lookupUri(e: Entry): Uri =
        if (e.lookupKey != null) {
            ContactsContract.Contacts.getLookupUri(e.contactId, e.lookupKey)
        } else {
            Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_URI, e.contactId.toString())
        }

    private fun addContact() {
        val i = Intent(Intent.ACTION_INSERT, ContactsContract.Contacts.CONTENT_URI)
            .putExtra("finishActivityOnSaveCompleted", true)
        startSafely(i)
    }

    private fun editContact(e: Entry) {
        val i = Intent(Intent.ACTION_EDIT, lookupUri(e))
            .putExtra("finishActivityOnSaveCompleted", true)
        startSafely(i)
    }

    private fun confirmDelete(e: Entry) {
        if (!PhoneUtils.has(this, Manifest.permission.WRITE_CONTACTS)) {
            Setup.askOrOpen(this, Manifest.permission.WRITE_CONTACTS)
            return
        }
        Ui.ask(this, tr("Kişiyi sil"), tr("{0} rehberden silinsin mi?\n\nBu işlem geri alınamaz.", e.title), yes = tr("Sil")) {
            if (Demo.on) {
                Demo.notice(this)
                return@ask
            }
            val ok = try {
                contentResolver.delete(lookupUri(e), null, null) > 0
            } catch (ex: Exception) {
                false
            }
            Toast.makeText(this, if (ok) "${e.title} silindi" else tr("Silinemedi"), Toast.LENGTH_LONG).show()
            all = load()
            render(search.text.toString())
            ContactsWatcher.checkInBackground(this)
        }
    }

    private fun startSafely(i: Intent) {
        try {
            startActivity(i)
        } catch (e: Exception) {
            Toast.makeText(this, tr("Kişiler uygulaması açılamadı"), Toast.LENGTH_LONG).show()
        }
    }
}
