package tv.zumros.app.core.playback

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException

/**
 * Answers each signing only when the test says so, and records what it was asked. It can also
 * misbehave: finish its work although cancelled, or even answer when cancelled.
 */
class FakeStreamSigner(
    private val ignoresCancellation: Boolean = false,
    private val answersWhenCancelled: SignResult? = null,
) : StreamSigner {
    val asked = mutableListOf<StreamAlternative>()
    val forgotten = mutableListOf<StreamAlternative>()
    var cancelled = 0
        private set
    private val pending = ArrayDeque<CompletableDeferred<SignResult>>()

    val waiting: Int get() = pending.size

    /** Answers the oldest signing still waiting. */
    fun answer(result: SignResult) {
        pending.removeFirst().complete(result)
    }

    override suspend fun sign(address: StreamAlternative): SignResult {
        asked += address
        val answer = CompletableDeferred<SignResult>()
        pending.addLast(answer)
        return try {
            if (ignoresCancellation) withContext(NonCancellable) { answer.await() } else answer.await()
        } catch (e: CancellationException) {
            cancelled++
            pending.remove(answer)
            answersWhenCancelled ?: throw e
        }
    }

    override fun forget(address: StreamAlternative) {
        forgotten += address
    }
}
