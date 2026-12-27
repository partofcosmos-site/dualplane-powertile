package com.dualplane.powertile

import android.content.Context

enum class NotifOpenMode(val id: String, val label: String, val shortLabel: String) {
    POPUP_DEFAULT("popup", "Pop-Up Default", "Pop-Up Default"),
    ASK_HUD("ask", "Ask Each Tap", "Ask HUD"),
    OFF("off", "Off", "Off");

    fun next(): NotifOpenMode = when (this) {
        POPUP_DEFAULT -> ASK_HUD
        ASK_HUD -> OFF
        OFF -> POPUP_DEFAULT
    }

    companion object {
        fun fromId(id: String?): NotifOpenMode =
            entries.firstOrNull { it.id == id } ?: POPUP_DEFAULT
    }
}

object NotifPopupPrefs {
    private const val PREF_NAME = "powertile_notif_popup"
    private const val KEY_MODE = "notif_open_mode"
    private const val KEY_SMART_BANNER = "smart_banner_enabled"
    private const val KEY_INTERCEPT_SHADE = "intercept_shade_taps"
    private const val KEY_WIDTH_FRAC = "popup_width_frac"
    private const val KEY_HEIGHT_FRAC = "popup_height_frac"
    private const val KEY_EXCLUDED_PKGS = "excluded_packages"
    private const val KEY_LAST_EVENT = "last_event_summary"
    private const val KEY_POPUP_COUNT = "popup_launch_count"
    private const val KEY_FULL_COUNT = "full_launch_count"

    val DEFAULT_EXCLUDED = setOf(
        "com.dualplane.powertile",
        "com.dualplane.powertile.helper",
        "com.android.systemui",
        "android",
        "com.samsung.android.incallui",
        "com.samsung.android.dialer",
        "com.sec.android.app.clockpackage",
        "com.samsung.android.app.smartcapture",
        "com.android.vending"
    )

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun getMode(context: Context): NotifOpenMode =
        NotifOpenMode.fromId(prefs(context).getString(KEY_MODE, NotifOpenMode.POPUP_DEFAULT.id))

    fun setMode(context: Context, mode: NotifOpenMode) {
        prefs(context).edit().putString(KEY_MODE, mode.id).apply()
    }

    fun isSmartBannerEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SMART_BANNER, true)

    fun setSmartBannerEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_SMART_BANNER, enabled).apply()
    }

    fun isInterceptShadeEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_INTERCEPT_SHADE, true)

    fun setInterceptShadeEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_INTERCEPT_SHADE, enabled).apply()
    }

    fun getWidthFraction(context: Context): Float =
        prefs(context).getFloat(KEY_WIDTH_FRAC, 0.56f).coerceIn(0.35f, 0.85f)

    fun getHeightFraction(context: Context): Float =
        prefs(context).getFloat(KEY_HEIGHT_FRAC, 0.68f).coerceIn(0.40f, 0.88f)

    fun getExcludedPackages(context: Context): Set<String> {
        val custom = prefs(context).getStringSet(KEY_EXCLUDED_PKGS, null)
        return if (custom == null) DEFAULT_EXCLUDED else DEFAULT_EXCLUDED + custom
    }

    fun isExcluded(context: Context, pkg: String?): Boolean {
        if (pkg.isNullOrBlank()) return true
        return getExcludedPackages(context).contains(pkg)
    }

    fun recordEvent(context: Context, summary: String, isPopup: Boolean? = null) {
        val sp = prefs(context)
        val ed = sp.edit().putString(KEY_LAST_EVENT, summary)
        if (isPopup == true) {
            ed.putInt(KEY_POPUP_COUNT, sp.getInt(KEY_POPUP_COUNT, 0) + 1)
        } else if (isPopup == false) {
            ed.putInt(KEY_FULL_COUNT, sp.getInt(KEY_FULL_COUNT, 0) + 1)
        }
        ed.apply()
    }

    fun getLastEvent(context: Context): String =
        prefs(context).getString(KEY_LAST_EVENT, "Ready (Pop-Up Default)") ?: "Ready (Pop-Up Default)"

    fun getPopupCount(context: Context): Int = prefs(context).getInt(KEY_POPUP_COUNT, 0)
    fun getFullCount(context: Context): Int = prefs(context).getInt(KEY_FULL_COUNT, 0)
}
