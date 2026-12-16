package io.github.crmapache.amazingcodex.codex

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * What a one-off run answered (AiSearch, ScenarioAuthor, PromptImprover).
 *
 * The run (CodexOneShot) hands back the model's text, and the text is asked to be JSON but read as a
 * person would read it. The reads live here once, so the runs read the answer the same way and the next
 * one-off run reuses them instead of copying them a third time.
 */
internal object OneOffAnswer {

    /**
     * The result envelope the answer may come wrapped in, when there is one.
     *
     * The reader predates the Codex runner: in the original the answer arrived as the CLI's own JSON
     * envelope with the model's text inside it, and nothing is gained by forgetting it (see
     * ScenarioAuthorTest). Whole first, then line by line - one object, or a stack of lines with the
     * outcome last, taken from the end. The model's text alone, which is what CodexOneShot hands back, has
     * no envelope at all.
     */
    fun envelope(output: String): JsonObject? {
        val whole = runCatching { Json.parseToJsonElement(output.trim()).jsonObject }.getOrNull()
        if (whole?.get("type")?.jsonPrimitive?.contentOrNull == "result") return whole

        return output.lineSequence()
            .filter { it.startsWith("{") }
            .mapNotNull { runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() }
            .lastOrNull { it["type"]?.jsonPrimitive?.contentOrNull == "result" }
    }

    /** The error put into the envelope, when it was - for the strip by the field. */
    fun errorIn(output: String): String? {
        val envelope = envelope(output) ?: return null
        if (envelope["is_error"]?.jsonPrimitive?.booleanOrNull != true) return null
        return (envelope["result"] as? JsonPrimitive)?.contentOrNull
    }

    /** The first JSON object inside a text - whatever the model wrapped it in. */
    fun objectIn(text: String): JsonObject? {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return runCatching { Json.parseToJsonElement(text.substring(start, end + 1)).jsonObject }.getOrNull()
    }

    /**
     * A failed run as one line for the strip it is read in (the prompt rewrite, the model search). The CLI
     * can be verbose when it is unhappy - a stack of a rate limit, a whole usage page - and none of that
     * fits there: the first line that says anything, cut to [limit] with an ellipsis, and [fallback] when
     * no line does.
     */
    fun shortError(message: String, fallback: String, limit: Int): String {
        val line = message.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: fallback
        return if (line.length > limit) "${line.take(limit)}…" else line
    }
}
