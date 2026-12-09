package tv.zumros.app.core.account

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import tv.zumros.app.core.json.Json
import tv.zumros.app.core.json.JsonFormatException
import tv.zumros.app.core.json.asObject
import tv.zumros.app.core.json.int
import tv.zumros.app.core.json.list
import tv.zumros.app.core.json.long
import tv.zumros.app.core.json.obj
import tv.zumros.app.core.json.string
import tv.zumros.app.core.remote.Catalog
import tv.zumros.app.core.remote.CatalogSource
import tv.zumros.app.core.remote.RemoteUser
import tv.zumros.app.core.remote.Role
import tv.zumros.app.core.storage.SealedFile
import tv.zumros.app.core.xtream.XtreamAccount
import tv.zumros.app.core.xtream.XtreamOutput
import tv.zumros.app.core.xtream.XtreamValidation

/** What this device keeps about one catalog source, besides what the server says. */
data class SourceLocal(
    /** The source `version` its cached playlist was downloaded at. */
    val cachedVersion: Int? = null,
    /** The Xtream stream formats the provider declared at the last download. */
    val xtreamOutput: XtreamOutput? = null,
    val xtreamAlternate: XtreamOutput? = null,
)

/**
 * A signed-in device: its server, bearer token, user, the catalog it last received and its
 * local notes per source. Everything here is kept only in the encrypted [AccountStore].
 */
data class Account(
    val server: String,
    val token: String,
    val user: RemoteUser,
    val deviceId: String,
    val catalog: Catalog? = null,
    val local: Map<String, SourceLocal> = emptyMap(),
    /** Server time minus device time at the last answer, to stamp synced edits on one clock. */
    val clockOffsetMs: Long = 0,
) {
    override fun toString(): String = "Account(user=${user.username}, device=$deviceId, sources=${catalog?.sources?.size})"
}

sealed interface StoredAccountState {
    data object None : StoredAccountState

    /** There was an account, but it can't be read: the user signs in again. */
    data object Unreadable : StoredAccountState

    data class Available(val account: Account) : StoredAccountState
}

/** The [Account] as JSON in one [SealedFile]. Deleting it signs the device out. */
class AccountStore(private val file: SealedFile, private val io: CoroutineDispatcher) {

    suspend fun load(): StoredAccountState = withContext(io) {
        when (val content = file.read()) {
            SealedFile.Content.None -> StoredAccountState.None
            SealedFile.Content.Unreadable -> StoredAccountState.Unreadable
            is SealedFile.Content.Data -> try {
                decode(String(content.bytes, Charsets.UTF_8))?.let { StoredAccountState.Available(it) }
                    ?: StoredAccountState.Unreadable
            } catch (e: JsonFormatException) {
                StoredAccountState.Unreadable
            } finally {
                content.bytes.fill(0)
            }
        }
    }

    suspend fun save(account: Account): Boolean = withContext(io) { file.write(encode(account).toByteArray(Charsets.UTF_8)) }

    suspend fun clear() = withContext(io) { file.delete() }

    internal companion object {
        private const val FORMAT = 1

        fun encode(account: Account): String = Json.write(
            mapOf(
                "format" to FORMAT,
                "server" to account.server,
                "token" to account.token,
                "user" to mapOf(
                    "id" to account.user.id,
                    "username" to account.user.username,
                    "displayName" to account.user.displayName,
                    "role" to account.user.role.name,
                ),
                "deviceId" to account.deviceId,
                "clockOffsetMs" to account.clockOffsetMs,
                "catalog" to account.catalog?.let { catalog ->
                    mapOf(
                        "revision" to catalog.revision,
                        "etag" to catalog.etag,
                        "sources" to catalog.sources.map(::sourceJson),
                    )
                },
                "local" to account.local.mapValues { (_, local) ->
                    mapOf(
                        "cachedVersion" to local.cachedVersion,
                        "xtreamOutput" to local.xtreamOutput?.name,
                        "xtreamAlternate" to local.xtreamAlternate?.name,
                    )
                },
            ),
        )

        private fun sourceJson(source: CatalogSource): Map<String, Any?> = buildMap {
            put("id", source.id)
            put("name", source.name)
            put("position", source.position)
            put("version", source.version)
            when (val config = source.config) {
                is CatalogSource.Config.M3u -> put("m3u", config.url)
                is CatalogSource.Config.Xtream -> put(
                    "xtream",
                    mapOf("server" to config.account.server, "username" to config.account.username, "password" to config.account.password),
                )
            }
        }

        fun decode(text: String): Account? {
            val json = Json.parse(text, maxMembers = 10_000).asObject() ?: return null
            if (json.int("format") != FORMAT) return null
            val user = json.obj("user") ?: return null
            val catalog = json.obj("catalog")?.let { catalog ->
                Catalog(
                    revision = catalog.string("revision") ?: return null,
                    etag = catalog.string("etag"),
                    sources = catalog.list("sources")?.mapNotNull { decodeSource(it.asObject()) } ?: return null,
                )
            }
            val local = json.obj("local")?.entries?.mapNotNull { (id, value) ->
                val entry = value.asObject() ?: return@mapNotNull null
                id to SourceLocal(
                    cachedVersion = entry.int("cachedVersion"),
                    xtreamOutput = entry.string("xtreamOutput")?.let(::output),
                    xtreamAlternate = entry.string("xtreamAlternate")?.let(::output),
                )
            }?.toMap().orEmpty()
            return Account(
                server = json.string("server") ?: return null,
                token = json.string("token") ?: return null,
                user = RemoteUser(
                    id = user.string("id") ?: return null,
                    username = user.string("username") ?: return null,
                    displayName = user.string("displayName") ?: return null,
                    role = Role.entries.firstOrNull { it.name == user.string("role") } ?: return null,
                ),
                deviceId = json.string("deviceId") ?: return null,
                catalog = catalog,
                local = local,
                clockOffsetMs = json.long("clockOffsetMs") ?: 0,
            )
        }

        private fun decodeSource(json: Map<String, Any?>?): CatalogSource? {
            if (json == null) return null
            val config = json.string("m3u")?.let { CatalogSource.Config.M3u(it) }
                ?: json.obj("xtream")?.let { xtream ->
                    val valid = XtreamAccount.validate(
                        xtream.string("server").orEmpty(),
                        xtream.string("username").orEmpty(),
                        xtream.string("password").orEmpty(),
                    ) as? XtreamValidation.Valid
                    valid?.let { CatalogSource.Config.Xtream(it.account) }
                }
                ?: return null
            return CatalogSource(
                id = json.string("id") ?: return null,
                name = json.string("name") ?: return null,
                position = json.int("position") ?: 0,
                version = json.int("version") ?: 0,
                config = config,
            )
        }

        private fun output(name: String) = XtreamOutput.entries.firstOrNull { it.name == name }
    }
}
