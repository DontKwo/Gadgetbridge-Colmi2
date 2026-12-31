package nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring

import nodomain.freeyourgadget.gadgetbridge.widgets.ColmiGestureWidgetLogic
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ColmiWidgetAndAutomationTest {

    @Test
    fun widgetToggleEnablesPollingModeAndTurnsOffCleanly() {
        val turnedOn = ColmiGestureWidgetLogic.nextStateOnToggle(
            currentlyEnabled = false,
            currentMode = ColmiGesturePrefs.MODE_WAVE_02,
        )
        assertTrue(turnedOn.enabled)
        assertEquals(ColmiGesturePrefs.MODE_ACCEL_A1, turnedOn.mode)
        assertTrue(ColmiGestureWidgetLogic.isPollingActive(turnedOn.enabled, turnedOn.mode))

        val turnedOff = ColmiGestureWidgetLogic.nextStateOnToggle(
            currentlyEnabled = true,
            currentMode = ColmiGesturePrefs.MODE_ACCEL_A1,
        )
        assertFalse(turnedOff.enabled)
        assertFalse(ColmiGestureWidgetLogic.isPollingActive(turnedOff.enabled, turnedOff.mode))
    }

    @Test
    fun homeAssistantParsesControllableEntitiesAndBuildsServicePayloads() {
        val rawStates = """
            [
              {"entity_id":"light.living_room","state":"off","attributes":{"friendly_name":"Living Room Lamp"}},
              {"entity_id":"sensor.cpu_temp","state":"48.2","attributes":{"friendly_name":"CPU Temp"}},
              {"entity_id":"scene.movie_night","state":"scening","attributes":{"friendly_name":"Movie Night"}},
              {"entity_id":"switch.coffee_maker","state":"off","attributes":{}}
            ]
        """.trimIndent()

        val entities = ColmiHomeAssistantClient.parseControllableEntitiesJson(rawStates)
        assertEquals(3, entities.size)
        assertEquals("light.living_room", entities[0].entityId)
        assertEquals("Living Room Lamp", entities[0].friendlyName)
        assertEquals("Coffee maker", entities[1].friendlyName)
        assertEquals("scene.movie_night", entities[2].entityId)

        val roundTrip = ColmiHomeAssistantClient.parseCachedEntitiesJson(
            ColmiHomeAssistantClient.serializeEntitiesJson(entities)
        )
        assertEquals(entities, roundTrip)

        val payload = ColmiHomeAssistantClient.buildServicePayload(
            "light.living_room",
            """{"brightness_pct":65}""",
        )
        assertTrue(payload.contains("\"entity_id\":\"light.living_room\""))
        assertTrue(payload.contains("\"brightness_pct\":65"))

        assertEquals("http://homeassistant:8123", ColmiHomeAssistantClient.normalizeBaseUrl("homeassistant:8123/"))
        assertEquals("abc123", ColmiHomeAssistantClient.parseOAuthQueryCode("GET /callback?code=abc123&state=1 HTTP/1.1"))
        assertNull(ColmiHomeAssistantClient.parseOAuthQueryCode("GET /callback?error=denied HTTP/1.1"))
    }

    @Test
    fun actionCatalogSearchesSynonymsAndSerializesChainsWithLegacyCompat() {
        val haEntities = listOf(
            ColmiHomeAssistantClient.HaEntity("light.bedroom_lamp", "light", "Bedroom Lamp", "off"),
            ColmiHomeAssistantClient.HaEntity("scene.goodnight", "scene", "Goodnight", "scening"),
        )
        val combined = ColmiGestureActionCatalog.homeAssistantEntries(haEntities) + ColmiGestureActionCatalog.builtInEntries()

        val torchHits = ColmiGestureActionCatalog.search(combined, "torch")
        assertTrue(torchHits.any { it.id == ColmiGestureActionCatalog.ID_TORCH_TOGGLE })

        val bedroomHits = ColmiGestureActionCatalog.search(combined, "bedroom", ColmiGestureActionCatalog.Category.SMART_HOME)
        assertTrue(bedroomHits.any { it.title == "Toggle Bedroom Lamp" })
        assertTrue(bedroomHits.any { it.title == "Turn OFF Bedroom Lamp" })

        // Plain string action ID stays readable and serializes identically
        val legacyParsed = ColmiGestureActionCatalog.parseBinding(ColmiGesturePrefs.ACTION_MEDIA_PLAY_PAUSE)
        assertEquals(1, legacyParsed.size)
        assertEquals(ColmiGesturePrefs.ACTION_MEDIA_PLAY_PAUSE, ColmiGestureActionCatalog.serializeBinding(legacyParsed))

        // Multi-step macro chain roundtrip
        val chain = listOf(
            ColmiGestureActionCatalog.ActionStep(
                ColmiGestureActionCatalog.ID_HA_SERVICE,
                "Turn OFF Bedroom Lamp",
                mapOf("domain" to "light", "service" to "turn_off", "entity_id" to "light.bedroom_lamp"),
            ),
            ColmiGestureActionCatalog.ActionStep(
                ColmiGestureActionCatalog.ID_DND_TOGGLE,
                "Toggle Do Not Disturb",
            ),
        )
        val serialized = ColmiGestureActionCatalog.serializeBinding(chain)
        val restored = ColmiGestureActionCatalog.parseBinding(serialized)
        assertEquals(2, restored.size)
        assertEquals("light.bedroom_lamp", restored[0].params["entity_id"])
        assertEquals(ColmiGestureActionCatalog.ID_DND_TOGGLE, restored[1].id)
        assertEquals("Turn OFF Bedroom Lamp + Toggle Do Not Disturb", ColmiGestureActionCatalog.describeBinding(serialized))
    }

    @Test
    fun infiniteNegativeCalibratorBlocksEverydaySpikesAndPersistsProfile() {
        val calibrator = ColmiNegativeCalibrator(ColmiGestureClassifier.Sensitivity.HIGH)
        calibrator.reset(1000L, "Running / Jogging")

        var t = 1000L
        // Simulate brisk jogging arm swings that cross HIGH sensitivity (1.80g step / 0.50g md)
        repeat(8) {
            calibrator.onSample(t, 0.0, 0.0, 1.0)
            t += 100L
            calibrator.onSample(t, 1.95, 0.2, 0.65)
            t += 100L
            calibrator.onSample(t, 0.1, 0.0, 1.0)
            t += 220L
            calibrator.onSample(t, 0.1, 1.98, 0.60)
            t += 100L
            calibrator.onSample(t, 0.0, 0.0, 1.0)
            t += 600L
        }

        // Simulate sipping coffee: gentle wrist rotation (~115 deg tilt)
        calibrator.setActivityTag("Coffee / Drinking")
        val coffeeAngles = listOf(
            Triple(0.0, 0.0, 1.0),
            Triple(0.35, 0.0, 0.94),
            Triple(0.75, 0.0, 0.66),
            Triple(0.95, 0.0, 0.25),
            Triple(0.92, 0.0, -0.35),
            Triple(0.91, 0.0, -0.38),
            Triple(0.91, 0.0, -0.38),
        )
        for ((gx, gy, gz) in coffeeAngles) {
            calibrator.onSample(t, gx, gy, gz)
            t += 150L
        }

        val report = calibrator.analyzeAndRecommend(t)
        assertTrue(report.snapshot.sampleCount >= 40L)
        assertTrue(report.snapshot.tagCounts.containsKey("Running / Jogging"))
        assertTrue(report.snapshot.tagCounts.containsKey("Coffee / Drinking"))
        assertEquals(0, report.falseTriggersAfterReplay)
        assertTrue(report.recommendedProfile.armStepG > ColmiGestureClassifier.Sensitivity.HIGH.armStepG)

        // JSON persistence roundtrip
        val parsedProfile = ColmiNegativeCalibrator.CalibratedProfile.fromJson(report.recommendedProfile.toJson())
        assertNotNull(parsedProfile)
        assertEquals(report.recommendedProfile.armStepG, parsedProfile!!.armStepG, 1e-6)

        // Replay the same jogging snap with calibrated profile: must stay IDLE
        val classifier = ColmiGestureClassifier()
        var rt = 5000L
        classifier.onSample(rt, 0.0, 0.0, 1.0, ColmiGestureClassifier.Sensitivity.HIGH, calibratedProfile = parsedProfile)
        rt += 100L
        classifier.onSample(rt, 1.95, 0.2, 0.65, ColmiGestureClassifier.Sensitivity.HIGH, calibratedProfile = parsedProfile)
        rt += 250L
        val out = classifier.onSample(rt, 0.1, 1.98, 0.60, ColmiGestureClassifier.Sensitivity.HIGH, calibratedProfile = parsedProfile)
        assertEquals(ColmiGestureClassifier.State.IDLE, out.state)
    }
}
