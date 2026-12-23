package com.simplecityapps.imageloading.coil

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/** What artwork loading remembers between requests; all of it is stale once the artwork cache is cleared. */
@SingleIn(AppScope::class)
@Inject
class ArtworkMemos {
    internal val loggedMisses = LoggedMisses()
    internal val folderCovers = FolderCoverMemo()

    fun clear() {
        loggedMisses.clear()
        folderCovers.clear()
    }
}

/** The cache keys whose miss has been logged. Once full it takes no more, as a large library could have no art at all. */
internal class LoggedMisses {
    private val keys = HashSet<String>()

    /** True if this miss should be logged. */
    @Synchronized
    fun add(key: String): Boolean = keys.size < CAPACITY && keys.add(key)

    @Synchronized
    fun clear() = keys.clear()

    companion object {
        const val CAPACITY = 300
    }
}

/** The cover image's document id, or null for none, of the most recently used folders. */
internal class FolderCoverMemo {
    private val covers = object : LinkedHashMap<String, String?>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String?>): Boolean = size > CAPACITY
    }

    // Locked while finding, so a screen of songs from one folder lists it once rather than all at the same time
    @Synchronized
    fun getOrFind(
        folderDocumentId: String,
        find: () -> String?
    ): String? {
        if (covers.containsKey(folderDocumentId)) return covers[folderDocumentId]
        return find().also { covers[folderDocumentId] = it }
    }

    @Synchronized
    fun clear() = covers.clear()

    private companion object {
        const val CAPACITY = 256
    }
}
