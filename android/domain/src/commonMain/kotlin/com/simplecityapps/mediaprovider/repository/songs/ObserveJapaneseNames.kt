package com.simplecityapps.mediaprovider.repository.songs

import com.simplecityapps.shuttle.sorting.JapaneseNames
import com.simplecityapps.shuttle.sorting.deviceLanguageIsJapanese
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** The library's answer now, and again when an album artist becomes Japanese or stops being so. Doesn't start the library loading. */
fun SongRepository.observeJapaneseNames(): Flow<JapaneseNames> = loadedSongs
    .map { library -> JapaneseNames(library?.japaneseArtists.orEmpty(), deviceLanguageIsJapanese()) }
    .distinctUntilChanged()
