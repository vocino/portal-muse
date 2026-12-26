package com.vocino.embercharm

/** The Muse SDK token, as the user types it: `mgst_` and the rest, no spaces. */
object SdkToken {
    private const val PREFIX = "mgst_"

    fun parse(raw: String): String? {
        val t = raw.trim()
        if (!t.startsWith(PREFIX) || t.length < PREFIX.length + 8 || t.length > 512) return null
        return t.takeIf { s -> s.all { it in '!'..'~' } }
    }

    /** What the screen may show: `mgst_…` and the last four characters. Never the token. */
    fun mask(token: String): String =
        if (token.length <= PREFIX.length + 4) "$PREFIX…" else "$PREFIX…${token.takeLast(4)}"
}

/** What "Save & verify" found, shown under the field. */
sealed interface TokenCheck {
    data object Malformed : TokenCheck

    /** Saved; the backend is reconnecting with it. */
    data object Checking : TokenCheck

    /** The backend is online with the saved token. */
    data object Accepted : TokenCheck

    /** Saved on a Portal that isn't paired yet: Muse first sees the token when the phone pairs. */
    data object UntilPairing : TokenCheck

    data class Offline(val reason: String) : TokenCheck
}

/** The verdict on a well-formed saved token, from the connection since. */
fun savedTokenCheck(paired: Boolean?, status: ConnectionStatus?): TokenCheck = when {
    paired != true -> TokenCheck.UntilPairing
    status == null || status.phase == ConnectionPhase.Connecting ||
        status.phase == ConnectionPhase.Starting -> TokenCheck.Checking
    status.phase == ConnectionPhase.Online -> TokenCheck.Accepted
    status.phase == ConnectionPhase.Unpaired -> TokenCheck.UntilPairing
    else -> TokenCheck.Offline(status.error.ifEmpty { "no connection" })
}

/** Verdict copy for the Ember stage. Shared by setup and any future settings row. */
fun TokenCheck.line(): String = when (this) {
    TokenCheck.Malformed -> "That isn't a Muse token. It starts with mgst_."
    TokenCheck.Checking -> "Saved. Reconnecting to Muse…"
    TokenCheck.Accepted -> "Saved. Muse is online with it."
    TokenCheck.UntilPairing -> "Saved. Muse checks it when you pair."
    is TokenCheck.Offline -> "Saved, but Muse is offline: $reason"
}
