package nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring

import kotlin.math.abs
import kotlin.math.sqrt

/** Two-stage gesture state machine driven by 0xA1 3-axis accelerometer samples (in g). */
class ColmiGestureClassifier {

    enum class Sensitivity(val prefValue: String, val dynamicGThreshold: Double) {
        LOW("low", 1.05),
        MEDIUM("medium", 0.75),
        HIGH("high", 0.50);

        companion object {
            @JvmStatic
            fun fromPref(raw: String?): Sensitivity {
                return entries.firstOrNull { it.prefValue == raw } ?: MEDIUM
            }
        }
    }

    data class SignalSample(
        val totalG: Double,
        val magDeviationG: Double,
        val dynamicG: Double,
    )

    enum class State {
        IDLE,
        ARMED,
        COOLDOWN,
    }

    enum class EventType {
        NONE,
        ARMED,
        TRIGGERED,
        DISARMED_TIMEOUT,
    }

    data class Output(
        val event: EventType,
        val state: State,
        val dynamicG: Double,
        val totalG: Double,
    )

    var state: State = State.IDLE
        private set

    private var firstArmPeakMs: Long = 0L
    private var lastPeakMs: Long = 0L
    private var armedAtMs: Long = 0L
    private var cooldownUntilMs: Long = 0L
    private var hasPrevSample: Boolean = false
    private var prevGx: Double = 0.0
    private var prevGy: Double = 0.0
    private var prevGz: Double = 0.0

    fun reset() {
        state = State.IDLE
        firstArmPeakMs = 0L
        lastPeakMs = 0L
        armedAtMs = 0L
        cooldownUntilMs = 0L
        hasPrevSample = false
        prevGx = 0.0
        prevGy = 0.0
        prevGz = 0.0
    }

    fun onSample(
        timestampMs: Long,
        gx: Double,
        gy: Double,
        gz: Double,
        sensitivity: Sensitivity = Sensitivity.MEDIUM,
        armWindowMs: Long = DEFAULT_ARM_WINDOW_MS,
        cooldownMs: Long = DEFAULT_COOLDOWN_MS,
    ): Output {
        val signal = computeSignal(gx, gy, gz, prevGx, prevGy, prevGz, hasPrevSample)
        hasPrevSample = true
        prevGx = gx
        prevGy = gy
        prevGz = gz

        val totalG = signal.totalG
        val dynamicG = signal.dynamicG
        val isPeak = dynamicG >= sensitivity.dynamicGThreshold &&
            (lastPeakMs == 0L || timestampMs - lastPeakMs >= PEAK_DEBOUNCE_MS)

        val stateTransition = advanceStateForWindow(timestampMs, isPeak, armWindowMs)
        if (stateTransition != null) {
            return Output(stateTransition, state, dynamicG, totalG)
        }

        if (!isPeak) {
            return Output(EventType.NONE, state, dynamicG, totalG)
        }

        lastPeakMs = timestampMs
        val event = processConfirmedPeak(
            timestampMs = timestampMs,
            requirePairToArm = true,
            cooldownMs = cooldownMs,
        )
        return Output(event, state, dynamicG, totalG)
    }

    /**
     * Handles a hardware-detected wave notification (0x02 0x02): one deliberate wave arms the
     * command window and a second wave within [armWindowMs] triggers the mapped action.
     */
    fun onWavePulse(
        timestampMs: Long,
        armWindowMs: Long = DEFAULT_ARM_WINDOW_MS,
        cooldownMs: Long = DEFAULT_COOLDOWN_MS,
    ): Output {
        val expiredEvent = advanceStateForWindow(timestampMs, isPeak = true, armWindowMs = armWindowMs)
        if (expiredEvent == EventType.DISARMED_TIMEOUT) {
            // Re-arm immediately on the fresh wave that arrived after expiration.
            armedAtMs = timestampMs
            state = State.ARMED
            lastPeakMs = timestampMs
            return Output(EventType.ARMED, state, 1.0, 1.0)
        }
        if (state == State.COOLDOWN) {
            lastPeakMs = timestampMs
            return Output(EventType.NONE, state, 1.0, 1.0)
        }
        if (lastPeakMs != 0L && timestampMs - lastPeakMs < ARM_SETTLE_MS) {
            return Output(EventType.NONE, state, 1.0, 1.0)
        }
        lastPeakMs = timestampMs
        val event = processConfirmedPeak(
            timestampMs = timestampMs,
            requirePairToArm = false,
            cooldownMs = cooldownMs,
        )
        return Output(event, state, 1.0, 1.0)
    }

    private fun advanceStateForWindow(
        timestampMs: Long,
        isPeak: Boolean,
        armWindowMs: Long,
    ): EventType? {
        if (state == State.COOLDOWN) {
            if (timestampMs >= cooldownUntilMs) {
                state = State.IDLE
                firstArmPeakMs = 0L
            } else {
                if (isPeak) {
                    lastPeakMs = timestampMs
                }
                return EventType.NONE
            }
        }

        if (state == State.ARMED && timestampMs - armedAtMs > armWindowMs) {
            state = State.IDLE
            firstArmPeakMs = 0L
            if (isPeak) {
                lastPeakMs = timestampMs
                firstArmPeakMs = timestampMs
            }
            return EventType.DISARMED_TIMEOUT
        }
        return null
    }

    private fun processConfirmedPeak(
        timestampMs: Long,
        requirePairToArm: Boolean,
        cooldownMs: Long,
    ): EventType {
        return when (state) {
            State.IDLE -> {
                if (!requirePairToArm) {
                    firstArmPeakMs = 0L
                    armedAtMs = timestampMs
                    state = State.ARMED
                    EventType.ARMED
                } else if (firstArmPeakMs == 0L || timestampMs - firstArmPeakMs > ARM_PAIR_MAX_GAP_MS) {
                    firstArmPeakMs = timestampMs
                    EventType.NONE
                } else if (timestampMs - firstArmPeakMs >= ARM_PAIR_MIN_GAP_MS) {
                    firstArmPeakMs = 0L
                    armedAtMs = timestampMs
                    state = State.ARMED
                    EventType.ARMED
                } else {
                    EventType.NONE
                }
            }

            State.ARMED -> {
                if (timestampMs - armedAtMs < ARM_SETTLE_MS) {
                    EventType.NONE
                } else {
                    state = State.COOLDOWN
                    cooldownUntilMs = timestampMs + cooldownMs.coerceAtLeast(500L)
                    firstArmPeakMs = 0L
                    EventType.TRIGGERED
                }
            }

            State.COOLDOWN -> EventType.NONE
        }
    }

    companion object {
        const val PEAK_DEBOUNCE_MS = 140L
        const val ARM_PAIR_MIN_GAP_MS = 150L
        const val ARM_PAIR_MAX_GAP_MS = 1300L
        const val ARM_SETTLE_MS = 250L
        const val DEFAULT_ARM_WINDOW_MS = 4000L
        const val DEFAULT_COOLDOWN_MS = 3000L
        const val MIN_IMPULSE_FOR_JERK_G = 0.30

        /**
         * Computes dynamic flick strength from 3-axis acceleration (in g).
         * Pure wrist rotations or gentle arm swings near 1.0g (< [MIN_IMPULSE_FOR_JERK_G] deviation)
         * do not receive the orientation-delta boost, preventing walking/swinging false triggers.
         */
        @JvmStatic
        fun computeSignal(
            gx: Double,
            gy: Double,
            gz: Double,
            prevGx: Double,
            prevGy: Double,
            prevGz: Double,
            hasPrev: Boolean,
        ): SignalSample {
            val totalG = sqrt(gx * gx + gy * gy + gz * gz)
            val magDeviationG = abs(totalG - 1.0)
            val deltaMagG = if (hasPrev) {
                val dx = gx - prevGx
                val dy = gy - prevGy
                val dz = gz - prevGz
                sqrt(dx * dx + dy * dy + dz * dz)
            } else {
                0.0
            }
            val jerkBonusG = if (magDeviationG >= MIN_IMPULSE_FOR_JERK_G) deltaMagG * 0.45 else 0.0
            val dynamicG = maxOf(magDeviationG, jerkBonusG)
            return SignalSample(totalG, magDeviationG, dynamicG)
        }
    }
}
