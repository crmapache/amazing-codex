package io.github.crmapache.amazingcodex.codex

import io.github.crmapache.amazingcodex.editor.ChangeRevert
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The one reading of Codex's patches (see UnifiedDiff): what the edit card and the statistics count, and the hunks a
 * file is put back by. The panel reads the same diffs with a twin of this (`unifiedLines` and `unifiedPatch` in
 * feed/tools.ts), so a case that changes here has to change there too.
 */
class UnifiedDiffTest {

    private fun diff(vararg lines: String): String = lines.joinToString("\n", postfix = "\n")

    private fun hunk(oldStart: Int, newStart: Int, vararg lines: String) = ChangeRevert.Hunk(newStart, lines.toList(), oldStart)

    @Test
    fun `a hunk is its header and the lines under it, each without its mark`() {
        val text = diff("@@ -4,3 +5,3 @@", " one", "-two", "+TWO", " three")

        assertEquals(
            listOf(
                UnifiedDiff.Line.Hunk(5),
                UnifiedDiff.Line.Context("one"),
                UnifiedDiff.Line.Removed("two"),
                UnifiedDiff.Line.Added("TWO"),
                UnifiedDiff.Line.Context("three"),
            ),
            UnifiedDiff.lines(text),
        )
        assertEquals(listOf(hunk(4, 5, " one", "-two", "+TWO", " three")), UnifiedDiff.patch(text))
    }

    /** Git leaves out a count of one, and writes the function a hunk stands in after the second `@@`. */
    @Test
    fun `a header without counts means one line, and words after it are nobody's line`() {
        val text = diff("@@ -7 +7 @@ fun main() {", "-a", "+b")

        assertEquals(listOf(UnifiedDiff.Line.Hunk(7), UnifiedDiff.Line.Removed("a"), UnifiedDiff.Line.Added("b")), UnifiedDiff.lines(text))
        assertEquals(listOf(hunk(7, 7, "-a", "+b")), UnifiedDiff.patch(text))
    }

    /** "-- a note" removed is "--- a note" in the diff, and "++i;" added is "+++i;": only the place tells them from a file's header. */
    @Test
    fun `a line is known by where it stands, not by what it looks like`() {
        val text = diff("--- a/x.sql", "+++ b/x.sql", "@@ -1,2 +1,2 @@", "--- a note", "+++i;", " @@ kept @@", "--- a/y.sql", "+++ b/y.sql")

        assertEquals(
            listOf(
                UnifiedDiff.Line.Hunk(1),
                UnifiedDiff.Line.Removed("-- a note"),
                UnifiedDiff.Line.Added("++i;"),
                UnifiedDiff.Line.Context("@@ kept @@"),
            ),
            UnifiedDiff.lines(text),
        )
        assertEquals(listOf(hunk(1, 1, "--- a note", "+++i;", " @@ kept @@")), UnifiedDiff.patch(text))
    }

    /** A diff says "after line 0" about a side with nothing in it; a revert looks for the line the side would begin at. */
    @Test
    fun `an empty side starts at the line it would begin at`() {
        assertEquals(listOf(hunk(1, 1, "+a", "+b")), UnifiedDiff.patch(diff("@@ -0,0 +1,2 @@", "+a", "+b")))
        assertEquals(listOf(hunk(1, 1, "-a", "-b")), UnifiedDiff.patch(diff("@@ -1,2 +0,0 @@", "-a", "-b")))
        assertEquals(listOf(hunk(4, 4, "+a")), UnifiedDiff.patch(diff("@@ -3,0 +4 @@", "+a")))
    }

    @Test
    fun `a note about the last line break stays under its line in a patch and is no line of the file`() {
        val note = "\\ No newline at end of file"
        val text = diff("@@ -1 +1 @@", "-a", note, "+b", note)

        assertEquals(listOf(UnifiedDiff.Line.Hunk(1), UnifiedDiff.Line.Removed("a"), UnifiedDiff.Line.Added("b")), UnifiedDiff.lines(text))
        assertEquals(listOf(hunk(1, 1, "-a", note, "+b", note)), UnifiedDiff.patch(text))
        // Under no line of a hunk it is about nothing: before the first line, and a second time over.
        assertEquals(listOf(hunk(1, 1, "-a", note, "+b")), UnifiedDiff.patch(diff(note, "@@ -1 +1 @@", note, "-a", note, note, "+b")))
    }

    @Test
    fun `several hunks keep their order, their places and their own lines`() {
        val text = diff("@@ -1,2 +1,3 @@", " a", "+b", " c", "@@ -10,2 +11 @@", " x", "-y")

        assertEquals(listOf(hunk(1, 1, " a", "+b", " c"), hunk(10, 11, " x", "-y")), UnifiedDiff.patch(text))
        assertEquals(listOf(1, 11), UnifiedDiff.lines(text).filterIsInstance<UnifiedDiff.Line.Hunk>().map { it.newStart })
    }

    /** Half a patch put back would be a file nobody wrote; the card still shows what there is of it. */
    @Test
    fun `a hunk cut short is no patch, wherever it stands, and its lines are still read`() {
        val last = diff("@@ -1 +1 @@", "-a", "+b", "@@ -5,3 +5,3 @@", " x", "-y")
        val first = diff("@@ -1,3 +1,3 @@", " x", "-y", "@@ -9 +9 @@", "-a", "+b")

        assertNull(UnifiedDiff.patch(last))
        assertNull(UnifiedDiff.patch(first))
        assertEquals(6, UnifiedDiff.lines(last).size)
        assertEquals(6, UnifiedDiff.lines(first).size)
    }

    /** A file moved and left as it was: nothing to undo, which is not the same as nothing to undo it by. */
    @Test
    fun `a diff without hunks is an empty patch rather than a broken one`() {
        assertEquals(emptyList<ChangeRevert.Hunk>(), UnifiedDiff.patch(""))
        assertEquals(emptyList<ChangeRevert.Hunk>(), UnifiedDiff.patch(diff("--- a/x.kt", "+++ b/y.kt")))
        assertEquals(emptyList<UnifiedDiff.Line>(), UnifiedDiff.lines(diff("--- a/x.kt", "+++ b/y.kt")))
    }

    /** What the hunks are for: the file goes back as it was and forward again, to the last line break. */
    @Test
    fun `a file is put back and brought forward by its patch`() {
        val before = "one\ntwo\nthree\nfour"
        val after = "zero\none\ntwo\nTHREE\nfour\n"
        val text = diff(
            "@@ -1,4 +1,5 @@", "+zero", " one", " two", "-three", "-four", "\\ No newline at end of file", "+THREE", "+four",
        )
        val edits = listOf(ChangeRevert.Edit.Patch(UnifiedDiff.patch(text)!!))

        assertEquals(ChangeRevert.Result.Text(before), ChangeRevert.undo(after, edits))
        assertEquals(ChangeRevert.Result.Text(after), ChangeRevert.redo(before, edits))
    }
}
