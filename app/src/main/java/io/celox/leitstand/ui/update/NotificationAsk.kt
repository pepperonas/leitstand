package io.celox.leitstand.ui.update

/**
 * Whether to ask for POST_NOTIFICATIONS now: once ([alreadyAsked] is remembered), on API 33 and
 * newer, when there is something to report — an update offer being shown — and it is not granted.
 * Switching the check on by hand asks as well (UpdateSection); both count as "asked".
 */
fun shouldAskNotifications(sdkInt: Int, granted: Boolean, alreadyAsked: Boolean, offerShown: Boolean): Boolean =
    sdkInt >= 33 && !granted && !alreadyAsked && offerShown
