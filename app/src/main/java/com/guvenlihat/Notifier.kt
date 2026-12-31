package com.guvenlihat

import android.Manifest
import android.content.Context
import android.os.Build
import android.telephony.SmsManager
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.concurrent.Executors

/** Aileye SMS veya Telegram ile haber verir; her olayı geçmişe de yazar. */
object Notifier {

    private val executor = Executors.newSingleThreadExecutor()

    /**
     * @param throttleKey aynı anahtarla [throttleMs] içinde tekrar mesaj atılmaz
     *                    (ör. dolandırıcı aynı numaradan 20 kez ararsa 20 SMS gitmesin).
     */
    /** @param userInitiated korunan kişinin kendisinin başlattığı gönderim (Yardım düğmesi): onay beklemez */
    fun send(
        ctx: Context, text: String, throttleKey: String? = null, throttleMs: Long = 10 * 60_000L,
        userInitiated: Boolean = false, at: Long = System.currentTimeMillis(),
    ) {
        val app = ctx.applicationContext
        val prefs = Prefs(app)
        prefs.addEvent(text)
        if (Demo.on) return
        // Eski uygulama, görevi WeAreNear'a devrettiyse susar (aileye aynı mesaj iki kez gitmesin)
        if (Migration.retired(app)) return
        if (throttleKey != null && !prefs.shouldNotify(throttleKey, throttleMs)) return
        if (prefs.notifyMethod == NotifyMethod.NONE) return
        // Korunan kişi bilgilendirme ekranını kabul etmeden dışarıya hiçbir şey gönderilmez
        if (prefs.consentAt == 0L && !userInitiated) {
            prefs.addEvent(tr("(Gönderilmedi: korunan kişinin onayı bekleniyor)"))
            return
        }
        if (Outbox.shouldWait(app)) {
            Outbox.add(app, text, at)
            return
        }
        executor.execute {
            var error: String? = null
            for (attempt in 1..3) {
                error = sendNow(app, text, at)
                if (error == null) break
                try {
                    Thread.sleep(20_000L)
                } catch (e: InterruptedException) {
                    break
                }
            }
            if (error != null) prefs.addEvent(tr("Bildirim gönderilemedi: {0}", error))
        }
    }

    /** Bekleyerek gönderir; ana iş parçacığından çağırmayın. Hata varsa açıklamasını döner. */
    fun sendNow(ctx: Context, text: String, at: Long = System.currentTimeMillis(), only: String? = null): String? {
        if (Demo.on) return null
        val prefs = Prefs(ctx)
        val time = SimpleDateFormat("HH:mm", L.locale).format(Date(at)) // olayın saati, gönderim saati değil
        val full = "${BuildConfig.APP_NAME} (${prefs.whoName}): $text [$time]"
        return when (prefs.notifyMethod) {
            NotifyMethod.NONE -> tr("Bildirim kapalı")
            NotifyMethod.SMS -> sendSms(ctx, prefs, full, text, at, only)
            NotifyMethod.TELEGRAM -> sendTelegram(prefs.telegramToken, prefs.telegramChatId, full)
            NotifyMethod.TELEGRAM_SMS -> {
                // İnternet kapalıysa Telegram hemen hata verir; beklemeden SMS'e geç.
                val tgError = sendTelegram(prefs.telegramToken, prefs.telegramChatId, full)
                if (tgError == null) {
                    null
                } else {
                    val smsError = sendSms(ctx, prefs, full, text, at, only)
                    if (smsError == null) {
                        prefs.addEvent(tr("Telegram gitmedi ({0}), SMS ile gönderildi.", tgError))
                        null
                    } else {
                        tr("Telegram: {0} / SMS: {1}", tgError, smsError)
                    }
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun sendSms(ctx: Context, prefs: Prefs, text: String, raw: String, at: Long, only: String?): String? {
        if (!PhoneUtils.has(ctx, Manifest.permission.SEND_SMS)) return tr("SMS izni yok")
        val targets = prefs.safeContacts.filter { only == null || it.number == only }
        if (targets.isEmpty()) return tr("Güvenli kişi eklenmemiş")
        return try {
            val sms: SmsManager = if (Build.VERSION.SDK_INT >= 31) {
                ctx.getSystemService(SmsManager::class.java)
            } else {
                SmsManager.getDefault()
            }
            // Türkçe karakterli SMS 70 karakterde bölünür; sade harflerle 160 karakter tek SMS olur.
            val parts = sms.divideMessage(toGsm(text))
            targets.forEach {
                // Bakım sürümünde şebekenin cevabı beklenir; gitmediyse Outbox yeniden dener
                sms.sendMultipartTextMessage(it.number, null, parts, Outbox.receipts(ctx, parts.size, raw, at, it.number), null)
            }
            null
        } catch (e: Exception) {
            e.message ?: tr("SMS hatası")
        }
    }

    private fun toGsm(s: String): String {
        val map = mapOf(
            'ç' to 'c', 'Ç' to 'C', 'ğ' to 'g', 'Ğ' to 'G', 'ı' to 'i', 'İ' to 'I',
            'ö' to 'o', 'Ö' to 'O', 'ş' to 's', 'Ş' to 'S', 'ü' to 'u', 'Ü' to 'U',
        )
        return s.map { map[it] ?: it }.joinToString("").filter { it.code < 0x2000 }.replace(Regex(" {2,}"), " ")
    }

    private fun sendTelegram(token: String, chatId: String, text: String): String? {
        if (token.isBlank() || chatId.isBlank()) return tr("Telegram ayarı eksik")
        var conn: HttpURLConnection? = null
        return try {
            conn = URL("https://api.telegram.org/bot$token/sendMessage").openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.doOutput = true
            // Kısa tutuldu: gitmezse SMS yedeğine hızla geçilsin
            conn.connectTimeout = 8_000
            conn.readTimeout = 8_000
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            val body = "chat_id=" + URLEncoder.encode(chatId, "UTF-8") +
                "&text=" + URLEncoder.encode(text, "UTF-8")
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            if (code in 200..299) null
            else tr("Telegram {0}: ", code) + (conn.errorStream?.bufferedReader()?.use { it.readText() } ?: "")
        } catch (e: Exception) {
            tr("İnternet yok veya Telegram'a ulaşılamadı")
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * Botun gördüğü sohbetleri (aile grubu vb.) listeler: (chatId, başlık).
     * Ana iş parçacığından çağırmayın.
     */
    fun findTelegramChats(token: String): List<Pair<String, String>> {
        if (Demo.on) return emptyList()
        val conn = URL("https://api.telegram.org/bot$token/getUpdates").openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 15_000
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException(tr("Token hatalı olabilir (kod {0})", code))
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val result = json.optJSONArray("result") ?: return emptyList()
            val found = LinkedHashMap<String, String>()
            for (i in 0 until result.length()) {
                val update = result.optJSONObject(i) ?: continue
                for (k in listOf("message", "edited_message", "my_chat_member", "channel_post")) {
                    val chat = update.optJSONObject(k)?.optJSONObject("chat") ?: continue
                    val id = chat.opt("id")?.toString() ?: continue
                    val title = chat.optString("title").ifBlank {
                        (chat.optString("first_name") + " " + chat.optString("last_name")).trim()
                    }.ifBlank { id }
                    found[id] = title
                }
            }
            return found.map { it.key to it.value }
        } finally {
            conn.disconnect()
        }
    }
}
