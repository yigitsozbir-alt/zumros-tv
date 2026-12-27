package tv.zumros.app.core.watch

/** The server's side of an account's connection for news, as a test plays it. */
class FakeInboxConnector : InboxConnector {
    private val connector = FakeRoomConnector()
    val lines: List<FakeRoomConnector.Line> get() = connector.lines
    val line: FakeRoomConnector.Line get() = connector.line

    override fun openInbox(listener: RoomConnector.Listener): RoomConnector.Connection = connector.open("inbox", listener)
}

fun FakeRoomConnector.Line.greets() = says(mapOf("type" to "hello"))
fun FakeRoomConnector.Line.hasNews() = says(mapOf("type" to "changed"))
