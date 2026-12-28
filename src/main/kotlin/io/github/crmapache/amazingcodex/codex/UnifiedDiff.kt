package io.github.crmapache.amazingcodex.codex

import io.github.crmapache.amazingcodex.editor.ChangeRevert

/**
 * The lines of a unified diff that belong to its hunks - the one reading of Codex's patches that the
 * edit card's rebuilt text (see CodexDialect.editInput) and the statistics (see EditLines.ofUnified) share.
 *
 * Inside a hunk a line is read by its first character, whatever follows it: a removed line whose text is
 * "-- a note" arrives as "--- a note", an added "++i;" as "+++i;". Telling those from a file's
 * "---"/"+++" header by their look is what dropped them from the count. So each hunk's header says how
 * many lines it holds, and whatever stands outside every hunk - a file header, a "\ No newline" note, the
 * diff's own trailing newline - is told apart by where it stands rather than by what it looks like.
 * Codex's diffs carry no file headers at all; a diff from elsewhere that does is read just as well.
 */
internal object UnifiedDiff {

    sealed interface Line {
        /** A hunk begins; [newStart] is the number of its first line in the new file. */
        data class Hunk(val newStart: Int) : Line
        data class Added(val text: String) : Line
        data class Removed(val text: String) : Line
        data class Context(val text: String) : Line
    }

    fun lines(diff: String): List<Line> = rows(diff).mapNotNull { row ->
        when (row) {
            is Row.Header -> Line.Hunk(row.newStart)
            is Row.Body -> {
                val text = row.raw.substring(1)
                when (row.raw.first()) {
                    '+' -> Line.Added(text)
                    '-' -> Line.Removed(text)
                    else -> Line.Context(text)
                }
            }
            is Row.Note, Row.CutShort -> null
        }
    }

    /**
     * A unified diff as the hunks [ChangeRevert] undoes and redoes - the same reading as [lines], with the `\ No newline
     * at end of file` notes kept where they stood (a revert gives a file back the last line it ended with by them) and
     * a start of an empty side said as the line the side begins at, the way the CLI's own hunks say it. The panel
     * reads a card's diff into the same hunks (`unifiedPatch` in feed/tools.ts), so the list's revert and a rewind of
     * the same patch agree line for line.
     *
     * No hunks for a diff with none (a file moved and left as it was). Null when a hunk is cut short - fewer lines than
     * its header promised: half a patch undone would be a file nobody wrote.
     */
    fun patch(diff: String): List<ChangeRevert.Hunk>? {
        val hunks = mutableListOf<ChangeRevert.Hunk>()
        var body = mutableListOf<String>()
        for (row in rows(diff)) {
            when (row) {
                is Row.Header -> {
                    body = mutableListOf()
                    hunks += ChangeRevert.Hunk(
                        newStart = if (row.newCount == 0) row.newStart + 1 else row.newStart,
                        lines = body,
                        oldStart = if (row.oldCount == 0) row.oldStart + 1 else row.oldStart,
                    )
                }
                is Row.Body -> body += row.raw
                is Row.Note -> body += row.raw
                Row.CutShort -> return null
            }
        }
        return hunks
    }

    /** What a diff is made of, in its own order and its own words - what [lines] and [patch] are both told from. */
    private sealed interface Row {
        data class Header(val oldStart: Int, val oldCount: Int, val newStart: Int, val newCount: Int) : Row

        /** A line of a hunk, its mark still on it. */
        data class Body(val raw: String) : Row

        /** `\ No newline at end of file` right after a line of a hunk: a note about that line, not a line. */
        data class Note(val raw: String) : Row

        /** The hunk before this holds fewer lines than its header promised. */
        data object CutShort : Row
    }

    private fun rows(diff: String): List<Row> = buildList {
        var oldLeft = 0
        var newLeft = 0
        // The last thing read was a line of a hunk - what a "\ No newline" note can belong to.
        var afterLine = false

        fun closeHunk() {
            if (oldLeft > 0 || newLeft > 0) add(Row.CutShort)
        }

        for (raw in diff.lineSequence()) {
            val header = HUNK_HEADER.find(raw)?.groupValues
            if (header != null) {
                closeHunk()
                oldLeft = header[2].ifEmpty { "1" }.toInt()
                newLeft = header[4].ifEmpty { "1" }.toInt()
                add(Row.Header(header[1].toInt(), oldLeft, header[3].toInt(), newLeft))
                afterLine = false
                continue
            }
            if (raw.startsWith("\\") && afterLine) {
                add(Row.Note(raw))
                afterLine = false
                continue
            }
            afterLine = false
            if (oldLeft <= 0 && newLeft <= 0) continue
            when (raw.firstOrNull()) {
                '+' -> newLeft--
                '-' -> oldLeft--
                ' ' -> { oldLeft--; newLeft-- }
                else -> continue
            }
            add(Row.Body(raw))
            afterLine = true
        }
        closeHunk()
    }

    private val HUNK_HEADER = Regex("""^@@ -(\d+)(?:,(\d+))? \+(\d+)(?:,(\d+))? @@""")
}
