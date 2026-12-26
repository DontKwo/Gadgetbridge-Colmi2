package nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ColmiGestureClassifierTest {

    @Test
    fun restAndSingleBumpDoNotArmOrTrigger() {
        val classifier = ColmiGestureClassifier()
        var t = 1000L
        // Steady 1.0g at rest
        repeat(10) {
            val out = classifier.onSample(t, 0.0, 0.0, 1.0)
            assertEquals(ColmiGestureClassifier.EventType.NONE, out.event)
            assertEquals(ColmiGestureClassifier.State.IDLE, out.state)
            t += 100L
        }
        // Single bump -> does not arm
        val bump = classifier.onSample(t, 1.8, 0.0, 0.0)
        assertEquals(ColmiGestureClassifier.EventType.NONE, bump.event)
        assertEquals(ColmiGestureClassifier.State.IDLE, bump.state)

        // Window passes, then another bump -> starts fresh pair, still IDLE
        t += 1500L
        val secondLateBump = classifier.onSample(t, 1.8, 0.0, 0.0)
        assertEquals(ColmiGestureClassifier.EventType.NONE, secondLateBump.event)
        assertEquals(ColmiGestureClassifier.State.IDLE, secondLateBump.state)
    }

    @Test
    fun doubleFlickArmsThenCommandFlickTriggersAndEntersCooldown() {
        val classifier = ColmiGestureClassifier()
        // Flick 1 at 1000ms
        assertEquals(
            ColmiGestureClassifier.EventType.NONE,
            classifier.onSample(1000L, 1.9, 0.0, 0.0).event,
        )
        // Flick 2 at 1300ms -> ARMED
        val armed = classifier.onSample(1300L, 0.0, 1.9, 0.0)
        assertEquals(ColmiGestureClassifier.EventType.ARMED, armed.event)
        assertEquals(ColmiGestureClassifier.State.ARMED, armed.state)

        // Flick during settle (<250ms) ignored
        assertEquals(
            ColmiGestureClassifier.EventType.NONE,
            classifier.onSample(1400L, 1.9, 0.0, 0.0).event,
        )

        // Command flick at 1900ms -> TRIGGERED -> COOLDOWN
        val trig = classifier.onSample(1900L, 0.0, 0.0, 2.0)
        assertEquals(ColmiGestureClassifier.EventType.TRIGGERED, trig.event)
        assertEquals(ColmiGestureClassifier.State.COOLDOWN, trig.state)

        // Flick during cooldown ignored
        val duringCooldown = classifier.onSample(2500L, 2.2, 0.0, 0.0, cooldownMs = 3000L)
        assertEquals(ColmiGestureClassifier.EventType.NONE, duringCooldown.event)
        assertEquals(ColmiGestureClassifier.State.COOLDOWN, duringCooldown.state)

        // After cooldown expires -> back to IDLE on next peak (starts new arm sequence)
        val afterCooldown = classifier.onSample(5100L, 1.9, 0.0, 0.0, cooldownMs = 3000L)
        assertEquals(ColmiGestureClassifier.EventType.NONE, afterCooldown.event)
        assertEquals(ColmiGestureClassifier.State.IDLE, afterCooldown.state)
    }

    @Test
    fun armWindowTimesOutSafely() {
        val classifier = ColmiGestureClassifier()
        classifier.onSample(1000L, 1.9, 0.0, 0.0)
        assertEquals(
            ColmiGestureClassifier.EventType.ARMED,
            classifier.onSample(1300L, 1.9, 0.0, 0.0, armWindowMs = 3000L).event,
        )
        // Sample after 3000ms arm window -> DISARMED_TIMEOUT
        val expired = classifier.onSample(4500L, 0.0, 0.0, 1.0, armWindowMs = 3000L)
        assertEquals(ColmiGestureClassifier.EventType.DISARMED_TIMEOUT, expired.event)
        assertEquals(ColmiGestureClassifier.State.IDLE, expired.state)
    }

    @Test
    fun gentleArmSwingRotationDoesNotArmOrTrigger() {
        val classifier = ColmiGestureClassifier()
        // Normal walking / swinging hand rotates gravity vector at ~5 Hz with low inertial delta (<= 1.15g total)
        classifier.onSample(1000L, 0.0, 0.0, 1.0, sensitivity = ColmiGestureClassifier.Sensitivity.HIGH)
        classifier.onSample(1200L, 1.05, 0.0, 0.0, sensitivity = ColmiGestureClassifier.Sensitivity.HIGH)
        val swing2 = classifier.onSample(1400L, 0.0, 1.08, 0.0, sensitivity = ColmiGestureClassifier.Sensitivity.HIGH)
        val swing3 = classifier.onSample(1600L, 0.0, 0.0, 1.12, sensitivity = ColmiGestureClassifier.Sensitivity.HIGH)
        assertEquals(ColmiGestureClassifier.EventType.NONE, swing2.event)
        assertEquals(ColmiGestureClassifier.State.IDLE, swing3.state)
    }

    @Test
    fun briskWristTwistsWithImpulseArmAndTriggerAtFiveHz() {
        val classifier = ColmiGestureClassifier()
        // Baseline steady posture (0, 0, 1)
        assertEquals(
            ColmiGestureClassifier.EventType.NONE,
            classifier.onSample(1000L, 0.0, 0.0, 1.0).event,
        )
        // 5 Hz (~190 ms) crisp wrist flick 1: real impulse (~1.42g total) + orientation snap
        assertEquals(
            ColmiGestureClassifier.EventType.NONE,
            classifier.onSample(1190L, 1.42, 0.0, 0.0).event,
        )
        // Crisp wrist flick 2 back at +200 ms -> ARMED
        val armed = classifier.onSample(1390L, 0.0, 0.0, 1.45)
        assertEquals(ColmiGestureClassifier.EventType.ARMED, armed.event)
        // Command flick at +400 ms -> TRIGGERED
        val triggered = classifier.onSample(1790L, 0.0, 1.50, 0.0)
        assertEquals(ColmiGestureClassifier.EventType.TRIGGERED, triggered.event)
    }

    @Test
    fun sensitivityAdjustsDynamicThreshold() {
        val cLow = ColmiGestureClassifier()
        val cHigh = ColmiGestureClassifier()
        // Moderate flick -> |totalG - 1| = 0.60g -> >= 0.50g (HIGH), < 1.05g (LOW)
        cLow.onSample(1000L, 0.0, 0.0, 1.60, sensitivity = ColmiGestureClassifier.Sensitivity.LOW)
        val outLow = cLow.onSample(1250L, 0.0, 0.0, 1.60, sensitivity = ColmiGestureClassifier.Sensitivity.LOW)
        assertEquals(ColmiGestureClassifier.State.IDLE, outLow.state)

        cHigh.onSample(1000L, 0.0, 0.0, 1.60, sensitivity = ColmiGestureClassifier.Sensitivity.HIGH)
        val outHigh = cHigh.onSample(1250L, 0.0, 0.0, 1.60, sensitivity = ColmiGestureClassifier.Sensitivity.HIGH)
        assertEquals(ColmiGestureClassifier.State.ARMED, outHigh.state)
    }

    @Test
    fun wavePulseArmsOnFirstWaveAndTriggersOnSecondThenCoolsDown() {
        val classifier = ColmiGestureClassifier()
        val first = classifier.onWavePulse(1000L, armWindowMs = 4000L, cooldownMs = 3000L)
        assertEquals(ColmiGestureClassifier.EventType.ARMED, first.event)
        assertEquals(ColmiGestureClassifier.State.ARMED, first.state)

        // Rapid duplicate bounce within settle window ignored
        val bounce = classifier.onWavePulse(1150L, armWindowMs = 4000L, cooldownMs = 3000L)
        assertEquals(ColmiGestureClassifier.EventType.NONE, bounce.event)

        val second = classifier.onWavePulse(1600L, armWindowMs = 4000L, cooldownMs = 3000L)
        assertEquals(ColmiGestureClassifier.EventType.TRIGGERED, second.event)
        assertEquals(ColmiGestureClassifier.State.COOLDOWN, second.state)

        // During cooldown -> ignored
        val duringCooldown = classifier.onWavePulse(3000L, armWindowMs = 4000L, cooldownMs = 3000L)
        assertEquals(ColmiGestureClassifier.EventType.NONE, duringCooldown.event)

        // After cooldown -> fresh wave arms again
        val afterCooldown = classifier.onWavePulse(5000L, armWindowMs = 4000L, cooldownMs = 3000L)
        assertEquals(ColmiGestureClassifier.EventType.ARMED, afterCooldown.event)
        assertEquals(ColmiGestureClassifier.State.ARMED, afterCooldown.state)

        // If arm window expires -> next wave re-arms cleanly
        val rearmed = classifier.onWavePulse(10500L, armWindowMs = 4000L, cooldownMs = 3000L)
        assertEquals(ColmiGestureClassifier.EventType.ARMED, rearmed.event)
        assertEquals(ColmiGestureClassifier.State.ARMED, rearmed.state)
    }

    @Test
    fun hybridWaveArmsAndClassifiesCircleSpellAtFiveHz() {
        val classifier = ColmiGestureClassifier()
        // Wave arms spell window (subsequent wave bounce ignored)
        val armed = classifier.onWavePulse(1000L, armWindowMs = 4000L, cooldownMs = 3000L, armForSpellWindow = true)
        assertEquals(ColmiGestureClassifier.EventType.ARMED, armed.event)
        val bounceWave = classifier.onWavePulse(1500L, armWindowMs = 4000L, cooldownMs = 3000L, armForSpellWindow = true)
        assertEquals(ColmiGestureClassifier.EventType.NONE, bounceWave.event)
        assertEquals(ColmiGestureClassifier.State.ARMED, bounceWave.state)

        // Settle period sample (~250ms)
        classifier.onSample(1200L, 0.0, 0.0, 1.0, spellClassificationEnabled = true)

        // Trace a tilted 3D hand circle over ~1.4s at 5 Hz (200ms step)
        val circleSamples = listOf(
            Triple(0.0, 0.0, 1.0),
            Triple(1.10, 0.30, 1.05),
            Triple(0.30, 1.15, 0.95),
            Triple(-1.05, 0.40, 0.90),
            Triple(-0.40, -1.05, 1.05),
            Triple(1.00, -0.40, 1.10),
            Triple(0.0, 0.0, 1.0),
        )
        var t = 1400L
        var triggered: ColmiGestureClassifier.Output? = null
        for ((gx, gy, gz) in circleSamples) {
            val out = classifier.onSample(t, gx, gy, gz, armWindowMs = 4000L, cooldownMs = 3000L, spellClassificationEnabled = true)
            if (out.event == ColmiGestureClassifier.EventType.TRIGGERED) {
                triggered = out
            }
            t += 200L
        }
        // Pause ~0.55s at rest so settle auto-finalizes spell immediately
        for (k in 0..3) {
            val out = classifier.onSample(t + k * 200L, 0.0, 0.0, 1.0, armWindowMs = 4000L, cooldownMs = 3000L, spellClassificationEnabled = true)
            if (out.event == ColmiGestureClassifier.EventType.TRIGGERED) {
                triggered = out
                break
            }
        }
        assertEquals(ColmiGestureClassifier.EventType.TRIGGERED, triggered?.event)
        assertEquals(ColmiGestureClassifier.GestureType.CIRCLE, triggered?.gesture)
        assertEquals(ColmiGestureClassifier.State.COOLDOWN, classifier.state)
    }

    @Test
    fun hybridClassifiesLightningZigZagSpell() {
        val classifier = ColmiGestureClassifier()
        classifier.onWavePulse(1000L, armWindowMs = 4000L, cooldownMs = 3000L, armForSpellWindow = true)
        // Brisk linear back-and-forth shake along diagonal axis at 5 Hz
        val zigZagSamples = listOf(
            Triple(0.0, 0.0, 1.0),
            Triple(1.45, 1.05, 0.60),
            Triple(-1.35, -1.00, 0.80),
            Triple(1.40, 1.00, 0.70),
            Triple(-1.30, -0.95, 0.85),
            Triple(0.0, 0.0, 1.0),
            Triple(0.0, 0.0, 1.0),
            Triple(0.0, 0.0, 1.0),
        )
        var t = 1400L
        var triggered: ColmiGestureClassifier.Output? = null
        for ((gx, gy, gz) in zigZagSamples) {
            val out = classifier.onSample(t, gx, gy, gz, armWindowMs = 4000L, cooldownMs = 3000L, spellClassificationEnabled = true)
            if (out.event == ColmiGestureClassifier.EventType.TRIGGERED) {
                triggered = out
                break
            }
            t += 200L
        }
        assertEquals(ColmiGestureClassifier.EventType.TRIGGERED, triggered?.event)
        assertEquals(ColmiGestureClassifier.GestureType.ZIGZAG, triggered?.gesture)
    }

    @Test
    fun hybridClassifiesPalmFlipSpell() {
        val classifier = ColmiGestureClassifier()
        classifier.onWavePulse(1000L, armWindowMs = 4000L, cooldownMs = 3000L, armForSpellWindow = true)
        // Smooth ~120 degree wrist/palm turn held steady without violent multi-reversal shaking
        val flipSamples = listOf(
            Triple(0.0, 0.0, 1.0),
            Triple(0.0, 0.60, 0.80),
            Triple(0.0, 0.95, -0.35),
            Triple(0.0, 0.75, -0.66),
            Triple(0.0, 0.75, -0.66),
            Triple(0.0, 0.75, -0.66),
            Triple(0.0, 0.75, -0.66),
        )
        var t = 1400L
        var triggered: ColmiGestureClassifier.Output? = null
        for ((gx, gy, gz) in flipSamples) {
            val out = classifier.onSample(t, gx, gy, gz, armWindowMs = 4000L, cooldownMs = 3000L, spellClassificationEnabled = true)
            if (out.event == ColmiGestureClassifier.EventType.TRIGGERED) {
                triggered = out
                break
            }
            t += 200L
        }
        assertEquals(ColmiGestureClassifier.EventType.TRIGGERED, triggered?.event)
        assertEquals(ColmiGestureClassifier.GestureType.PALM_FLIP, triggered?.gesture)
    }

    @Test
    fun hybridStillWindowTimesOutSafely() {
        val classifier = ColmiGestureClassifier()
        classifier.onWavePulse(1000L, armWindowMs = 4000L, cooldownMs = 3000L, armForSpellWindow = true)
        classifier.onSample(1400L, 0.0, 0.0, 1.0, spellClassificationEnabled = true)
        classifier.onSample(2400L, 0.0, 0.0, 1.0, spellClassificationEnabled = true)
        val timeout = classifier.pollTimeout(5200L, armWindowMs = 4000L, cooldownMs = 3000L, allowSpellCompletionOnTimeout = true)
        assertEquals(ColmiGestureClassifier.EventType.DISARMED_TIMEOUT, timeout.event)
        assertEquals(ColmiGestureClassifier.State.IDLE, timeout.state)
    }

    @Test
    fun mildRestingSwayDuringArmedWindowDoesNotFalseTrigger() {
        val classifier = ColmiGestureClassifier()
        classifier.onWavePulse(1000L, armWindowMs = 4000L, cooldownMs = 3000L, armForSpellWindow = true)
        var t = 1300L
        // 20 low-amplitude (~0.18g) fidget/rest samples over ~3.8s -> must disarm rather than trigger flick
        repeat(20) { i ->
            val dx = if (i % 2 == 0) 0.12 else -0.10
            val out = classifier.onSample(
                t,
                dx,
                0.08,
                1.0,
                sensitivity = ColmiGestureClassifier.Sensitivity.LOW,
                armWindowMs = 4000L,
                cooldownMs = 3000L,
                spellClassificationEnabled = true,
            )
            assertEquals(ColmiGestureClassifier.EventType.NONE, out.event)
            t += 190L
        }
        val timeout = classifier.onSample(
            5200L,
            0.0,
            0.0,
            1.0,
            sensitivity = ColmiGestureClassifier.Sensitivity.LOW,
            armWindowMs = 4000L,
            cooldownMs = 3000L,
            spellClassificationEnabled = true,
        )
        assertEquals(ColmiGestureClassifier.EventType.DISARMED_TIMEOUT, timeout.event)
        assertEquals(ColmiGestureClassifier.State.IDLE, timeout.state)
    }

    @Test
    fun walkingArmSwingNeverArmsAccelOrTriggersAnySpell() {
        val accelOnly = ColmiGestureClassifier()
        val armedHybrid = ColmiGestureClassifier()
        armedHybrid.onWavePulse(1000L, armWindowMs = 4000L, cooldownMs = 3000L, armForSpellWindow = true)

        // Realistic 1 Hz pendulum walking arm swings (+-60 deg gravity swing, ~0.25g centripetal peak)
        var t = 1300L
        repeat(18) { step ->
            val phase = step * 1.1 // ~5 Hz sample spacing
            val pitchRad = Math.toRadians(60.0) * kotlin.math.sin(phase)
            val totalMag = 1.0 + 0.25 * kotlin.math.cos(phase) * kotlin.math.cos(phase)
            val gy = totalMag * kotlin.math.sin(pitchRad)
            val gz = totalMag * kotlin.math.cos(pitchRad)

            val continuousOut = accelOnly.onSample(
                t,
                0.08,
                gy,
                gz,
                sensitivity = ColmiGestureClassifier.Sensitivity.LOW,
                spellClassificationEnabled = true,
            )
            assertEquals(ColmiGestureClassifier.State.IDLE, continuousOut.state)

            val hybridOut = armedHybrid.onSample(
                t,
                0.08,
                gy,
                gz,
                sensitivity = ColmiGestureClassifier.Sensitivity.LOW,
                armWindowMs = 4000L,
                cooldownMs = 3000L,
                spellClassificationEnabled = true,
            )
            assertEquals(ColmiGestureClassifier.GestureType.NONE, hybridOut.gesture)
            t += 200L
        }

        val endOut = armedHybrid.pollTimeout(
            5200L,
            armWindowMs = 4000L,
            cooldownMs = 3000L,
            sensitivity = ColmiGestureClassifier.Sensitivity.LOW,
            allowSpellCompletionOnTimeout = false,
        )
        assertEquals(ColmiGestureClassifier.EventType.DISARMED_TIMEOUT, endOut.event)
        assertEquals(ColmiGestureClassifier.State.IDLE, endOut.state)
    }
}
