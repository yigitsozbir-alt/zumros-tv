package tv.zumros.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import tv.zumros.app.R
import tv.zumros.app.core.account.SignInError
import tv.zumros.app.core.playback.PlaybackError
import tv.zumros.app.core.playlist.PlaylistError
import tv.zumros.app.core.playlist.PlaylistRepository

private const val BYTES_PER_MB = 1024 * 1024

/** Longer waits read better as "a few minutes" than as a count of seconds. */
private const val MAX_RETRY_SECONDS_SHOWN = 120L

@Composable
fun playbackErrorText(error: PlaybackError): String = stringResource(
    when (error) {
        PlaybackError.NO_CONNECTION -> R.string.playback_error_no_connection
        PlaybackError.CHANNEL_UNAVAILABLE -> R.string.playback_error_channel_unavailable
        PlaybackError.UNSUPPORTED_STREAM -> R.string.playback_error_unsupported_stream
        PlaybackError.PROTECTED_STREAM -> R.string.playback_error_protected_stream
        PlaybackError.STREAM_ENDED -> R.string.playback_error_stream_ended
        PlaybackError.PLAYBACK_FAILED -> R.string.playback_error_failed
        PlaybackError.UNSTABLE_CONNECTION -> R.string.playback_error_unstable_connection
        PlaybackError.VIDEO_FROZEN -> R.string.playback_error_video_frozen
        PlaybackError.ACCESS_DENIED -> R.string.playback_error_access_denied
        PlaybackError.SERVER_BUSY -> R.string.playback_error_server_busy
        PlaybackError.REGION_BLOCKED -> R.string.playback_error_region_blocked
        PlaybackError.NOT_AUTHORIZED -> R.string.playback_error_not_authorized
        PlaybackError.UNEXPECTED_RESPONSE -> R.string.playback_error_unexpected_response
    },
)

@Composable
fun playlistErrorText(error: PlaylistError): String = when (error) {
    PlaylistError.InvalidUrl -> stringResource(R.string.playlist_error_invalid_url)
    PlaylistError.Network -> stringResource(R.string.playlist_error_network)
    is PlaylistError.Http -> stringResource(R.string.playlist_error_http, error.code)
    PlaylistError.TooLarge ->
        stringResource(R.string.playlist_error_too_large, (PlaylistRepository.DEFAULT_MAX_BYTES / BYTES_PER_MB).toInt())
    PlaylistError.NoChannels -> stringResource(R.string.playlist_error_no_channels)
    PlaylistError.Storage -> stringResource(R.string.playlist_error_storage)
    PlaylistError.InvalidServer -> stringResource(R.string.playlist_error_invalid_server)
    PlaylistError.MissingUsername -> stringResource(R.string.playlist_error_missing_username)
    PlaylistError.MissingPassword -> stringResource(R.string.playlist_error_missing_password)
    PlaylistError.InvalidCredentialCharacters -> stringResource(R.string.playlist_error_credential_characters)
    PlaylistError.InvalidCredentials -> stringResource(R.string.playlist_error_invalid_credentials)
    PlaylistError.AccountExpired -> stringResource(R.string.playlist_error_account_expired)
    PlaylistError.AccountDisabled -> stringResource(R.string.playlist_error_account_disabled)
    PlaylistError.NotXtream -> stringResource(R.string.playlist_error_not_xtream)
    PlaylistError.CredentialsUnavailable -> stringResource(R.string.playlist_error_credentials_unavailable)
}

@Composable
fun signInErrorText(error: SignInError, retryAfterSeconds: Long?): String = when (error) {
    SignInError.NO_SERVER -> stringResource(R.string.signin_error_no_server)
    SignInError.INVALID_CREDENTIALS -> stringResource(R.string.signin_error_invalid_credentials)
    SignInError.ACCOUNT_DISABLED -> stringResource(R.string.signin_error_account_disabled)
    SignInError.RATE_LIMITED -> if (retryAfterSeconds != null && retryAfterSeconds in 1..MAX_RETRY_SECONDS_SHOWN) {
        stringResource(R.string.signin_error_rate_limited, retryAfterSeconds.toInt())
    } else {
        stringResource(R.string.signin_error_rate_limited_later)
    }
    SignInError.NETWORK -> stringResource(R.string.signin_error_network)
    SignInError.SERVER -> stringResource(R.string.signin_error_server)
}

@Composable
fun playlistNoticeText(notice: PlaylistNotice, channelCount: Int): String = buildList {
    notice.missingChannel?.let { name ->
        add(
            if (name.isBlank()) {
                stringResource(R.string.playlist_notice_missing_channel_untitled)
            } else {
                stringResource(R.string.playlist_notice_missing_channel, name)
            },
        )
    }
    if (notice.refreshFailed) add(stringResource(R.string.playlist_notice_refresh_failed))
    if (notice.skippedEntries > 0) {
        add(pluralStringResource(R.plurals.playlist_notice_skipped, notice.skippedEntries, notice.skippedEntries))
    }
    if (notice.truncated) add(stringResource(R.string.playlist_notice_truncated, channelCount))
}.joinToString(separator = " ")

@Composable
fun channelDisplayName(name: String, number: Int): String =
    name.ifBlank { stringResource(R.string.channel_untitled, number) }
