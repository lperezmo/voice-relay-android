package com.lperezmo.voicerelay

import android.annotation.SuppressLint
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/**
 * Sends text to a paired [Computer]'s receiver. The connection is TLS, and the
 * only certificate accepted is the one whose fingerprint came with the pairing
 * link, so nothing else on the network can pose as the computer or read the text.
 * Blocking; call off the main thread. Never throws.
 */
class ComputerClient(private val computer: Computer) {

    /** Null when the computer typed [text], else what went wrong, ready to show. */
    fun type(text: String): String? {
        val base = reach() ?: return lastError ?: Computers.unreachable(computer.name)
        val answer = call(base, "/type", Computers.typeBody(text)) ?: return Computers.unreachable(computer.name)
        return if (answer == OK) null else answer
    }

    /** Null when the computer answers, else what went wrong. Types nothing. */
    fun ping(): String? = if (reach() != null) null else lastError ?: Computers.unreachable(computer.name)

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

    /** [OK], the receiver's error as text, or null when address [index] cannot be reached. */
    private fun call(index: Int, path: String, body: String?): String? {
        val url = computer.urls(path).getOrNull(index) ?: return null
        return try {
            val request = Request.Builder().url(url).header("Authorization", "Bearer " + computer.token)
            if (body != null) request.post(body.toRequestBody(JSON))
            client.newCall(request.build()).execute().use { response ->
                if (response.isSuccessful) OK else Computers.failure(response.code, computer.name)
            }
        } catch (_: IOException) {
            null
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
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    private companion object {
        const val OK = "ok"
        val JSON = "application/json; charset=utf-8".toMediaType()
    }
}
