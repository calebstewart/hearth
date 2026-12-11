package art.calebstew.launcher.data

import android.content.ComponentName
import androidx.annotation.StringRes
import art.calebstew.launcher.R

/**
 * What the search pill's button at its end does (#126, Settings > Search > *Search bar
 * button*), as Android 17's Pixel Launcher lets you choose. Stored by [key].
 *
 * [VoiceAndLens] is the default: the mic and Lens buttons, as before there was a choice.
 * Each button shows only if something on the phone handles it ([pillButtons]).
 */
enum class PillButton(val key: String, @StringRes val label: Int) {
    VoiceAndLens("voice_lens", R.string.pill_button_voice_and_lens),
    Voice("voice", R.string.pill_button_voice),
    Lens("lens", R.string.pill_button_lens),

    /** An app the user picked ([PillApp]). */
    App("app", R.string.pill_button_app),
    None("none", R.string.pill_button_none),
    ;

    companion object {
        val Default = VoiceAndLens

        /** A stored [key]; [Default] for anything else (nothing stored, or a newer build's value). */
        fun of(key: String?): PillButton = entries.firstOrNull { it.key == key } ?: Default
    }
}

/** A button the search pill shows, in this order. */
enum class PillButtonKind { Voice, Lens, App }

/**
 * The buttons the pill shows for [choice]: only those whose target is there ([voice]: voice
 * search resolves, [lens]: Lens does, [app]: the chosen app is installed and may be used).
 * A choice that doesn't resolve shows nothing, as *None* does; the pill keeps its size.
 */
fun pillButtons(choice: PillButton, voice: Boolean, lens: Boolean, app: Boolean): List<PillButtonKind> = when (choice) {
    PillButton.VoiceAndLens -> listOfNotNull(PillButtonKind.Voice.takeIf { voice }, PillButtonKind.Lens.takeIf { lens })
    PillButton.Voice -> listOfNotNull(PillButtonKind.Voice.takeIf { voice })
    PillButton.Lens -> listOfNotNull(PillButtonKind.Lens.takeIf { lens })
    PillButton.App -> listOfNotNull(PillButtonKind.App.takeIf { app })
    PillButton.None -> emptyList()
}

/**
 * The app the pill's button opens ([PillButton.App]): its launcher [component] in the profile
 * with serial number [userSerial], as [HiddenApp] is stored by serial. Only ever a personal or
 * work app: private space apps are never offered, and one that turns out to be private space
 * here (an import's serial) is never shown or opened.
 */
data class PillApp(val component: ComponentName, val userSerial: Long) {
    /** As stored: `package/class#serial`. */
    val key: String get() = "${component.flattenToString()}#$userSerial"

    companion object {
        /** A stored [key], or null if it isn't one. */
        fun parse(key: String?): PillApp? {
            if (key == null) return null
            val at = key.lastIndexOf('#')
            if (at <= 0) return null
            val serial = key.substring(at + 1).toLongOrNull() ?: return null
            val component = ComponentName.unflattenFromString(key.substring(0, at)) ?: return null
            return PillApp(component, serial)
        }

        /**
         * A stored [key] written by an install whose main profile had serial [from] (null: not
         * recorded), for this one, whose main profile has serial [to]: mapped as hidden apps
         * are ([HiddenApp.adopt]). Null (forget it) if it can't belong to any profile here or
         * can't be read.
         */
        fun adopt(key: String?, from: Long?, to: Long): String? {
            val app = parse(key) ?: return null
            val serial = LayoutRestore.adoptSerial(app.userSerial, from, to)
            return if (serial == LayoutRestore.NO_PROFILE) null else app.copy(userSerial = serial).key
        }
    }
}
