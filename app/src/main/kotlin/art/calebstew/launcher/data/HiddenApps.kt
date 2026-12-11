package art.calebstew.launcher.data

/**
 * An app hidden from the drawer (#120): its package in the profile with serial number
 * [userSerial]. Serials survive reboots (a [android.os.UserHandle] doesn't have to), so this is
 * what is stored ([LauncherSettings.hiddenApps], as [key]).
 *
 * Hiding only declutters the drawer's grid: icons already on home, in the dock or in folders
 * stay, search may still find it ([LauncherSettings.showHiddenInSearch]), and it isn't
 * suggested or added to home as a new install. It isn't a privacy feature (private space is);
 * private space apps are never hidden this way ([mayHide]), so none of their names is ever
 * stored outside it or exported.
 */
data class HiddenApp(val packageName: String, val userSerial: Long) {
    /** As stored: `package#serial`, as [LayoutRestore.packageKey]. */
    val key: String get() = LayoutRestore.packageKey(packageName, userSerial)

    companion object {
        /** A stored [key], or null if it isn't one. */
        fun parse(key: String): HiddenApp? {
            val at = key.lastIndexOf('#')
            if (at <= 0) return null
            val serial = key.substring(at + 1).toLongOrNull() ?: return null
            return HiddenApp(key.substring(0, at), serial)
        }

        /**
         * Stored [keys] written by an install whose main profile had serial [from] (null: not
         * recorded), for this one, whose main profile has serial [to]: mapped as a taken-in
         * layout's entries are ([LayoutRestore.adoptSerial]). Entries that can't belong to any
         * profile here, and keys that can't be read, are dropped. Other profiles' entries keep
         * their serials: they apply again if a profile here has that serial.
         */
        fun adopt(keys: Set<String>, from: Long?, to: Long): Set<String> =
            keys.mapNotNullTo(HashSet()) { key ->
                val app = parse(key) ?: return@mapNotNullTo null
                val serial = LayoutRestore.adoptSerial(app.userSerial, from, to)
                if (serial == LayoutRestore.NO_PROFILE) null else app.copy(userSerial = serial).key
            }
    }
}

/**
 * Whether an app of profile [kind] may be hidden from the drawer: personal and work apps.
 * Never private space (it has its own lock, and its names must not be stored outside it),
 * nor a profile whose kind isn't known (it might be private space): the same rule as for
 * placing on home ([mayPlaceOnHome]).
 */
fun mayHide(profile: ProfileInfo?, isMainProfile: Boolean = false): Boolean = mayPlaceOnHome(profile, isMainProfile)

/**
 * Whether [app] counts as hidden, given whether its (package, profile) [isStored] as hidden
 * and its profile [kind]. Never a private space app: hiding never changes what private
 * space shows.
 */
fun isHiddenApp(kind: ProfileKind, isStored: Boolean): Boolean = isStored && kind != ProfileKind.Private

/**
 * The suggestions to show: [ranked] packages (best first) of [apps] that [maySuggest], not
 * [blocked] (*Don't suggest app*) and not hidden from the drawer ([isHidden]).
 */
fun <T> rankedSuggestions(
    ranked: List<String>,
    apps: List<T>,
    packageOf: (T) -> String,
    maySuggest: (T) -> Boolean,
    blocked: Set<String>,
    isHidden: (T) -> Boolean,
): List<T> {
    val byPackage = apps.filter { maySuggest(it) && !isHidden(it) }.associateBy(packageOf)
    return ranked.asSequence().filterNot { it in blocked }.mapNotNull(byPackage::get).toList()
}

/** The packages the predictor may rank: [apps] that [maySuggest], unless hidden from the drawer ([isHidden]). */
fun <T> suggestionCandidates(apps: List<T>, packageOf: (T) -> String, maySuggest: (T) -> Boolean, isHidden: (T) -> Boolean): Set<String> =
    apps.filter { maySuggest(it) && !isHidden(it) }.mapTo(HashSet(), packageOf)
