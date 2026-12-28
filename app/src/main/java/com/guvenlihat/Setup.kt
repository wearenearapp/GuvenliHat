package com.guvenlihat

import android.Manifest
import android.app.Activity
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.telecom.TelecomManager

/** Kurulum adımları: varsayılan telefon uygulaması, izinler, Xiaomi ayarları. */
object Setup {

    fun isDefaultDialer(ctx: Context): Boolean = if (Demo.on) Demo.isDialer(ctx) else try {
        ctx.getSystemService(TelecomManager::class.java)?.defaultDialerPackage == ctx.packageName
    } catch (e: Exception) {
        false
    }

    fun requestDefaultDialer(act: Activity, requestCode: Int) {
        if (Demo.on) return Demo.grantDialer(act)
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                val rm = act.getSystemService(RoleManager::class.java)
                act.startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_DIALER), requestCode)
            } else {
                val i = Intent(TelecomManager.ACTION_CHANGE_DEFAULT_DIALER)
                    .putExtra(TelecomManager.EXTRA_CHANGE_DEFAULT_DIALER_PACKAGE_NAME, act.packageName)
                act.startActivityForResult(i, requestCode)
            }
        } catch (e: Exception) {
            openDefaultApps(act)
        }
    }

    fun hasScreeningRole(ctx: Context): Boolean {
        if (Demo.on) return Demo.hasScreening(ctx)
        if (Build.VERSION.SDK_INT < 29) return true
        return try {
            ctx.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_CALL_SCREENING) == true
        } catch (e: Exception) {
            false
        }
    }

    fun requestScreeningRole(act: Activity, requestCode: Int) {
        if (Demo.on) return Demo.grantScreening(act)
        if (Build.VERSION.SDK_INT < 29) return
        try {
            val rm = act.getSystemService(RoleManager::class.java)
            act.startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING), requestCode)
        } catch (e: Exception) {
        }
    }

    fun neededPermissions(prefs: Prefs): List<String> {
        val list = mutableListOf(
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.WRITE_CONTACTS,
            Manifest.permission.CALL_PHONE,
            Manifest.permission.READ_CALL_LOG,
            Manifest.permission.READ_PHONE_STATE,
        )
        if (Build.VERSION.SDK_INT >= 33) list.add(Manifest.permission.POST_NOTIFICATIONS)
        if (prefs.notifyMethod.usesSms) list.add(Manifest.permission.SEND_SMS)
        if (prefs.locationEnabled) list.add(Manifest.permission.ACCESS_FINE_LOCATION)
        return list
    }

    fun missingPermissions(ctx: Context, prefs: Prefs): List<String> =
        neededPermissions(prefs).filter { !PhoneUtils.has(ctx, it) }

    fun isIgnoringBattery(ctx: Context): Boolean = try {
        ctx.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(ctx.packageName) == true
    } catch (e: Exception) {
        false
    }

    /**
     * Pil tarafında sorun yok mu? Varsayılan telefon uygulaması olunca Android pil ayarını
     * "kısıtlanamaz" diye kilitler (Xiaomi'de düğme gri kalır, kullanıcı değiştiremez);
     * bu durumda da tamam sayılır. Aksi hâlde kurulum listesi ve haftalık özet boşuna uyarır.
     */
    fun batteryOk(ctx: Context): Boolean = isIgnoringBattery(ctx) || isDefaultDialer(ctx)

    /** Pil optimizasyonu listesini açar; kullanıcı Güvenli Hat'ı kendisi "Kısıtlama yok" yapar. */
    fun requestIgnoreBattery(act: Activity) {
        if (!tryStart(act, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))) openAppDetails(act)
    }

    /** Gösterim sürümünde Xiaomi adımları her telefonda görünür (metinleri okunabilsin). */
    fun isXiaomi(): Boolean = Demo.on || listOf("xiaomi", "redmi", "poco").any {
        Build.MANUFACTURER.contains(it, ignoreCase = true) || Build.BRAND.contains(it, ignoreCase = true)
    }

    /** Google Play'den yüklendiyse "kısıtlanmış ayarlar" engeli olmaz; uyarı yalnızca APK kurulumunda gerekir. */
    fun installedFromPlay(ctx: Context): Boolean = if (Demo.on) true else try {
        val source = if (Build.VERSION.SDK_INT >= 30) {
            ctx.packageManager.getInstallSourceInfo(ctx.packageName).installingPackageName
        } else {
            @Suppress("DEPRECATION")
            ctx.packageManager.getInstallerPackageName(ctx.packageName)
        }
        source == "com.android.vending"
    } catch (e: Exception) {
        false
    }

    fun openXiaomiAutostart(act: Activity) {
        val i = Intent().setComponent(
            ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
        )
        if (!tryStart(act, i)) openAppDetails(act)
    }

    /** "Kilit ekranında göster" ve "Arka planda açılır pencere" izinlerinin olduğu MIUI ekranı. */
    fun openXiaomiPermissions(act: Activity) {
        val candidates = listOf(
            "com.miui.permcenter.permissions.PermissionsEditorActivity",
            "com.miui.permcenter.permissions.AppPermissionsEditorActivity",
        )
        for (cls in candidates) {
            val i = Intent("miui.intent.action.APP_PERM_EDITOR")
                .setClassName("com.miui.securitycenter", cls)
                .putExtra("extra_pkgname", act.packageName)
            if (tryStart(act, i)) return
        }
        openAppDetails(act)
    }

    /** İzni sorar; telefon artık sormuyorsa (iki kez reddedilmiş) uygulamanın izin sayfasını açar. */
    fun askOrOpen(act: Activity, permission: String) {
        val prefs = Prefs(act)
        val key = "asked_$permission"
        if (prefs.getRaw(key) == "1" && !act.shouldShowRequestPermissionRationale(permission)) {
            openAppDetails(act)
        } else {
            prefs.putRaw(key, "1")
            act.requestPermissions(arrayOf(permission), 32)
        }
    }

    fun openAppDetails(act: Activity) {
        tryStart(act, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + act.packageName)))
    }

    fun openNotificationSettings(act: Activity) {
        val i = if (Build.VERSION.SDK_INT >= 26) {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, act.packageName)
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + act.packageName))
        }
        if (!tryStart(act, i)) openAppDetails(act)
    }

    fun openUsageAccess(act: Activity) {
        if (!tryStart(act, Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))) openAppDetails(act)
    }

    fun openDefaultApps(act: Activity) {
        if (!tryStart(act, Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))) openAppDetails(act)
    }

    fun openWhatsApp(act: Activity): Boolean {
        val i = act.packageManager.getLaunchIntentForPackage("com.whatsapp") ?: return false
        return tryStart(act, i)
    }

    private fun tryStart(act: Activity, i: Intent): Boolean = try {
        act.startActivity(i)
        true
    } catch (e: Exception) {
        false
    }
}
