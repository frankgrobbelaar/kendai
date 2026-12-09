package io.github.frankgrobbelaar.kendai.books

import java.io.File
import java.nio.charset.Charset

/**
 * Guides written for the tests as players write them for sites such as GameFAQs: fixed-width text,
 * its contents near the top, sections marked by codes or headings, and pictures drawn in symbols.
 * None is downloaded.
 */
internal object SampleGuides {
    /**
     * A walkthrough whose contents list codes, as [WLK03], each heading its section further on,
     * with [turns] lines of turns in two of its chapters, to make it as long as a guide gets.
     */
    fun starfall(turns: Int = 40): String =
        listOf(STARFALL_TOP, basics(turns), docks(turns), STARFALL_REST).joinToString("\n")

    /** A FAQ whose contents list its sections' titles, without codes. */
    val oceans =
        """
        OCEANS OF RUST - FAQ AND WALKTHROUGH
        Written by Tidewright

        TABLE OF CONTENTS

        1. Introduction
        2. Controls
        3. Walkthrough
        4. Secrets

        ==============================
        1. INTRODUCTION
        ==============================
        Oceans of Rust is a salvage game set on a drowned coast. You pilot a
        small tug and pull wrecks back to the harbour for parts.

        ==============================
        2. CONTROLS
        ==============================
        Left stick steers the tug. Hold R to winch a wreck closer, and tap A
        to drop the anchor in a storm.

        ==============================
        3. WALKTHROUGH
        ==============================
        Start by towing the three skiffs south of the harbour. Each one pays
        for a better winch.

        ==============================
        4. SECRETS
        ==============================
        The lighthouse keeper sells a brass compass after the second storm.
        """
            .trimIndent()

    /** Notes whose headings are underlined, the chapters with "=" and the rooms with "-". */
    val dungeon =
        """
        Notes on the Old Dungeon, as I found it.

        THE CELLAR
        ==========
        Rats in every corner. Take the lantern from the shelf.

        WINE RACKS
        ----------
        The third rack swings open onto a stair.

        THE TOWER
        =========
        A long climb. The guards change every two minutes.

        GUARD ROOM
        ----------
        The key hangs by the door.
        """
            .trimIndent()

    /** A letter, with nothing in it to find sections from. */
    val letter =
        """
        Dear Sam,

        Thanks for the walkthrough you sent. I got past the lighthouse at last,
        and the marsh after it was easier than I thought.

        See you on Saturday,
        Alex
        """
            .trimIndent()

    /** [text] written to [file] in [charset], with Windows' CR LF line breaks if [windows]. */
    fun write(
        file: File,
        text: String,
        charset: Charset = Charsets.UTF_8,
        windows: Boolean = false,
    ): File {
        file.parentFile?.mkdirs()
        file.writeText(if (windows) text.replace("\n", "\r\n") else text, charset)
        return file
    }

    private fun basics(turns: Int): String =
        BASICS +
            (1..turns).joinToString("\n", prefix = "\n") { turn ->
                " Turn $turn: move the ${UNITS[turn % UNITS.size]} to the " +
                    "${PLACES[turn % PLACES.size]} and hold there."
            }

    private fun docks(turns: Int): String =
        DOCKS +
            (1..turns).joinToString("\n", prefix = "\n") { turn ->
                " Crate $turn: carry it to the ${PLACES[turn % PLACES.size]}, then rest."
            }

    private val UNITS = listOf("Lamplighter", "Diver", "Harpooner", "Cartographer")
    private val PLACES = listOf("east pier", "north quay", "net sheds", "fish market", "bell tower")

    private val STARFALL_TOP =
        """
        ================================================================================
                            STARFALL TACTICS - COMPLETE WALKTHROUGH
                               Version 1.4    by Lantern_Keeper
        ================================================================================

        To find a part of this guide quickly, search for its code in brackets, such as
        [WLK03], with your browser's Find.

        --------------------------------------------------------------------------------
        TABLE OF CONTENTS
        --------------------------------------------------------------------------------
          [INT00] Introduction
          [WLK01] Basics
          [WLK02] The Docks
          [WLK03] The Sunken Archive
          [WLK04] Glass Marshes
          [BOS01] Bosses
          [ITM01] Items

        ================================================================================
        [INT00] INTRODUCTION
        ================================================================================

        Starfall Tactics is a turn-based strategy game about a lighthouse crew who
        keep the lamps of a drowned city lit through one long night. This guide goes
        through every chapter in order, with the bosses and the items after them.
        """
            .trimIndent()

    private val BASICS =
        """

        ================================================================================
        [WLK01] BASICS
        ================================================================================

        Each unit moves, then acts. Lamps light the tiles around them, and nothing can
        attack a unit standing in the light. Here's a safe opening for the first map:
        """
            .trimIndent()

    private val DOCKS =
        """

        ================================================================================
        [WLK02] CHAPTER 2: THE DOCKS
        ================================================================================

        The docks are mostly crates. Clear a path to the harbour master's hut first.
        """
            .trimIndent()

    private val STARFALL_REST =
        """

        [WLK03] CHAPTER 3: THE SUNKEN ARCHIVE
        ------------------------------------------
         From the docks, head north past the
         lantern posts. The archive door opens
         only once all three are lit:

                [*]-----[*]-----[*]
                 |       |       |
                WEST   CENTRE   EAST

         Light WEST first, then EAST, and CENTRE
         last. Inside, take the Tide Key from the
         chest left of the stairs before the
         water rises (about 90 seconds).

         3.1  THE FLOODED HALL
         ---------------------
         The hall floods in three stages. Stand
         on the raised tiles and use the Tide Key
         on each gate to lower the water:

           +--------+     +--------+
           | GATE A |---->| GATE B |
           +--------+     +--------+
                |              |
                v              v
            [ chest ]     [ stairs ]

         Gate A first: the chest behind it holds
         the Lantern Lens (see [ITM01]).

         3.2  THE ARCHIVIST
         ------------------
         Boss fight. See [BOS01] for the full
         strategy. Short version: stay out of
         the ink pools and hit the lamps.

        ================================================================================
        [WLK04] CHAPTER 4: GLASS MARSHES
        ================================================================================

         The Tide Key from [WLK03] also opens the
         sluice gate at the far end of the marsh.

        ================================================================================
        [BOS01] BOSSES
        ================================================================================

         THE ARCHIVIST
         -------------
         She is weak to light, and the room is dark. Bring two lanterns.

        ================================================================================
        [ITM01] ITEMS
        ================================================================================

         TIDE KEY  (key item)  found in [WLK03]
         Opens the archive gates and the sluice.

         LANTERN LENS  (key item)  found in [WLK03]
         Doubles the light of one lamp.

        Copyright 2026 Lantern_Keeper. This guide may be shared as long as it's whole.
        """
            .trimIndent()
}
