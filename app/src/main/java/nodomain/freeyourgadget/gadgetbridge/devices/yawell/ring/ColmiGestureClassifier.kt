package nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Pure two-stage gesture state machine driven by 0xA1 3-axis accelerometer samples (in g).
 *
 * Stage 1 (Arm): Two crisp wrist/finger flicks within [ARM_PAIR_MIN_GAP_MS]..[ARM_PAIR_MAX_GAP_MS].
 * Stage 2 (Command): One crisp flick inside the armed window (after [ARM_SETTLE_MS]) fires the mapped action.
 * Stage 3 (Cooldown): Suppresses re-arming/triggers for [cooldownMs].
 */
class ColmiGestureClassifier {

    enum class Sensitivity(val prefValue: String, val dynamicGThreshold: Double) {
        LOW("low", 0.50),
        MEDIUM("medium", 0.30),
        HIGH("high", 0.20);

        companion object {
            @JvmStatic
            fun fromPref(raw: String?): Sensitivity {
                return entries.firstOrNull { it.prefValue == raw } ?: MEDIUM
            }
        }
    }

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
        val totalG = sqrt(gx * gx + gy * gy + gz * gz)
        val magDeviationG = abs(totalG - 1.0)
        // Stock firmware streams ~5 Hz (~190 ms/sample): sub-100 ms snaps often fall between samples,
        // so consecutive-sample orientation/jerk change helps capture wrist twists & flicks reliably.
        val deltaMagG = if (hasPrevSample) {
            val dx = gx - prevGx
            val dy = gy - prevGy
            val dz = gz - prevGz
            sqrt(dx * dx + dy * dy + dz * dz)
        } else {
            0.0
        }
        hasPrevSample = true
        prevGx = gx
        prevGy = gy
        prevGz = gz

        val dynamicG = maxOf(magDeviationG, deltaMagG * 0.75)
        val isPeak = dynamicG >= sensitivity.dynamicGThreshold &&
            (lastPeakMs == 0L || timestampMs - lastPeakMs >= PEAK_DEBOUNCE_MS)

        if (state == State.COOLDOWN) {
            if (timestampMs >= cooldownUntilMs) {
                state = State.IDLE
                firstArmPeakMs = 0L
            } else {
                if (isPeak) {
                    lastPeakMs = timestampMs
                }
                return Output(EventType.NONE, state, dynamicG, totalG)
            }
        }

        if (state == State.ARMED && timestampMs - armedAtMs > armWindowMs) {
            state = State.IDLE
            firstArmPeakMs = 0L
            if (isPeak) {
                lastPeakMs = timestampMs
                firstArmPeakMs = timestampMs
            }
            return Output(EventType.DISARMED_TIMEOUT, state, dynamicG, totalG)
        }

        if (!isPeak) {
            return Output(EventType.NONE, state, dynamicG, totalG)
        }

        lastPeakMs = timestampMs

        return when (state) {
            State.IDLE -> {
                if (firstArmPeakMs == 0L || timestampMs - firstArmPeakMs > ARM_PAIR_MAX_GAP_MS) {
                    firstArmPeakMs = timestampMs
                    Output(EventType.NONE, state, dynamicG, totalG)
                } else if (timestampMs - firstArmPeakMs >= ARM_PAIR_MIN_GAP_MS) {
                    firstArmPeakMs = 0L
                    armedAtMs = timestampMs
                    state = State.ARMED
                    Output(EventType.ARMED, state, dynamicG, totalG)
                } else {
                    Output(EventType.NONE, state, dynamicG, totalG)
                }
            }

            State.ARMED -> {
                if (timestampMs - armedAtMs < ARM_SETTLE_MS) {
                    Output(EventType.NONE, state, dynamicG, totalG)
                } else {
                    state = State.COOLDOWN
                    cooldownUntilMs = timestampMs + cooldownMs.coerceAtLeast(500L)
                    firstArmPeakMs = 0L
                    Output(EventType.TRIGGERED, state, dynamicG, totalG)
                }
            }

            State.COOLDOWN -> Output(EventType.NONE, state, dynamicG, totalG)
        }
    }

    companion object {
        const val PEAK_DEBOUNCE_MS = 140L
        const val ARM_PAIR_MIN_GAP_MS = 150L
        const val ARM_PAIR_MAX_GAP_MS = 1300L
        const val ARM_SETTLE_MS = 250L
        const val DEFAULT_ARM_WINDOW_MS = 4000L
        const val DEFAULT_COOLDOWN_MS = 3000L
    }
}
