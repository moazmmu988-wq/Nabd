package com.moaz.nabd

/**
 * The microphone's gate.
 *
 * He reported the phone opening the microphone about twenty times in one instant. Every path in
 * the service used to re-arm the recogniser itself - the error callback, the results callback,
 * the turn ending, the wake word - so a single failure could bounce between them with nothing
 * holding a floor under it.
 *
 * Everything now asks this gate:
 *  - [waitBefore] never returns less than [minGapMs] since the last actual start, whatever the
 *    caller asked for;
 *  - [onError] counts a burst of errors inside one second as one failure, and after
 *    [giveUpAfter] failures in a row it gives up until something deliberate happens;
 *  - [onWorking] and [onDeliberate] are the only ways back: a session that started working, or
 *    him tapping the circle.
 *
 * It is a plain object with no Android in it so the behaviour can be pinned by a test instead of
 * argued about.
 */
class MicGate(private val minGapMs: Long = 1_200L, private val giveUpAfter: Int = 6) {

    /** -1 means it has never opened; 0 is a real timestamp and must not mean "never". */
    private var lastArmAt = -1L
    private var streak = 0
    private var lastErrorAt = 0L

    /** True when it has stopped opening the microphone until he asks for it. */
    var gaveUp = false
        private set

    /** How long to wait before the next start, given what the caller asked for. */
    fun waitBefore(afterMs: Long, now: Long): Long {
        if (lastArmAt < 0L) return afterMs
        val since = now - lastArmAt
        val floor = (minGapMs - since).coerceAtLeast(0L)
        return maxOf(afterMs, floor)
    }

    /** A start is really happening now. */
    fun onArm(now: Long) {
        lastArmAt = now
    }

    /** A session that got as far as hearing something: the failures before it do not count. */
    fun onWorking() {
        streak = 0
        gaveUp = false
    }

    /** A failed session. Returns true when the gate has just given up. */
    fun onError(now: Long): Boolean {
        // Twenty errors inside one second are one failure, not twenty.
        if (now - lastErrorAt > 1_000L) streak++
        lastErrorAt = now
        if (streak >= giveUpAfter) gaveUp = true
        return gaveUp
    }

    /**
     * A fresh start: the service has just been created, which is a deliberate act - he turned the
     * circle on, or the app started it. The failure count goes, so a gate that gave up in an
     * earlier life cannot leave the new one deaf with nothing to re-arm it. The floor stays, so
     * a service being recreated in a loop still cannot open the microphone repeatedly.
     */
    fun onFreshStart() {
        gaveUp = false
        streak = 0
    }

    /** He tapped the circle or said the wake word: start again now, floor included. */
    fun onDeliberate() {
        gaveUp = false
        streak = 0
        lastArmAt = -1L
    }
}
