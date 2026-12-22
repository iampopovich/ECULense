package io.github.iampopovich.eculense.core.ailocal

import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.MessageCallback
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext

/** One question to the model on the phone. The callbacks come from a native thread. */
internal interface LocalChat : AutoCloseable {
    /** [onEnd] is called exactly once: null = the answer is complete, otherwise the failure (also after [cancel]). */
    fun send(onText: (String) -> Unit, onEnd: (Throwable?) -> Unit)

    /** Asks the model to stop; [send] still reports the end. */
    fun cancel()
}

/**
 * The answer piece by piece. When the collector goes away (Stop in the chat), the model is told to stop, and the
 * conversation is closed only after it did: closing it under a running generation would free memory still in use.
 */
internal fun LocalChat.answer(): Flow<String> = flow {
    val pieces = Channel<String>(Channel.UNLIMITED)
    val ended = CompletableDeferred<Unit>()
    try {
        try {
            send(
                onText = { pieces.trySend(it) },
                onEnd = { failure ->
                    ended.complete(Unit)
                    // A cancellation that this collector did not ask for must reach the user, not pass silently.
                    pieces.close(if (failure is CancellationException) IllegalStateException("the answer was interrupted", failure) else failure)
                },
            )
        } catch (e: Throwable) {
            ended.complete(Unit) // never started, there is no end to wait for
            throw e
        }
        for (piece in pieces) emit(piece)
    } finally {
        withContext(NonCancellable) {
            if (!ended.isCompleted) {
                runCatching { cancel() }
                ended.await()
            }
            runCatching { close() }
        }
    }
}

internal class LiteRtChat(private val conversation: Conversation, private val question: String) : LocalChat {
    override fun send(onText: (String) -> Unit, onEnd: (Throwable?) -> Unit) = conversation.sendMessageAsync(
        question,
        object : MessageCallback {
            override fun onMessage(message: Message) {
                val text = message.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }
                if (text.isNotEmpty()) onText(text)
            }

            override fun onDone() = onEnd(null)

            override fun onError(throwable: Throwable) = onEnd(throwable)
        },
    )

    override fun cancel() = conversation.cancelProcess()

    override fun close() = conversation.close()
}
