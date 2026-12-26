package com.vocino.embercharm

/**
 * What support needs to know, with nothing secret in it. The token reads as
 * set/not set — its value never appears here, in logs, or on screen.
 */
data class DiagnosticFacts(
    val version: String,
    val manufacturer: String,
    val model: String,
    val release: String,
    val name: String,
    val hasToken: Boolean,
    val setup: SetupProgress,
    val connection: ConnectionStatus?,
    val pairing: PairStatus?,
    val wakeEnabled: Boolean,
)

fun diagnostics(f: DiagnosticFacts): String = listOf(
    "Ember Charm ${f.version}",
    "Device: ${f.manufacturer} ${f.model}, Android ${f.release}",
    "Name: ${f.name}",
    "Token: ${if (f.hasToken) "set" else "not set"}",
    "Setup: ${f.setup}",
    "Connection: ${f.connection?.phase ?: "unknown"}" +
        (f.connection?.error?.takeIf { it.isNotEmpty() }?.let { " ($it)" } ?: ""),
    "Pairing: ${f.pairing?.let { "${it.state} ${it.name} ${it.error}".trim() } ?: "not opened"}",
    "Hey Ember: ${if (f.wakeEnabled) "on" else "off"}",
).joinToString("\n")
