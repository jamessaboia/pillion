package app.pillion.core.i18n

import platform.Foundation.NSLocale
import platform.Foundation.preferredLanguages

actual fun detectSystemLanguage(): AppLanguage {
    val primary = NSLocale.preferredLanguages.firstOrNull() as? String
    return resolveAppLanguage(primary)
}
