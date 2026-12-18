package com.simplecityapps.shuttle.scrobbling

import com.simplecityapps.shuttle.persistence.InMemoryKeyValueStore
import com.simplecityapps.shuttle.persistence.SecurePreferenceManager
import com.simplecityapps.shuttle.persistence.SecureStore
import com.simplecityapps.shuttle.scrobbling.lastfm.LastFmSession
import com.simplecityapps.shuttle.scrobbling.lastfm.SecurePreferenceLastFmSessionStore
import com.simplecityapps.shuttle.scrobbling.listenbrainz.ListenBrainzAccount
import com.simplecityapps.shuttle.scrobbling.listenbrainz.SecurePreferenceListenBrainzSessionStore
import io.kotest.matchers.shouldBe
import kotlin.test.Test

class SessionStoreLazyReadTest {
    private class CountingStore(private val delegate: SecureStore) : SecureStore by delegate {
        var reads = 0

        override fun getString(key: String): String? {
            reads++
            return delegate.getString(key)
        }
    }

    @Test
    fun `last fm store reads nothing at construction and loads the saved session on first use`() {
        val backing = InMemoryKeyValueStore()
        backing.putString("lastfm_session_key", "key")
        backing.putString("lastfm_username", "user")
        val counting = CountingStore(backing)

        val store = SecurePreferenceLastFmSessionStore(SecurePreferenceManager(counting))
        counting.reads shouldBe 0

        store.session.value shouldBe LastFmSession("key", "user")
        val readsAfterFirstUse = counting.reads
        store.session.value
        counting.reads shouldBe readsAfterFirstUse
    }

    @Test
    fun `listenbrainz store reads nothing at construction and loads the saved account on first use`() {
        val backing = InMemoryKeyValueStore()
        backing.putString("listenbrainz_token", "token")
        backing.putString("listenbrainz_username", "user")
        val counting = CountingStore(backing)

        val store = SecurePreferenceListenBrainzSessionStore(SecurePreferenceManager(counting))
        counting.reads shouldBe 0

        store.account.value shouldBe ListenBrainzAccount("token", "user")
        val readsAfterFirstUse = counting.reads
        store.account.value
        counting.reads shouldBe readsAfterFirstUse
    }
}
