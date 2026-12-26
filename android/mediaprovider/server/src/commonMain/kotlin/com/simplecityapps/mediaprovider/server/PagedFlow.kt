package com.simplecityapps.mediaprovider.server

import com.simplecityapps.mediaprovider.FlowEvent
import com.simplecityapps.mediaprovider.ImportPhase
import com.simplecityapps.mediaprovider.MessageProgress
import com.simplecityapps.mediaprovider.Progress
import com.simplecityapps.networking.retrofit.NetworkResult
import com.simplecityapps.networking.retrofit.error.NetworkError
import com.simplecityapps.networking.retrofit.error.RemoteServiceHttpError
import com.simplecityapps.networking.userDescription
import com.simplecityapps.shuttle.logging.Logger
import kotlin.math.min
import kotlin.random.Random
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow

/** One page of a server listing. [totalCount] is the size of the whole listing, or null for a server that doesn't say. */
data class Page<T>(
    val items: List<T>,
    val totalCount: Int?
)

private val logger = Logger.tagged("PagedFlow")

/** The page size servers are asked for. */
const val DEFAULT_PAGE_SIZE = 500

/** How many times a page is requested before its failure ends the listing. */
private const val MAX_ATTEMPTS = 3
private const val BACKOFF_BASE_MS = 1_000L
private const val MAX_RETRY_AFTER_SECONDS = 30L

/** 501 and 505 are 5xx a server answers the same way every time. */
private val NOT_RETRIABLE_SERVER_ERRORS = setOf(501, 505)

private fun Throwable.describe(): String = when (this) {
    is RemoteServiceHttpError -> "HTTP ${httpStatusCode.value} on ${path ?: "unknown path"}"
    else -> "$message"
}

/** Whether a request that failed with this is worth repeating: the server couldn't be reached, errored, or asked us to slow down. */
private fun Throwable.isTransient(): Boolean = when (this) {
    is NetworkError -> true
    is RemoteServiceHttpError -> (isServerError && httpStatusCode.value !in NOT_RETRIABLE_SERVER_ERRORS) || httpStatusCode.value == 429
    else -> false
}

/** [fetchPage] up to [MAX_ATTEMPTS] times, waiting between attempts (exponential backoff with jitter, or the server's `Retry-After`) after a transient failure. */
private suspend fun <T> retrying(random: Random, fetchPage: suspend () -> NetworkResult<Page<T>>): NetworkResult<Page<T>> {
    var attempt = 1
    while (true) {
        val result = fetchPage()
        if (result !is NetworkResult.Failure || attempt >= MAX_ATTEMPTS || !result.error.isTransient()) return result
        val retryAfter = (result.error as? RemoteServiceHttpError)?.retryAfterSeconds
        val wait = if (retryAfter != null) {
            retryAfter.coerceIn(0, MAX_RETRY_AFTER_SECONDS).seconds.inWholeMilliseconds
        } else {
            val backoff = BACKOFF_BASE_MS shl (attempt - 1)
            backoff + random.nextLong(backoff / 2 + 1)
        }
        logger.warn { "Page request failed (attempt $attempt of $MAX_ATTEMPTS), retrying in ${wait}ms: ${result.error.describe()}" }
        delay(wait)
        attempt++
    }
}

/** How many pages of a listing with a total are requested at once, after the first. */
private const val CONCURRENT_PAGES = 3

/**
 * Every item of a paged server listing, fetched a page at a time with [fetchPage] (offset, limit), converted a page at a
 * time with [convert] and emitted as one [FlowEvent.Success], after a [FlowEvent.Progress] per page with the items so far
 * of the total. A failed page ends the flow with a [FlowEvent.Failure].
 *
 * With a [Page.totalCount], the first page's total plans the rest: each page starts [pageSize] on from the last, whatever
 * it returned (offsets count the server's items, some of which it may leave out of a page), up to the total, and up to
 * [CONCURRENT_PAGES] of them are requested at once, kept in listing order. Without one, each page starts after the items
 * received and paging stops at the first empty page, so a server that returns fewer items than asked for isn't mistaken
 * for the end of the listing. A page identical to the one before it ends the listing too, since a server that ignores
 * the offset would otherwise repeat it forever.
 *
 * Each page is requested up to three times: a failure the server could clear (it couldn't be reached, it answered 5xx or
 * 429) waits and tries again, any other failure ends the listing at once.
 *
 * With a [key], an item already received is dropped (a server whose listing shifts mid-paging repeats items across
 * pages); a listing that legitimately repeats an item (a playlist) passes no key. When the server gave a total and the
 * result falls short of it, the listing is emitted with how many it's [missing][FlowEvent.Success.missing], so an import
 * doesn't delete against it: a server's total can count items it never returns (Jellyfin's counts rows it can't read),
 * so a short listing is still a listing, just not a complete one.
 */
fun <T, R> pagedFlow(
    pageSize: Int = DEFAULT_PAGE_SIZE,
    key: ((T) -> Any)? = null,
    random: Random = Random.Default,
    convert: (T) -> R,
    fetchPage: suspend (offset: Int, limit: Int) -> NetworkResult<Page<T>>
): Flow<FlowEvent<List<R>, MessageProgress>> = flow {
    val items = mutableListOf<R>()
    val seen = HashSet<Any>()

    fun add(page: List<T>) {
        page.forEach { item -> if (key == null || seen.add(key(item))) items += convert(item) }
    }

    val first = when (val result = retrying(random) { fetchPage(0, pageSize) }) {
        is NetworkResult.Success -> result.body
        is NetworkResult.Failure -> return@flow fail(result.error)
    }
    val total = first.totalCount
    if (total == null) {
        var page = first.items
        var previous: List<T>? = null
        var offset = 0
        while (true) {
            if (page.isNotEmpty() && page == previous) {
                logger.error { "A page repeated the one before it; the server is ignoring the offset" }
                break
            }
            emit(FlowEvent.Progress(MessageProgress(ImportPhase.Fetching, null)))
            if (page.isEmpty()) break
            add(page)
            previous = page
            offset += page.size
            page = when (val result = retrying(random) { fetchPage(offset, pageSize) }) {
                is NetworkResult.Success -> result.body.items
                is NetworkResult.Failure -> return@flow fail(result.error)
            }
        }
        emit(FlowEvent.Success(items))
        return@flow
    }

    var reportedTotal: Int = total
    emit(fetchingProgress(min(pageSize, total), total))
    add(first.items)
    val failure = coroutineScope {
        val offsets = (pageSize until total step pageSize).iterator()
        val inFlight = ArrayDeque<Pair<Int, Deferred<NetworkResult<Page<T>>>>>()

        fun requestNext() {
            if (!offsets.hasNext()) return
            val offset = offsets.next()
            inFlight.addLast(offset to async { retrying(random) { fetchPage(offset, min(pageSize, total - offset)) } })
        }
        repeat(CONCURRENT_PAGES) { requestNext() }
        while (inFlight.isNotEmpty()) {
            val (offset, request) = inFlight.removeFirst()
            when (val result = request.await()) {
                is NetworkResult.Success -> {
                    requestNext()
                    result.body.totalCount?.let { reportedTotal = it }
                    emit(fetchingProgress(min(offset + pageSize, total), total))
                    add(result.body.items)
                }

                is NetworkResult.Failure -> {
                    inFlight.forEach { (_, pending) -> pending.cancel() }
                    return@coroutineScope result.error
                }
            }
        }
        null
    }
    if (failure != null) return@flow fail(failure)

    val missing = (reportedTotal - items.size).coerceAtLeast(0)
    if (missing > 0) {
        logger.warn { "The server reported $reportedTotal items but the listing came to ${items.size}; treating it as incomplete" }
    }
    emit(FlowEvent.Success(items, missing))
}

/**
 * [listings] run one after another as one listing (a server's libraries, each listed on its own): their progress passes
 * through, their items and [missing][FlowEvent.Success.missing] counts add up, and a failing one doesn't stop the rest: the result carries its message as [FlowEvent.Success.failure], and only every listing failing is a [FlowEvent.Failure]. With a [key],
 * an item an earlier listing held already (a song in two libraries that share a folder) is listed once.
 */
fun <T> concatenated(
    listings: List<Flow<FlowEvent<List<T>, MessageProgress>>>,
    key: ((T) -> Any)? = null
): Flow<FlowEvent<List<T>, MessageProgress>> = flow {
    val items = mutableListOf<T>()
    val seen = HashSet<Any>()
    var missing = 0
    var succeeded = 0
    var failure: String? = null
    var failed = false
    for (listing in listings) {
        listing.collect { event ->
            when (event) {
                is FlowEvent.Success -> {
                    succeeded++
                    items += if (key == null) event.result else event.result.filter { item -> seen.add(key(item)) }
                    missing += event.missing
                    if (event.failure != null) {
                        failed = true
                        if (failure == null) failure = event.failure
                    }
                }

                is FlowEvent.Progress -> emit(FlowEvent.Progress(event.data))

                is FlowEvent.Failure -> {
                    failed = true
                    if (failure == null) failure = event.message
                }
            }
        }
    }
    if (failed && succeeded == 0) {
        emit(FlowEvent.Failure(failure))
    } else {
        // A failed listing that gave no message still makes the result partial
        emit(FlowEvent.Success(items, missing, if (failed) failure ?: PART_FAILED_MESSAGE else null))
    }
}

private const val PART_FAILED_MESSAGE = "Part of the library couldn't be read"

/** [pagedFlow], keeping the server's items as they are. */
fun <T> pagedFlow(
    pageSize: Int = DEFAULT_PAGE_SIZE,
    key: ((T) -> Any)? = null,
    random: Random = Random.Default,
    fetchPage: suspend (offset: Int, limit: Int) -> NetworkResult<Page<T>>
): Flow<FlowEvent<List<T>, MessageProgress>> = pagedFlow(pageSize, key, random, convert = { it }, fetchPage)

private fun fetchingProgress(
    current: Int,
    total: Int
): FlowEvent<Nothing, MessageProgress> = FlowEvent.Progress(MessageProgress(ImportPhase.Fetching, Progress(current, total)))

private suspend fun FlowCollector<FlowEvent<Nothing, MessageProgress>>.fail(error: Throwable) {
    logger.error(error) { error.userDescription() }
    emit(FlowEvent.Failure(error.userDescription()))
}
