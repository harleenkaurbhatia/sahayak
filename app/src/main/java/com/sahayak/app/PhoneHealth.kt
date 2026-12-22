package com.sahayak.app

import android.app.ActivityManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.os.SystemClock
import android.provider.Settings

/** Reads what is wrong with the phone, and jumps straight to the settings page that fixes it. */
class PhoneHealth(private val context: Context) {

    private fun global(key: String) = Settings.Global.getString(context.contentResolver, key)
    private fun secure(key: String) = Settings.Secure.getString(context.contentResolver, key)
    private fun system(key: String) = Settings.System.getString(context.contentResolver, key)
    private fun gb(bytes: Long) = "%.1f GB".format(bytes / 1e9)

    /** One line per thing that commonly goes wrong. Read-only. */
    fun status(): String {
        val battery = context.getSystemService(BatteryManager::class.java)
        val power = context.getSystemService(PowerManager::class.java)
        val memory = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        val disk = StatFs(Environment.getDataDirectory().path)
        val audio = context.getSystemService(AudioManager::class.java)
        fun volume(s: Int) = "${audio.getStreamVolume(s)}/${audio.getStreamMaxVolume(s)}"
        fun dns() = global("private_dns_mode")
        fun dnd() = context.getSystemService(NotificationManager::class.java).currentInterruptionFilter
        fun disabled() = launchers(PackageManager.MATCH_DISABLED_COMPONENTS)
            .filter { !it.activityInfo.applicationInfo.enabled }.map { it.loadLabel(context.packageManager).toString() }.distinct()
        return report(
            "Phone" to { "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}, on for ${SystemClock.elapsedRealtime() / 3_600_000} h since restart" },
            "Battery" to { """${battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)}%, ${if (battery.isCharging) "charging" else "not charging"}, battery saver ${onOff(power.isPowerSaveMode)}""" },
            "Storage free" to { "${gb(disk.availableBytes)} of ${gb(disk.totalBytes)}" },
            "Memory free" to { """${gb(memory.availMem)} of ${gb(memory.totalMem)}${if (memory.lowMemory) " (LOW)" else ""}""" },
            "Network" to { "${network()}" },
            "Airplane mode" to { """${onOff(global(Settings.Global.AIRPLANE_MODE_ON) == "1")}""" },
            "Private DNS" to { """${dns() ?: "default"}${if (dns() == "hostname") " = ${global("private_dns_specifier")} (a wrong name here blocks all websites)" else ""}""" },
            "Sound" to { "ring ${volume(AudioManager.STREAM_RING)}, media ${volume(AudioManager.STREAM_MUSIC)}, call ${volume(AudioManager.STREAM_VOICE_CALL)}, mode ${ringer(audio.ringerMode)}" },
            "Do Not Disturb" to { "${onOff(dnd() > NotificationManager.INTERRUPTION_FILTER_ALL)}" },
            "Screen" to { """brightness ${system(Settings.System.SCREEN_BRIGHTNESS)}/255, auto ${onOff(system(Settings.System.SCREEN_BRIGHTNESS_MODE) == "1")}, text size ${system(Settings.System.FONT_SCALE) ?: "1.0"}, colours inverted ${onOff(secure("accessibility_display_inversion_enabled") == "1")}""" },
            "Date and time set automatically" to { """${onOff(global(Settings.Global.AUTO_TIME) == "1")}""" },
            "Turned-off apps" to { """${disabled().joinToString().ifEmpty { "none" }}""" },
        )
    }

    private fun onOff(b: Boolean) = if (b) "ON" else "off"
    private fun ringer(m: Int) = when (m) { AudioManager.RINGER_MODE_SILENT -> "silent"; AudioManager.RINGER_MODE_VIBRATE -> "vibrate"; else -> "normal" }

    private fun network(): String {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val c = cm.getNetworkCapabilities(cm.activeNetwork) ?: return "not connected"
        val via = when {
            c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobile data"
            else -> "other"
        }
        return "$via, internet ${if (c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) "working" else "NOT working"}"
    }

    fun openSettings(page: String): String {
        val action = PAGES[page.lowercase().trim()] ?: return "Error: no page \"$page\". Pages: ${PAGES.keys.joinToString()}"
        context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        return "Opened $page settings"
    }

    /** The system page for one app: force stop, storage, permissions, enable. Finds turned-off apps too. */
    fun appInfo(name: String): String {
        val pm = context.packageManager
        val app = bestMatch(name, launchers(PackageManager.MATCH_DISABLED_COMPONENTS)) { it.loadLabel(pm).toString() }
            ?: return "No app called \"$name\""
        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.activityInfo.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        return "Opened the app info page of ${app.loadLabel(pm)}"
    }

    private fun launchers(extra: Int) = context.packageManager.queryIntentActivities(
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), PackageManager.MATCH_ALL or extra)

    fun volume(change: String): String {
        val audio = context.getSystemService(AudioManager::class.java)
        for (stream in listOf(AudioManager.STREAM_MUSIC, AudioManager.STREAM_RING)) {
            val max = audio.getStreamMaxVolume(stream)
            val step = maxOf(1, max / 4)
            val to = when (change) { "up" -> audio.getStreamVolume(stream) + step; "down" -> audio.getStreamVolume(stream) - step; else -> max }
            // Never below 1: a parent who asks for "quieter" must not end up missing calls.
            audio.setStreamVolume(stream, to.coerceIn(1, max), AudioManager.FLAG_SHOW_UI)
        }
        return "Volume $change: media ${audio.getStreamVolume(AudioManager.STREAM_MUSIC)}, ring ${audio.getStreamVolume(AudioManager.STREAM_RING)}"
    }

    fun torch(on: Boolean): String {
        val cameras = context.getSystemService(CameraManager::class.java)
        val id = cameras.cameraIdList.firstOrNull { cameras.getCameraCharacteristics(it)[CameraCharacteristics.FLASH_INFO_AVAILABLE] == true }
            ?: return "Error: this phone has no torch"
        cameras.setTorchMode(id, on)
        return "Torch ${onOff(on)}"
    }

    companion object {
        val PAGES = mapOf(
            "main" to Settings.ACTION_SETTINGS, "wifi" to Settings.ACTION_WIFI_SETTINGS, "network" to Settings.ACTION_WIRELESS_SETTINGS,
            "airplane" to Settings.ACTION_AIRPLANE_MODE_SETTINGS, "bluetooth" to Settings.ACTION_BLUETOOTH_SETTINGS,
            "sound" to Settings.ACTION_SOUND_SETTINGS, "display" to Settings.ACTION_DISPLAY_SETTINGS,
            "battery" to Intent.ACTION_POWER_USAGE_SUMMARY, "storage" to Settings.ACTION_INTERNAL_STORAGE_SETTINGS,
            "apps" to Settings.ACTION_MANAGE_ALL_APPLICATIONS_SETTINGS, "accessibility" to Settings.ACTION_ACCESSIBILITY_SETTINGS,
            "date" to Settings.ACTION_DATE_SETTINGS, "location" to Settings.ACTION_LOCATION_SOURCE_SETTINGS,
            "language" to Settings.ACTION_LOCALE_SETTINGS, "do not disturb" to "android.settings.ZEN_MODE_SETTINGS",
        )

        /** One line per reading. Phone makers block different things, so a refused reading must not hide the rest. */
        fun report(vararg readings: Pair<String, () -> String>) = readings.joinToString("\n") { (name, read) ->
            "$name: " + try { read() } catch (e: Exception) { "unknown (${e.javaClass.simpleName})" }
        }

        /** Exact label first, then a label containing the name. */
        fun <T> bestMatch(name: String, items: List<T>, label: (T) -> String): T? {
            val wanted = name.lowercase().trim()
            return items.firstOrNull { label(it).lowercase() == wanted } ?: items.firstOrNull { wanted.isNotEmpty() && label(it).lowercase().contains(wanted) }
        }
    }
}
