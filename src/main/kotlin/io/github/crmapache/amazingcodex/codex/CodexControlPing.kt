package io.github.crmapache.amazingcodex.codex

import kotlinx.serialization.json.JsonObject

/**
 * A question about an account asked without a conversation - its limits, its model list - in that
 * account's own environment (see CodexOneShot.control).
 *
 * The callers still name what they want by the control names they grew up with (`get_usage`,
 * `list_models`), and the answer comes back in the shapes they read (see CodexShapes).
 */
internal object CodexControlPing {

    fun request(
        workingDirectory: String?,
        subtype: String,
        /** Whose account to ask about. Empty is Codex's ordinary sign-in. */
        accountId: String = "",
        onResult: (JsonObject) -> Unit,
        onError: (String) -> Unit,
    ) = CodexOneShot.control(workingDirectory, subtype, accountId, onResult, onError)
}
