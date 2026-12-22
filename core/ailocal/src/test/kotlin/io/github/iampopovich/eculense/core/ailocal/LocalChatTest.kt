package io.github.iampopovich.eculense.core.ailocal

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LocalChatTest {
    private class FakeChat(private val failAtStart: Boolean = false) : LocalChat {
        val calls = mutableListOf<String>()
        lateinit var text: (String) -> Unit
        lateinit var end: (Throwable?) -> Unit

        override fun send(onText: (String) -> Unit, onEnd: (Throwable?) -> Unit) {
            if (failAtStart) error("no memory")
            text = onText
            end = onEnd
        }

        override fun cancel() { calls += "cancel" }
        override fun close() { calls += "close" }
    }

    @Test
    fun `the answer comes in pieces and nothing is cancelled after it`() = runTest {
        val chat = FakeChat()
        val got = mutableListOf<String>()
        val job = launch { chat.answer().collect { got += it } }
        runCurrent()
        chat.text("The oil ")
        runCurrent()
        assertEquals(listOf("The oil "), got)
        chat.text("is fine")
        chat.end(null)
        job.join()
        assertEquals(listOf("The oil ", "is fine"), got)
        assertEquals(listOf("close"), chat.calls)
    }

    @Test
    fun `Stop stops the model and the conversation is closed only after it did`() = runTest {
        val chat = FakeChat()
        val job = launch { chat.answer().collect {} }
        runCurrent()
        job.cancel()
        runCurrent()
        assertEquals(listOf("cancel"), chat.calls)
        assertFalse(job.isCompleted)
        chat.end(CancellationException("cancelled"))
        job.join()
        assertEquals(listOf("cancel", "close"), chat.calls)
    }

    @Test
    fun `an interruption from outside is an error for the user, not a silent end`() = runTest {
        val chat = FakeChat()
        val result = mutableListOf<Throwable?>()
        val job = launch { result += runCatching { chat.answer().toList() }.exceptionOrNull() }
        runCurrent()
        chat.end(CancellationException("cancelled"))
        job.join()
        assertTrue(result.single() is IllegalStateException && result.single() !is CancellationException)
    }

    @Test
    fun `a failure to start closes the conversation and does not wait for an end`() = runTest {
        val chat = FakeChat(failAtStart = true)
        assertEquals("no memory", runCatching { chat.answer().toList() }.exceptionOrNull()?.message)
        assertEquals(listOf("close"), chat.calls)
    }
}
