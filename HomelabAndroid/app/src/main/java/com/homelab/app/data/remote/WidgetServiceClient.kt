package com.homelab.app.data.remote

import com.homelab.app.data.local.WidgetConnection
import com.homelab.app.domain.model.WidgetData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** A failed refresh, with a message short enough to show in the widget's header. */
class WidgetServiceException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Fetches everything the widget shows in one request.
 *
 * Has its own OkHttp client because the shared one authenticates and reroutes per service instance,
 * and this isn't one.
 */
@Singleton
class WidgetServiceClient @Inject constructor(private val json: Json) {

    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        // A redirect means a login page or a wrong address, never the widget service.
        .followRedirects(false)
        .build()

    suspend fun fetch(connection: WidgetConnection): WidgetData = withContext(Dispatchers.IO) {
        val base = parseServiceUrl(connection.url) ?: throw WidgetServiceException("Invalid address")
        val request = try {
            Request.Builder()
                .url(base.newBuilder().addPathSegments("api/widget").build())
                .header("Authorization", "Bearer ${connection.token}")
                .build()
        } catch (_: IllegalArgumentException) {
            // OkHttp's own message quotes the header value, so don't pass it on.
            throw WidgetServiceException("Invalid token")
        }

        try {
            http.newCall(request).execute().use { response ->
                when {
                    response.code == 401 -> throw WidgetServiceException("Token rejected")
                    !response.isSuccessful -> throw WidgetServiceException("Server error ${response.code}")
                }
                json.decodeFromString(WidgetData.serializer(), response.body?.string().orEmpty())
            }
        } catch (error: IOException) {
            throw WidgetServiceException("Can't reach server", error)
        } catch (error: SerializationException) {
            throw WidgetServiceException("Unexpected response", error)
        }
    }
}

/**
 * Accepts a bare host as well as a full URL. Plain http is refused, because the token would cross
 * the network unencrypted.
 */
internal fun parseServiceUrl(input: String): HttpUrl? {
    val trimmed = input.trim().trimEnd('/')
    if (trimmed.isEmpty()) return null
    val withScheme = if ("://" in trimmed) trimmed else "https://$trimmed"
    return withScheme.toHttpUrlOrNull()?.takeIf { it.isHttps }
}
