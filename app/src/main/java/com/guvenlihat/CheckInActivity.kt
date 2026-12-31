package com.guvenlihat

import android.app.Activity
import android.content.Context
import android.graphics.Typeface
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import java.lang.ref.WeakReference

/**
 * Kilit ekranının üstünde açılan "İyi misiniz?" ekranı.
 * 60 saniye boyunca sırayla: seçilen ton (~6 sn) → sesli soru → ton → ...
 * Alarm ses kanalından çalar (telefon sessizdeyken de duyulsun); alarm sesi çok kısıksa
 * geçici olarak açılır, ekran kapanınca eski seviyesine döner.
 */
class CheckInActivity : Activity(), TextToSpeech.OnInitListener {

    companion object {
        const val EXTRA_ATTEMPT = "attempt"
        const val EXTRA_TEST = "test"

        /** Son ekran: geri sayım bitince güvenli kişiler aranır. */
        const val EXTRA_CALL = "call"
        private const val TONE_MS = 6_000L
        private val QUESTION get() = tr("İyi misiniz? İyiyseniz, yeşil İyiyim düğmesine basın.")
        private val CALL_WARNING get() = tr("Yakınlarınız aranacak. İyiyseniz, yeşil düğmeye basın.")

        private val open = mutableListOf<WeakReference<CheckInActivity>>()

        fun closeAll() {
            Handler(Looper.getMainLooper()).post {
                open.mapNotNull { it.get() }.forEach { it.stopAll(); it.finish() }
                open.clear()
            }
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var stopped = false
    private var test = false
    private var calling = false
    private var callSpoken = false
    private var oldAlarmVolume = -1

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        open.add(WeakReference(this))
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON,
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        test = intent.getBooleanExtra(EXTRA_TEST, false)
        calling = intent.getBooleanExtra(EXTRA_CALL, false)
        val attempt = intent.getIntExtra(EXTRA_ATTEMPT, 1)
        if (!test) CheckIn.onScreenShown(this)

        val root = Ui.column(this, 24)
        root.setBackgroundColor(Ui.BG)
        root.gravity = Gravity.CENTER_HORIZONTAL

        root.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
        val q = Ui.label(this, if (calling) tr("Yakınlarınız aranacak") else tr("İyi misiniz?"), if (calling) 40f else 52f, Ui.TEXT, bold = true)
        q.gravity = Gravity.CENTER
        root.addView(q, matchWidth())
        val sub = Ui.label(
            this,
            when {
                test -> tr("Bu bir denemedir. Kimseye mesaj gönderilmez.")
                calling -> tr("Sorumuza cevap vermediniz. İyiyseniz aşağıdaki yeşil düğmeye basın, kimse aranmasın.")
                else -> tr("İyiyseniz aşağıdaki yeşil düğmeye basın.")
            },
            24f, Ui.SECONDARY,
        )
        sub.gravity = Gravity.CENTER
        root.addView(sub, matchWidth())
        if (!test && !calling && attempt > 1) {
            val note = Ui.label(this, tr("{0}. kez soruluyor", attempt), 20f, Ui.AMBER, bold = true)
            note.gravity = Gravity.CENTER
            root.addView(note, matchWidth())
        }
        root.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))

        val ok = Ui.button(this, tr("İYİYİM"), Ui.GREEN, 44f) {
            stopAll()
            if (!test) CheckIn.confirmOk(applicationContext)
            finish()
        }
        ok.setTypeface(ok.typeface, Typeface.BOLD)
        ok.minHeight = Ui.dp(this, 180)
        root.addView(ok)

        val hint = Ui.label(
            this,
            if (test || calling) "" else tr("Cevap verilmezse {0} dakika sonra yeniden sorulur; {1} kez cevapsız kalırsa yakınlarınıza haber gider.", CheckIn.gapMinutes(this), CheckIn.ATTEMPTS),
            18f, Ui.SECONDARY,
        )
        hint.gravity = Gravity.CENTER
        root.addView(hint, matchWidth())

        setContentView(root)
        Ui.edgeToEdge(this, root, light = true)

        // Uygulama şu an ön planda: konumu şimdi al (arka plan konum izni olmasa da çalışır)
        if (!test) {
            val app = applicationContext
            CareMonitor.getLocation(app) { loc -> if (loc != null) Prefs(app).setCheckInLocation(loc) }
        }

        raiseAlarmVolume()
        vibrate()
        tts = TextToSpeech(applicationContext, this)
        playTone()
        handler.postDelayed({ timeUp() }, if (calling) CheckIn.CALL_COUNTDOWN_MS else CheckIn.RING_MS)
        if (calling) countdown(hint, (CheckIn.CALL_COUNTDOWN_MS / 1000).toInt())
    }

    private fun countdown(view: android.widget.TextView, left: Int) {
        if (stopped || left < 0) return
        view.text = tr("{0} saniye sonra aranacak", left)
        view.textSize = 24f
        handler.postDelayed({ countdown(view, left - 1) }, 1000L)
    }

    /** Önceki soru ekranı hâlâ açıksa yenisiyle baştan kurulur. */
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        val sameScreen = !stopped && intent.getBooleanExtra(EXTRA_CALL, false) == calling &&
            intent.getBooleanExtra(EXTRA_TEST, false) == test &&
            intent.getIntExtra(EXTRA_ATTEMPT, 1) == this.intent.getIntExtra(EXTRA_ATTEMPT, 1)
        if (sameScreen) {
            // Bildirim ve doğrudan açma aynı ekranı iki kez isteyebilir
            if (!test) CheckIn.onScreenShown(this)
            return
        }
        setIntent(intent)
        recreate()
    }

    override fun onInit(status: Int) {
        val engine = tts ?: return
        if (status != TextToSpeech.SUCCESS) return
        val r = engine.setLanguage(L.locale)
        ttsReady = r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED
        engine.setAudioAttributes(alarmAttrs(AudioAttributes.CONTENT_TYPE_SPEECH))
        engine.setSpeechRate(0.85f)
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) {
                handler.post { if (!stopped) playTone() }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) {
                handler.post { if (!stopped) playTone() }
            }
        })
    }

    private fun alarmAttrs(content: Int) = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(content)
        .build()

    private fun playTone() {
        if (stopped) return
        releasePlayer()
        val type = if (Prefs(this).checkInSound == 1) RingtoneManager.TYPE_RINGTONE else RingtoneManager.TYPE_ALARM
        val uri = try {
            RingtoneManager.getActualDefaultRingtoneUri(this, type)
        } catch (e: Exception) {
            null // ekran kilidi açılmadan okunamayabilir
        } ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        // Geri sayımda önce söz: 20 saniye içinde ne olduğu hemen anlaşılsın
        if (calling && !callSpoken) {
            callSpoken = true
            if (playRecording()) return
        }
        val own = resources.getIdentifier("checkin_tone", "raw", packageName)
        if (own != 0) {
            try {
                val mp = MediaPlayer()
                mp.setAudioAttributes(alarmAttrs(AudioAttributes.CONTENT_TYPE_SONIFICATION))
                resources.openRawResourceFd(own).use { mp.setDataSource(it.fileDescriptor, it.startOffset, it.length) }
                mp.setOnCompletionListener { handler.postDelayed({ speak() }, 300L) }
                mp.prepare()
                mp.start()
                player = mp
                return
            } catch (e: Exception) {
                player = null
            }
        }
        try {
            val mp = MediaPlayer()
            mp.setAudioAttributes(alarmAttrs(AudioAttributes.CONTENT_TYPE_SONIFICATION))
            mp.setDataSource(this, uri)
            mp.isLooping = true
            mp.prepare()
            mp.start()
            player = mp
        } catch (e: Exception) {
            player = null
        }
        handler.postDelayed({ speak() }, if (calling) 2_000L else TONE_MS)
    }

    /** Kendi seslendirmemiz (res/raw/checkin_ask, checkin_call) varsa telefonun mekanik sesi yerine o çalar. */
    private fun playRecording(): Boolean {
        if (L.code != "tr") return false // kayıtlar Türkçe; öbür dillerde telefonun kendi sesi okur
        val id = resources.getIdentifier(if (calling) "checkin_call" else "checkin_ask", "raw", packageName)
        if (id == 0) return false
        return try {
            val mp = MediaPlayer()
            mp.setAudioAttributes(alarmAttrs(AudioAttributes.CONTENT_TYPE_SPEECH))
            resources.openRawResourceFd(id).use { mp.setDataSource(it.fileDescriptor, it.startOffset, it.length) }
            mp.setOnCompletionListener { handler.postDelayed({ playTone() }, 800L) }
            mp.prepare()
            mp.start()
            player = mp
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun speak() {
        if (stopped) return
        releasePlayer()
        if (playRecording()) return
        val engine = tts
        if (ttsReady && engine != null) {
            engine.speak(if (calling) CALL_WARNING else QUESTION, TextToSpeech.QUEUE_FLUSH, null, "checkin")
        } else {
            // O dilde ses yoksa sadece ton: kısa ara verip tekrar çal
            handler.postDelayed({ playTone() }, 1_500L)
        }
    }

    private fun timeUp() {
        stopAll()
        val app = applicationContext
        if (calling) CheckIn.callNow(app)
        if (calling || test) {
            finish()
            return
        }
        // Ses susar ama ekran kapanmaz: alttaki ana ekran öne gelip "telefon kullanıldı" sanılmasın.
        // Telefon kendi süresinde söner; sonradan gören de "İyiyim" diyebilir.
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    @Suppress("DEPRECATION")
    private fun vibrate() {
        val v = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
        val pattern = longArrayOf(0, 800, 600)
        try {
            if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createWaveform(pattern, 0)) else v.vibrate(pattern, 0)
        } catch (e: Exception) {
        }
    }

    private fun raiseAlarmVolume() {
        val am = getSystemService(AudioManager::class.java) ?: return
        try {
            val max = am.getStreamMaxVolume(AudioManager.STREAM_ALARM)
            val cur = am.getStreamVolume(AudioManager.STREAM_ALARM)
            val target = (max * 0.85f).toInt().coerceAtLeast(1)
            if (cur < target) {
                oldAlarmVolume = cur
                am.setStreamVolume(AudioManager.STREAM_ALARM, target, 0)
            }
        } catch (e: Exception) {
        }
    }

    private fun releasePlayer() {
        try {
            player?.stop()
        } catch (e: Exception) {
        }
        player?.release()
        player = null
    }

    @Suppress("DEPRECATION")
    fun stopAll() {
        if (stopped) return
        stopped = true
        handler.removeCallbacksAndMessages(null)
        releasePlayer()
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (e: Exception) {
        }
        tts = null
        try {
            (getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator)?.cancel()
        } catch (e: Exception) {
        }
        if (oldAlarmVolume >= 0) {
            try {
                getSystemService(AudioManager::class.java)?.setStreamVolume(AudioManager.STREAM_ALARM, oldAlarmVolume, 0)
            } catch (e: Exception) {
            }
            oldAlarmVolume = -1
        }
    }

    override fun onDestroy() {
        stopAll()
        open.removeAll { it.get() == null || it.get() === this }
        super.onDestroy()
    }

    private fun matchWidth() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
    )
}
