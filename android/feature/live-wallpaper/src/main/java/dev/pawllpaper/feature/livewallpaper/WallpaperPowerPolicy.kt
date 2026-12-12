package dev.pawllpaper.feature.livewallpaper

import android.content.Context
import android.content.Intent
import android.os.PowerManager

object WallpaperPowerPolicy {
    private const val Preferences = "wallpaper_behavior"
    private const val StaticInBatterySaver = "static_in_battery_saver"
    internal const val Changed = "dev.pawllpaper.action.WALLPAPER_POWER_POLICY_CHANGED"

    fun enabled(context: Context): Boolean =
        context.getSharedPreferences(Preferences, Context.MODE_PRIVATE).getBoolean(StaticInBatterySaver, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(Preferences, Context.MODE_PRIVATE).edit()
            .putBoolean(StaticInBatterySaver, enabled).apply()
        holdTime(context, System.currentTimeMillis())
        context.sendBroadcast(Intent(Changed).setPackage(context.packageName))
    }

    fun active(context: Context): Boolean =
        enabled(context) && context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
    private var holdSince: Long? = null

    @Synchronized
    internal fun holdTime(context: Context, now: Long): Long? {
        holdSince = if (active(context)) holdSince ?: now else null
        return holdSince
    }
}
