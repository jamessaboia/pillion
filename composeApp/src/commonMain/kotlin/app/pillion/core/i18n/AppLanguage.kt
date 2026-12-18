package app.pillion.core.i18n

/** Supported UI and TFT display languages (auto-detected from device locale). */
enum class AppLanguage {
    PT_BR,
    EN,
}

/**
 * Resolves the active [AppLanguage] from a raw BCP-47/ISO language code.
 * Any Portuguese locale (`pt`, `pt-BR`, `pt_PT`, ...) maps to [AppLanguage.PT_BR];
 * all other locales map to [AppLanguage.EN].
 */
fun resolveAppLanguage(languageCode: String?): AppLanguage {
    val normalized = languageCode?.trim()?.lowercase().orEmpty()
    return if (normalized == "pt" || normalized.startsWith("pt-") || normalized.startsWith("pt_")) {
        AppLanguage.PT_BR
    } else {
        AppLanguage.EN
    }
}

/** Returns the device's current [AppLanguage] (Portuguese → PT-BR; any other → EN). */
expect fun detectSystemLanguage(): AppLanguage
