package io.github.frankgrobbelaar.kendai

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** Light or dark: as the device is, or always one of them. */
enum class Theme {
    System,
    Light,
    Dark,
}

/** E-ink mode: on by itself on an e-ink reader, or always on, or always off. */
enum class EinkMode {
    Automatic,
    On,
    Off,
}

/** How a library view lays out its books: rows, or a grid of covers. */
enum class Layout {
    List,
    Covers,
}

/** What a library view orders its books by. */
enum class SortBy {
    Title,
    Author,
    Added,
}

/** A library view's order and layout, as its Sort and view sheet sets them. */
data class SortAndView(val sort: SortBy = SortBy.Title, val layout: Layout = Layout.List)

/** A book page's colours, as docs/design.md names them. */
enum class ReadingTheme {
    Paper,
    Sepia,
    Dusk,
    Night,
}

/** The typefaces reflowed books can be read in, all bundled with kendai. */
enum class ReadingFont {
    Literata,
    AtkinsonHyperlegible,
    PlexSerif,
}

/** Room between lines of a book's text. */
enum class Spacing {
    Tight,
    Normal,
    Loose,
}

/** Room around a book's text. */
enum class Margins {
    Narrow,
    Normal,
    Wide,
}

/** How reflowed books look: one look for every book, chosen in the reader's Appearance sheet. */
data class ReadingLook(
    val theme: ReadingTheme = ReadingTheme.Paper,
    /** The theme the night button goes back to. */
    val dayTheme: ReadingTheme = ReadingTheme.Paper,
    val font: ReadingFont = ReadingFont.Literata,
    /** The text's size, in sp at Android's normal font size. */
    val size: Int = 17,
    val spacing: Spacing = Spacing.Normal,
    val margins: Margins = Margins.Normal,
    val justify: Boolean = true,
)

/** The kinds of book Settings › Reading defaults chooses for, by the reader that shows them. */
enum class ReadingKind {
    /** EPUB, FB2 and Kindle books. */
    Books,
    Comics,
    /** Plain-text guides, which always scroll. */
    Guides,
    Pdfs,
}

/**
 * How books start out and are read, as Settings › Reading defaults chooses: which kinds scroll and
 * which keep the screen on, and whether the volume keys turn pages.
 */
data class ReadingDefaults(
    /** The kinds that scroll rather than turn pages, unless a book is set otherwise. */
    val scrolling: Set<ReadingKind> = setOf(ReadingKind.Pdfs),
    /** The kinds that keep the screen on while they're open: guides, read beside a game. */
    val screenOn: Set<ReadingKind> = setOf(ReadingKind.Guides),
    /** The volume keys turn pages, as an e-ink reader's page-turn buttons do. */
    val volumeTurnsPages: Boolean = true,
)

/**
 * How books are read aloud: the speed, 1 being the voice's own, and the voice chosen for each
 * language, by its language's code, such as "en".
 */
data class ReadAloudChoices(val speed: Double = 1.0, val voices: Map<String, String> = emptyMap())

/** What Settings lets you choose. */
data class Choices(
    val theme: Theme = Theme.System,
    /** The wallpaper's colours instead of Washi's. */
    val dynamicColor: Boolean = false,
    val einkMode: EinkMode = EinkMode.Automatic,
    /** The folder view's; each view keeps its own. */
    val folders: SortAndView = SortAndView(),
    val reading: ReadingLook = ReadingLook(),
    val defaults: ReadingDefaults = ReadingDefaults(),
    val readAloud: ReadAloudChoices = ReadAloudChoices(),
    /** Asking GitHub once a day for a new version. */
    val checkUpdates: Boolean = true,
    /** When kendai last asked GitHub, in milliseconds since the epoch; 0 if never. */
    val lastUpdateCheck: Long = 0,
    /** Whether Home's card offering to add a server was turned down with Not now. */
    val serverOfferDeclined: Boolean = false,
)

/** Kendai's own choices, kept on the device. */
class KendaiSettings(private val store: DataStore<Preferences>) {

    val choices: Flow<Choices> =
        store.data
            .map { prefs ->
                Choices(
                    theme = Theme.entries.find { it.name == prefs[THEME] } ?: Theme.System,
                    dynamicColor = prefs[DYNAMIC_COLOR] ?: false,
                    einkMode =
                        EinkMode.entries.find { it.name == prefs[EINK_MODE] } ?: EinkMode.Automatic,
                    folders =
                        SortAndView(
                            sort =
                                SortBy.entries.find { it.name == prefs[FOLDERS_SORT] }
                                    ?: SortBy.Title,
                            layout =
                                Layout.entries.find { it.name == prefs[FOLDERS_LAYOUT] }
                                    ?: Layout.List,
                        ),
                    reading = readingOf(prefs),
                    defaults = defaultsOf(prefs),
                    readAloud = readAloudOf(prefs),
                    checkUpdates = prefs[CHECK_UPDATES] ?: true,
                    serverOfferDeclined = prefs[SERVER_OFFER_DECLINED] ?: false,
                    lastUpdateCheck = prefs[LAST_UPDATE_CHECK] ?: 0,
                )
            }
            .distinctUntilChanged()

    suspend fun setTheme(theme: Theme) {
        store.edit { it[THEME] = theme.name }
    }

    suspend fun setDynamicColor(on: Boolean) {
        store.edit { it[DYNAMIC_COLOR] = on }
    }

    suspend fun setEinkMode(mode: EinkMode) {
        store.edit { it[EINK_MODE] = mode.name }
    }

    suspend fun setFoldersSort(sort: SortBy) {
        store.edit { it[FOLDERS_SORT] = sort.name }
    }

    suspend fun setFoldersLayout(layout: Layout) {
        store.edit { it[FOLDERS_LAYOUT] = layout.name }
    }

    /** Sets the reading theme; a day theme is also the one the night button goes back to. */
    suspend fun setReadingTheme(theme: ReadingTheme) {
        store.edit {
            it[READING_THEME] = theme.name
            if (theme != ReadingTheme.Night) it[READING_DAY_THEME] = theme.name
        }
    }

    /** Night, or back from it to the day theme. */
    suspend fun toggleNight() {
        store.edit {
            val look = readingOf(it)
            it[READING_THEME] =
                if (look.theme == ReadingTheme.Night) look.dayTheme.name
                else ReadingTheme.Night.name
        }
    }

    suspend fun setReadingFont(font: ReadingFont) {
        store.edit { it[READING_FONT] = font.name }
    }

    /**
     * The text a size larger, or smaller for negative [steps]. The step is taken from the stored
     * size, so quick taps each count.
     */
    suspend fun stepReadingSize(steps: Int) {
        store.edit {
            val size = it[READING_SIZE] ?: ReadingLook().size
            it[READING_SIZE] = (size + steps).coerceIn(SMALLEST, LARGEST)
        }
    }

    suspend fun setReadingSpacing(spacing: Spacing) {
        store.edit { it[READING_SPACING] = spacing.name }
    }

    suspend fun setReadingMargins(margins: Margins) {
        store.edit { it[READING_MARGINS] = margins.name }
    }

    suspend fun setReadingJustify(justify: Boolean) {
        store.edit { it[READING_JUSTIFY] = justify }
    }

    /** Books of [kind] start out scrolling, or turning pages; each can still be set otherwise. */
    suspend fun setScrolling(kind: ReadingKind, scroll: Boolean) =
        choose(READING_SCROLLING, ReadingDefaults().scrolling, kind, scroll)

    /** Books of [kind] keep the screen on while they're open, or let it turn itself off. */
    suspend fun setScreenOn(kind: ReadingKind, on: Boolean) =
        choose(READING_SCREEN_ON, ReadingDefaults().screenOn, kind, on)

    suspend fun setVolumeTurnsPages(on: Boolean) {
        store.edit { it[VOLUME_TURNS_PAGES] = on }
    }

    /** Puts [kind] in the kinds kept under [key], which start out as [default], or takes it out. */
    private suspend fun choose(
        key: Preferences.Key<Set<String>>,
        default: Set<ReadingKind>,
        kind: ReadingKind,
        chosen: Boolean,
    ) {
        store.edit { prefs ->
            val kinds = prefs[key]?.let(::kindsOf) ?: default
            prefs[key] = (if (chosen) kinds + kind else kinds - kind).map { it.name }.toSet()
        }
    }

    suspend fun setReadAloudSpeed(speed: Double) {
        store.edit { it[READ_ALOUD_SPEED] = speed }
    }

    /** Chooses [voice] for books in [language], a language's code such as "en". */
    suspend fun setVoice(language: String, voice: String) {
        store.edit { it[stringPreferencesKey(VOICE + language)] = voice }
    }

    suspend fun setCheckUpdates(on: Boolean) {
        store.edit { it[CHECK_UPDATES] = on }
    }

    /** Stops Home offering to add a server. */
    suspend fun declineServerOffer() {
        store.edit { it[SERVER_OFFER_DECLINED] = true }
    }

    suspend fun updateChecked(at: Long) {
        store.edit { it[LAST_UPDATE_CHECK] = at }
    }

    /** The newer release the last check found, as the updater keeps it; null when there's none. */
    val offer: Flow<String?> = store.data.map { it[OFFER] }.distinctUntilChanged()

    suspend fun setOffer(release: String?) {
        store.edit { if (release == null) it.remove(OFFER) else it[OFFER] = release }
    }

    private fun readingOf(prefs: Preferences): ReadingLook {
        val default = ReadingLook()
        return ReadingLook(
            theme = enumOf(prefs[READING_THEME], default.theme),
            dayTheme = enumOf(prefs[READING_DAY_THEME], default.dayTheme),
            font = enumOf(prefs[READING_FONT], default.font),
            size = prefs[READING_SIZE] ?: default.size,
            spacing = enumOf(prefs[READING_SPACING], default.spacing),
            margins = enumOf(prefs[READING_MARGINS], default.margins),
            justify = prefs[READING_JUSTIFY] ?: default.justify,
        )
    }

    private fun defaultsOf(prefs: Preferences): ReadingDefaults {
        val default = ReadingDefaults()
        return ReadingDefaults(
            scrolling = prefs[READING_SCROLLING]?.let(::kindsOf) ?: default.scrolling,
            screenOn = prefs[READING_SCREEN_ON]?.let(::kindsOf) ?: default.screenOn,
            volumeTurnsPages = prefs[VOLUME_TURNS_PAGES] ?: default.volumeTurnsPages,
        )
    }

    /** The kinds [names] names; a name kendai no longer knows is left out. */
    private fun kindsOf(names: Set<String>): Set<ReadingKind> =
        ReadingKind.entries.filter { it.name in names }.toSet()

    private fun readAloudOf(prefs: Preferences) =
        ReadAloudChoices(
            speed = prefs[READ_ALOUD_SPEED] ?: ReadAloudChoices().speed,
            voices =
                prefs
                    .asMap()
                    .entries
                    .mapNotNull { (key, value) ->
                        if (key.name.startsWith(VOICE)) key.name.removePrefix(VOICE) to "$value"
                        else null
                    }
                    .toMap(),
        )

    private inline fun <reified E : Enum<E>> enumOf(name: String?, default: E): E =
        enumValues<E>().find { it.name == name } ?: default

    private companion object {
        val THEME = stringPreferencesKey("theme")
        val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        val EINK_MODE = stringPreferencesKey("eink_mode")
        val FOLDERS_SORT = stringPreferencesKey("folders_sort")
        val FOLDERS_LAYOUT = stringPreferencesKey("folders_layout")
        val READING_THEME = stringPreferencesKey("reading_theme")
        val READING_DAY_THEME = stringPreferencesKey("reading_day_theme")
        val READING_FONT = stringPreferencesKey("reading_font")
        val READING_SIZE = intPreferencesKey("reading_size")
        val READING_SPACING = stringPreferencesKey("reading_spacing")
        val READING_MARGINS = stringPreferencesKey("reading_margins")
        val READING_JUSTIFY = booleanPreferencesKey("reading_justify")
        val READING_SCROLLING = stringSetPreferencesKey("reading_scrolling")
        val READING_SCREEN_ON = stringSetPreferencesKey("reading_screen_on")
        val VOLUME_TURNS_PAGES = booleanPreferencesKey("volume_turns_pages")
        val READ_ALOUD_SPEED = doublePreferencesKey("read_aloud_speed")

        /** Each language's voice is kept under this and the language's code. */
        const val VOICE = "read_aloud_voice_"
        val CHECK_UPDATES = booleanPreferencesKey("check_updates")
        val SERVER_OFFER_DECLINED = booleanPreferencesKey("server_offer_declined")
        val LAST_UPDATE_CHECK = longPreferencesKey("last_update_check")
        val OFFER = stringPreferencesKey("update_offer")

        /** The smallest and largest text sizes the reader offers, in sp. */
        const val SMALLEST = 12
        const val LARGEST = 32
    }
}
