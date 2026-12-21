package app.pottytrainer.watch

/** Pure timing rules, shared in spirit with the phone app (unit-tested). */
object AlertRules {
    /** Don't repeat the same kind of alert within this window unless a BM was logged. */
    const val COOLDOWN_MS = 90L * 60 * 1000
    const val DUE_TOLERANCE_MS = 2L * 60 * 1000

    fun nextAlertTime(alertAt: Long?, now: Long, lastFiredAt: Long, lastBowelMovementAt: Long): Long? {
        if (alertAt == null) return null
        var t = maxOf(alertAt, now)
        val inCooldown = lastFiredAt > 0 && lastBowelMovementAt < lastFiredAt
        if (inCooldown) t = maxOf(t, lastFiredAt + COOLDOWN_MS)
        return t
    }

    /**
     * Whether an alert should still go off after re-checking with the server.
     * If the server couldn't be reached, trust the forecast we already have.
     */
    fun stillDue(refreshed: Boolean, refreshedAlertAt: Long?, now: Long): Boolean =
        !refreshed || (refreshedAlertAt != null && refreshedAlertAt <= now + DUE_TOLERANCE_MS)
}
