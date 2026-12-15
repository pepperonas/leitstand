package io.celox.leitstand.update

/**
 * The update check's decisions, free of framework classes so the JVM tests can call them.
 * Only stable versions are ever offered; a pre-release counts as "nothing newer".
 */
object UpdatePolicy {

    enum class Outcome { DISABLED, FAILED, UP_TO_DATE, ALREADY_NOTIFIED, NOTIFY }

    /**
     * What one check should do. [notified] is the version the user was already told about, so a
     * release is announced once — not every day until they install it.
     */
    fun decide(enabled: Boolean, latest: String?, installed: String, notified: String?): Outcome {
        if (!enabled) return Outcome.DISABLED
        val v = SemVer.parse(latest) ?: return Outcome.FAILED
        if (!offerable(latest, installed)) return Outcome.UP_TO_DATE
        val told = SemVer.parse(notified)
        return if (told != null && told.compareTo(v) == 0) Outcome.ALREADY_NOTIFIED else Outcome.NOTIFY
    }

    /** The version the in-app banner offers, or null. Off means off: no stale banner either. */
    fun bannerVersion(enabled: Boolean, latestSeen: String?, installed: String): String? =
        if (enabled && offerable(latestSeen, installed)) SemVer.parse(latestSeen)!!.display() else null

    /** A stable version above the installed one. */
    fun offerable(candidate: String?, installed: String): Boolean {
        val v = SemVer.parse(candidate) ?: return false
        return !v.isPreRelease && SemVer.isNewer(candidate, installed)
    }

    /**
     * Whether app start may (re)create the periodic check. This is the privacy guarantee in one
     * line: switched off, no work is ever enqueued, so nothing can reach the network.
     */
    fun scheduleOnStart(enabled: Boolean): Boolean = enabled

    /**
     * Whether opening the app asks right away. The daily worker can be days late on a phone that
     * dozes; the moment someone opens the app is when a waiting update should already be known.
     * A timestamp from the future (clock set back) counts as "never".
     */
    fun checkOnStart(enabled: Boolean, lastCheckMs: Long, nowMs: Long): Boolean =
        enabled && (lastCheckMs > nowMs || nowMs - lastCheckMs >= START_CHECK_INTERVAL_MS)

    const val START_CHECK_INTERVAL_MS = 12L * 60 * 60 * 1000
}
