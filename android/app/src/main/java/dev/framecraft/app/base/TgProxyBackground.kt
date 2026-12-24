package dev.framecraft.app.base

import android.Manifest
import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import java.util.Locale

enum class OemFamily(val label: String) {
    XIAOMI("Xiaomi / HyperOS"),
    SAMSUNG("Samsung One UI"),
    HUAWEI("Huawei / Honor"),
    OPPO("OPPO / Realme / OnePlus"),
    VIVO("Vivo / iQOO"),
    TRANSSION("Tecno / Infinix"),
    ASUS("ASUS"),
    MEIZU("Meizu"),
    GENERIC("Android"),
}

object TgProxyBackground {
    private const val PREFS = "framecraft_bg_prefs"
    private const val KEY_ONBOARDING = "onboarding_done_v1"
    private const val KEY_AUTOSTART = "autostart_confirmed_v1"
    private const val KEY_BATTERY_BANNER = "battery_banner_ack_v1"

    fun classifyOem(manufacturer: String?, brand: String?): OemFamily {
        val hay = "${manufacturer.orEmpty()} ${brand.orEmpty()}".lowercase(Locale.ROOT)
        return when {
            hay.contains("xiaomi") || hay.contains("redmi") || hay.contains("poco") -> OemFamily.XIAOMI
            hay.contains("samsung") -> OemFamily.SAMSUNG
            hay.contains("huawei") || hay.contains("honor") -> OemFamily.HUAWEI
            hay.contains("oppo") || hay.contains("realme") || hay.contains("oneplus") -> OemFamily.OPPO
            hay.contains("vivo") || hay.contains("iqoo") -> OemFamily.VIVO
            hay.contains("tecno") || hay.contains("infinix") || hay.contains("itel") || hay.contains("transsion") -> OemFamily.TRANSSION
            hay.contains("asus") -> OemFamily.ASUS
            hay.contains("meizu") -> OemFamily.MEIZU
            else -> OemFamily.GENERIC
        }
    }

    fun currentOem(): OemFamily = classifyOem(Build.MANUFACTURER, Build.BRAND)

    fun isRestricted(context: Context): Boolean {
        val am = context.getSystemService(ActivityManager::class.java)
        val restricted = am?.isBackgroundRestricted == true
        return restricted || !isBatteryExempt(context)
    }

    fun isBatteryExempt(context: Context): Boolean {
        val pm = context.getSystemService(PowerManager::class.java)
        return pm?.isIgnoringBatteryOptimizations(context.packageName) == true
    }

    fun isNotificationPermissionGranted(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    fun requestBackgroundAccess(context: Context) {
        val intent = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(intent) }.isSuccess) return
        val fallback = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(fallback) }.recoverCatching { openAppDetails(context) }
    }

    fun openNotificationSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(intent) }.isSuccess) return
        }
        openAppDetails(context)
    }

    fun openBackgroundSettings(context: Context) {
        val pkg = context.packageName
        val candidates = when (currentOem()) {
            OemFamily.XIAOMI -> listOf(
                Intent().setComponent(ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")),
                Intent().setComponent(ComponentName("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity"))
                    .putExtra("package_name", pkg)
                    .putExtra("package_label", "FrameCraft"),
            )
            OemFamily.SAMSUNG -> listOf(
                Intent().setComponent(ComponentName("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity")),
                Intent().setComponent(ComponentName("com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity")),
                Intent().setComponent(ComponentName("com.samsung.android.sm", "com.samsung.android.sm.ui.battery.BatteryActivity")),
            )
            OemFamily.HUAWEI -> listOf(
                Intent().setComponent(ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity")),
                Intent().setComponent(ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity")),
                Intent().setComponent(ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity")),
            )
            OemFamily.OPPO -> listOf(
                Intent().setComponent(ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity")),
                Intent().setComponent(ComponentName("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity")),
                Intent().setComponent(ComponentName("com.oplus.battery", "com.oplus.powermanager.fuelgaue.PowerUsageModelActivity")),
                Intent().setComponent(ComponentName("com.oneplus.security", "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity")),
                Intent().setComponent(ComponentName("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity")),
            )
            OemFamily.VIVO -> listOf(
                Intent().setComponent(ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity")),
                Intent().setComponent(ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager")),
                Intent().setComponent(ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity")),
            )
            OemFamily.TRANSSION -> listOf(
                Intent().setComponent(ComponentName("com.transsion.phonemaster", "com.cyin.himgr.autostart.AutoStartActivity")),
                Intent().setComponent(ComponentName("com.itel.autobootmanager", "com.itel.autobootmanager.activity.AutoBootMgrActivity")),
            )
            OemFamily.MEIZU -> listOf(
                Intent("com.meizu.safe.security.SHOW_APPSEC").apply {
                    addCategory(Intent.CATEGORY_DEFAULT)
                    putExtra("packageName", pkg)
                },
                Intent().setComponent(ComponentName("com.meizu.safe", "com.meizu.safe.security.SHOW_APPSEC")),
            )
            OemFamily.ASUS -> listOf(
                Intent().setComponent(ComponentName("com.asus.mobilemanager", "com.asus.mobilemanager.autostart.AutoStartActivity")),
                Intent().setComponent(ComponentName("com.asus.mobilemanager", "com.asus.mobilemanager.powersaver.PowerSaverSettings")),
            )
            OemFamily.GENERIC -> emptyList()
        }
        for (intent in candidates) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(intent) }.isSuccess) return
        }
        openAppDetails(context)
    }

    fun openAutostartSettings(context: Context) = openBackgroundSettings(context)

    fun openAppDetails(context: Context) {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    fun isOnboardingCompleted(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ONBOARDING, false)

    fun markOnboardingCompleted(context: Context) {
        prefs(context).edit().putBoolean(KEY_ONBOARDING, true).apply()
    }

    fun isAutostartConfirmed(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTOSTART, false)

    fun markAutostartConfirmed(context: Context) {
        prefs(context).edit().putBoolean(KEY_AUTOSTART, true).apply()
    }

    fun isBatteryBannerAcknowledged(context: Context): Boolean =
        prefs(context).getBoolean(KEY_BATTERY_BANNER, false)

    fun acknowledgeBatteryBanner(context: Context) {
        prefs(context).edit().putBoolean(KEY_BATTERY_BANNER, true).apply()
    }

    fun shouldShowOnboarding(
        onboardingCompleted: Boolean,
        notificationsGranted: Boolean,
        batteryUnrestricted: Boolean,
        autostartConfirmed: Boolean,
    ): Boolean = !onboardingCompleted && !(notificationsGranted && batteryUnrestricted && autostartConfirmed)

    fun shouldShowBatteryBanner(ignoringBattery: Boolean, acknowledged: Boolean, engineRunning: Boolean): Boolean =
        !ignoringBattery && !acknowledged && engineRunning

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
