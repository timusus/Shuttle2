package com.simplecityapps.networking

import android.net.http.X509TrustManagerExtensions
import com.simplecityapps.shuttle.persistence.InMemoryKeyValueStore
import com.simplecityapps.shuttle.persistence.SecurePreferenceManager
import com.simplecityapps.shuttle.server.ServerConnectionStore
import com.simplecityapps.shuttle.server.ServerOrigin
import com.simplecityapps.shuttle.server.ServerTrustManager
import com.simplecityapps.shuttle.server.fingerprint
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import java.net.Socket
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Base64
import javax.net.ssl.SSLEngine
import javax.net.ssl.X509ExtendedTrustManager
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Android's hostname-aware check of our trust manager. OkHttp uses it when Android can build it, and otherwise reads
 * every system certificate as the client is built, on the main thread at launch (#1206).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ServerTrustManagerPlatformTest {
    private val store = ServerConnectionStore(SecurePreferenceManager(InMemoryKeyValueStore()))
    private val leaf = certificate(LEAF)
    private val root = certificate(ROOT)

    @Test
    fun `a chain the platform trusts for the host comes back as the platform built it`() {
        val extensions = X509TrustManagerExtensions(ServerTrustManager(store, PlatformTrusting("music.example.com", listOf(leaf, root))))

        extensions.checkServerTrusted(arrayOf(leaf), "ECDHE_ECDSA", "music.example.com").shouldContainExactly(leaf, root)
    }

    @Test
    fun `a chain the platform refuses for the host is refused, even one trusted for a port of it`() {
        store.trustCertificate(ServerOrigin.of("other.example.com", 8920), leaf.fingerprint())
        val extensions = X509TrustManagerExtensions(ServerTrustManager(store, PlatformTrusting("music.example.com", listOf(leaf, root))))

        shouldThrow<CertificateException> { extensions.checkServerTrusted(arrayOf(leaf), "ECDHE_ECDSA", "other.example.com") }.message shouldBe "Not trusted"
    }

    /** As Android's trust manager: it has the hostname-aware check, which is on no public type, and trusts [host] alone. */
    @Suppress("unused")
    class PlatformTrusting(
        private val host: String,
        private val trustedChain: List<X509Certificate>
    ) : X509ExtendedTrustManager() {
        fun checkServerTrusted(
            chain: Array<X509Certificate>,
            authType: String,
            host: String
        ): List<X509Certificate> = if (host == this.host) trustedChain else refuse()

        override fun checkServerTrusted(
            chain: Array<X509Certificate>,
            authType: String,
            socket: Socket?
        ) = refuse()

        override fun checkServerTrusted(
            chain: Array<X509Certificate>,
            authType: String,
            engine: SSLEngine?
        ) = refuse()

        override fun checkServerTrusted(
            chain: Array<X509Certificate>,
            authType: String
        ) = refuse()

        override fun checkClientTrusted(
            chain: Array<X509Certificate>,
            authType: String,
            socket: Socket?
        ) = refuse()

        override fun checkClientTrusted(
            chain: Array<X509Certificate>,
            authType: String,
            engine: SSLEngine?
        ) = refuse()

        override fun checkClientTrusted(
            chain: Array<X509Certificate>,
            authType: String
        ) = refuse()

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

        private fun refuse(): Nothing = throw CertificateException("Not trusted")
    }

    private companion object {
        // The self-signed certificates of ServerConnectionOkHttpTest, standing in for a leaf and its root
        const val LEAF = "MIIBkTCCATegAwIBAgIUXJmaBKCTP8bMtT7w26t60iZFPFYwCgYIKoZIzj0EAwIwHTEbMBkGA1UEAwwSbXVzaWNhLmV4YW1wbGUuY29tMCAXDTI2MTAwNTA4MzIyNloYDzIxMjYwOTExMDgzMjI2WjAdMRswGQYDVQQDDBJtdXNpY2EuZXhhbXBsZS5jb20wWTATBgcqhkjOPQIBBggqhkjOPQMBBwNCAAT1ugBceCgH/YpN9TcOSJJeAEigtq2gkTJ2CsKZge83xPzvE5DzFObL3SKWnskCocR6tOawQwAiCGe2JdBumfPFo1MwUTAdBgNVHQ4EFgQUTlzy8xQPChl3Ndtw4blo30MLfSwwHwYDVR0jBBgwFoAUTlzy8xQPChl3Ndtw4blo30MLfSwwDwYDVR0TAQH/BAUwAwEB/zAKBggqhkjOPQQDAgNIADBFAiBKWbuchHxf42StYgWMK0EvPyvstFs7x/sPbW3PzeXeJgIhAOehYGPiaLpKYBqA0GzA3R/O43qUfYqe22cj/rQwrh/s"
        const val ROOT = "MIIBkTCCATegAwIBAgIUe2It6lX2X3qa6vF+3ScMbL9pxoQwCgYIKoZIzj0EAwIwHTEbMBkGA1UEAwwSbXVzaWNiLmV4YW1wbGUuY29tMCAXDTI2MTAwNTA4MzIyNloYDzIxMjYwOTExMDgzMjI2WjAdMRswGQYDVQQDDBJtdXNpY2IuZXhhbXBsZS5jb20wWTATBgcqhkjOPQIBBggqhkjOPQMBBwNCAARPTReMr+8zhoCfmYL65cjwfj4zz9cn98jSLmHi2lhJMgBGINqRjF5NDsSZlM5gaz1fgidhfEV3D70DJBepv6jAo1MwUTAdBgNVHQ4EFgQUXP450aqIHRWtwvhWxCTAvQ3aVYAwHwYDVR0jBBgwFoAUXP450aqIHRWtwvhWxCTAvQ3aVYAwDwYDVR0TAQH/BAUwAwEB/zAKBggqhkjOPQQDAgNIADBFAiEA+K5UG9YOeBn4eutfqRsJwi7gFHRVje2A1C1jbTv03SkCIFYi3fwi5xRRkESD7SUOFUt/G7SJP8TAyozSSUWvrmeR"

        fun certificate(base64: String) = CertificateFactory.getInstance("X.509").generateCertificate(Base64.getDecoder().decode(base64).inputStream()) as X509Certificate
    }
}
