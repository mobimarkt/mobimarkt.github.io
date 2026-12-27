package com.mobimarkt.mobile

import com.mobimarkt.contracts.*
import io.ktor.client.*
import io.ktor.client.call.*
import io.ktor.client.plugins.*
import io.ktor.client.plugins.contentnegotiation.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.*
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

internal class ApiFailure(val status: Int, val code: String, override val message: String) : Exception(message)

internal fun isPagesOrigin(origin: String): Boolean =
    origin.substringAfter("://").substringBefore('/').substringBefore(':').trimEnd('.').equals("mobimarkt.github.io", true)

internal class MobimarktApi(origin: String) {
    val origin = origin.trimEnd('/')
    private val base = Url(this.origin)
    init {
        require(base.protocol == URLProtocol.HTTPS || base.protocol == URLProtocol.HTTP && base.host == "10.0.2.2")
        require(base.user == null && base.password == null && base.encodedPath in listOf("", "/") && base.parameters.isEmpty() && base.fragment.isEmpty())
    }
    val client = HttpClient {
        expectSuccess = false
        followRedirects = false
        install(ContentNegotiation) { json(MobileJson) }
        install(HttpTimeout) { requestTimeoutMillis = 16000 }
    }
    private var accessToken: String? = null
    fun attach(token: String) { accessToken = token }
    fun clear() { accessToken = null }
    fun close() { client.close() }

    inline fun <reified T> HttpRequestBuilder.jsonBody(value: T) {
        contentType(ContentType.Application.Json)
        setBody(value)
    }

    suspend inline fun <reified T> fetch(path: String, verb: HttpMethod = HttpMethod.Get,
        block: HttpRequestBuilder.() -> Unit = {}): T {
        val response = client.request(origin + "/api/mobile/v1" + path) {
            method = verb
            accept(ContentType.Application.Json)
            accessToken?.let { bearerAuth(it) }
            block()
        }
        if (!response.status.isSuccess()) {
            val detail = runCatching { response.body<ApiError>().error }.getOrNull()
            throw ApiFailure(response.status.value, detail?.code ?: "REQUEST_FAILED", detail?.message ?: "Unable to contact your workspace.")
        }
        return response.body()
    }

    suspend fun start(platform: String) = fetch<PairDevice>("/pair/start", HttpMethod.Post) {
        jsonBody(PairStart("Mobimarkt for $platform"))
    }.also {
        require(it.verificationUri == "$origin/mobile/connect") { "Invalid verification address." }
    }
    suspend fun poll(device: PairDevice) = fetch<MobileSessionToken>("/pair/poll", HttpMethod.Post) { jsonBody(PairPoll(device.deviceCode)) }
    suspend fun profile() = fetch<MobileProfile>("/session")
    suspend fun revoke() = fetch<Map<String, String>>("/session", HttpMethod.Delete)
    suspend fun projects() = fetch<List<MobileProject>>("/projects")
    suspend fun releases() = fetch<List<MobileRelease>>("/releases")
    suspend fun release(id: String) = fetch<MobileRelease>("/releases/${id.encodeURLPathPart()}")
    suspend fun listing(id: String, locale: String) = fetch<MobileListing>("/projects/${id.encodeURLPathPart()}/listing/${locale.encodeURLPathPart()}")
    suspend fun editListing(id: String, current: MobileListing, edit: ListingEdit): MobileListing =
        fetch("/projects/${id.encodeURLPathPart()}/listing/${current.locale.encodeURLPathPart()}", HttpMethod.Patch) {
            header(HttpHeaders.IfMatch, current.revision); jsonBody(edit)
        }
    suspend fun editNotes(release: MobileRelease, notes: String): MobileRelease =
        fetch("/releases/${release.id.encodeURLPathPart()}/notes", HttpMethod.Patch) {
            header(HttpHeaders.IfMatch, release.revision); jsonBody(ReleaseNotesEdit(notes))
        }
    @OptIn(ExperimentalUuidApi::class)
    fun requestId() = Uuid.random().toString()
    suspend fun submit(release: MobileRelease, input: MobileSubmit, requestId: String): MobileOperation =
        fetch("/releases/${release.id.encodeURLPathPart()}/submit", HttpMethod.Post) {
            header("Idempotency-Key", requestId); jsonBody(input)
        }
}
