package tv.zumros.app.core.remote

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import tv.zumros.app.core.json.Json
import tv.zumros.app.core.json.JsonFormatException
import tv.zumros.app.core.json.asList
import tv.zumros.app.core.json.asObject
import tv.zumros.app.core.json.int
import tv.zumros.app.core.json.list
import tv.zumros.app.core.json.long
import tv.zumros.app.core.json.obj
import tv.zumros.app.core.json.string
import tv.zumros.app.core.xtream.XtreamAccount
import tv.zumros.app.core.xtream.XtreamValidation
import tv.zumros.app.core.watch.FriendCode
import tv.zumros.app.core.watch.MyFriends
import tv.zumros.app.core.watch.MyRooms
import tv.zumros.app.core.watch.Room
import tv.zumros.app.core.watch.WatchJson
import java.io.IOException
import java.util.Base64
import kotlin.coroutines.resume

/**
 * The app's side of `docs/api.md`: plain HTTPS and JSON over the shared OkHttp client.
 * [token] is read for every call, so a sign-out takes effect at once. Secrets (the token,
 * source addresses and credentials) are never logged and never put in exceptions.
 *
 * Cleartext `http` is refused unless [allowCleartext]: a bearer token must not cross the
 * network in the clear. Debug builds allow it for a backend on the developer's machine.
 */
class ApiClient(
    private val client: OkHttpClient,
    private val token: () -> String?,
    private val allowCleartext: Boolean,
) {

    /** The API root for a server address the user typed or the build provides; null if unusable. */
    fun apiRoot(server: String): HttpUrl? {
        val trimmed = server.trim().trimEnd('/')
        if (trimmed.isEmpty()) return null
        val withScheme = if ("://" in trimmed) trimmed else "https://$trimmed"
        val url = withScheme.toHttpUrlOrNull() ?: return null
        if (url.host.isEmpty() || url.username.isNotEmpty() || url.query != null) return null
        if (!url.isHttps && !allowCleartext) return null
        return url.newBuilder().addPathSegments("api/v1").build()
    }

    suspend fun prelogin(root: HttpUrl, username: String): ApiResult<KdfParams> =
        call(post(root, "auth/prelogin", mapOf("username" to username), auth = false)) { body ->
            val kdf = body.obj("kdf") ?: return@call null
            val iterations = kdf.int("iterations") ?: return@call null
            val salt = kdf.string("salt")?.let(::decodeBase64) ?: return@call null
            if (kdf.string("algorithm") != "PBKDF2-HMAC-SHA256") return@call null
            KdfParams(iterations, salt)
        }

    suspend fun login(root: HttpUrl, username: String, authKey: ByteArray, device: DeviceInfo): ApiResult<SignedIn> {
        val body = mapOf(
            "username" to username,
            "authKey" to Base64.getEncoder().encodeToString(authKey),
            "client" to "android",
            "device" to device.toJson(),
        )
        return call(post(root, "auth/login", body, auth = false), parse = ::signedIn)
    }

    suspend fun codeLogin(root: HttpUrl, code: String, device: DeviceInfo): ApiResult<SignedIn> {
        val body = mapOf("code" to code, "client" to "android", "device" to device.toJson())
        return call(post(root, "auth/code-login", body, auth = false), parse = ::signedIn)
    }

    /** Opens a pairing for this device. [secret] stays on the device; the server keeps only its hash. */
    suspend fun startPairing(root: HttpUrl, secret: ByteArray, device: DeviceInfo): ApiResult<PairingCode> {
        val body = mapOf("secret" to Base64.getEncoder().encodeToString(secret), "client" to "android", "device" to device.toJson())
        return call(post(root, "pairing", body, auth = false)) { response ->
            val pairing = response.obj("pairing") ?: return@call null
            PairingCode(
                id = pairing.string("id")?.takeIf { UUID.matches(it) } ?: return@call null,
                code = pairing.string("code") ?: return@call null,
                expiresAt = pairing.long("expiresAt") ?: return@call null,
                intervalSeconds = pairing.int("interval") ?: return@call null,
            )
        }
    }

    /** Whether the administrator has approved pairing [id]; a closed or expired one is `410 pairing_expired`. */
    suspend fun claimPairing(root: HttpUrl, id: String, secret: ByteArray): ApiResult<PairingClaim> {
        if (!UUID.matches(id)) return ApiResult.Failed(ApiError.BadResponse)
        val body = mapOf("secret" to Base64.getEncoder().encodeToString(secret))
        return call(post(root, "pairing/$id/claim", body, auth = false)) { response ->
            when (response.string("status")) {
                "pending" -> PairingClaim.Pending
                "approved" -> signedIn(response)?.let { PairingClaim.Approved(it) }
                else -> null
            }
        }
    }

    suspend fun me(root: HttpUrl): ApiResult<RemoteSession> = call(get(root, "me", etag = null), parse = ::session)

    suspend fun logout(root: HttpUrl): ApiResult<Unit> = call(post(root, "auth/logout", emptyMap<String, Any>())) { Unit }

    suspend fun createSigninCode(root: HttpUrl): ApiResult<SigninCode> =
        call(post(root, "me/signin-codes", emptyMap<String, Any>())) { body ->
            val code = body.string("code") ?: return@call null
            val expiresAt = body.long("expiresAt") ?: return@call null
            SigninCode(code, expiresAt)
        }

    /** [NotModified][ApiResult.NotModified] when the catalog still has [etag]. */
    suspend fun catalog(root: HttpUrl, etag: String?): ApiResult<Catalog> {
        var responseEtag: String? = null
        val result = call(get(root, "catalog", etag), onHeaders = { responseEtag = it.header("ETag") }) { body ->
            val revision = body.string("revision") ?: return@call null
            val sources = body.list("sources")?.mapNotNull { catalogSource(it.asObject()) } ?: return@call null
            Catalog(revision, etag = null, sources = sources)
        }
        return if (result is ApiResult.Ok) ApiResult.Ok(result.value.copy(etag = responseEtag)) else result
    }

    /** [path] is `me/settings` or `me/lineups/<sourceId>`. */
    suspend fun getDocument(root: HttpUrl, path: String, etagRev: Long?): ApiResult<RemoteDoc> =
        call(get(root, path, etagRev?.let { "\"$it\"" }, maxBytes = MAX_DOCUMENT_BYTES)) { body -> remoteDoc(body) }

    /**
     * Writes [doc]: replaces revision [ifMatchRev], or creates the document when it is null.
     * A lost race is [ApiError.PreconditionFailed] with the stored document.
     */
    suspend fun putDocument(root: HttpUrl, path: String, doc: Map<String, Any?>, ifMatchRev: Long?): ApiResult<Long> {
        val text = Json.write(mapOf("doc" to doc))
        val builder = request(root, path).put(text.toRequestBody(JSON))
        if (ifMatchRev == null) builder.header("If-None-Match", "*") else builder.header("If-Match", "\"$ifMatchRev\"")
        return call(builder.build()) { body -> body.long("rev") }
    }

    suspend fun postHistory(root: HttpUrl, entries: List<HistoryEntry>): ApiResult<Unit> {
        val body = mapOf(
            "entries" to entries.map {
                mapOf(
                    "sourceId" to it.sourceId,
                    "channelKey" to it.channelKeyHash,
                    "channelName" to it.channelName.take(MAX_NAME_LENGTH),
                    "startedAt" to it.startedAt,
                    "watchedSeconds" to it.watchedSeconds,
                )
            },
        )
        return call(post(root, "me/history", body)) { Unit }
    }

    suspend fun postReports(root: HttpUrl, events: List<DeviceEvent>): ApiResult<Unit> {
        val body = mapOf(
            "events" to events.map { event ->
                buildMap {
                    put("at", event.at)
                    put("kind", event.kind.wire)
                    event.sourceId?.let { put("sourceId", it) }
                    event.channelKeyHash?.let { put("channelKey", it) }
                    event.code?.let { put("code", it) }
                    event.stats?.let {
                        put(
                            "stats",
                            mapOf("channels" to it.channels, "categories" to it.categories, "skipped" to it.skipped, "truncated" to it.truncated),
                        )
                    }
                }
            },
        )
        return call(post(root, "me/reports", body)) { Unit }
    }

    // --- HTTP ---

    // --- Friends and rooms (`docs/api.md` §4.5) ---

    suspend fun rooms(root: HttpUrl): ApiResult<MyRooms> = call(get(root, "rooms", etag = null), parse = WatchJson::myRooms)

    suspend fun createRoom(root: HttpUrl, name: String, everyoneChooses: Boolean): ApiResult<Room> =
        call(post(root, "rooms", mapOf("name" to name, "controlMode" to if (everyoneChooses) "members" else "owner")), parse = ::roomOf)

    suspend fun joinRoom(root: HttpUrl, roomId: String): ApiResult<Room> =
        call(post(root, "rooms/$roomId/join", emptyMap()), parse = ::roomOf)

    suspend fun leaveRoom(root: HttpUrl, roomId: String): ApiResult<Unit> = call(post(root, "rooms/$roomId/leave", emptyMap())) { }

    suspend fun closeRoom(root: HttpUrl, roomId: String): ApiResult<Unit> = call(post(root, "rooms/$roomId/close", emptyMap())) { }

    suspend fun inviteToRoom(root: HttpUrl, roomId: String, userId: String): ApiResult<Room> =
        call(post(root, "rooms/$roomId/invites", mapOf("userId" to userId)), parse = ::roomOf)

    /** An invitation is taken back by the room's owner and declined by the one it is for. */
    suspend fun removeInvite(root: HttpUrl, roomId: String, userId: String): ApiResult<Unit> =
        call(delete(root, "rooms/$roomId/invites/$userId")) { }

    suspend fun friends(root: HttpUrl): ApiResult<MyFriends> = call(get(root, "friends", etag = null), parse = WatchJson::myFriends)

    suspend fun createFriendCode(root: HttpUrl): ApiResult<FriendCode> =
        call(post(root, "friends/code", emptyMap()), parse = WatchJson::friendCode)

    suspend fun answerFriend(root: HttpUrl, userId: String, accept: Boolean): ApiResult<Unit> =
        call(post(root, "friends/$userId/${if (accept) "accept" else "decline"}", emptyMap())) { }

    /** The handshake of a room's live connection. OkHttp turns the address's scheme into a WebSocket's. */
    fun liveRoom(root: HttpUrl, roomId: String): Request = request(root, "rooms/$roomId/live").build()

    /** The handshake of the connection that says when this account's rooms, invitations or friends are new. */
    fun liveInbox(root: HttpUrl): Request = request(root, "me/live").build()

    private fun roomOf(body: Map<String, Any?>): Room? = body.obj("room")?.let(WatchJson::room)

    private fun request(root: HttpUrl, path: String, auth: Boolean = true): Request.Builder {
        val builder = Request.Builder().url(root.newBuilder().addPathSegments(path).build()).header("Accept", "application/json")
        if (auth) token()?.let { builder.header("Authorization", "Bearer $it") }
        return builder
    }

    private fun get(root: HttpUrl, path: String, etag: String?, maxBytes: Long = MAX_BODY_BYTES): Request =
        request(root, path).get().apply { if (etag != null) header("If-None-Match", etag) }
            .tag(Limit::class.java, Limit(maxBytes)).build()

    private fun post(root: HttpUrl, path: String, body: Map<String, Any?>, auth: Boolean = true): Request =
        request(root, path, auth).post(Json.write(body).toRequestBody(JSON)).build()

    private fun delete(root: HttpUrl, path: String): Request = request(root, path).delete().build()

    private class Limit(val bytes: Long)

    private suspend fun <T> call(
        request: Request,
        onHeaders: (Response) -> Unit = {},
        parse: (Map<String, Any?>) -> T?,
    ): ApiResult<T> = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resume(ApiResult.Failed(ApiError.Network))
            }

            override fun onResponse(call: Call, response: Response) {
                val result = try {
                    response.use {
                        onHeaders(it)
                        read(it, request.tag(Limit::class.java)?.bytes ?: MAX_BODY_BYTES, parse)
                    }
                } catch (e: IOException) {
                    ApiResult.Failed(ApiError.Network)
                }
                continuation.resume(result)
            }
        })
    }

    private fun <T> read(response: Response, maxBytes: Long, parse: (Map<String, Any?>) -> T?): ApiResult<T> {
        val status = response.code
        if (status == HTTP_NOT_MODIFIED) return ApiResult.NotModified
        if (status == HTTP_NO_CONTENT) {
            return parse(emptyMap())?.let { ApiResult.Ok(it) } ?: ApiResult.Failed(ApiError.BadResponse)
        }
        val body = readBody(response, maxBytes) ?: return ApiResult.Failed(ApiError.BadResponse)
        if (status in 200..299) {
            return parse(body)?.let { ApiResult.Ok(it) } ?: ApiResult.Failed(ApiError.BadResponse)
        }
        val error = body.obj("error") ?: return ApiResult.Failed(if (status >= 500) ApiError.Rejected(status, null) else ApiError.BadResponse)
        val code = error.string("code")
        return ApiResult.Failed(
            when {
                status == 401 && code == "invalid_credentials" -> ApiError.InvalidCredentials
                status == 401 -> ApiError.Unauthorized
                status == 403 && code == "account_disabled" -> ApiError.AccountDisabled
                status == 403 -> ApiError.Forbidden
                status == 404 -> ApiError.NotFound
                status == 412 -> ApiError.PreconditionFailed(body.obj("current")?.let(::remoteDoc))
                status == 429 -> ApiError.RateLimited(response.header("Retry-After")?.toLongOrNull())
                else -> ApiError.Rejected(status, code)
            },
        )
    }

    /** Null when the body is not a JSON object within [maxBytes]: not this API. */
    private fun readBody(response: Response, maxBytes: Long): Map<String, Any?>? {
        val body = response.body
        if (body.contentLength() > maxBytes) return null
        val source = body.source()
        if (source.request(maxBytes + 1)) return null
        val text = source.buffer.readUtf8()
        return try {
            Json.parse(text, maxMembers = MAX_JSON_MEMBERS, maxStringLength = MAX_JSON_STRING).asObject()
        } catch (e: JsonFormatException) {
            null
        }
    }

    // --- Parsing ---

    private fun signedIn(body: Map<String, Any?>): SignedIn? {
        val token = body.string("token")?.takeIf { it.startsWith("zt1_") } ?: return null
        val session = body.obj("session")?.let(::session) ?: return null
        return SignedIn(token, session)
    }

    private fun session(body: Map<String, Any?>): RemoteSession? {
        val user = body.obj("user") ?: return null
        val role = when (user.string("role")) {
            "admin" -> Role.ADMIN
            "user" -> Role.USER
            else -> return null
        }
        return RemoteSession(
            user = RemoteUser(
                id = user.string("id") ?: return null,
                username = user.string("username") ?: return null,
                displayName = user.string("displayName") ?: return null,
                role = role,
            ),
            deviceId = body.obj("device")?.string("id") ?: return null,
            serverTime = body.long("serverTime") ?: return null,
        )
    }

    private fun remoteDoc(body: Map<String, Any?>): RemoteDoc? = RemoteDoc(
        rev = body.long("rev") ?: return null,
        updatedAt = body.long("updatedAt") ?: return null,
        body = body.obj("doc") ?: return null,
    )

    private fun catalogSource(body: Map<String, Any?>?): CatalogSource? {
        if (body == null) return null
        val config = when (body.string("kind")) {
            "m3u" -> body.obj("m3u")?.string("url")?.let { CatalogSource.Config.M3u(it) }
            "xtream" -> body.obj("xtream")?.let { xtream ->
                val validation = XtreamAccount.validate(
                    xtream.string("server").orEmpty(),
                    xtream.string("username").orEmpty(),
                    xtream.string("password").orEmpty(),
                )
                (validation as? XtreamValidation.Valid)?.account?.let { CatalogSource.Config.Xtream(it) }
            }
            else -> null
        } ?: return null
        return CatalogSource(
            id = body.string("id") ?: return null,
            name = body.string("name") ?: return null,
            position = body.int("position") ?: 0,
            version = body.int("version") ?: 0,
            config = config,
        )
    }

    private fun DeviceInfo.toJson() = mapOf("name" to name.take(MAX_DEVICE_NAME), "platform" to platform.wire, "appVersion" to appVersion)

    private fun decodeBase64(text: String): ByteArray? = try {
        Base64.getDecoder().decode(text)
    } catch (e: IllegalArgumentException) {
        null
    }

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()
        private val UUID = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
        private const val HTTP_NO_CONTENT = 204
        private const val HTTP_NOT_MODIFIED = 304
        private const val MAX_BODY_BYTES = 512L * 1024
        private const val MAX_DOCUMENT_BYTES = 2L * 1024 * 1024
        private const val MAX_JSON_MEMBERS = 200_000
        private const val MAX_JSON_STRING = 4_096
        private const val MAX_NAME_LENGTH = 200
        private const val MAX_DEVICE_NAME = 60
    }
}
