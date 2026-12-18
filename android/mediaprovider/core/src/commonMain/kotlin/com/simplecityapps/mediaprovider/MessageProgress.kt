package com.simplecityapps.mediaprovider

sealed class FlowEvent<out T, out U> {
    class Progress<T, U>(val data: U) : FlowEvent<T, U>()

    /**
     * [missing] is how many items short of what its source said it holds (a server's total) the listing came to. A listing
     * that isn't [complete] can't have what it left out taken as gone, unless the source is known to come up short by as
     * many every time (`DeleteGuard`). A [failure] is a part of the listing (a server's library) that couldn't be read while
     * the rest was: the result is what the rest held, and which of the stored songs belonged to the part is unknown, so
     * the listing is never complete.
     */
    class Success<T>(val result: T, val missing: Int = 0, val failure: String? = null) : FlowEvent<T, Nothing>() {
        val complete: Boolean get() = missing == 0 && failure == null

        /** This listing's [missing] and [failure] on a different [result]. */
        fun <R> withResult(result: R): Success<R> = Success(result, missing, failure)
    }

    class Failure(val message: String?) : FlowEvent<Nothing, Nothing>()
}

/** The stage an import has reached, which [MediaImporter] describes to the user in its own words. */
sealed interface ImportPhase {
    data object Connecting : ImportPhase

    data object Fetching : ImportPhase

    /** Writing the [songCount] songs the provider found to the library. */
    data class Saving(val songCount: Int) : ImportPhase
}

/**
 * How far a provider's import has got: its [phase], how many items of how many it has been through when it knows,
 * and a [detail] of its own to show instead, such as the song a local scan has just read.
 */
data class MessageProgress(
    val phase: ImportPhase,
    val progress: Progress?,
    val detail: String? = null
)
