package com.vocino.embercharm

/**
 * The Muse connection in plain phases. Mirrors wobsoriano's Phase so the
 * backend can report one word and the rail always tells the truth. Until a
 * backend exists the lab drives it via intent extras.
 */
enum class ConnectionPhase {
    /** Nothing reported yet. */
    Unknown,

    /** Process/core starting. */
    Starting,

    /** Handshake / token refresh in flight. */
    Connecting,

    /** Live. */
    Online,

    /** Was online, retrying with backoff. [ConnectionStatus.error] says why. */
    Offline,

    /** No pairing on this device. */
    Unpaired,

    /** The backend failed and a fresh one starts shortly. */
    Restarting,
}

/** The last connection status, or null before the first one. [error] is set only when offline. */
data class ConnectionStatus(val phase: ConnectionPhase = ConnectionPhase.Unknown, val error: String = "")

/** Parse a lab extra (`-e connection offline`) into a phase. */
fun connectionPhaseOf(raw: String?): ConnectionPhase =
    ConnectionPhase.entries.find { it.name.equals(raw, ignoreCase = true) }
        ?: ConnectionPhase.Unknown

/** The connection in plain words, for the rail. */
val ConnectionStatus.label: String
    get() = when (phase) {
        ConnectionPhase.Unknown -> "Starting…"
        ConnectionPhase.Starting -> "Starting…"
        ConnectionPhase.Connecting -> "Connecting…"
        ConnectionPhase.Online -> "Online"
        ConnectionPhase.Offline -> "Reconnecting…"
        ConnectionPhase.Unpaired -> "Not paired"
        ConnectionPhase.Restarting -> "Restarting…"
    }

/** Whether the orb rests ready (vs dimmed offline). */
val ConnectionStatus.online: Boolean
    get() = phase == ConnectionPhase.Online

/**
 * The one line under the orb when no turn owns the stage. Callers pass the
 * ambient facts; voice states (listening/thinking/…) take precedence and are
 * rendered by the state path, not here. Starting is not offline: the line
 * says so until the backend reports either way.
 */
fun ambientLine(status: ConnectionStatus, wakeReady: Boolean?, wakeNote: String?): String = when {
    status.online && wakeReady == true -> "Say “Hey Lucy”, or tap Lucy"
    status.online -> wakeNote ?: "Say Hey Lucy, or tap to ask"
    status.phase == ConnectionPhase.Unknown ||
        status.phase == ConnectionPhase.Starting ||
        status.phase == ConnectionPhase.Connecting ||
        status.phase == ConnectionPhase.Restarting -> "Getting ready…"
    else -> "Muse is offline right now"
}
