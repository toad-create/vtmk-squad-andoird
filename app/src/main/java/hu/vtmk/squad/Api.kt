package hu.vtmk.squad

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.dnsoverhttps.DnsOverHttps
import org.json.JSONObject
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

class ApiException(val status: Int, val code: String, message: String) : Exception(message)

internal class SquadDns(
    private val serverHost: String,
    private val fallback: () -> Dns,
    private val system: Dns = Dns.SYSTEM,
) : Dns {
    override fun lookup(hostname: String): List<InetAddress> =
        try {
            system.lookup(hostname)
        } catch (systemError: UnknownHostException) {
            if (!hostname.equals(serverHost, ignoreCase = true)) throw systemError
            fallback().lookup(hostname)
        }
}

object Api {
    private const val serverHost = "szerver.vtmk.hu"
    const val base = "https://$serverHost"
    var token: String = ""

    private val fallbackDns by lazy {
        DnsOverHttps.Builder()
            .client(OkHttpClient.Builder().connectTimeout(2, TimeUnit.SECONDS).callTimeout(6, TimeUnit.SECONDS).build())
            .url("https://dns.google/dns-query".toHttpUrl())
            .bootstrapDnsHosts(
                InetAddress.getByName("8.8.8.8"),
                InetAddress.getByName("2001:4860:4860::8888"),
                InetAddress.getByName("8.8.4.4"),
            )
            .build()
    }

    val http: OkHttpClient = OkHttpClient.Builder()
        .dns(SquadDns(serverHost, { fallbackDns }))
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .pingInterval(25, TimeUnit.SECONDS)
        .build()

    private val authenticationHttp = http.newBuilder().followRedirects(false).build()
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    suspend fun call(
        method: String,
        path: String,
        body: JSONObject? = null,
        auth: Boolean = true,
        deviceId: String? = null,
    ): JSONObject =
        withContext(Dispatchers.IO) {
            val rb = when {
                body != null -> body.toString().toRequestBody(jsonType)
                method != "GET" -> "".toRequestBody(null)
                else -> null
            }
            val builder = Request.Builder().url(base + path).method(method, rb)
            if (auth && token.isNotEmpty()) builder.header("Authorization", "Bearer $token")
            if (deviceId != null) builder.header("X-VTMK-Device", deviceId)
            val client = if (deviceId == null) http else authenticationHttp
            client.newCall(builder.build()).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                val json = try { JSONObject(text) } catch (e: Exception) { JSONObject() }
                if (!resp.isSuccessful) {
                    throw ApiException(resp.code, json.optString("error"), json.optString("message", "HTTP ${resp.code}"))
                }
                json
            }
        }

    fun fileUrl(id: String) = "$base/api/files/$id?token=$token"
}
