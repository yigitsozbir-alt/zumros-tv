package tv.zumros.app.core.watch

import okhttp3.OkHttpClient
import tv.zumros.app.core.account.AccountRepository
import tv.zumros.app.core.remote.ApiClient
import tv.zumros.app.core.remote.ApiResult

/** Friends and rooms as the app's screens use them; [WatchRepository] in the app, a fake in tests. */
interface WatchService : RoomConnector, InboxConnector {
    suspend fun rooms(): ApiResult<MyRooms>
    suspend fun friends(): ApiResult<MyFriends>
    suspend fun createRoom(name: String, everyoneChooses: Boolean): ApiResult<Room>
    suspend fun join(roomId: String): ApiResult<Room>
    suspend fun leave(roomId: String): ApiResult<Unit>
    suspend fun close(roomId: String): ApiResult<Unit>
    suspend fun invite(roomId: String, userId: String): ApiResult<Room>
    suspend fun declineInvite(roomId: String): ApiResult<Unit>

    /** Makes a new code to give a friend; the one before it stops working. */
    suspend fun createFriendCode(): ApiResult<FriendCode>
    suspend fun answerFriend(userId: String, accept: Boolean): ApiResult<Unit>
}

/** Nothing of a room is stored on the device: what the server says now is all there is. */
class WatchRepository(private val api: ApiClient, private val accounts: AccountRepository, private val client: OkHttpClient) :
    WatchService,
    RoomConnector by RoomSocket(client, { roomId -> accounts.currentRoot()?.let { api.liveRoom(it, roomId) } }) {

    override fun openInbox(listener: RoomConnector.Listener) = client.openLive(accounts.currentRoot()?.let(api::liveInbox), listener)

    override suspend fun rooms() = accounts.asAccount { root, _ -> api.rooms(root) }

    override suspend fun friends() = accounts.asAccount { root, _ -> api.friends(root) }

    override suspend fun createRoom(name: String, everyoneChooses: Boolean) =
        accounts.asAccount { root, _ -> api.createRoom(root, name, everyoneChooses) }

    override suspend fun join(roomId: String) = accounts.asAccount { root, _ -> api.joinRoom(root, roomId) }

    override suspend fun leave(roomId: String) = accounts.asAccount { root, _ -> api.leaveRoom(root, roomId) }

    override suspend fun close(roomId: String) = accounts.asAccount { root, _ -> api.closeRoom(root, roomId) }

    override suspend fun invite(roomId: String, userId: String) = accounts.asAccount { root, _ -> api.inviteToRoom(root, roomId, userId) }

    override suspend fun declineInvite(roomId: String) = accounts.asAccount { root, me -> api.removeInvite(root, roomId, me) }

    override suspend fun createFriendCode() = accounts.asAccount { root, _ -> api.createFriendCode(root) }

    override suspend fun answerFriend(userId: String, accept: Boolean) =
        accounts.asAccount { root, _ -> api.answerFriend(root, userId, accept) }
}
