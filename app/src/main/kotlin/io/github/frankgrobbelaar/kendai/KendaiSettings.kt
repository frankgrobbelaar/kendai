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

/** How a list of books lays them out: rows, or a grid of covers. */
enum class Layout {
    List,
    Covers,
}

/** What a list of books is ordered by. */
enum class SortBy {
    /** Each book's place in its series, as a series' page has them. */
    SeriesOrder,
    /** The book read last first, then those never read; when a book was marked doesn't count. */
    LastRead,
    Title,
    /** The books with no author last. */
    Author,
    /** The book found most recently first. */
    Added,
    /** The book furthest through first, a book finished counting whole. */
    Progress,
}

/**
 * A list's order and layout, and whether it shows the books [finished], as its Sort and view sheet
 * sets them.
 */
data class SortAndView(
    val sort: SortBy = SortBy.Title,
    val layout: Layout = Layout.List,
    val finished: Boolean = true,
)

/**
 * The lists of books that each keep their own sort and view: a group's books, a folder's, an
 * author's, a series' and a kind's, Home's lists on the pages See all opens, and what the search
 * finds, each kept under its [key]. Each starts out as the default sort and view Settings sets
 * ([Default]), or as it starts of its own ([startFrom]).
 */
enum class BookList(internal val key: String, val default: SortAndView = SortAndView()) {
    Groups("groups"),
    Folders("folders"),
    Authors("authors"),
    /** A series' page, in the series' own order until another is chosen. */
    Series("series", SortAndView(sort = SortBy.SeriesOrder)),
    Kinds("kinds"),
    ContinueReading("continue_reading", SortAndView(SortBy.LastRead, Layout.Covers)),
    RecentlyAdded("recently_added", SortAndView(SortBy.Added, Layout.Covers)),
    Search("search"),
    /**
     * No list of its own, but the sort and view the others start as, as Settings › Library sets.
     */
    Default("default");

    /**
     * Where it starts out, given where the lists start ([lists], as [Default] is set): Home's
     * lists' pages as Home lists them, and a series' page in the series' order, laid out as the
     * others.
     */
    internal fun startFrom(lists: SortAndView): SortAndView =
        when (this) {
            ContinueReading,
            RecentlyAdded,
            Default -> default
            Series -> lists.copy(sort = SortBy.SeriesOrder)
            else -> lists
        }

    /** The orders its sheet offers: a series' own on a series' page alone. */
    val sorts: List<SortBy>
        get() = if (this == Series) SortBy.entries else SortBy.entries - SortBy.SeriesOrder

    /**
     * Whether its sheet offers to hide the books finished: not on Continue reading's page, which
     * has none, nor in the search, whose status filter does it.
     */
    val hidesFinished: Boolean
        get() = this != ContinueReading && this != Search
}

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
 * which keep the screen on, what a tap at each side of the page does, and whether the volume keys
 * turn pages.
 */
data class ReadingDefaults(
    /** The kinds that scroll rather than turn pages, unless a book is set otherwise. */
    val scrolling: Set<ReadingKind> = setOf(ReadingKind.Pdfs),
    /** The kinds that keep the screen on while they're open: guides, read beside a game. */
    val screenOn: Set<ReadingKind> = setOf(ReadingKind.Guides),
    /** The volume keys turn pages, as an e-ink reader's page-turn buttons do. */
    val volumeTurnsPages: Boolean = true,
    /** What a tap at each side of the page does, in every reader. */
    val tapSides: TapSides = TapSides.Sides,
    /**
     * Whether a wide page, as a comic's double page, shows a half at a time where pages turn one by
     * one, as the page bar chooses for every comic and PDF.
     */
    val splitWide: Boolean = false,
    /** How often an e-ink screen is cleared of what earlier pages leave behind. */
    val fullRefresh: FullRefresh = FullRefresh.Every6,
)

/**
 * How often an e-ink screen is cleared of what earlier pages leave behind, by a full refresh: every
 * so many [pages] turned, or never.
 */
enum class FullRefresh(val pages: Int?) {
    Off(null),
    Every3(3),
    Every6(6),
    Every12(12),
}

/** What a tap at each side of the page does; a tap in the middle shows the bars. */
enum class TapSides {
    /** Each side turns the page its way: in a book read left to right, the left goes back. */
    Sides,
    /** Each side turns the page the other way: in a book read left to right, the left goes on. */
    Reversed,
    /** Either side goes on, for reading with one hand; a swipe still goes back. */
    BothOn,
    /** Neither turns: a tap anywhere shows the bars, and swipes and keys turn pages. */
    Neither,
}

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
    /** How each list of books is sorted and laid out; every list has its own. */
    val lists: Map<BookList, SortAndView> = BookList.entries.associateWith { it.default },
    val reading: ReadingLook = ReadingLook(),
    val defaults: ReadingDefaults = ReadingDefaults(),
    val readAloud: ReadAloudChoices = ReadAloudChoices(),
    /** Asking GitHub once a day for a new version. */
    val checkUpdates: Boolean = true,
    /** When kendai last asked GitHub, in milliseconds since the epoch; 0 if never. */
    val lastUpdateCheck: Long = 0,
    /** Whether Home's card offering to add a server was turned down with Not now. */
    val serverOfferDeclined: Boolean = false,
    /** Whether the reader has shown where to tap to turn pages, as it does once in e-ink. */
    val tapZonesSeen: Boolean = false,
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
                    lists = listsOf(prefs),
                    reading = readingOf(prefs),
                    defaults = defaultsOf(prefs),
                    readAloud = readAloudOf(prefs),
                    checkUpdates = prefs[CHECK_UPDATES] ?: true,
                    serverOfferDeclined = prefs[SERVER_OFFER_DECLINED] ?: false,
                    tapZonesSeen = prefs[TAP_ZONES_SEEN] ?: false,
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

    /** Orders [list] by [sort], if it's one of the orders [list] offers. */
    suspend fun setSort(list: BookList, sort: SortBy) {
        if (sort in list.sorts) store.edit { it[sortKeyOf(list)] = sort.name }
    }

    suspend fun setLayout(list: BookList, layout: Layout) {
        store.edit { it[layoutKeyOf(list)] = layout.name }
    }

    /** Shows the books finished in [list], or hides them, if it offers to. */
    suspend fun setShowFinished(list: BookList, show: Boolean) {
        if (list.hidesFinished) store.edit { it[finishedKeyOf(list)] = show }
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

    suspend fun setTapSides(sides: TapSides) {
        store.edit { it[TAP_SIDES] = sides.name }
    }

    suspend fun setSplitWide(on: Boolean) {
        store.edit { it[SPLIT_WIDE] = on }
    }

    suspend fun setFullRefresh(refresh: FullRefresh) {
        store.edit { it[FULL_REFRESH] = refresh.name }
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

    /** Stops the reader showing where to tap to turn pages. */
    suspend fun sawTapZones() {
        store.edit { it[TAP_ZONES_SEEN] = true }
    }

    suspend fun updateChecked(at: Long) {
        store.edit { it[LAST_UPDATE_CHECK] = at }
    }

    /**
     * The languages installed that Clean up was last told not to read a scan's text in, by their
     * codes, so the next job doesn't either; one downloaded later is read in, as every one is at
     * first, even one left out before it was removed ([forgetLeftOut]).
     */
    val languagesLeftOut: Flow<Set<String>> =
        store.data.map { it[LANGUAGES_LEFT_OUT].orEmpty() }.distinctUntilChanged()

    suspend fun setLanguagesLeftOut(codes: Set<String>) {
        store.edit { it[LANGUAGES_LEFT_OUT] = codes }
    }

    /** Forgets the language with [code] was left out, as it's removed. */
    suspend fun forgetLeftOut(code: String) {
        store.edit { it[LANGUAGES_LEFT_OUT] = it[LANGUAGES_LEFT_OUT].orEmpty() - code }
    }

    /**
     * How many seconds the reader takes over one of Readium's pages, as the reader has learned it
     * (`Pace`); null until a page has been timed.
     */
    val readingPace: Flow<Double?> = store.data.map { it[READING_PACE] }.distinctUntilChanged()

    /**
     * Keeps the pace as [learning] makes it from the one kept, or from none: in one step, so
     * readers open at once each learn into it, rather than the last to save keeping only its own.
     */
    suspend fun updateReadingPace(learning: (kept: Double?) -> Double) {
        store.edit { it[READING_PACE] = learning(it[READING_PACE]) }
    }

    /** The newer release the last check found, as the updater keeps it; null when there's none. */
    val offer: Flow<String?> = store.data.map { it[OFFER] }.distinctUntilChanged()

    suspend fun setOffer(release: String?) {
        store.edit { if (release == null) it.remove(OFFER) else it[OFFER] = release }
    }

    /** Each list's sort and view, the default first, which the others start from. */
    private fun listsOf(prefs: Preferences): Map<BookList, SortAndView> {
        val default = sortAndViewOf(prefs, BookList.Default, BookList.Default.default)
        return BookList.entries.associateWith { sortAndViewOf(prefs, it, it.startFrom(default)) }
    }

    /** [list]'s sort and view: as it was chosen, or else as it starts, [start]. */
    private fun sortAndViewOf(prefs: Preferences, list: BookList, start: SortAndView): SortAndView =
        SortAndView(
            sort =
                enumOf(prefs[sortKeyOf(list)], start.sort).takeIf { it in list.sorts }
                    ?: start.sort,
            layout = enumOf(prefs[layoutKeyOf(list)], start.layout),
            finished = !list.hidesFinished || (prefs[finishedKeyOf(list)] ?: start.finished),
        )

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
            tapSides = enumOf(prefs[TAP_SIDES], default.tapSides),
            splitWide = prefs[SPLIT_WIDE] ?: default.splitWide,
            fullRefresh = enumOf(prefs[FULL_REFRESH], default.fullRefresh),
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
        val TAP_SIDES = stringPreferencesKey("tap_sides")
        val FULL_REFRESH = stringPreferencesKey("full_refresh")
        val SPLIT_WIDE = booleanPreferencesKey("split_wide")
        val READ_ALOUD_SPEED = doublePreferencesKey("read_aloud_speed")
        val READING_PACE = doublePreferencesKey("reading_pace")

        /** Each language's voice is kept under this and the language's code. */
        const val VOICE = "read_aloud_voice_"
        val CHECK_UPDATES = booleanPreferencesKey("check_updates")
        val SERVER_OFFER_DECLINED = booleanPreferencesKey("server_offer_declined")
        val TAP_ZONES_SEEN = booleanPreferencesKey("tap_zones_seen")
        val LAST_UPDATE_CHECK = longPreferencesKey("last_update_check")
        val OFFER = stringPreferencesKey("update_offer")
        val LANGUAGES_LEFT_OUT = stringSetPreferencesKey("recognition_left_out")

        /** Where each list's choices are kept: the folder view's as they always were. */
        fun sortKeyOf(list: BookList) = stringPreferencesKey("${list.key}_sort")

        fun layoutKeyOf(list: BookList) = stringPreferencesKey("${list.key}_layout")

        fun finishedKeyOf(list: BookList) = booleanPreferencesKey("${list.key}_finished")

        /** The smallest and largest text sizes the reader offers, in sp. */
        const val SMALLEST = 12
        const val LARGEST = 32
    }
}
