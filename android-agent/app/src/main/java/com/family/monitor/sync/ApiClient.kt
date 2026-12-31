package com.family.monitor.sync

import com.family.monitor.data.EventEntity
import com.google.gson.Gson
import okhttp3.OkHttpClient
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.Body
import retrofit2.http.Header
import retrofit2.http.POST
import java.time.Instant

data class ApiEvent(
    val event_id: String,
    val timestamp: String,
    val source: String,
    val package_name: String,
    val title: String,
    val content: String,
    val metadata: Map<String, Any?>,
)

data class EventBatch(
    val device_id: String,
    val sent_at: String,
    val events: List<ApiEvent>,
)

data class EventResponse(
    val accepted: Int,
    val duplicates: Int,
)

interface MonitoringApi {
    @POST("/api/v1/events")
    suspend fun sendEvents(
        @Header("Authorization") authorization: String,
        @Body batch: EventBatch,
    ): Response<EventResponse>
}

class ApiClient(baseUrl: String) {
    private val retrofit = Retrofit.Builder()
        .baseUrl(baseUrl.ensureTrailingSlash())
        .client(OkHttpClient.Builder().build())
        .addConverterFactory(GsonConverterFactory.create())
        .build()

    val api: MonitoringApi = retrofit.create(MonitoringApi::class.java)

    suspend fun send(deviceId: String, token: String, events: List<EventEntity>): Response<EventResponse> {
        val gson = Gson()
        val apiEvents = events.map { event ->
            val metadata = gson.fromJson(event.metadataJson, Map::class.java)
                as? Map<String, Any?>
                ?: emptyMap()
            ApiEvent(
                event_id = event.eventId,
                timestamp = event.timestamp,
                source = event.source,
                package_name = event.packageName,
                title = event.title,
                content = event.content,
                metadata = metadata,
            )
        }
        return api.sendEvents(
            authorization = "Bearer $token",
            batch = EventBatch(
                device_id = deviceId,
                sent_at = Instant.now().toString(),
                events = apiEvents,
            ),
        )
    }

    private fun String.ensureTrailingSlash(): String =
        if (endsWith('/')) this else "$this/"
}
