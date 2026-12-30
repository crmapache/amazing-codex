package io.github.crmapache.amazingcodex.codex

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * What the form for adding an MCP server becomes on Codex's command line (see CodexMcp.addArguments). Codex takes a
 * server's command as words of its own after `--`, while the form has one line for it, so the split is made here.
 */
class CodexMcpTest {

    private fun added(commandOrUrl: String, transport: String? = "stdio"): List<String> =
        CodexMcp.addArguments("files", commandOrUrl, transport)

    @Test
    fun `a command goes after the dashes, a word at a time`() {
        assertEquals(
            listOf("mcp", "add", "files", "--", "npx", "-y", "@scope/server"),
            added("npx -y @scope/server"),
        )
    }

    /** After `--` nothing is Codex's own option any more, so a server's flag of the same name stays the server's. */
    @Test
    fun `a flag of the server is not taken for one of Codex`() {
        assertEquals(
            listOf("mcp", "add", "files", "--", "server", "--url", "https://example.com"),
            added("server --url https://example.com"),
        )
    }

    @Test
    fun `an address goes as an address, whichever of the two transports was picked`() {
        val expected = listOf("mcp", "add", "files", "--url", "https://example.com/mcp")

        assertEquals(expected, added("https://example.com/mcp", "http"))
        assertEquals(expected, added("https://example.com/mcp", "sse"))
        assertEquals(expected, added(" https://example.com/mcp ", "http"))
        // Written without its scheme it still is one: the transport has said so.
        assertEquals(listOf("mcp", "add", "files", "--url", "example.com/mcp"), added("example.com/mcp", "http"))
        assertEquals(listOf("mcp", "add", "files", "--url", "example.com/mcp"), added("example.com/mcp", "sse"))
    }

    /** The form opens on `stdio`, and an address pasted into it is still an address. */
    @Test
    fun `an address is told by its look when the transport says a command or nothing`() {
        assertEquals(listOf("mcp", "add", "files", "--url", "https://example.com/mcp"), added("https://example.com/mcp"))
        assertEquals(listOf("mcp", "add", "files", "--url", "http://localhost:3000"), added("http://localhost:3000", null))
        assertEquals(listOf("mcp", "add", "files", "--", "httpserver", "--port", "1"), added("httpserver --port 1", null))
    }

    @Test
    fun `any run of spaces parts two words, and none stands at the ends`() {
        assertEquals(listOf("node", "server.js", "--port", "8080"), CodexMcp.words("  node   server.js\t--port\n8080 "))
        assertEquals(emptyList(), CodexMcp.words("   "))
    }

    @Test
    fun `quotes keep a path with spaces in one word and are not part of it`() {
        assertEquals(listOf("/opt/My Tools/server", "--root", "/a b"), CodexMcp.words("\"/opt/My Tools/server\" --root '/a b'"))
        assertEquals(listOf("--root=/a b/c"), CodexMcp.words("--root=\"/a b\"/c"))
    }

    @Test
    fun `one kind of quote inside the other is a character like any other`() {
        assertEquals(listOf("say", "it's"), CodexMcp.words("say \"it's\""))
        assertEquals(listOf("""{"a": 1}"""), CodexMcp.words("""'{"a": 1}'"""))
    }

    /** An empty pair of quotes is an argument the person meant; a shell passes it on, and so does the form. */
    @Test
    fun `an empty pair of quotes is an empty word`() {
        assertEquals(listOf("server", "--prefix", "", "last"), CodexMcp.words("server --prefix '' last"))
        assertEquals(listOf("server", ""), CodexMcp.words("server \"\""))
    }

    /** Unlike in a Unix shell: the form is filled in on Windows too, where it stands in every path. */
    @Test
    fun `a backslash is kept as it is`() {
        assertEquals(listOf("C:\\tools\\server.exe", "C:\\My Files\\"), CodexMcp.words("C:\\tools\\server.exe \"C:\\My Files\\\""))
    }

    /** Somebody still typing, or a slip: what was typed goes through and Codex says what it thinks of it. */
    @Test
    fun `a quote left open takes the rest of the line`() {
        assertEquals(listOf("server", "--root", "/a b c"), CodexMcp.words("server --root '/a b c"))
    }
}
