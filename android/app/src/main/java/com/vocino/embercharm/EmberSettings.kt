package com.vocino.embercharm

import android.content.Context

/**
 * The user's setup facts, in app-private preferences. The token never leaves
 * this file except into the backend's config, and the screen only ever sees
 * [tokenHint]. Mirrors wobsoriano's Settings minus the voice/backend keys,
 * which land with the backend they configure.
 */
class EmberSettings(context: Context) {
    private val prefs = context.getSharedPreferences("embercharm", Context.MODE_PRIVATE)

    var name: String
        get() = prefs.getString(KEY_NAME, null)?.takeIf { it.isNotBlank() } ?: DEFAULT_NAME
        set(value) = prefs.edit().putString(KEY_NAME, value.trim()).apply()

    /** Whether the user chose a name, rather than living with the default. */
    val named: Boolean
        get() = !prefs.getString(KEY_NAME, null).isNullOrBlank()

    var sdkToken: String
        get() = prefs.getString(KEY_TOKEN, null).orEmpty()
        set(value) = prefs.edit().putString(KEY_TOKEN, value.trim()).apply()

    val hasToken: Boolean
        get() = sdkToken.isNotEmpty()

    /** The token as the screen may show it: `mgst_…` and its last four characters. */
    val tokenHint: String
        get() = if (hasToken) SdkToken.mask(sdkToken) else ""

    /**
     * Whether the backend holds a pairing; null until it first says.
     * Persisted so a restart resumes the right screen instead of re-asking.
     */
    var paired: Boolean?
        get() = if (prefs.contains(KEY_PAIRED)) prefs.getBoolean(KEY_PAIRED, false) else null
        set(value) {
            val edit = prefs.edit()
            if (value == null) edit.remove(KEY_PAIRED) else edit.putBoolean(KEY_PAIRED, value)
            edit.apply()
        }

    var setup: SetupProgress
        get() = prefs.getString(KEY_SETUP, null)?.let { s ->
            SetupProgress.entries.find { it.name == s }
        } ?: SetupProgress.NotStarted
        set(value) = prefs.edit().putString(KEY_SETUP, value.name).apply()

    /** The "Hey Ember" switch. The listener lands with the voice backend. */
    var wakeEnabled: Boolean
        get() = prefs.getBoolean(KEY_WAKE, false)
        set(value) = prefs.edit().putBoolean(KEY_WAKE, value).apply()

    /**
     * Lucy's kitchen screen: boot straight to ambient, never the token
     * and pairing flow. The daemon over USB is the backend; the lucy
     * link drives the connection pill. Set once per install via lab.
     */
    var lucyHome: Boolean
        get() = prefs.getBoolean(KEY_LUCY_HOME, false)
        set(value) = prefs.edit().putBoolean(KEY_LUCY_HOME, value).apply()

    /** Lab only: forget everything, back to first run. */
    fun resetSetup() {
        prefs.edit()
            .remove(KEY_NAME)
            .remove(KEY_TOKEN)
            .remove(KEY_PAIRED)
            .remove(KEY_SETUP)
            .remove(KEY_WAKE)
            .apply()
    }

    private companion object {
        const val DEFAULT_NAME = "Portal Ember"
        const val KEY_NAME = "name"
        const val KEY_TOKEN = "sdkToken"
        const val KEY_PAIRED = "paired"
        const val KEY_SETUP = "setup"
        const val KEY_WAKE = "wakeEnabled"
        const val KEY_LUCY_HOME = "lucyHome"
    }
}
