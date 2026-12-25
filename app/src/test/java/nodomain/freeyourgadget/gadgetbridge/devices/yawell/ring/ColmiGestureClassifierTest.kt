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
    fun wristOrientationFlicksArmAndTriggerAtFiveHz() {
        val classifier = ColmiGestureClassifier()
        // Baseline steady posture (0, 0, 1)
        assertEquals(
            ColmiGestureClassifier.EventType.NONE,
            classifier.onSample(1000L, 0.0, 0.0, 1.0).event,
        )
        // 5 Hz (~190 ms) wrist twist 1: mag stays ~1.0g, vector rotates to (1, 0, 0)
        assertEquals(
            ColmiGestureClassifier.EventType.NONE,
            classifier.onSample(1190L, 1.0, 0.0, 0.0).event,
        )
        // Wrist twist 2 back at +200 ms -> ARMED
        val armed = classifier.onSample(1390L, 0.0, 0.0, 1.0)
        assertEquals(ColmiGestureClassifier.EventType.ARMED, armed.event)
        // Command twist at +400 ms -> TRIGGERED
        val triggered = classifier.onSample(1790L, 0.0, 1.0, 0.0)
        assertEquals(ColmiGestureClassifier.EventType.TRIGGERED, triggered.event)
    }

    @Test
    fun sensitivityAdjustsDynamicThreshold() {
        val cLow = ColmiGestureClassifier()
        val cHigh = ColmiGestureClassifier()
        // Start at neutral rest (0, 0, 1), then mild flick -> |totalG - 1| = 0.25g, delta ~= 0.25g -> < 0.50g (LOW), >= 0.20g (HIGH)
        cLow.onSample(1000L, 0.0, 0.0, 1.25, sensitivity = ColmiGestureClassifier.Sensitivity.LOW)
        val outLow = cLow.onSample(1250L, 0.0, 0.0, 1.25, sensitivity = ColmiGestureClassifier.Sensitivity.LOW)
        assertEquals(ColmiGestureClassifier.State.IDLE, outLow.state)

        cHigh.onSample(1000L, 0.0, 0.0, 1.25, sensitivity = ColmiGestureClassifier.Sensitivity.HIGH)
        val outHigh = cHigh.onSample(1250L, 0.0, 0.0, 1.25, sensitivity = ColmiGestureClassifier.Sensitivity.HIGH)
        assertEquals(ColmiGestureClassifier.State.ARMED, outHigh.state)
    }
}
