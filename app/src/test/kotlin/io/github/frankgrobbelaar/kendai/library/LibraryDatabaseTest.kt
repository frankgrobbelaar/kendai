package io.github.frankgrobbelaar.kendai.library

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import io.github.frankgrobbelaar.kendai.files.parentOf
import io.github.frankgrobbelaar.kendai.places.PlaceEntity
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Kendai's database as an older kendai left it, opened by this one: Room migrates it to the version
 * this kendai's is, and checks it's what this kendai's would be, as it does on a device.
 */
@RunWith(RobolectricTestRunner::class)
class LibraryDatabaseTest {
    private val application = RuntimeEnvironment.getApplication()

    @After
    fun forget() {
        application.deleteDatabase(NAME)
    }

    @Test
    fun `the books under a path are counted through the copies' key, whatever their names`() =
        runTest {
            // Asked on Room's threads, and while the plans are asked for.
            val asked = CopyOnWriteArrayList<Pair<String, List<Any?>>>()
            val database =
                Room.inMemoryDatabaseBuilder(application, LibraryDatabase::class.java)
                    .setQueryCallback(
                        { sql, args -> if (sql.startsWith("SELECT COUNT")) asked += sql to args },
                        Runnable::run,
                    )
                    .build()
            try {
                val library = database.library()
                val paths =
                    listOf(
                        "server:nas/\uD83D\uDCDA Comics/Nemo.cbz",
                        "server:nas/Books/Typee.epub",
                        "server:nasty/Dune.epub",
                    )
                for (path in paths) library.putCopy(CopyEntity(path, path, parentOf(path), 1, 1))

                assertEquals(2, library.booksUnder("server:nas/"))
                assertEquals(2, library.countUnder("server:nas/").first())

                val plans = asked.map { (sql, args) -> planOf(database, sql, args) }
                assertTrue(plans.size >= 2)
                for (plan in plans) assertTrue(plan, "(path>? AND path<?)" in plan)
            } finally {
                database.close()
            }
        }

    /** How SQLite goes about answering [sql] asked with [args]. */
    private fun planOf(database: LibraryDatabase, sql: String, args: List<Any?>): String =
        database.openHelper.writableDatabase
            .query("EXPLAIN QUERY PLAN $sql", args.toTypedArray())
            .use { cursor ->
                generateSequence { cursor.takeIf { it.moveToNext() }?.getString(DETAIL) }
                    .joinToString("; ")
            }

    @Test
    fun `0_8_0's database keeps its books, places and bookmarks, and has no highlights yet`() =
        runTest {
            databaseAt(version = 5).use { old ->
                old.execSQL("INSERT INTO folders (path, addedAt) VALUES ('/Books', 1)")
                old.execSQL(
                    "INSERT INTO books (fingerprint, title, author, series, seriesIndex, format, " +
                        "kind, size, addedAt, hasCover, excerpt) VALUES ('moby', 'Moby-Dick', " +
                        "'Herman Melville', '', NULL, 'Epub', 'Book', 1000, 2, 1, '')"
                )
                old.execSQL(
                    "INSERT INTO copies (path, fingerprint, folder, size, modified) " +
                        "VALUES ('/Books/moby.epub', 'moby', '/Books', 1000, 3)"
                )
                old.execSQL(
                    "INSERT INTO places (fingerprint, locator, progression, savedAt) " +
                        "VALUES ('moby', '$LOCATOR', 0.5, 4)"
                )
                old.execSQL(
                    "INSERT INTO bookmarks (id, fingerprint, locator, progression, excerpt, name, " +
                        "madeAt) VALUES ('mark-1', 'moby', '$LOCATOR', 0.5, 'Call me Ishmael.', " +
                        "'', 5)"
                )
            }

            val database =
                Room.databaseBuilder(application, LibraryDatabase::class.java, NAME).build()
            try {
                val shelved = database.library().recentlyAdded(limit = 10).first()
                assertEquals(
                    listOf("Moby-Dick" to "/Books/moby.epub"),
                    shelved.map {
                        it.book.title to it.path
                    },
                )
                assertEquals(0.5, database.places().place("moby")?.progression)
                assertEquals(
                    listOf("Call me Ishmael."),
                    database.marks().bookmarkList("moby").map { it.excerpt },
                )
                assertEquals(emptyList<Any>(), database.marks().highlightList("moby"))
            } finally {
                database.close()
            }
        }

    @Test
    fun `0_9_0's database keeps its books, each of them read whole`() = runTest {
        databaseAt(version = 6).use { old ->
            old.execSQL(
                "INSERT INTO books (fingerprint, title, author, series, seriesIndex, format, " +
                    "kind, size, addedAt, hasCover, excerpt) VALUES ('moby', 'Moby-Dick', " +
                    "'Herman Melville', '', NULL, 'Epub', 'Book', 1000, 2, 1, '')"
            )
        }

        val database = Room.databaseBuilder(application, LibraryDatabase::class.java, NAME).build()
        try {
            assertEquals(listOf("moby"), database.library().wholeFingerprints())
        } finally {
            database.close()
        }
    }

    @Test
    fun `0_21_0's database keeps its books and places, and has no groups yet`() = runTest {
        databaseAt(version = 7).use { old ->
            old.execSQL("INSERT INTO folders (path, addedAt) VALUES ('/Books', 1)")
            old.execSQL(
                "INSERT INTO books (fingerprint, title, author, series, seriesIndex, format, " +
                    "kind, size, addedAt, hasCover, excerpt, partial) VALUES ('moby', " +
                    "'Moby-Dick', 'Herman Melville', '', NULL, 'Epub', 'Book', 1000, 2, 1, " +
                    "'', 0)"
            )
            old.execSQL(
                "INSERT INTO copies (path, fingerprint, folder, size, modified) " +
                    "VALUES ('/Books/moby.epub', 'moby', '/Books', 1000, 3)"
            )
            old.execSQL(
                "INSERT INTO places (fingerprint, locator, progression, savedAt) " +
                    "VALUES ('moby', '$LOCATOR', 0.5, 4)"
            )
        }

        val database = Room.databaseBuilder(application, LibraryDatabase::class.java, NAME).build()
        try {
            val moby = database.library().books().first().single()
            assertEquals("Moby-Dick" to "/Books/moby.epub", moby.book.title to moby.path)
            assertEquals(0.5, moby.progression)
            assertEquals(4L, moby.readAt)
            assertEquals(emptyList<Any>(), database.groups().groups().first())
            assertEquals(emptyList<Any>(), database.groups().members().first())
        } finally {
            database.close()
        }
    }

    @Test
    fun `0_22_0's database keeps its books, places and groups, with nothing marked or hidden`() =
        runTest {
            databaseAt(version = 8).use { old ->
                old.execSQL("INSERT INTO folders (path, addedAt) VALUES ('/Books', 1)")
                old.execSQL(
                    "INSERT INTO books (fingerprint, title, author, series, seriesIndex, format, " +
                        "kind, size, addedAt, hasCover, excerpt, partial) VALUES ('moby', " +
                        "'Moby-Dick', 'Herman Melville', '', NULL, 'Epub', 'Book', 1000, 2, 1, " +
                        "'', 0)"
                )
                old.execSQL(
                    "INSERT INTO copies (path, fingerprint, folder, size, modified) " +
                        "VALUES ('/Books/moby.epub', 'moby', '/Books', 1000, 3)"
                )
                old.execSQL(
                    "INSERT INTO places (fingerprint, locator, progression, savedAt) " +
                        "VALUES ('moby', '$LOCATOR', 0.5, 4)"
                )
                old.execSQL(
                    "INSERT INTO groups (id, name, parent, pinned) VALUES ('sea', 'Sea', NULL, 0)"
                )
                old.execSQL("INSERT INTO group_books (groupId, fingerprint) VALUES ('sea', 'moby')")
            }

            val database =
                Room.databaseBuilder(application, LibraryDatabase::class.java, NAME).build()
            try {
                val moby = database.library().books().first().single()
                assertEquals("Moby-Dick" to "/Books/moby.epub", moby.book.title to moby.path)
                assertEquals(ReadingStatus.Reading, moby.status)
                assertEquals(null to false, moby.marked to moby.favourite)
                assertEquals(4L, moby.readAt)
                assertEquals(
                    listOf("sea" to "moby"),
                    database.groups().members().first().map { it.groupId to it.fingerprint },
                )
                assertEquals(emptyList<Any>(), database.states().hiddenBooks().first())
                assertEquals(emptyList<Any>(), database.states().hiddenFolders().first())
            } finally {
                database.close()
            }
        }

    @Test
    fun `0_23_0's database has each book's authors and number, and those that may say more to read`() =
        runTest {
            databaseAt(version = 9).use { old ->
                old.execSQL("INSERT INTO folders (path, addedAt) VALUES ('/Books', 1)")
                for ((fingerprint, details) in OLD_BOOKS) {
                    old.execSQL(
                        "INSERT INTO books (fingerprint, title, author, series, seriesIndex, " +
                            "format, kind, partial, size, addedAt, hasCover, excerpt) VALUES " +
                            "('$fingerprint', $details, 1000, 2, 0, '')"
                    )
                    old.execSQL(
                        "INSERT INTO copies (path, fingerprint, folder, size, modified) " +
                            "VALUES ('/Books/$fingerprint', '$fingerprint', '/Books', 1000, 3)"
                    )
                }
            }

            val database =
                Room.databaseBuilder(application, LibraryDatabase::class.java, NAME).build()
            try {
                val library = database.library()
                assertEquals(
                    listOf(
                        "dune" to "Frank Herbert",
                        "moby" to "Herman Melville",
                        "saga" to "Brian K. Vaughan",
                        // A PDF's authors are parted by semicolons, a comic's by commas.
                        "study" to "Doyle, Arthur Conan",
                        "study" to "Joseph Bell",
                        "watchmen" to "Alan Moore",
                        "watchmen" to "Dave Gibbons",
                    ),
                    library.authors().first().map { it.fingerprint to it.name },
                )
                assertEquals(
                    mapOf("dune" to "2.5", "watchmen" to "1"),
                    library
                        .books()
                        .first()
                        .associate { it.book.fingerprint to it.book.seriesNumber }
                        .filterValues { it.isNotEmpty() },
                )
                // An EPUB with an author can name more, an FB2 without one can name them by a
                // nickname, and a comic's number can be "1A"; a book known in part is read whole
                // anyway.
                assertEquals(listOf("moby", "prutkov", "saga"), library.rereads().sorted())
            } finally {
                database.close()
            }
        }

    @Test
    fun `0_26_0's database keeps its books and authors, with no details edited yet`() = runTest {
        databaseAt(version = 10).use { old ->
            old.execSQL("INSERT INTO folders (path, addedAt) VALUES ('/Books', 1)")
            old.execSQL(
                "INSERT INTO books (fingerprint, title, author, series, seriesIndex, format, " +
                    "kind, partial, size, addedAt, hasCover, excerpt, seriesNumber) VALUES " +
                    "('moby', 'Moby-Dick', 'Herman Melville', 'Sea', 1.0, 'Epub', 'Book', 0, " +
                    "1000, 2, 1, '', '1')"
            )
            old.execSQL(
                "INSERT INTO copies (path, fingerprint, folder, size, modified) " +
                    "VALUES ('/Books/moby.epub', 'moby', '/Books', 1000, 3)"
            )
            old.execSQL(
                "INSERT INTO authors (fingerprint, position, name, sortName) " +
                    "VALUES ('moby', 0, 'Herman Melville', 'Melville, Herman')"
            )
        }

        val database = Room.databaseBuilder(application, LibraryDatabase::class.java, NAME).build()
        try {
            val moby = database.library().books().first().single()
            assertEquals(
                listOf("Moby-Dick", "Herman Melville", "Sea", "1"),
                with(moby.book) { listOf(title, author, series, seriesNumber) },
            )
            assertEquals(1.0, moby.book.seriesIndex)
            assertEquals(null, moby.editedCover)
            assertEquals(emptyList<Any>(), database.edits().editsOf(listOf("moby")))

            val covers = Covers(File(application.filesDir, "covers"))
            Edits(database.edits(), covers).save(listOf(EditEntity("moby", title = "Moby Dick")))
            assertEquals("Moby Dick", database.library().books().first().single().book.title)
            assertEquals(
                listOf("Melville, Herman"),
                database.library().authors().first().map { it.sortName },
            )
        } finally {
            database.close()
        }
    }

    @Test
    fun `0_29_0's database keeps what it knew, each thing changed on this device`() = runTest {
        databaseAt(version = 11).use { old ->
            old.execSQL(
                "INSERT INTO bookmarks (id, fingerprint, locator, progression, excerpt, name, " +
                    "madeAt) VALUES ('call', 'moby', '$LOCATOR', 0.1, 'Call me Ishmael.', '', 5)"
            )
            old.execSQL(
                "INSERT INTO highlights (id, fingerprint, locator, chapter, startsAt, endsAt, " +
                    "progression, colour, note, madeAt, changedAt, removed) VALUES ('whale', " +
                    "'moby', '$LOCATOR', 'c1.xhtml', 3, 9, 0.2, 'Sage', 'Big', 6, 7, 0)"
            )
            old.execSQL(
                "INSERT INTO statuses (fingerprint, status, setAt, retiredFor) " +
                    "VALUES ('moby', 'Finished', 8, NULL)"
            )
            old.execSQL("INSERT INTO favourites (fingerprint) VALUES ('moby')")
            old.execSQL("INSERT INTO hidden_books (fingerprint) VALUES ('typee')")
            old.execSQL(
                "INSERT INTO groups (id, name, parent, pinned) VALUES ('sea', 'Sea', NULL, 1)"
            )
            old.execSQL("INSERT INTO group_books (groupId, fingerprint) VALUES ('sea', 'moby')")
            old.execSQL("INSERT INTO edits (fingerprint, title) VALUES ('moby', 'Moby Dick')")
        }

        val database = Room.databaseBuilder(application, LibraryDatabase::class.java, NAME).build()
        try {
            val bookmark = database.marks().bookmarkList("moby").single()
            // Made is all 0.29.0 knew of a bookmark's changes.
            assertEquals(5L to "", bookmark.changedAt to bookmark.device)
            val highlight = database.marks().highlightList("moby").single()
            assertEquals(7L to "", highlight.changedAt to highlight.device)
            assertEquals(
                listOf(GroupEntity("sea", "Sea", parent = null, pinned = true)),
                database.groups().groups().first(),
            )
            assertEquals(
                listOf(GroupBookEntity("sea", "moby")),
                database.groups().members().first(),
            )
            assertEquals(
                EditEntity("moby", title = "Moby Dick"),
                database.edits().editsOf(listOf("moby")).single(),
            )
            val books = database.syncedBooks()
            assertEquals(
                listOf(StatusEntity("moby", ReadingStatus.Finished, setAt = 8)),
                books.statuses(listOf("moby")),
            )
            assertEquals(listOf(FavouriteEntity("moby")), books.favourites(listOf("moby")))
            assertEquals(listOf(HiddenBookEntity("typee")), books.hidden(listOf("typee")))
            assertEquals(emptyList<Any>(), books.removals(listOf("moby", "typee")))
            assertEquals(emptyList<Any>(), books.devicePlaces(listOf("moby")))
            assertEquals(emptyList<Any>(), database.syncFiles().all())
        } finally {
            database.close()
        }
    }

    @Test
    fun `0_30_0's database keeps its places, with no spot on their pages yet`() = runTest {
        databaseAt(version = 12).use { old ->
            old.execSQL(
                "INSERT INTO places (fingerprint, locator, progression, savedAt) " +
                    "VALUES ('moby', '$LOCATOR', 0.5, 4)"
            )
        }

        val database = Room.databaseBuilder(application, LibraryDatabase::class.java, NAME).build()
        try {
            assertEquals(
                PlaceEntity("moby", LOCATOR, 0.5, savedAt = 4),
                database.places().place("moby"),
            )
        } finally {
            database.close()
        }
    }

    @Test
    fun `0_33_0's database keeps its folders, with none left out of them yet`() = runTest {
        databaseAt(version = 13).use { old ->
            old.execSQL("INSERT INTO folders (path, addedAt) VALUES ('server:nas/Books', 4)")
        }

        val database = Room.databaseBuilder(application, LibraryDatabase::class.java, NAME).build()
        try {
            assertEquals(listOf("server:nas/Books"), database.library().folderList())
            assertEquals(emptyList<String>(), database.library().leftOutList())
        } finally {
            database.close()
        }
    }

    @Test
    fun `0_39_1's database keeps its books' files, with none missing yet`() = runTest {
        databaseAt(version = 14).use { old ->
            old.execSQL("INSERT INTO folders (path, addedAt) VALUES ('/Books', 4)")
            old.execSQL(
                "INSERT INTO copies (path, fingerprint, folder, size, modified) " +
                    "VALUES ('/Books/Moby-Dick.epub', 'moby', '/Books', 1, 2)"
            )
        }

        val database = Room.databaseBuilder(application, LibraryDatabase::class.java, NAME).build()
        try {
            val library = database.library()
            assertEquals(
                listOf(CopyEntity("/Books/Moby-Dick.epub", "moby", "/Books", 1, 2)),
                library.copies(),
            )
            assertEquals(emptyList<ShelvedBook>(), library.missing().first())
        } finally {
            database.close()
        }
    }

    @Test
    fun `a PDF that listed its authors with commas or and has each of them after 0_39_1`() =
        runTest {
            databaseAt(version = 14).use { old ->
                val omens = "Neil Gaiman and Terry Pratchett"
                old.addPdf("omens", omens, omens)
                for (name in ONE_NAME) old.addPdf(name, name, name)
                old.addPdf(
                    "pair",
                    "Gaiman, Neil; Pratchett, Terry",
                    "Gaiman, Neil",
                    "Pratchett, Terry",
                )
            }

            val database =
                Room.databaseBuilder(application, LibraryDatabase::class.java, NAME).build()
            try {
                val authors =
                    database.library().authors().first().groupBy({ it.fingerprint }) { it.name }
                assertEquals(listOf("Neil Gaiman", "Terry Pratchett"), authors["omens"])
                for (name in ONE_NAME) assertEquals(listOf(name), authors[name])
                assertEquals(listOf("Gaiman, Neil", "Pratchett, Terry"), authors["pair"])
            } finally {
                database.close()
            }
        }

    @Test
    fun `0_40_0's database orders its books by when this device saw them read, none ahead of now`() =
        runTest {
            val ahead = Long.MAX_VALUE / 2
            databaseAt(version = 15).use { old ->
                old.execSQL(
                    "INSERT INTO places (fingerprint, locator, progression, savedAt) " +
                        "VALUES ('moby', '$LOCATOR', 0.5, 4), ('typee', '$LOCATOR', 0.5, $ahead)"
                )
                old.execSQL(
                    "INSERT INTO device_places (fingerprint, device, locator, progression, " +
                        "savedAt) VALUES ('omoo', 'tablet', '$LOCATOR', 0.5, $ahead)"
                )
                old.execSQL(
                    "INSERT INTO statuses (fingerprint, status, setAt) VALUES ('omoo', " +
                        "'Reading', 5)"
                )
            }
            val before = System.currentTimeMillis()

            val database =
                Room.databaseBuilder(application, LibraryDatabase::class.java, NAME).build()
            try {
                val places = database.places()
                assertEquals(4L, places.place("moby")?.seenAt)
                assertTrue(places.place("typee")!!.seenAt in before..System.currentTimeMillis())
                assertEquals(ahead, places.placeAnywhere("omoo")?.savedAt)
                assertTrue(places.placeAnywhere("omoo")!!.seenAt <= System.currentTimeMillis())
                val marked = database.syncedBooks().statuses(listOf("omoo")).single()
                assertEquals(5L, marked.seenAt)
            } finally {
                database.close()
            }
        }

    /** A PDF whose Author is [author], which kendai kept as [authors]. */
    private fun SQLiteDatabase.addPdf(fingerprint: String, author: String, vararg authors: String) {
        execSQL(
            "INSERT INTO books (fingerprint, title, author, series, seriesIndex, format, kind, " +
                "size, addedAt, hasCover, excerpt) VALUES (?, 'A PDF', ?, '', NULL, 'Pdf', " +
                "'Book', 1000, 2, 0, '')",
            arrayOf(fingerprint, author),
        )
        authors.forEachIndexed { i, name ->
            execSQL(
                "INSERT INTO authors (fingerprint, position, name, sortName) VALUES (?, ?, ?, '')",
                arrayOf<Any>(fingerprint, i, name),
            )
        }
    }

    /**
     * An empty database as the kendai with database [version] made it, from the schema Room wrote
     * for that version, which is what Room's own MigrationTestHelper reads.
     */
    private fun databaseAt(version: Int): SQLiteDatabase {
        val schema = JSONObject(File(SCHEMAS, "$version.json").readText()).getJSONObject("database")
        val file = application.getDatabasePath(NAME).apply { parentFile?.mkdirs() }
        val database = SQLiteDatabase.openOrCreateDatabase(file, null)
        val entities = schema.getJSONArray("entities")
        for (i in 0 until entities.length()) {
            val entity = entities.getJSONObject(i)
            val table = entity.getString("tableName")
            database.execSQL(entity.getString("createSql").replace(TABLE_NAME, table))
            val indices = entity.optJSONArray("indices") ?: continue
            for (j in 0 until indices.length()) {
                database.execSQL(
                    indices.getJSONObject(j).getString("createSql").replace(TABLE_NAME, table)
                )
            }
        }
        val setUp = schema.getJSONArray("setupQueries")
        for (i in 0 until setUp.length()) database.execSQL(setUp.getString(i))
        database.version = version
        return database
    }

    private companion object {
        const val NAME = "library"

        /** The column of a query plan saying what each step does. */
        const val DETAIL = 3

        /** Where Room writes the database's schema for each version, from the app's folder. */
        val SCHEMAS = File("schemas/io.github.frankgrobbelaar.kendai.library.LibraryDatabase")

        /** How a schema names the table it makes. */
        const val TABLE_NAME = "\${TABLE_NAME}"

        /**
         * Books as 0.23.0 kept them, by their fingerprints: their titles, authors, series, numbers,
         * formats and kinds, and whether they're known only in part.
         */
        val OLD_BOOKS =
            mapOf(
                "moby" to "'Moby-Dick', 'Herman Melville', '', NULL, 'Epub', 'Book', 0",
                "watchmen" to
                    "'Watchmen 1', 'Alan Moore, Dave Gibbons', 'Watchmen', 1.0, 'Cbz', 'Comic', 0",
                "saga" to "'Saga 1A', 'Brian K. Vaughan', 'Saga', NULL, 'Cbz', 'Comic', 0",
                "study" to
                    "'A Study', 'Doyle, Arthur Conan; Joseph Bell', '', NULL, 'Pdf', 'Book', 0",
                "dune" to "'Dune Messiah', 'Frank Herbert', 'Dune', 2.5, 'Fb2', 'Book', 1",
                "notes" to "'Notes', '', '', NULL, 'Txt', 'Guide', 0",
                "prutkov" to "'Fruits of Reflection', '', '', NULL, 'Fb2', 'Book', 0",
            )

        /** PDFs' Authors that name one author, though they hold a comma. */
        val ONE_NAME =
            listOf(
                "Doyle, Arthur Conan",
                "Le Guin, Ursula Kroeber",
                "García Márquez, Gabriel José",
                "Jane Doe, Product Manager",
            )

        /** Readium's locator for Moby-Dick's first chapter, as JSON. */
        const val LOCATOR = """{"href": "OEBPS/ch1.xhtml", "type": "application/xhtml+xml"}"""
    }
}
