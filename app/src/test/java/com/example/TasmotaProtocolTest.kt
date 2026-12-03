package com.example

import com.example.ambilight.ScreenColorExtractor
import com.example.audio.BeatDetector
import com.example.dance.DancePartyVibe
import com.example.data.location.LocationResolver
import com.example.data.model.HardwareTimer
import com.example.data.model.TasmotaPresets
import com.example.data.network.TasmotaApiClient
import com.example.data.prefs.BulbPreferences
import com.example.ui.util.ColorUtils
import com.example.work.CircadianSchedule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class TasmotaProtocolTest {

    @Test
    fun buildCommandRequest_alwaysIncludesCsrfRefererAndCleanHttpUrlEncoding() {
        val request = TasmotaApiClient.buildCommandRequest("192.168.1.7", "Status 11")
        assertEquals("http://192.168.1.7/cm?cmnd=Status%2011", request.url.toString())
        assertEquals("Status 11", request.url.queryParameter("cmnd"))
        assertEquals("http://192.168.1.7/", request.header("Referer"))
    }

    @Test
    fun dancePartyInitAndStaticScenes_enforceFade0ForDynamicAndFade1Speed5ForStatic() {
        val danceParty = TasmotaPresets.scenes.first { it.id == "dance_party" }
        assertEquals(
            "Backlog Power ON; Scheme 0; Fade 0; Speed 1",
            danceParty.backlogCommand
        )
        assertEquals(0, danceParty.targetScheme)

        val movieScene = TasmotaPresets.scenes.first { it.id == "movie_night" }
        assertEquals("Backlog Scheme 0; Fade 1; Speed 5; Power ON; CT 480; Dimmer 25", movieScene.backlogCommand)

        val reading = TasmotaPresets.scenes.first { it.id == "reading" }
        assertEquals("Backlog Scheme 0; Fade 1; Speed 5; Power ON; CT 250; Dimmer 100", reading.backlogCommand)

        val party = TasmotaPresets.scenes.first { it.id == "party" }
        assertEquals("Backlog Scheme 0; Fade 1; Speed 5; Power ON; Color FF0080; Dimmer 100", party.backlogCommand)

        val relax = TasmotaPresets.scenes.first { it.id == "relax" }
        assertEquals("Backlog Scheme 0; Fade 1; Speed 5; Power ON; CT 450; Dimmer 45", relax.backlogCommand)

        // All static scenes must re-enable Scheme 0; Fade 1; Speed 5; before changing state
        TasmotaPresets.scenes.filter { it.id != "dance_party" }.forEach { scene ->
            assertTrue("${scene.name} must reset Scheme 0 and Fade 1; Speed 5", scene.backlogCommand.startsWith("Backlog Scheme 0; Fade 1; Speed 5;"))
        }

        val request = TasmotaApiClient.buildCommandRequest("192.168.1.7", danceParty.backlogCommand)
        assertEquals("http://192.168.1.7/", request.header("Referer"))
        assertEquals(danceParty.backlogCommand, request.url.queryParameter("cmnd"))
        assertTrue(request.url.encodedQuery!!.contains("%3B"))
        assertFalse(request.url.encodedQuery!!.contains("%2520"))
        assertFalse(request.url.encodedQuery!!.contains("%253B"))
    }

    @Test
    fun dancePartyVibes_matchExactIntervalsPalettesAndDimmerRanges() {
        assertEquals(4, DancePartyVibe.entries.size)

        val neon = DancePartyVibe.NEON_STROBE
        assertEquals("Neon Strobe", neon.displayName)
        assertEquals(180L, neon.intervalMs)
        assertEquals(listOf("FF0080", "00FFFF", "8A2BE2", "39FF14", "FF4500"), neon.frames.map { it.colorHex })
        assertTrue(neon.frames.all { it.dimmer in 90..100 })

        val magenta = DancePartyVibe.MAGENTA_FLICKER
        assertEquals("Magenta Flicker", magenta.displayName)
        assertEquals(160L, magenta.intervalMs)
        assertTrue(magenta.frames.all { it.colorHex == "FF0080" || it.colorHex == "FF00CC" })
        assertTrue(magenta.frames.all { it.dimmer == 35 || it.dimmer == 65 })
        assertTrue(magenta.frames.any { it.dimmer == 35 } && magenta.frames.any { it.dimmer == 65 })

        val cyber = DancePartyVibe.CYBERPUNK
        assertEquals("Cyberpunk", cyber.displayName)
        assertEquals(220L, cyber.intervalMs)
        assertEquals(listOf("FF007F", "00F0FF", "8A2BE2"), cyber.frames.map { it.colorHex })
        assertTrue(cyber.frames.all { it.dimmer == 85 })

        val hyper = DancePartyVibe.HYPER_FLASH
        assertEquals("Hyper Flash", hyper.displayName)
        assertEquals(160L, hyper.intervalMs)
        assertEquals(listOf("FF0000", "0000FF"), hyper.frames.map { it.colorHex })
        assertTrue(hyper.frames.all { it.dimmer == 100 })
    }

    @Test
    fun locationResolver_formatsCityNamesAndCoordinatesCleanly() {
        assertEquals(
            "Andheri, Mumbai",
            LocationResolver.formatAddressDisplayName(
                subLocality = "Andheri",
                locality = "Mumbai",
                adminArea = "Maharashtra",
                countryName = "India",
                fallbackQuery = "andheri"
            )
        )
        assertEquals(
            "Nagpur, Maharashtra",
            LocationResolver.formatAddressDisplayName(
                subLocality = null,
                locality = "Nagpur",
                adminArea = "Maharashtra",
                countryName = "India",
                fallbackQuery = "nagpur"
            )
        )
        assertEquals("21.1458", LocationResolver.formatCoordinate(21.14581))
        assertEquals("79.0882", LocationResolver.formatCoordinate(79.08819))
    }

    @Test
    fun beatDetector_isolatesBassRejectsVocalsMapsDimmer40To100AndEnforcesThrottle() {
        val detector = BeatDetector(
            sampleRateHz = 44_100,
            minIntervalMs = BeatDetector.MIN_COMMAND_INTERVAL_MS
        )
        val quietBuffer = ShortArray(1024) { 0 }
        val vocalBuffer = ShortArray(1024) { i ->
            (sin(2.0 * PI * 1200.0 * i / 44_100.0) * 28_000.0).toInt().toShort()
        }
        val bassBuffer = ShortArray(1024) { i ->
            (sin(2.0 * PI * 80.0 * i / 44_100.0) * 26_000.0).toInt().toShort()
        }

        detector.analyze(quietBuffer, quietBuffer.size, sensitivity = 0.7f, nowMs = 100L)
        detector.analyze(quietBuffer, quietBuffer.size, sensitivity = 0.7f, nowMs = 125L)

        val vocalFrame = detector.analyze(vocalBuffer, vocalBuffer.size, sensitivity = 0.7f, nowMs = 200L)
        assertFalse("1200 Hz vocals must not trigger bass-only beat detector", vocalFrame.beatDetected)
        assertFalse(vocalFrame.shouldDispatch)

        val firstBeat = detector.analyze(bassBuffer, bassBuffer.size, sensitivity = 0.7f, nowMs = 400L)
        assertTrue(firstBeat.beatDetected)
        assertTrue(firstBeat.shouldDispatch)
        assertNotNull(firstBeat.colorHex)
        assertTrue(BeatDetector.PARTY_PALETTE.contains(firstBeat.colorHex))
        assertNotNull(firstBeat.dimmer)
        assertTrue(firstBeat.dimmer!! in 40..100)

        val throttledBeat = detector.analyze(bassBuffer, bassBuffer.size, sensitivity = 0.7f, nowMs = 500L)
        assertFalse(throttledBeat.shouldDispatch)

        repeat(6) { idx ->
            detector.analyze(quietBuffer, quietBuffer.size, sensitivity = 0.7f, nowMs = 520L + idx * 15L)
        }
        val secondBeat = detector.analyze(bassBuffer, bassBuffer.size, sensitivity = 0.7f, nowMs = 620L)
        assertTrue(secondBeat.shouldDispatch)
        assertTrue(secondBeat.colorHex != firstBeat.colorHex)
        assertTrue(secondBeat.dimmer!! in 40..100)
    }

    @Test
    fun screenColorExtractor_ignoresBlackAndWhiteAndExtractsDominantVividColor() {
        val monochrome = intArrayOf(
            0xFF000000.toInt(),
            0xFF101010.toInt(),
            0xFFFFFFFF.toInt(),
            0xFFF2F2F2.toInt(),
            0xFF808080.toInt()
        )
        assertNull(ScreenColorExtractor.extractDominantVividHexFromArgb(monochrome))

        val frame = IntArray(40) { idx ->
            when {
                idx < 20 -> 0xFF050505.toInt()
                idx < 30 -> 0xFFFAFAFA.toInt()
                else -> 0xFF00CCFF.toInt()
            }
        }
        val hex = ScreenColorExtractor.extractDominantVividHexFromArgb(frame)
        assertEquals("00CCFF", hex)
    }

    @Test
    fun circadianSchedule_mapsTimeOfDayToExactColorTemperatures() {
        assertEquals(220, CircadianSchedule.targetCtForHour(6))
        assertEquals(220, CircadianSchedule.targetCtForHour(10))
        assertEquals(160, CircadianSchedule.targetCtForHour(11))
        assertEquals(160, CircadianSchedule.targetCtForHour(15))
        assertEquals(350, CircadianSchedule.targetCtForHour(16))
        assertEquals(350, CircadianSchedule.targetCtForHour(19))
        assertEquals(480, CircadianSchedule.targetCtForHour(20))
        assertEquals(480, CircadianSchedule.targetCtForHour(23))
        assertEquals(480, CircadianSchedule.targetCtForHour(0))
        assertEquals(480, CircadianSchedule.targetCtForHour(5))
    }

    @Test
    fun ambilightAndSunsetSunriseCommands_encodeCleanlyWithRefererHeader() {
        val ambilightInitCmd = "Backlog Power ON; Scheme 0; Fade 0; Speed 1"
        val ambilightInitReq = TasmotaApiClient.buildCommandRequest("192.168.1.7", ambilightInitCmd)
        assertEquals("http://192.168.1.7/", ambilightInitReq.header("Referer"))
        assertEquals(ambilightInitCmd, ambilightInitReq.url.queryParameter("cmnd"))

        val powerOffSmoothCmd = "Backlog Fade 1; Speed 5; Power OFF"
        val powerOffReq = TasmotaApiClient.buildCommandRequest("192.168.1.7", powerOffSmoothCmd)
        assertEquals("http://192.168.1.7/", powerOffReq.header("Referer"))
        assertEquals(powerOffSmoothCmd, powerOffReq.url.queryParameter("cmnd"))

        val sunsetCmd =
            """Timer15 {"Enable":1,"Mode":2,"Time":"00:00","Window":0,"Days":"1111111","Repeat":1,"Output":1,"Action":1}"""
        val sunsetReq = TasmotaApiClient.buildCommandRequest("192.168.1.7", sunsetCmd)
        assertEquals("http://192.168.1.7/", sunsetReq.header("Referer"))
        assertEquals(sunsetCmd, sunsetReq.url.queryParameter("cmnd"))

        val sunriseCmd =
            """Timer16 {"Enable":1,"Mode":1,"Time":"00:00","Window":0,"Days":"1111111","Repeat":1,"Output":1,"Action":0}"""
        val sunriseReq = TasmotaApiClient.buildCommandRequest("192.168.1.7", sunriseCmd)
        assertEquals("http://192.168.1.7/", sunriseReq.header("Referer"))
        assertEquals(sunriseCmd, sunriseReq.url.queryParameter("cmnd"))
    }

    @Test
    fun hardwareTimerJson_matchesTasmota16Format() {
        val timer = HardwareTimer(
            id = 3,
            enable = true,
            mode = 0,
            time = "07:30",
            window = 0,
            days = "0111110",
            repeat = 1,
            output = 1,
            action = HardwareTimer.ACTION_ON
        )
        val expected =
            """{"Enable":1,"Mode":0,"Time":"07:30","Window":0,"Days":"0111110","Repeat":1,"Output":1,"Action":1}"""
        assertEquals(expected, timer.toTasmotaJson())

        val blinkTimer = timer.copy(action = HardwareTimer.ACTION_BLINK_OR_RULE)
        assertTrue(blinkTimer.isBlinkOrRuleAction)
        assertTrue(blinkTimer.toTasmotaJson().contains(""""Action":3"""))

        val rawCmd = "Timer3 ${timer.toTasmotaJson()}"
        val req = TasmotaApiClient.buildCommandRequest("192.168.1.7", rawCmd)
        assertEquals("http://192.168.1.7/", req.header("Referer"))
        assertEquals(rawCmd, req.url.queryParameter("cmnd"))
    }

    @Test
    fun configureSunLocationCommand_sendsOnlyLatitudeLongitudeAndNeverEnablesGlobalTimers() {
        val rawCmd = TasmotaApiClient.buildSunLocationCommand("21.1458", "79.0882")
        assertEquals("Backlog Latitude 21.1458; Longitude 79.0882", rawCmd)
        assertFalse("Location update must NEVER include Timers command", rawCmd.contains("Timers", ignoreCase = true))

        val req = TasmotaApiClient.buildCommandRequest("192.168.1.7", rawCmd)
        assertEquals("http://192.168.1.7/", req.header("Referer"))
        assertEquals(rawCmd, req.url.queryParameter("cmnd"))
    }

    @Test
    fun ctSliderMapping_mapsWarm500ToCool153() {
        assertEquals(500, ColorUtils.sliderFractionToCt(0f))
        assertEquals(153, ColorUtils.sliderFractionToCt(1f))
        assertEquals(0f, ColorUtils.ctToSliderFraction(500), 0.001f)
        assertEquals(1f, ColorUtils.ctToSliderFraction(153), 0.001f)
        assertEquals(2000, ColorUtils.ctToKelvin(500))
        assertEquals(6536, ColorUtils.ctToKelvin(153))
    }

    @Test
    fun ipAndCoordinateValidation_acceptsValidAndRejectsInvalid() {
        assertTrue(BulbPreferences.isValidHostOrIp("192.168.1.7"))
        assertTrue(BulbPreferences.isValidHostOrIp("tasmota-bulb.local"))
        assertFalse(BulbPreferences.isValidHostOrIp("192.168.1.7/cm?evil=1"))
        assertFalse(BulbPreferences.isValidHostOrIp(""))
        assertTrue(BulbPreferences.isValidCoordinates("21.1458", "79.0882"))
        assertFalse(BulbPreferences.isValidCoordinates("95.0", "79.0882"))
        assertFalse(BulbPreferences.isValidCoordinates("21.1458", "190.0"))
        assertFalse(BulbPreferences.isValidCoordinates("abc", "79.0882"))
    }
}
