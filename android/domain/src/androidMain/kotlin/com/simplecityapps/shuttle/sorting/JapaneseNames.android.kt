package com.simplecityapps.shuttle.sorting

import java.util.Locale

internal actual fun deviceLanguageIsJapanese(): Boolean = Locale.getDefault().language == "ja"
