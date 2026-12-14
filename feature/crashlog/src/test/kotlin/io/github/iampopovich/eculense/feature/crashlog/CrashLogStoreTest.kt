package io.github.iampopovich.eculense.feature.crashlog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CrashLogStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private val header = CrashHeader(appVersion = "0.1.0-debug", flavor = "local", androidRelease = "16", sdkInt = 36, device = "Test Phone")
    private var now = 1_800_000_000_000L

    private fun store(keep: Int = CrashLogStore.KEEP) = CrashLogStore(tmp.root.resolve("crashes"), { header }, { now }, keep)

    @Test
    fun `a report holds the version, flavor, OS, device, thread and the stack trace`() {
        val file = store().write(Thread("obd-poller"), IllegalStateException("adapter went away"))
        val text = file.readText()
        assertTrue(text, text.startsWith("ECULense 0.1.0-debug (local)\n"))
        assertTrue(text, "Android 16 (API 36)" in text)
        assertTrue(text, "Device: Test Phone" in text)
        assertTrue(text, "Thread: obd-poller" in text)
        assertTrue(text, "java.lang.IllegalStateException: adapter went away" in text)
        assertTrue(text, "\tat io.github.iampopovich.eculense.feature.crashlog.CrashLogStoreTest" in text)
        assertEquals("java.lang.IllegalStateException: adapter went away", CrashLogStore.title(text))
    }

    @Test
    fun `only the newest 20 reports are kept, listed newest first`() {
        val s = store()
        repeat(25) { i ->
            now = 1_800_000_000_000L + i * 1_000L
            s.write(Thread("main"), RuntimeException("crash $i"))
        }
        val reports = s.reports()
        assertEquals(20, reports.size)
        assertEquals("java.lang.RuntimeException: crash 24", reports.first().title)
        assertEquals("java.lang.RuntimeException: crash 5", reports.last().title)
        assertEquals(1_800_000_000_000L + 24_000L, reports.first().atMs)
    }

    @Test
    fun `two crashes in the same millisecond keep both files`() {
        val s = store()
        s.write(Thread("main"), RuntimeException("a"))
        s.write(Thread("main"), RuntimeException("b"))
        assertEquals(2, s.files().size)
    }

    @Test
    fun `clear deletes every report`() {
        val s = store()
        s.write(Thread("main"), RuntimeException("x"))
        s.clear()
        assertTrue(s.reports().isEmpty())
    }

    @Test
    fun `VIN-like and key-like tokens in exception messages are masked`() {
        val text = store().write(Thread("main"), IllegalArgumentException("bad VIN WDBTEST1234567890 with key sk-or-v1-abcdef123456")).readText()
        assertFalse(text, "WDBTEST1234567890" in text)
        assertFalse(text, "sk-or-v1-abcdef123456" in text)
        assertTrue(text, "bad VIN <vin> with key <key>" in text)
    }
}
