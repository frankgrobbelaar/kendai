package io.github.frankgrobbelaar.kendai.library

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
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
    fun `0_10_0's database keeps its books, each of them read whole`() = runTest {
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

        /** Where Room writes the database's schema for each version, from the app's folder. */
        val SCHEMAS = File("schemas/io.github.frankgrobbelaar.kendai.library.LibraryDatabase")

        /** How a schema names the table it makes. */
        const val TABLE_NAME = "\${TABLE_NAME}"

        /** Readium's locator for Moby-Dick's first chapter, as JSON. */
        const val LOCATOR = """{"href": "OEBPS/ch1.xhtml", "type": "application/xhtml+xml"}"""
    }
}
