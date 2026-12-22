package com.lperezmo.voicerelay

import android.annotation.SuppressLint
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/**
 * Sends text to a paired [Computer]'s receiver. The connection is TLS, and the
 * only certificate accepted is the one whose fingerprint came with the pairing
 * link, so nothing else on the network can pose as the computer or read the text.
 * Blocking; call off the main thread. Never throws.
 *
 * Every [type] and [ping] closes its connection when it is done. The receiver keeps an idle one
 * for 15 seconds and serves only four at a time from one phone, so left open they would make a
 * fifth use within that time fail.
 */
class ComputerClient(private val computer: Computer) {

    /** Null when the computer typed [text], else what went wrong, ready to show. */
    fun type(text: String): String? = closing {
        val base = reach() ?: return@closing lastError ?: Computers.unreachable(computer.name)
        val answer = call(base, "/type", Computers.typeBody(text), Computers.typeTimeoutMs(text.length))
            ?: return@closing Computers.unreachable(computer.name)
        if (answer == OK) null else answer
    }

    /** Null when the computer answers, else what went wrong. Types nothing. */
    fun ping(): String? = closing { if (reach() != null) null else lastError ?: Computers.unreachable(computer.name) }

    private inline fun closing(use: () -> String?): String? = try {
        use()
    } finally {
        // A socket that fails to close must not replace the answer.
        try { client.connectionPool.evictAll() } catch (_: RuntimeException) {}
    }

    private var lastError: String? = null

    /** The first address that answers a ping, so the text itself is sent only once. */
    private fun reach(): Int? {
        for (i in computer.urls("").indices) {
            when (val answer = call(i, "/ping", null)) {
                OK -> return i
                null -> {}
                else -> lastError = answer
            }
        }
        return null
    }

    /**
     * [OK], the receiver's error as text, or null when address [index] cannot be reached. A POST
     * ([body]) waits up to [readTimeoutMs] for the answer, which the receiver sends only once it
     * has typed everything, and is never sent twice. If it fails after the text went out, the
     * computer may have typed some or all of it, so the answer says that instead of "not reached".
     */
    private fun call(index: Int, path: String, body: String?, readTimeoutMs: Long? = null): String? {
        val url = computer.urls(path).getOrNull(index) ?: return null
        val sent = AtomicBoolean(false)
        return try {
            val request = Request.Builder().url(url).header("Authorization", "Bearer " + computer.token)
            val http = if (body == null) client else {
                request.post(body.toRequestBody(JSON))
                client.newBuilder()
                    .readTimeout(readTimeoutMs ?: READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                    .retryOnConnectionFailure(false)
                    .eventListener(object : EventListener() {
                        override fun requestBodyEnd(call: Call, byteCount: Long) = sent.set(true)
                        // The body can be done before the last bytes reach the socket: a failed
                        // write or flush means the computer never had the whole text.
                        override fun requestFailed(call: Call, ioe: IOException) = sent.set(false)
                    })
                    .build()
            }
            http.newCall(request.build()).execute().use { response ->
                if (response.isSuccessful) OK else Computers.failure(response.code, computer.name)
            }
        } catch (_: IOException) {
            if (sent.get()) Computers.unconfirmed(computer.name) else null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private val client: OkHttpClient by lazy {
        @SuppressLint("CustomX509TrustManager")
        val pinned = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = throw CertificateException()
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                if (chain.isEmpty() || !Computers.matches(computer.fingerprint, chain[0].encoded)) {
                    throw CertificateException("Not the paired computer")
                }
            }
            override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
        }
        val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(pinned), null) }
        OkHttpClient.Builder()
            .sslSocketFactory(tls.socketFactory, pinned)
            // The certificate itself is pinned, so the name in it does not matter.
            .hostnameVerifier { _, _ -> true }
            .connectTimeout(1500, TimeUnit.MILLISECONDS)
            .writeTimeout(5, TimeUnit.SECONDS)
            .readTimeout(READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .build()
    }

    private companion object {
        const val OK = "ok"
        const val READ_TIMEOUT_MS = 30_000L
        val JSON = "application/json; charset=utf-8".toMediaType()
    }
}
