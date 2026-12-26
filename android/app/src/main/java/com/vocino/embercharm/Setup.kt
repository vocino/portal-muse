package com.vocino.embercharm

/**
 * First-run steps, in order. Adapted from wobsoriano/portal-muse's SetupFlow:
 * Token and Name are real gates our walkthrough lacked (it opened straight
 * at a pairing code with nowhere to put the SDK token). Pair covers the
 * device-led code/account/confirm/wifi chain; HeyEmber covers the privacy
 * step. Connected/tour/starters follow outside the gated flow.
 */
enum class SetupStep {
    Token,
    Name,
    Pair,
    HeyEmber,
}

/** How far the user got through setup; kept so a restart resumes where they left off. */
enum class SetupProgress {
    NotStarted,
    Started,
    Finished,
}

sealed interface SetupScreen {
    /** The backend has not yet said whether this Portal is paired. */
    data object Loading : SetupScreen

    data class Setup(val step: SetupStep) : SetupScreen

    data object Home : SetupScreen
}

/**
 * What decides which screen shows. [paired] is null until the backend first
 * reports. An install paired before these screens existed has
 * [SetupProgress.NotStarted] and goes straight home.
 */
data class SetupFacts(
    val hasToken: Boolean,
    val named: Boolean,
    val paired: Boolean?,
    val progress: SetupProgress,
)

val SetupFacts.screen: SetupScreen
    get() = when {
        !hasToken -> SetupScreen.Setup(SetupStep.Token)
        paired == null -> SetupScreen.Loading
        !paired -> SetupScreen.Setup(if (named) SetupStep.Pair else SetupStep.Name)
        progress == SetupProgress.Started -> SetupScreen.Setup(SetupStep.HeyEmber)
        else -> SetupScreen.Home
    }

/** "Step 2 of 4" line above a gated setup step. */
fun stepCounter(step: SetupStep): String =
    "Step ${step.ordinal + 1} of ${SetupStep.entries.size}"
