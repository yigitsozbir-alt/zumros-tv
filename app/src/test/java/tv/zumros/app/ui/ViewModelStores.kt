package tv.zumros.app.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestDispatcher
import okhttp3.OkHttpClient
import tv.zumros.app.core.channels.LineupRepository
import tv.zumros.app.core.channels.LineupStore
import tv.zumros.app.core.playlist.PlaylistRepository
import java.io.File

/** The ViewModel's file-backed stores, in [root], and the account, kept across ViewModels to test restarts. */
internal class ViewModelStores(val root: File, dispatcher: TestDispatcher) {
    val scope = CoroutineScope(SupervisorJob() + dispatcher)
    val playlists = PlaylistRepository(OkHttpClient(), File(root, "playlist"), dispatcher)

    /** Lineups kept before sources came from the account, as AppContainer lays them out. */
    val legacyLineups = LineupStore(File(root, "lineup"))
    val lineups = LineupRepository(LineupStore(File(root, "lineup/account")), scope, dispatcher, legacy = legacyLineups)
    val accounts = FakeAccountService()

    /** Every byte the stores wrote, as text, to check that no secret is stored in the clear. */
    fun allFileText(): String = root.walkTopDown().filter { it.isFile }
        .joinToString("\n") { it.readText(Charsets.ISO_8859_1) }

    fun close() = scope.cancel()
}
