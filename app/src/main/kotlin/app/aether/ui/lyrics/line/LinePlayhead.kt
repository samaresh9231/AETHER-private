// Ported from PODIUM (feature/nowplaying/line, GPL-3.0). Its comments still cite PODIUM's design notes (D-81, LYRICS_ARCHITECTURE.md).
package app.aether.ui.lyrics.line

import kotlin.math.abs
import kotlin.math.exp

/**
 * Turns the target cursor (from the playback position, or the line read with the Wheel) into the
 * cursor drawn (LYRICS_ARCHITECTURE.md §12.5). While the music plays it tracks the target tightly
 * with high-refresh-rate micro-smoothing. When the target jumps — a seek, a rewind, reading back
 * or ahead — the drawn cursor glides to it via a critically damped spring, preserving momentum
 * across rapid scrubs and landing cleanly on the target without overshoot.
 *
 * Pure (time is passed in) and zero-allocation per frame, so it stays smooth at 120Hz+ and
 * testable without a screen.
 */
internal class LinePlayhead {
    /** The cursor drawn. */
    var shown: Double = 0.0
        private set

    /** Whether a retrace is under way. */
    var travelling: Boolean = false
        private set

    /** Current cursor velocity in sections per second (useful for dynamic nib glow / taper). */
    var velocity: Double = 0.0
        private set

    private var lastTarget = Double.NaN
    private var lastNowMs = Long.MIN_VALUE

    /** Starts afresh at [target] (a new song, a new composition): nothing travels from before. */
    fun reset(target: Double) {
        shown = target
        lastTarget = target
        velocity = 0.0
        travelling = false
        lastNowMs = Long.MIN_VALUE
    }

    /**
     * Moves toward [target] at [nowMs]. [jumped]: the caller saw a discontinuity (the position moved
     * unlike the clock, or the Wheel chose another line). A target that moves by more than
     * [JUMP_SECTIONS] at once is treated as a jump too. [reduced] (reduced motion): no travel.
     */
    fun update(target: Double, nowMs: Long, jumped: Boolean, reduced: Boolean): Double {
        if (lastTarget.isNaN()) {
            reset(target)
            lastNowMs = nowMs
            return shown
        }

        val dt = if (lastNowMs == Long.MIN_VALUE) {
            0.0
        } else {
            ((nowMs - lastNowMs) / 1000.0).coerceIn(0.0, MAX_DT_SEC)
        }
        lastNowMs = nowMs

        val jump = jumped || abs(target - lastTarget) > JUMP_SECTIONS
        lastTarget = target

        if (reduced) {
            travelling = false
            velocity = 0.0
            shown = target
            return shown
        }

        if (jump && abs(target - shown) > SETTLED) {
            travelling = true
        }

        if (dt <= 0.0) {
            if (!travelling) shown = target
            return shown
        }

        if (travelling) {
            // Exact analytical critically damped spring: silky deceleration, zero overshoot,
            // and unconditionally stable at any refresh rate (60Hz / 90Hz / 120Hz / 144Hz).
            val displacement = shown - target
            val omega = SPRING_OMEGA
            val decay = exp(-omega * dt)
            val combined = velocity + omega * displacement

            val nextDisplacement = (displacement + combined * dt) * decay
            velocity = (velocity - combined * omega * dt) * decay
            shown = target + nextDisplacement

            if (abs(nextDisplacement) <= SETTLED && abs(velocity) <= VELOCITY_SETTLED) {
                shown = target
                velocity = 0.0
                travelling = false
            }
        } else {
            val delta = target - shown
            if (abs(delta) <= SETTLED) {
                shown = target
                velocity = 0.0
            } else {
                // Tight frame-rate-independent smoothing eliminates 30–60Hz clock jitter on 120Hz screens.
                val alpha = 1.0 - exp(-PLAYBACK_FOLLOW_RATE * dt)
                val step = delta * alpha
                shown += step
                velocity = step / dt
            }
        }

        return shown
    }

    companion object {
        /** A move of the target larger than this many sections in one step is a jump. */
        const val JUMP_SECTIONS = 0.35

        private const val SETTLED = 1e-4
        private const val VELOCITY_SETTLED = 1e-3

        /** Caps frame delta so app pauses or background resumes never spike spring physics. */
        private const val MAX_DT_SEC = 0.05

        /** Angular frequency (rad/s) of the critically damped seek spring (~450ms natural settle). */
        private const val SPRING_OMEGA = 10.5

        /** High-refresh-rate tracking stiffness during normal playback. */
        private const val PLAYBACK_FOLLOW_RATE = 28.0
    }
}
