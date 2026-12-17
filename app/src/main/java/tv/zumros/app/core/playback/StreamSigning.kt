package tv.zumros.app.core.playback

/**
 * Gets the address to play for a channel address that a broadcaster's own services must sign
 * first ([StreamAlternative.tokenUrl]). A signed address is valid for a limited time; it is
 * kept in memory only, never stored, synced or logged.
 */
interface StreamSigner {
    /** Never throws but for cancellation: every failure comes back as [SignResult.Failed]. */
    suspend fun sign(address: StreamAlternative): SignResult

    /** Drops the signed address remembered for [address], once a stream refused it. */
    fun forget(address: StreamAlternative)
}

sealed interface SignResult {
    /** [fresh]: signed for this call, not remembered from an earlier one. */
    class Signed(val url: String, val fresh: Boolean) : SignResult {
        override fun toString(): String = "Signed(url=<redacted>, fresh=$fresh)"
    }

    data class Failed(val failure: SigningFailure) : SignResult
}

/**
 * Why a signed address could not be obtained: which service failed, how, and its HTTP status
 * for [Kind.HTTP]. No address or answer is kept.
 */
data class SigningFailure(val stage: Stage, val kind: Kind, val httpStatus: Int? = null) {

    enum class Stage {
        /** The player's metadata service, which names the unsigned stream address. */
        METADATA,

        /** The token service, which signs that address. */
        TOKEN,
    }

    enum class Kind {
        /** No answer: no connection, or the connection was refused or dropped. */
        NETWORK,
        TIMEOUT,
        HTTP,

        /** Not JSON, or not a JSON object. */
        INVALID_JSON,
        TOO_LARGE,

        /** The service answered that it failed (`success` or `Success` false). */
        NOT_SUCCESSFUL,
        REGION_BLOCKED,

        /** Neither `VideoUrl` nor `VideoMobileUrl` holds an https HLS address. */
        NO_STREAM_ADDRESS,

        /** The token service's `Url` is missing, or not an https HLS address. */
        INVALID_SIGNED_ADDRESS,

        /** A service's address, or a redirect it sent, is not https. */
        INSECURE,
    }

    /** For the device's diagnostics, such as `sign.metadata.http.404`. */
    val code: String
        get() = buildString {
            append("sign.").append(stage.name.lowercase()).append('.').append(kind.name.lowercase())
            if (kind == Kind.HTTP && httpStatus != null) append('.').append(httpStatus)
        }
}
