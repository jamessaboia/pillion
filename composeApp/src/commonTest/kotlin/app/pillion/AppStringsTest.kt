package app.pillion

import app.pillion.core.i18n.AppLanguage
import app.pillion.core.i18n.AppStrings
import app.pillion.core.i18n.StringsEn
import app.pillion.core.i18n.StringsPtBr
import app.pillion.core.i18n.resolveAppLanguage
import app.pillion.core.xmax.DEFAULT_XMAX_ROAD_BAR_TEXT
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class AppStringsTest {

    @Test
    fun resolveAppLanguageMapsPortugueseVariantsToPtBrAndOthersToEn() {
        assertEquals(AppLanguage.PT_BR, resolveAppLanguage("pt"))
        assertEquals(AppLanguage.PT_BR, resolveAppLanguage("pt-BR"))
        assertEquals(AppLanguage.PT_BR, resolveAppLanguage("PT_PT"))
        assertEquals(AppLanguage.EN, resolveAppLanguage("en"))
        assertEquals(AppLanguage.EN, resolveAppLanguage("en-US"))
        assertEquals(AppLanguage.EN, resolveAppLanguage("es-ES"))
        assertEquals(AppLanguage.EN, resolveAppLanguage("fr"))
        assertEquals(AppLanguage.EN, resolveAppLanguage(null))
        assertEquals(AppLanguage.EN, resolveAppLanguage(""))
    }

    @Test
    fun bothLanguageTablesArePopulatedAndDistinctForLocalizedCopy() {
        val en = AppStrings.current(AppLanguage.EN)
        val pt = AppStrings.current(AppLanguage.PT_BR)
        assertEquals(StringsEn, en)
        assertEquals(StringsPtBr, pt)

        assertTrue(en.tftOpenBadge.isNotBlank())
        assertTrue(pt.tftOpenBadge.isNotBlank())
        assertNotEquals(en.tftOpenBadge, pt.tftOpenBadge)

        assertTrue(en.spotifyNextTrack.isNotBlank())
        assertTrue(pt.spotifyNextTrack.isNotBlank())
        assertNotEquals(en.spotifyNextTrack, pt.spotifyNextTrack)

        assertTrue(en.restrictedDialogTipBody.isNotBlank())
        assertTrue(pt.restrictedDialogTipBody.isNotBlank())
        assertNotEquals(en.restrictedDialogTipBody, pt.restrictedDialogTipBody)

        assertTrue(en.dashOnboardStep0Title.isNotBlank())
        assertTrue(pt.dashOnboardStep0Title.isNotBlank())
        assertNotEquals(en.dashOnboardStep0Title, pt.dashOnboardStep0Title)

        assertNotEquals(en.settingsTitle, pt.settingsTitle)
        assertNotEquals(en.homeTagline, pt.homeTagline)
        assertNotEquals(en.tftLiveMapTimeoutTitle, pt.tftLiveMapTimeoutTitle)
        assertNotEquals(en.tftLiveMapControlsTitle, pt.tftLiveMapControlsTitle)
        assertNotEquals(en.roadBarNextTrack, pt.roadBarNextTrack)
        assertNotEquals(en.roadBarPlaying, pt.roadBarPlaying)
        assertNotEquals(en.roadBarPaused, pt.roadBarPaused)

        // Yamaha CCU svc=3 font safety: avoid surrogate-pair emojis in roadBar flash copy
        listOf(en, pt).forEach { s ->
            listOf(
                s.roadBarNextTrack,
                s.roadBarPlaying,
                s.roadBarPaused,
                s.roadBarBatteryLowPrefix,
                s.roadBarPhoneWarmPrefix,
                s.roadBarPhoneHotPrefix,
                s.roadBarGoingHome,
                s.roadBarGoingWork,
                s.roadBarHomeNotSet,
                s.roadBarWorkNotSet,
                s.roadBarRouteStopped,
                s.roadBarPeekAhead,
                s.roadBarLiveMapOff,
                s.roadBarAppMissingPrefix,
                s.roadBarSunsetInPrefix,
                s.roadBarArrivalAfterSunset,
                s.roadBarBreakPrefix,
            ).forEach { text ->
                assertTrue(text.isNotBlank())
                assertFalse(text.any { it.isHighSurrogate() || it.isLowSurrogate() })
            }
        }

        // SPEC-11 localized onboarding & thermal alerts
        assertNotEquals(en.roadBarPhoneWarmPrefix, pt.roadBarPhoneWarmPrefix)
        assertNotEquals(en.roadBarPhoneHotPrefix, pt.roadBarPhoneHotPrefix)
        assertNotEquals(en.dashOnboardQuickTitle, pt.dashOnboardQuickTitle)
        assertNotEquals(en.dashOnboardDevGuideSamsung, pt.dashOnboardDevGuideSamsung)
        assertNotEquals(en.dashOnboardDevGuideXiaomi, pt.dashOnboardDevGuideXiaomi)
        assertNotEquals(en.dashOnboardDevGuideMotorola, pt.dashOnboardDevGuideMotorola)
        assertNotEquals(en.dashOnboardWifiBannerTitle, pt.dashOnboardWifiBannerTitle)
    }

    @Test
    fun rebrandUsesXmaxRideAndPreservesPolyFormRequiredNotice() {
        assertEquals("XMAX Ride", DEFAULT_XMAX_ROAD_BAR_TEXT)
        listOf(StringsEn, StringsPtBr).forEach { s ->
            assertEquals("XMAX Ride", s.brandName)
            assertFalse(s.tftEnableInApp.contains("Pillion", ignoreCase = true))
            assertFalse(s.tftLiveMapOffSubtitle.contains("Pillion", ignoreCase = true))
            assertFalse(s.dashOnboardStep1Sub.contains("Pillion", ignoreCase = true))
            assertFalse(s.dashOnboardStep2Sub.contains("Pillion", ignoreCase = true))
            assertFalse(s.restrictedDialogBody.contains("Pillion", ignoreCase = true))
            assertFalse(s.adbNotifTitle.contains("Pillion", ignoreCase = true))
            assertFalse(s.adbNotifChannelName.contains("Pillion", ignoreCase = true))
            assertFalse(s.adbNotifConnectedTapReturn.contains("Pillion", ignoreCase = true))
            assertFalse(s.adbNotifOpenAppAction.contains("Pillion", ignoreCase = true))
            assertFalse(s.diagShareSubject.contains("Pillion", ignoreCase = true))
            assertEquals("PolyForm Noncommercial License 1.0.0", s.licenseDialogPolyformTitle)
            assertEquals("Required Notice: Copyright 2026 the Pillion authors", s.licenseDialogRequiredNotice)
        }
    }

    @Test
    fun plainLanguageAuditRemovesDevJargonWhilePreservingCockpitAndOpenMeteoCredit() {
        assertNotEquals(StringsEn.homeConnectingAutoStopPrefix, StringsPtBr.homeConnectingAutoStopPrefix)
        assertNotEquals(StringsEn.homeConnectingAutoStopOff, StringsPtBr.homeConnectingAutoStopOff)
        assertNotEquals(StringsEn.homeGuideExpandHint, StringsPtBr.homeGuideExpandHint)
        assertNotEquals(StringsEn.tftBtLive, StringsPtBr.tftBtLive)
        assertNotEquals(StringsEn.settingsBtPromptTestBtn, StringsPtBr.settingsBtPromptTestBtn)
        assertNotEquals(StringsEn.tftLiveMapLoadingWait, StringsPtBr.tftLiveMapLoadingWait)
        assertNotEquals(StringsEn.tftLiveMapMediaShortcuts, StringsPtBr.tftLiveMapMediaShortcuts)
        assertNotEquals(StringsEn.settingsShortcutsSection, StringsPtBr.settingsShortcutsSection)
        assertNotEquals(StringsEn.settingsShortcutsIntro, StringsPtBr.settingsShortcutsIntro)
        assertNotEquals(StringsEn.tftShortcutGoingHome, StringsPtBr.tftShortcutGoingHome)
        assertNotEquals(StringsEn.tftShortcutGoingWork, StringsPtBr.tftShortcutGoingWork)
        assertNotEquals(StringsEn.tftRouteStoppedTitle, StringsPtBr.tftRouteStoppedTitle)
        assertNotEquals(StringsEn.roadBarPeekAhead, StringsPtBr.roadBarPeekAhead)
        assertNotEquals(StringsEn.previewBtnMenu54, StringsPtBr.previewBtnMenu54)
        assertNotEquals(StringsEn.settingsShortcutsUseCurrentLocCd, StringsPtBr.settingsShortcutsUseCurrentLocCd)
        assertNotEquals(StringsEn.settingsShortcutsSearching, StringsPtBr.settingsShortcutsSearching)
        assertNotEquals(StringsEn.roadBarSunsetInPrefix, StringsPtBr.roadBarSunsetInPrefix)
        assertNotEquals(StringsEn.roadBarArrivalAfterSunset, StringsPtBr.roadBarArrivalAfterSunset)
        assertNotEquals(StringsEn.roadBarBreakPrefix, StringsPtBr.roadBarBreakPrefix)
        assertNotEquals(StringsEn.settingsSunsetTitle, StringsPtBr.settingsSunsetTitle)
        assertNotEquals(StringsEn.settingsSunsetSub, StringsPtBr.settingsSunsetSub)
        assertNotEquals(StringsEn.settingsBreakTitle, StringsPtBr.settingsBreakTitle)
        assertNotEquals(StringsEn.settingsBreakSub, StringsPtBr.settingsBreakSub)
        assertNotEquals(StringsEn.previewCopilotLabel, StringsPtBr.previewCopilotLabel)

        val bannedJargon = listOf("WakeLock", "TFT", "TBT", "Open-Meteo", "logcat", "ADB", "deep link", "svc=")
        listOf(StringsEn, StringsPtBr).forEach { s ->
            // Cockpit label preserved & Open-Meteo CC BY 4.0 attribution kept in About/Licenses
            assertEquals("Cockpit", s.homeCockpitLabel)
            assertTrue(s.licenseDialogThirdPartyBody.contains("Open-Meteo.com (CC BY 4.0)"))
            assertTrue(s.licenseDialogThirdPartyBody.contains("Photon / OpenStreetMap (ODbL)"))
            assertFalse(s.tftBtLive.contains("BT", ignoreCase = true))
            assertFalse(s.tftBtWait.contains("BT", ignoreCase = true))

            val riderFacingStrings = listOf(
                s.tftBtLive,
                s.tftBtWait,
                s.tftMapsTbt,
                s.homeConnecting,
                s.homeConnectingAutoStopPrefix,
                s.homeConnectingAutoStopSuffix,
                s.homeConnectingAutoStopOff,
                s.homeGuideExpandHint,
                s.homeGuideStep1,
                s.homeGuideStep2,
                s.homeGuideStep3,
                s.homeGuideStep4,
                s.homePreviewButton,
                s.homeLiveViewButton,
                s.homeConnectedScreenLabel,
                s.xmaxNotifTitle,
                s.xmaxNotifGrantedSub,
                s.xmaxNotifMissingSub,
                s.xmaxLiveMapTitle,
                s.xmaxLiveMapMissingSub,
                s.dashOnboardStep0Sub,
                s.settingsLiveMapSub,
                s.settingsAutoStopTitle,
                s.settingsAutoStopSub,
                s.settingsBtPromptTitle,
                s.settingsBtPromptSub,
                s.settingsWeatherTitle,
                s.settingsWeatherSub,
                s.settingsSunsetTitle,
                s.settingsSunsetSub,
                s.settingsBreakTitle,
                s.settingsBreakSub,
                s.settingsBreakOff,
                s.previewCopilotLabel,
                s.previewChipAfterSunset,
                s.previewChipSunset45,
                s.previewChipBreak90,
                s.settingsShortcutsSection,
                s.settingsShortcutsIntro,
                s.settingsShortcutsNavAppLabel,
                s.settingsShortcutsHomeLabel,
                s.settingsShortcutsWorkLabel,
                s.settingsShortcutsAddressPlaceholder,
                s.settingsShortcutsSavedHint,
                s.tftShortcutGoingHome,
                s.tftShortcutGoingWork,
                s.tftShortcutHomeNotSetTitle,
                s.tftShortcutWorkNotSetTitle,
                s.tftShortcutNotSetSubtitle,
                s.tftRouteStoppedTitle,
                s.tftRouteStoppedSubtitle,
                s.settingsShareLogsSub,
                s.previewTbtLabel,
                s.previewBatterySpeedLabel,
                s.previewSilentSpeedSuffix,
                s.previewWeatherLabel,
            )
            riderFacingStrings.forEach { copy ->
                assertTrue(copy.isNotBlank())
                bannedJargon.forEach { jargon ->
                    assertFalse(
                        copy.contains(jargon, ignoreCase = true),
                        "Unexpected jargon '$jargon' in rider-facing copy: $copy",
                    )
                }
            }
        }
    }
}
