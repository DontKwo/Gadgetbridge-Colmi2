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
}
