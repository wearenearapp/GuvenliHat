package com.guvenlihat

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.CallScreeningService
import android.telecom.InCallService

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        if (Demo.on) {
            Demo.prepare(this)
            L.init(this)
            return
        }
        if (LockedGuard.unlocked(this)) {
            ready()
            return
        }
        // Telefon yeni açıldı, ekran kilidi henüz açılmadı: rehber okunamaz, aramaları LockedGuard süzer.
        // Bakım özellikleri olan sürümde ayarlar okunur: hareketsizlik, konum ve mesajlar hemen başlar.
        if (BuildConfig.CARE_FEATURES) {
            basics()
            Thread {
                CareMonitor.onBoot(this)
            }.start()
        }
        registerReceiver(
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    unregisterReceiver(this)
                    ready()
                    if (BuildConfig.CARE_FEATURES) CareMonitor.onFirstUnlock(context.applicationContext)
                }
            },
            android.content.IntentFilter(Intent.ACTION_USER_UNLOCKED),
        )
    }

    private var started = false
    private var based = false

    @Synchronized
    private fun basics() {
        if (based) return
        based = true
        L.init(this)
        PhoneUtils.initRegion(this)
        CallNotification.createChannels(this)
    }

    /** Ayarlar okunabilir olunca bir kez çalışır. */
    @Synchronized
    fun ready() {
        if (started) return
        started = true
        basics()
        PhoneUtils.initRegion(this) // yeni açılmış telefonda SIM sonradan okunmuş olabilir
        ContactsWatcher.register(this)
        ContactsWatcher.checkInBackground(this)
        // Sesli okuma açıksa metin okuma motorunu önceden hazırla (ilk aramada gecikmesin)
        if (Prefs(this).announceCaller) CallerAnnouncer.init(this)
        CareMonitor.checkBoot(this)
        CareMonitor.schedule(this)
        LockedGuard.reportPending(this)
        registerReceiver(
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    val prefs = Prefs(context)
                    prefs.lastAliveAt = System.currentTimeMillis()
                    // Son kullanım kapanmadan kaydedilsin: kilit açılana kadar kullanım geçmişi okunamaz
                    if (BuildConfig.CARE_FEATURES && prefs.careOn) CareMonitor.lastActivity(context, prefs, System.currentTimeMillis())
                }
            },
            android.content.IntentFilter(Intent.ACTION_SHUTDOWN),
        )
    }
}

/** Uygulama varsayılan telefon uygulaması olunca sistem tüm aramaları buraya bildirir. */
class GuardInCallService : InCallService() {

    override fun onCreate() {
        super.onCreate()
        CallManager.service = this
    }

    override fun onDestroy() {
        if (CallManager.service === this) CallManager.service = null
        super.onDestroy()
    }

    override fun onCallAdded(call: Call) {
        CallManager.service = this
        CallManager.onCallAdded(this, call)
    }

    override fun onCallRemoved(call: Call) {
        CallManager.onCallRemoved(call)
    }

    @Deprecated("Deprecated in Java")
    override fun onCallAudioStateChanged(audioState: CallAudioState?) {
        CallManager.notifyUi()
    }
}

/** Gelen arama telefon çalmadan önce buradan geçer; bilinmeyenler sessizce reddedilir. */
class GuardScreeningService : CallScreeningService() {

    override fun onScreenCall(details: Call.Details) {
        val incoming = Build.VERSION.SDK_INT < 29 ||
            details.callDirection == Call.Details.DIRECTION_INCOMING
        if (!incoming) {
            respondToCall(details, CallResponse.Builder().build())
            return
        }
        val number = PhoneUtils.numberOf(details)
        if (!LockedGuard.unlocked(this)) {
            if (LockedGuard.shouldBlock(this, number)) {
                block(details)
                // Bakım sürümünde aileye hemen haber gider, kilidin açılması beklenmez
                if (BuildConfig.CARE_FEATURES) CallManager.reportBlocked(this, number, CallManager.REASON_UNKNOWN)
                else LockedGuard.remember(this, number)
            } else {
                respondToCall(details, CallResponse.Builder().build())
            }
            return
        }
        (application as App).ready()
        ContactsWatcher.checkInBackground(this)
        val reason = try {
            CallManager.blockReason(this, number)
        } catch (e: Exception) {
            null
        }
        if (reason == null) {
            respondToCall(details, CallResponse.Builder().build())
            return
        }
        block(details)
        CallManager.reportBlocked(this, number, reason)
    }

    private fun block(details: Call.Details) = respondToCall(
        details,
        CallResponse.Builder()
            .setDisallowCall(true)
            .setRejectCall(true)
            .setSkipNotification(true)
            .build(),
    )
}

/**
 * Sistem cevapsız aramaları varsayılan telefon uygulamasına bu yayınla bildirir.
 * Bu alıcı varken sistem kendi bildirimini göstermez; biz gösteririz (simgede sayıyla).
 */
class MissedCallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != android.telecom.TelecomManager.ACTION_SHOW_MISSED_CALLS_NOTIFICATION) return
        val count = intent.getIntExtra(android.telecom.TelecomManager.EXTRA_NOTIFICATION_COUNT, 0)
        val number = intent.getStringExtra(android.telecom.TelecomManager.EXTRA_NOTIFICATION_PHONE_NUMBER)
        MissedCalls.syncFromSystem(context, count, number)
    }
}

/** Bildirimdeki "Kapat / Reddet" düğmesi. */
class CallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_HANGUP) CallManager.hangup()
    }

    companion object {
        const val ACTION_HANGUP = "com.guvenlihat.HANGUP"
    }
}
