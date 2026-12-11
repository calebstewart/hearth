package art.calebstew.launcher.system

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.util.Log
import androidx.annotation.ArrayRes
import androidx.annotation.StringRes
import art.calebstew.launcher.R
import art.calebstew.launcher.SettingsActivity

private const val TAG = "SettingsScreens"

/**
 * The Settings screens drawer search offers (#119): public `Settings.ACTION_*` screens (and
 * Hearth's own settings), each with a localised [title] and [keywords] (string resources).
 * Their order breaks ties between equally good matches, so the most used come first.
 *
 * [actions] are tried in order; the first one something on the phone handles is the one
 * opened, and a screen nothing handles isn't offered. Actions newer than minSdk 31 are
 * written out as strings so they're simply not found on older releases. Each action must
 * also be listed under `<queries>` in the manifest, or package visibility hides its handler.
 */
enum class SettingsScreen(@StringRes val title: Int, @ArrayRes val keywords: Int, val actions: List<String>) {
    Wifi(R.string.settings_wifi, R.array.settings_wifi_keywords, listOf(Settings.ACTION_WIFI_SETTINGS)),
    Bluetooth(R.string.settings_bluetooth, R.array.settings_bluetooth_keywords, listOf(Settings.ACTION_BLUETOOTH_SETTINGS)),
    MobileNetwork(R.string.settings_mobile_network, R.array.settings_mobile_network_keywords, listOf(Settings.ACTION_NETWORK_OPERATOR_SETTINGS)),
    NetworkInternet(R.string.settings_network, R.array.settings_network_keywords, listOf(Settings.ACTION_WIRELESS_SETTINGS)),
    DataUsage(R.string.settings_data_usage, R.array.settings_data_usage_keywords, listOf(Settings.ACTION_DATA_USAGE_SETTINGS)),
    AirplaneMode(R.string.settings_airplane_mode, R.array.settings_airplane_mode_keywords, listOf(Settings.ACTION_AIRPLANE_MODE_SETTINGS)),
    Nfc(R.string.settings_nfc, R.array.settings_nfc_keywords, listOf(Settings.ACTION_NFC_SETTINGS)),
    Cast(R.string.settings_cast, R.array.settings_cast_keywords, listOf(Settings.ACTION_CAST_SETTINGS)),
    Vpn(R.string.settings_vpn, R.array.settings_vpn_keywords, listOf(Settings.ACTION_VPN_SETTINGS)),
    Display(R.string.settings_display, R.array.settings_display_keywords, listOf(Settings.ACTION_DISPLAY_SETTINGS)),
    NightLight(R.string.settings_night_light, R.array.settings_night_light_keywords, listOf(Settings.ACTION_NIGHT_DISPLAY_SETTINGS)),
    Wallpaper(R.string.wallpaper_and_style, R.array.settings_wallpaper_keywords, listOf(Intent.ACTION_SET_WALLPAPER)),
    Sound(R.string.settings_sound, R.array.settings_sound_keywords, listOf(Settings.ACTION_SOUND_SETTINGS)),

    /** Android 13's public action, else the Settings app's long-standing one. */
    Notifications(
        R.string.settings_notifications,
        R.array.settings_notifications_keywords,
        listOf("android.settings.ALL_APPS_NOTIFICATION_SETTINGS", "android.settings.NOTIFICATION_SETTINGS"),
    ),
    DoNotDisturb(R.string.settings_do_not_disturb, R.array.settings_do_not_disturb_keywords, listOf(Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS)),
    Battery(R.string.settings_battery, R.array.settings_battery_keywords, listOf(Intent.ACTION_POWER_USAGE_SUMMARY)),
    BatterySaver(R.string.settings_battery_saver, R.array.settings_battery_saver_keywords, listOf(Settings.ACTION_BATTERY_SAVER_SETTINGS)),
    Storage(R.string.settings_storage, R.array.settings_storage_keywords, listOf(Settings.ACTION_INTERNAL_STORAGE_SETTINGS)),
    Apps(R.string.settings_apps, R.array.settings_apps_keywords, listOf(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS)),
    DefaultApps(R.string.settings_default_apps, R.array.settings_default_apps_keywords, listOf(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)),
    Location(R.string.settings_location, R.array.settings_location_keywords, listOf(Settings.ACTION_LOCATION_SOURCE_SETTINGS)),
    Security(R.string.settings_security, R.array.settings_security_keywords, listOf(Settings.ACTION_SECURITY_SETTINGS)),
    Privacy(R.string.settings_privacy, R.array.settings_privacy_keywords, listOf(Settings.ACTION_PRIVACY_SETTINGS)),
    Accounts(R.string.settings_accounts, R.array.settings_accounts_keywords, listOf(Settings.ACTION_SYNC_SETTINGS)),
    Accessibility(R.string.settings_accessibility, R.array.settings_accessibility_keywords, listOf(Settings.ACTION_ACCESSIBILITY_SETTINGS)),
    Languages(R.string.settings_languages, R.array.settings_languages_keywords, listOf(Settings.ACTION_LOCALE_SETTINGS)),
    Keyboard(R.string.settings_keyboard, R.array.settings_keyboard_keywords, listOf(Settings.ACTION_INPUT_METHOD_SETTINGS)),
    DateTime(R.string.settings_date_time, R.array.settings_date_time_keywords, listOf(Settings.ACTION_DATE_SETTINGS)),

    /** Offered only while developer options are on (see [developerOptionsEnabled]). */
    DeveloperOptions(R.string.settings_developer_options, R.array.settings_developer_options_keywords, listOf(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)),

    /** Public from Android 16 QPR2; Pixel's Settings handled it before. */
    SystemUpdate(R.string.settings_system_update, R.array.settings_system_update_keywords, listOf("android.settings.SYSTEM_UPDATE_SETTINGS")),
    AboutPhone(R.string.settings_about_phone, R.array.settings_about_phone_keywords, listOf(Settings.ACTION_DEVICE_INFO_SETTINGS)),

    /** Hearth's own settings ([SettingsActivity]), always there. */
    Home(R.string.home_settings, R.array.settings_home_keywords, emptyList()),
    ;

    /**
     * What opens this screen, best first. Home settings starts the settings task afresh, as
     * from the home menu, so it can't come up on At a Glance's page instead (#145).
     */
    fun intents(context: Context): List<Intent> =
        if (this == Home) {
            listOf(settingsPageIntent(context, SettingsActivity::class.java))
        } else {
            actions.map { Intent(it) }
        }.map { it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
}

/** A [SettingsScreen] that something on the phone opens, with the [intent] that does. */
data class SettingsShortcut(val screen: SettingsScreen, val intent: Intent) {
    // Intents compare by identity; two shortcuts are the same if they'd open the same thing.
    override fun equals(other: Any?): Boolean =
        other is SettingsShortcut && other.screen == screen && other.intent.filterEquals(intent)

    override fun hashCode(): Int = 31 * screen.hashCode() + intent.filterHashCode()
}

/**
 * The [SettingsScreen]s something on the phone opens, each with the first of its intents that
 * resolves. Asks the package manager once per intent, so call it off the main thread. Developer
 * options are included here; [shownSettings] decides whether they're offered.
 */
fun resolveSettingsScreens(context: Context): List<SettingsShortcut> {
    val pm = context.packageManager
    return SettingsScreen.entries.mapNotNull { screen ->
        screen.intents(context)
            .firstOrNull { intent ->
                runCatching { pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY) != null }
                    .onFailure { Log.i(TAG, "can't resolve ${intent.action}: ${it.message}") }
                    .getOrDefault(false)
            }
            ?.let { SettingsShortcut(screen, it) }
    }
}

/** Whether developer options are on (the user tapped the build number). False if unsure. */
fun developerOptionsEnabled(context: Context): Boolean = runCatching {
    Settings.Global.getInt(context.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) != 0
}.getOrDefault(false)

/** The shortcuts search offers: [DeveloperOptions][SettingsScreen.DeveloperOptions] only while they're on. */
fun shownSettings(resolved: List<SettingsShortcut>, developerOptions: Boolean): List<SettingsShortcut> =
    if (developerOptions) resolved else resolved.filter { it.screen != SettingsScreen.DeveloperOptions }
