package io.github.crmapache.amazingcodex.codex

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File
import java.nio.file.Files
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The wire to Codex on its own: which answer belongs to which question, what waits for the handshake, and that
 * every question gets exactly one of its two callbacks - the process gone, stopped or silent included.
 *
 * The other side is a script that answers the handshake and nothing else, so each test says itself what Codex
 * would say next (see [AppServer.heard]) and when.
 */
class AppServerTest : BasePlatformTestCase() {

    private lateinit var directory: File

    /** Every line the process was sent. */
    private val log get() = File(directory, "sent.jsonl")

    /** While this stands, the handshake is left without an answer. */
    private val gate get() = File(directory, "gate")

    private val servers = CopyOnWriteArrayList<AppServer>()
    private val notified = CopyOnWriteArrayList<String>()
    private val asked = CopyOnWriteArrayList<Pair<JsonElement, String>>()
    private val diagnostics = CopyOnWriteArrayList<String>()
    private val exits = CopyOnWriteArrayList<Pair<Int, Boolean>>()

    /** What became of one question: the answers it got and the errors, each in the order they came. */
    private class Outcome {
        val results = CopyOnWriteArrayList<JsonElement>()
        val errors = CopyOnWriteArrayList<AppServer.RpcError>()
        val told get() = results.size + errors.size
    }

    override fun setUp() {
        super.setUp()
        directory = Files.createTempDirectory("app-server").toFile()
    }

    override fun tearDown() {
        try {
            servers.forEach { it.stop() }
            directory.deleteRecursively()
        } finally {
            super.tearDown()
        }
    }

    fun `test a question asked before the handshake is answered goes out after it, in the order it was asked`() {
        gate.writeText("")
        val server = raise()
        ask(server, "first")
        ask(server, "second")
        waitFor("the handshake to be sent") { sent().isNotEmpty() }
        assertEquals(listOf("initialize"), sent())

        gate.delete()
        waitFor("both questions to go out") { sent().size >= 4 }
        assertEquals(listOf("initialize", "initialized", "first", "second"), sent())
    }

    fun `test an answer goes to the question it names, whatever order they come in`() {
        val server = ready()
        val first = ask(server, "first")
        val second = ask(server, "second")

        server.heard("""{"id":3,"result":"for the second"}""")
        assertEquals(listOf("for the second"), second.results.map(AppServer::text))
        assertEquals(0, first.told)

        server.heard("""{"id":2,"result":"for the first"}""")
        assertEquals(listOf("for the first"), first.results.map(AppServer::text))

        // Said twice, or to nobody: the question has its answer already.
        server.heard("""{"id":2,"result":"again"}""")
        server.heard("""{"id":99,"result":"nobody asked"}""")
        assertEquals(1, first.told)
        assertEquals(1, second.told)
    }

    fun `test a refusal carries the code and the words of Codex, or the name of what was asked`() {
        val server = ready()
        val said = ask(server, "turn/steer")
        val silent = ask(server, "turn/start")

        server.heard("""{"id":2,"error":{"code":-32600,"message":"This turn cannot be steered."}}""")
        server.heard("""{"id":3,"error":{}}""")

        assertEquals(AppServer.RpcError(AppServer.INVALID_REQUEST, "This turn cannot be steered."), said.errors.single())
        assertEquals("turn/start failed", silent.errors.single().message)
        assertEquals(1, said.told)
        assertEquals(1, silent.told)
    }

    fun `test what Codex asks and what it tells are kept apart from its answers`() {
        val server = ready()
        val question = ask(server, "first")

        // The server numbers its own requests, and the number may be one of ours.
        server.heard("""{"id":2,"method":"item/commandExecution/requestApproval","params":{}}""")
        server.heard("""{"method":"turn/started","params":{}}""")
        server.heard("not JSON at all")

        assertEquals(listOf("item/commandExecution/requestApproval"), asked.map { it.second })
        assertEquals(listOf("turn/started"), notified.toList())
        assertEquals(listOf("not JSON at all"), diagnostics.toList())
        assertEquals(0, question.told)
    }

    fun `test a question nobody answers is given up on, and a late answer changes nothing`() {
        val server = ready()
        val question = ask(server, "slow", timeoutSeconds = 1)

        waitFor("the question to be given up on") { question.told > 0 }
        server.heard("""{"id":2,"result":"late"}""")

        assertEquals(listOf(AppServer.TIMED_OUT), question.errors.map { it.code })
        assertEquals(1, question.told)
    }

    fun `test a process that goes by itself takes every open question with it`() {
        val server = ready()
        val open = listOf("first", "second").map { ask(server, it) }
        val last = ask(server, "die")

        waitFor("the process to go") { exits.isNotEmpty() }
        for (question in open + last) {
            assertEquals(listOf(AppServer.PROCESS_GONE), question.errors.map { it.code })
            assertEquals(1, question.told)
        }
        assertEquals(listOf(7 to false), exits.toList())

        val after = ask(server, "late")
        assertEquals(listOf(AppServer.PROCESS_GONE), after.errors.map { it.code })
    }

    fun `test a stop answers the open questions, and the ones still waiting for the handshake`() {
        val running = ready()
        val open = ask(running, "first")
        running.stop()
        assertEquals(listOf(AppServer.PROCESS_GONE), open.errors.map { it.code })

        gate.writeText("")
        val starting = raise()
        val held = listOf("first", "second").map { ask(starting, it) }
        starting.stop()
        for (question in held) {
            assertEquals(listOf(AppServer.PROCESS_GONE), question.errors.map { it.code })
            assertEquals(1, question.told)
        }
    }

    fun `test a refused handshake fails what was waiting for it and takes the process down`() {
        gate.writeText("")
        val server = raise()
        val held = ask(server, "first")
        server.heard("""{"id":1,"error":{"code":-32600,"message":"Update Codex."}}""")

        assertEquals(listOf(AppServer.PROCESS_GONE), held.errors.map { it.code })
        assertEquals(1, held.told)
        assertEquals(listOf("Codex refused to start a session: Update Codex."), diagnostics.toList())
        assertFalse(server.isAlive)
    }

    /**
     * The process stopped while several threads go on asking it: a conversation moved to another account, or
     * restarted for a new MCP server, with a screen in the middle of its questions. Whichever side of the stop a
     * question falls on, it is told once.
     */
    fun `test every question asked around a stop is answered, and only once`() = askingAround { ready() }

    /** The same with the handshake still unanswered: a question held back must not be let go of without a word. */
    fun `test every question asked around a stop before the handshake is answered, and only once`() {
        gate.writeText("")
        askingAround { raise() }
    }

    private fun askingAround(start: () -> AppServer) {
        repeat(ROUNDS) { round ->
            val server = start()
            val questions = ConcurrentLinkedQueue<Outcome>()
            val asking = AtomicInteger()
            val stopped = CountDownLatch(1)
            val threads = List(THREADS) {
                thread(isDaemon = true) {
                    while (stopped.count > 0 && asking.incrementAndGet() < ENOUGH) questions += ask(server, "first")
                    questions += ask(server, "first")
                }
            }

            waitFor("the questions to begin") { asking.get() >= THREADS * 2 }
            // On a thread of its own, and waited for with a limit: a stop that waits for the process it stops has to
            // fail this test rather than hang the run.
            val stop = thread(isDaemon = true) { server.stop() }
            waitFor("the stop") { !stop.isAlive }
            stopped.countDown()
            waitFor("the last questions") { threads.none { it.isAlive } }

            val told = questions.groupingBy { it.told }.eachCount()
            assertEquals("round $round: how many questions were told how many times", mapOf(1 to questions.size), told)
        }
    }

    /** A process with its handshake still to be answered. */
    private fun raise(): AppServer {
        val script = File(directory, "codex")
        if (!script.exists()) {
            script.writeText(SCRIPT.replace(LOG_MARK, log.absolutePath).replace(GATE_MARK, gate.absolutePath))
            script.setExecutable(true)
        }

        val server = AppServer(
            label = "test",
            executable = script,
            workingDirectory = directory.absolutePath,
            environment = emptyMap(),
            onNotification = { method, _ -> notified += method },
            onServerRequest = { id, method, _ -> asked += id to method },
            onDiagnostic = { diagnostics += it },
            onExit = { code, requested -> exits += code to requested },
        )
        servers += server
        assertTrue(server.start("test", "Test", "1"))
        return server
    }

    /** A process that has answered the handshake: the next question is the second one it is asked. */
    private fun ready(): AppServer {
        val server = raise()
        waitFor("the handshake") { server.serverInfo.isNotEmpty() }
        return server
    }

    private fun ask(server: AppServer, method: String, timeoutSeconds: Long = 60): Outcome {
        val outcome = Outcome()
        server.request(
            method,
            buildJsonObject { put("asked", method) },
            timeoutSeconds,
            onResult = { outcome.results += it },
            onError = { outcome.errors += it },
        )
        return outcome
    }

    private fun sent(): List<String> =
        if (!log.isFile) emptyList()
        else log.readLines().map { AppServer.text((Json.parseToJsonElement(it) as JsonObject)["method"]) }

    private fun waitFor(what: String, condition: () -> Boolean) {
        assertTrue("waited in vain for $what", FakeCodex.waitFor(condition = condition))
    }

    private companion object {
        const val ROUNDS = 40
        const val THREADS = 6

        /** Where the asking ends by itself, if the stop never comes. */
        const val ENOUGH = 50_000

        const val LOG_MARK = "@LOG@"
        const val GATE_MARK = "@GATE@"

        /** Answers the handshake once nothing stands at the gate, ends on `die`, and only writes down the rest. */
        val SCRIPT = """
            #!/bin/sh
            while IFS= read -r line; do
              printf '%s\n' "${'$'}line" >> '$LOG_MARK'
              case "${'$'}line" in
                '{"method":"initialize",'*)
                  while [ -e '$GATE_MARK' ]; do sleep 0.02; done
                  printf '{"id":1,"result":{"userAgent":"test"}}\n' ;;
                '{"method":"die",'*) exit 7 ;;
              esac
            done
        """.trimIndent() + "\n"
    }
}
