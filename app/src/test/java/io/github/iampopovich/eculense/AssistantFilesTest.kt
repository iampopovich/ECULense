package io.github.iampopovich.eculense

import io.github.iampopovich.aikit.core.AiStorage
import io.github.iampopovich.eculense.core.backup.EcuBackup
import org.junit.Assert.assertEquals
import org.junit.Test

/** The backup module does not depend on the AI modules, so it repeats the paths of the assistant's files. */
class AssistantFilesTest {
    @Test
    fun `the backup knows where the assistant keeps what it learned`() {
        val s = AiStorage()
        assertEquals(
            setOf("${s.memoryDirectory}/memory.json", "${s.agentDirectory}/skills.json", "${s.agentDirectory}/artifacts.json"),
            EcuBackup.ASSISTANT_FILES.values.toSet(),
        )
    }
}
