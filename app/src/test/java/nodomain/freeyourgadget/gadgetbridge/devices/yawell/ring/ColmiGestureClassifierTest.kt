package nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ColmiGestureClassifierTest {

    @Test
    fun restAndSingleBumpDoNotArmOrTrigger() {
        val classifier = ColmiGestureClassifier()
        var t = 1000L
        repeat(10) {
            val out = classifier.onSample(t, 0.0, 0.0, 1.0)
            assertEquals(ColmiGestureClassifier.EventType.NONE, out.event)
            assertEquals(ColmiGestureClassifier.State.IDLE, out.state)
            t += 100L
        }
        // Single bump (step = 2.6g) -> stays IDLE waiting for second crisp flick
        val bump = classifier.onSample(t, 2.5, 0.0, 0.0)
        assertEquals(ColmiGestureClassifier.EventType.NONE, bump.event)
        assertEquals(ColmiGestureClassifier.State.IDLE, bump.state)

        // Pair window expires, another bump starts fresh pair, still IDLE
        t += 1800L
        val secondLateBump = classifier.onSample(t, 2.5, 0.0, 0.0)
        assertEquals(ColmiGestureClassifier.EventType.NONE, secondLateBump.event)
        assertEquals(ColmiGestureClassifier.State.IDLE, secondLateBump.state)
    }

    @Test
    fun doubleFlickArmsThenCommandFlickTriggersAndEntersCooldown() {
        val classifier = ColmiGestureClassifier()
        assertEquals(
            ColmiGestureClassifier.EventType.NONE,
            classifier.onSample(1000L, 2.6, 0.0, 0.0).event,
        )
        val armed = classifier.onSample(1400L, 0.0, 2.7, 0.0)
        assertEquals(ColmiGestureClassifier.EventType.ARMED, armed.event)
        assertEquals(ColmiGestureClassifier.State.ARMED, armed.state)

        // Flick during settle (<320ms) ignored
        assertEquals(
            ColmiGestureClassifier.EventType.NONE,
            classifier.onSample(1550L, 2.6, 0.0, 0.0).event,
        )

        // Command flick at 1950ms -> TRIGGERED -> COOLDOWN
        val trig = classifier.onSample(1950L, 0.0, 0.0, 2.8)
        assertEquals(ColmiGestureClassifier.EventType.TRIGGERED, trig.event)
        assertEquals(ColmiGestureClassifier.State.COOLDOWN, trig.state)

        // Ignored during cooldown
        val duringCooldown = classifier.onSample(2500L, 2.9, 0.0, 0.0, cooldownMs = 3000L)
        assertEquals(ColmiGestureClassifier.EventType.NONE, duringCooldown.event)
        assertEquals(ColmiGestureClassifier.State.COOLDOWN, duringCooldown.state)

        // After cooldown expires -> back to IDLE
        val afterCooldown = classifier.onSample(5100L, 2.6, 0.0, 0.0, cooldownMs = 3000L)
        assertEquals(ColmiGestureClassifier.EventType.NONE, afterCooldown.event)
        assertEquals(ColmiGestureClassifier.State.IDLE, afterCooldown.state)
    }

    @Test
    fun armWindowTimesOutSafely() {
        val classifier = ColmiGestureClassifier()
        classifier.onSample(1000L, 2.6, 0.0, 0.0)
        assertEquals(
            ColmiGestureClassifier.EventType.ARMED,
            classifier.onSample(1400L, 0.0, 2.6, 0.0, armWindowMs = 3000L).event,
        )
        val expired = classifier.onSample(4600L, 0.0, 0.0, 1.0, armWindowMs = 3000L)
        assertEquals(ColmiGestureClassifier.EventType.DISARMED_TIMEOUT, expired.event)
        assertEquals(ColmiGestureClassifier.State.IDLE, expired.state)
    }

    @Test
    fun gentleArmSwingRotationDoesNotArmOrTrigger() {
        val classifier = ColmiGestureClassifier()
        classifier.onSample(1000L, 0.0, 0.0, 1.0, sensitivity = ColmiGestureClassifier.Sensitivity.HIGH)
        classifier.onSample(1200L, 1.05, 0.0, 0.0, sensitivity = ColmiGestureClassifier.Sensitivity.HIGH)
        val swing2 = classifier.onSample(1400L, 0.0, 1.08, 0.0, sensitivity = ColmiGestureClassifier.Sensitivity.HIGH)
        val swing3 = classifier.onSample(1600L, 0.0, 0.0, 1.12, sensitivity = ColmiGestureClassifier.Sensitivity.HIGH)
        assertEquals(ColmiGestureClassifier.EventType.NONE, swing2.event)
        assertEquals(ColmiGestureClassifier.State.IDLE, swing3.state)
    }

    @Test
    fun sensitivityAdjustsSnapThresholdCleanly() {
        val cLow = ColmiGestureClassifier()
        val cHigh = ColmiGestureClassifier()
        // Soft snap: step ~ 1.85g -> >= HIGH (1.65g), < LOW (2.45g)
        cLow.onSample(1000L, 0.0, 0.0, 1.0, sensitivity = ColmiGestureClassifier.Sensitivity.LOW)
        cLow.onSample(1100L, 1.85, 0.0, 1.0, sensitivity = ColmiGestureClassifier.Sensitivity.LOW)
        val outLow = cLow.onSample(1450L, 0.0, 0.0, 2.05, sensitivity = ColmiGestureClassifier.Sensitivity.LOW)
        assertEquals(ColmiGestureClassifier.State.IDLE, outLow.state)

        cHigh.onSample(1000L, 0.0, 0.0, 1.0, sensitivity = ColmiGestureClassifier.Sensitivity.HIGH)
        cHigh.onSample(1100L, 1.85, 0.0, 1.0, sensitivity = ColmiGestureClassifier.Sensitivity.HIGH)
        val outHigh = cHigh.onSample(1450L, 0.0, 0.0, 2.05, sensitivity = ColmiGestureClassifier.Sensitivity.HIGH)
        assertEquals(ColmiGestureClassifier.State.ARMED, outHigh.state)
    }

    @Test
    fun smartWaveVerifyWakesOnWaveIgnoresWalkAndConfirmsCrispFlick() {
        val classifier = ColmiGestureClassifier()
        val wake = classifier.onWavePulse(1000L, armForSpellWindow = false, verifyWithAccel = true)
        assertEquals(ColmiGestureClassifier.EventType.VERIFY_STARTED, wake.event)
        assertEquals(ColmiGestureClassifier.State.VERIFYING, wake.state)

        // Duplicate 0x02 bounce while verifying is ignored
        assertEquals(
            ColmiGestureClassifier.EventType.NONE,
            classifier.onWavePulse(1300L, armForSpellWindow = false, verifyWithAccel = true).event,
        )

        // Real flick after verify settle -> TRIGGERED immediately
        classifier.onSample(1250L, 0.0, 0.0, 1.0, sensitivity = ColmiGestureClassifier.Sensitivity.LOW)
        val confirmed = classifier.onSample(1360L, 2.6, 0.5, 0.1, sensitivity = ColmiGestureClassifier.Sensitivity.LOW)
        assertEquals(ColmiGestureClassifier.EventType.TRIGGERED, confirmed.event)
        assertEquals(ColmiGestureClassifier.GestureType.WAVE_OR_FLICK, confirmed.gesture)
        assertEquals(ColmiGestureClassifier.State.COOLDOWN, confirmed.state)
    }

    @Test
    fun realRecordedWalkingNeverVerifiesOrTriggersSpells() {
        // Real 10 Hz COLMI Ring 2 trace captured during brisk walking arm-swings
        val walkSamples = listOf(
            listOf(7009L, 0.7578, -0.1328, 1.1484),
            listOf(7107L, 0.6875, 0.3359, 1.3984),
            listOf(7206L, 0.5781, 0.4453, 1.3203),
            listOf(7304L, 0.0313, -0.1094, 1.9766),
            listOf(7453L, 0.1172, -0.3438, 1.2969),
            listOf(7563L, -0.0625, -0.6094, 0.9844),
            listOf(7641L, 0.4766, -0.4219, 1.2422),
            listOf(7743L, 0.5313, -0.3281, 1.1484),
            listOf(7838L, 0.4063, -0.1641, 1.2656),
            listOf(7936L, 0.4844, 0.0859, 1.2031),
            listOf(8033L, 0.5313, 0.2891, 1.2813),
            listOf(8131L, 0.4844, 0.3516, 1.2656),
            listOf(8227L, 0.4063, -0.0078, 1.5156),
            listOf(8328L, 0.6719, -0.4063, 1.5469),
            listOf(8420L, 0.5078, -0.5391, 1.6328),
            listOf(8521L, 0.2578, -0.7109, 0.9297),
            listOf(8613L, 0.0469, -0.7188, 0.6719),
            listOf(8758L, 0.1172, -0.3594, 1.0703),
            listOf(8865L, 0.0547, -0.0469, 1.6563),
            listOf(8979L, 0.3594, 0.2344, 1.5078),
            listOf(9305L, 0.9453, -0.3516, 1.3672),
            listOf(9449L, 0.5938, -0.8125, 1.9688),
            listOf(9560L, -0.0156, -1.0938, 0.9141),
            listOf(9645L, 0.2813, -0.6406, 1.2109),
            listOf(9750L, 0.3281, -0.1563, 0.9297),
        )

        val verifyClassifier = ColmiGestureClassifier()
        // Simulate accidental hardware 0x02 wake while walking
        assertEquals(
            ColmiGestureClassifier.EventType.VERIFY_STARTED,
            verifyClassifier.onWavePulse(7000L, armForSpellWindow = true, verifyWithAccel = true).event,
        )
        for (row in walkSamples) {
            val out = verifyClassifier.onSample(
                row[0] as Long,
                row[1] as Double,
                row[2] as Double,
                row[3] as Double,
                sensitivity = ColmiGestureClassifier.Sensitivity.LOW,
                spellClassificationEnabled = true,
            )
            assertEquals(ColmiGestureClassifier.GestureType.NONE, out.gesture)
            assertEquals(false, out.event == ColmiGestureClassifier.EventType.ARMED)
            assertEquals(false, out.event == ColmiGestureClassifier.EventType.TRIGGERED)
        }
        assertEquals(ColmiGestureClassifier.State.IDLE, verifyClassifier.state)
    }

    @Test
    fun realRecordedSpellsAllClassifyAccuratelyAtTenHz() {
        fun armAndFeed(trace: List<List<Number>>): ColmiGestureClassifier.Output? {
            val c = ColmiGestureClassifier()
            val t0 = trace.first()[0].toLong() - 800L
            // Wake + confirm crisp snap to enter ARMED cleanly
            c.onWavePulse(t0, armForSpellWindow = true, verifyWithAccel = true)
            c.onSample(t0 + 250L, 0.0, 0.0, 1.0, spellClassificationEnabled = true)
            c.onSample(t0 + 350L, 2.8, 0.0, 0.0, spellClassificationEnabled = true)
            for (row in trace) {
                val out = c.onSample(
                    row[0].toLong(),
                    row[1].toDouble(),
                    row[2].toDouble(),
                    row[3].toDouble(),
                    sensitivity = ColmiGestureClassifier.Sensitivity.LOW,
                    armWindowMs = 5000L,
                    spellClassificationEnabled = true,
                )
                if (out.event == ColmiGestureClassifier.EventType.TRIGGERED) {
                    return out
                }
            }
            // Extra steady sample to let settle trigger if last point ended moving
            val last = trace.last()
            for (k in 1..4) {
                val out = c.onSample(
                    last[0].toLong() + k * 100L,
                    last[1].toDouble(),
                    last[2].toDouble(),
                    last[3].toDouble(),
                    sensitivity = ColmiGestureClassifier.Sensitivity.LOW,
                    armWindowMs = 5000L,
                    spellClassificationEnabled = true,
                )
                if (out.event == ColmiGestureClassifier.EventType.TRIGGERED) {
                    return out
                }
            }
            return null
        }

        val realFlick = listOf(
            listOf(630, 0.4063, 0.9297, 0.0234),
            listOf(774, 0.4063, 0.9297, 0.0234),
            listOf(872, -1.1094, -4.0, 1.125),
            listOf(973, 3.2578, 1.3984, 3.25),
            listOf(1073, 0.4297, 0.6016, 0.0313),
            listOf(1177, 0.3672, 0.8203, 0.0625),
            listOf(1263, 0.6484, 0.7031, 0.0234),
            listOf(1371, 0.7031, 0.7188, -0.0703),
        )
        assertEquals(ColmiGestureClassifier.GestureType.WAVE_OR_FLICK, armAndFeed(realFlick)?.gesture)

        val realCircle = listOf(
            listOf(2945, -0.1875, 0.9531, 0.0391),
            listOf(3045, -0.1875, 1.0156, 0.0938),
            listOf(3143, -0.1406, 1.0234, 0.1016),
            listOf(3259, -0.0703, 0.9219, 0.0234),
            listOf(3350, 0.3203, 1.1797, -0.0391),
            listOf(3434, -0.2813, 1.6406, 0.4063),
            listOf(3541, -0.8984, 1.2109, 0.3828),
            listOf(3639, -0.9844, 0.6641, 0.3672),
            listOf(3727, -0.5703, 0.2266, -0.0156),
            listOf(3821, -0.4531, 0.2109, -0.2344),
            listOf(3921, -0.1641, 0.1563, -0.3984),
            listOf(4021, 0.4141, 0.5234, -0.375),
            listOf(4130, 0.4609, 0.9297, -0.1563),
            listOf(4233, 0.6094, 1.2734, -0.0156),
            listOf(4307, 0.2422, 1.375, 0.125),
            listOf(4410, -0.3594, 1.3594, 0.3516),
            listOf(4518, -0.6797, 1.25, 0.4219),
            listOf(4608, -0.4609, 0.7109, 0.1484),
            listOf(4715, -0.2734, 0.8125, 0.0703),
            listOf(4799, -0.1328, 1.0313, 0.0469),
            listOf(4900, -0.1484, 1.0, 0.0469),
        )
        assertEquals(ColmiGestureClassifier.GestureType.CIRCLE, armAndFeed(realCircle)?.gesture)

        val realPalmFlip = listOf(
            listOf(1115, 0.9922, -0.4766, -0.0703),
            listOf(1204, 1.1094, -0.1406, -0.1094),
            listOf(1302, 1.0391, -0.0156, -0.1484),
            listOf(1401, 0.7188, 0.5859, -0.2109),
            listOf(1499, 0.3203, 0.75, -0.2734),
            listOf(1606, -0.2734, 0.6328, -0.3438),
            listOf(1691, -0.625, 0.3672, -0.2266),
            listOf(1786, -1.1328, 0.3438, -0.2109),
            listOf(1898, -1.0078, 0.2891, -0.2422),
            listOf(2001, -0.9531, 0.3672, -0.2266),
            listOf(2333, -0.8594, 0.4063, -0.2188),
            listOf(2425, -0.9141, 0.4219, -0.2031),
        )
        assertEquals(ColmiGestureClassifier.GestureType.PALM_FLIP, armAndFeed(realPalmFlip)?.gesture)

        val realShake = listOf(
            listOf(983, -0.125, 0.9922, 0.2266),
            listOf(1092, -0.1406, 0.9141, 0.1172),
            listOf(1174, 0.7422, -0.3359, -2.7109),
            listOf(1274, 1.3047, -0.4063, -0.3359),
            listOf(1372, 0.9453, 1.0547, 2.7813),
            listOf(1467, 0.6563, 0.5859, 2.2656),
            listOf(1562, 1.0313, 0.4688, 1.1953),
            listOf(1683, 1.5781, -0.3594, -1.8203),
            listOf(2032, 2.2422, 1.25, 2.0781),
            listOf(2343, 0.6641, 0.7109, 0.2344),
            listOf(2443, 0.7891, 0.7734, 0.1797),
            listOf(2540, 0.6484, 0.6641, 0.1016),
            listOf(2638, 0.6797, 0.7891, 0.1406),
        )
        assertEquals(ColmiGestureClassifier.GestureType.ZIGZAG, armAndFeed(realShake)?.gesture)
    }
}
