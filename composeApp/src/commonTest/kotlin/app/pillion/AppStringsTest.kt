package app.pillion

import app.pillion.core.i18n.AppLanguage
import app.pillion.core.i18n.AppStrings
import app.pillion.core.i18n.StringsEn
import app.pillion.core.i18n.StringsPtBr
import app.pillion.core.i18n.resolveAppLanguage
import kotlin.test.Test
import kotlin.test.assertEquals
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
    }
}
