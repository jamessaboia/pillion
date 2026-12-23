package app.pillion

import app.pillion.core.xmax.RawNavNotification
import app.pillion.core.xmax.XmaxManeuverIcon
import app.pillion.core.xmax.XmaxNavParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class XmaxNavParserTest {

    @Test
    fun parsesBrazilianPortugueseTurnRightWithDistanceRoadAndEta() {
        val parsed = XmaxNavParser.parse(
            RawNavNotification(
                title = "350 m",
                text = "Vire à direita na Av. Paulista",
                subText = "12 min · 5,4 km · 15:10",
                isOngoing = true,
                category = "navigation",
            ),
        )
        assertNotNull(parsed)
        assertEquals("350 m", parsed.distance)
        assertEquals("Av. Paulista", parsed.roadName)
        assertEquals("12 min · 5,4 km · 15:10", parsed.eta)
        assertEquals(XmaxManeuverIcon.TURN_RIGHT, parsed.maneuver)
        assertEquals("5,4 km", parsed.remainingDistanceText)
        assertEquals(5.4, parsed.remainingDistanceKm)
        assertEquals("15:10", parsed.arrivalTimeText)
        assertEquals(15 * 60 + 10, parsed.arrivalMinutesOfDay)
        assertEquals(12, parsed.remainingDurationMinutes)
    }

    @Test
    fun parsesParenthesizedTouringEtaInPortugueseAndEnglish() {
        val ptTour = XmaxNavParser.parse(
            RawNavNotification(
                title = "800 m",
                text = "Siga em frente na Rod. Anhanguera",
                subText = "2 h 15 min (168 km) · 16:40",
                isOngoing = true,
                category = "navigation",
            ),
        )
        assertNotNull(ptTour)
        assertEquals("800 m", ptTour.distance)
        assertEquals("168 km", ptTour.remainingDistanceText)
        assertEquals(168.0, ptTour.remainingDistanceKm)
        assertEquals("16:40", ptTour.arrivalTimeText)
        assertEquals(16 * 60 + 40, ptTour.arrivalMinutesOfDay)
        assertEquals(135, ptTour.remainingDurationMinutes)

        val enTour = XmaxNavParser.parse(
            RawNavNotification(
                title = "0.5 mi",
                text = "Turn left onto Highway 1",
                subText = "1 hr 20 min (85 mi) · 6:40 PM",
                isOngoing = true,
                category = "navigation",
            ),
        )
        assertNotNull(enTour)
        assertEquals("0.5 mi", enTour.distance)
        assertEquals("85 mi", enTour.remainingDistanceText)
        assertNotNull(enTour.remainingDistanceKm)
        assertEquals("18:40", enTour.arrivalTimeText)
        assertEquals(18 * 60 + 40, enTour.arrivalMinutesOfDay)
        assertEquals(80, enTour.remainingDurationMinutes)
    }

    @Test
    fun parsesPortugueseRoundaboutAndHighwayName() {
        val parsed = XmaxNavParser.parse(
            RawNavNotification(
                title = "1,2 km · Na rotatória, pegue a 2ª saída",
                text = "Rod. dos Bandeirantes",
                subText = "18 min · 14 km",
                isOngoing = true,
            ),
        )
        assertNotNull(parsed)
        assertEquals("1,2 km", parsed.distance)
        assertEquals("Rod. dos Bandeirantes", parsed.roadName)
        assertEquals(XmaxManeuverIcon.ROUNDABOUT, parsed.maneuver)
        assertEquals("18 min · 14 km", parsed.eta)
    }

    @Test
    fun parsesEnglishTurnLeftAndArrivalNotifications() {
        val left = XmaxNavParser.parse(
            RawNavNotification(
                title = "500 ft",
                text = "Turn left onto Main St",
                subText = "8 min · 2.1 mi · 3:15 PM",
                isOngoing = true,
                category = "navigation",
            ),
        )
        assertNotNull(left)
        assertEquals("500 ft", left.distance)
        assertEquals("Main St", left.roadName)
        assertEquals(XmaxManeuverIcon.TURN_LEFT, left.maneuver)

        val arrive = XmaxNavParser.parse(
            RawNavNotification(
                title = "50 m",
                text = "Your destination is on the right",
                subText = "1 min",
                isOngoing = true,
            ),
        )
        assertNotNull(arrive)
        assertEquals("50 m", arrive.distance)
        assertEquals(XmaxManeuverIcon.ARRIVE, arrive.maneuver)
    }

    @Test
    fun fallsBackToRemoteViewsTextsWhenStandardExtrasAreEmpty() {
        val parsed = XmaxNavParser.parse(
            RawNavNotification(
                title = null,
                text = null,
                subText = null,
                isOngoing = true,
                category = "navigation",
                remoteTexts = listOf("200 m", "Faça o retorno na Av. Brasil", "9 min · 3,1 km"),
            ),
        )
        assertNotNull(parsed)
        assertEquals("200 m", parsed.distance)
        assertEquals("Av. Brasil", parsed.roadName)
        assertEquals(XmaxManeuverIcon.UTURN, parsed.maneuver)
        assertEquals("9 min · 3,1 km", parsed.eta)
    }

    @Test
    fun rejectsNonNavigationMapsNotifications() {
        // Non-ongoing review prompt
        assertNull(
            XmaxNavParser.parse(
                RawNavNotification(
                    title = "Avalie Restaurante X",
                    text = "Como foi sua visita?",
                    isOngoing = false,
                ),
            ),
        )
        // Ongoing offline map download
        assertNull(
            XmaxNavParser.parse(
                RawNavNotification(
                    title = "Baixando mapa off-line",
                    text = "45%",
                    isOngoing = true,
                ),
            ),
        )
        // Ongoing location sharing
        assertNull(
            XmaxNavParser.parse(
                RawNavNotification(
                    title = "Compartilhamento de local ativo",
                    text = "Compartilhando com 1 pessoa",
                    isOngoing = true,
                ),
            ),
        )
        // Waze idle background notification (Free Drive without active route)
        assertNull(
            XmaxNavParser.parse(
                RawNavNotification(
                    title = "Waze",
                    text = "Ativo. Toque para abrir.",
                    isOngoing = true,
                    category = null,
                ),
            ),
        )
    }
}
