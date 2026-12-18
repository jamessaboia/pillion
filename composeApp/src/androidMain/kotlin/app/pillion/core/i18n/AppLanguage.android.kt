package app.pillion.core.i18n

import java.util.Locale

actual fun detectSystemLanguage(): AppLanguage = resolveAppLanguage(Locale.getDefault().language)
