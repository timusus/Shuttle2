package com.simplecityapps.shuttle.sorting

import platform.Foundation.NSLocale
import platform.Foundation.preferredLanguages

// The device's first language, not currentLocale's, which falls back to one the app is translated into.
internal actual fun deviceLanguageIsJapanese(): Boolean = (NSLocale.preferredLanguages.firstOrNull() as? String)?.substringBefore('-') == "ja"
