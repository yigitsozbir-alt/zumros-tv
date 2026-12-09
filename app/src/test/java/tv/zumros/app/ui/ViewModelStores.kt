package tv.zumros.app.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestDispatcher
import okhttp3.OkHttpClient
import tv.zumros.app.core.channels.LineupRepository
import tv.zumros.app.core.channels.LineupStore
import tv.zumros.app.core.playlist.PlaylistRepository
import tv.zumros.app.core.xtream.XtreamAccountStore
import java.io.File
import javax.crypto.KeyGenerator

/** The ViewModel's file-backed stores, in [root], kept across ViewModels to test restarts. */
internal class ViewModelStores(val root: File, dispatcher: TestDispatcher) {
    val scope = CoroutineScope(SupervisorJob() + dispatcher)
    val playlists = PlaylistRepository(OkHttpClient(), File(root, "playlist"), dispatcher)
    val lineups = LineupRepository(LineupStore(File(root, "lineup")), scope, dispatcher)
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    val accountFile = File(root, "account/xtream-account.bin")
    val accounts = XtreamAccountStore(accountFile, { key }, dispatcher)

    /** Every byte the stores wrote, as text, to check that no secret is stored in the clear. */
    fun allFileText(): String = root.walkTopDown().filter { it.isFile && it != accountFile }
        .joinToString("\n") { it.readText(Charsets.ISO_8859_1) }

    fun close() = scope.cancel()
}
