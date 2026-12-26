package com.vocino.embercharm

/** Where the phone link stands. A closed pairing is a null link. */
enum class PairState {
    /** Advertising, no phone on the link. */
    Open,

    /** A phone is on the link and finishing up. */
    Connected,

    /** Tokens saved; the phone was told. */
    Paired,

    /** Something failed; the error says what. Retryable. */
    Failed,

    /** The window lapsed with no phone. Retryable. */
    Closed,
}

/** Pairing progress for the screen. [name] is the device the phone lists. */
data class PairStatus(val state: PairState, val name: String = "", val error: String = "")

/** Parse a lab extra (`-e pairState failed`) into a state. */
fun pairStateOf(raw: String?): PairState? =
    raw?.let { PairState.entries.find { s -> s.name.equals(it, ignoreCase = true) } }

/**
 * The live line under the pairing instructions, plus whether a Try-again
 * pill is wanted. Mirrors wobsoriano's PairStep status row: every failure
 * names itself and offers exactly one recovery.
 */
data class PairLine(val text: String, val retry: Boolean)

fun PairStatus?.line(): PairLine = when (this?.state) {
    null -> PairLine("Getting ready…", false)
    PairState.Open -> PairLine("Waiting for your phone…", false)
    PairState.Connected -> PairLine("Phone connected, finishing up…", false)
    PairState.Paired -> PairLine("Paired.", false)
    PairState.Failed -> {
        val cause = error.substringBefore(':').trim()
        PairLine(
            if (cause.isEmpty()) "Pairing didn't finish." else "Pairing didn't finish. $cause",
            true,
        )
    }
    PairState.Closed -> PairLine("Pairing timed out.", true)
}
