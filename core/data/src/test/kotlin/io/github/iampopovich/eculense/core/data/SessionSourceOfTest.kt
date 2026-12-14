package io.github.iampopovich.eculense.core.data

import io.github.iampopovich.eculense.core.model.SessionSource
import org.junit.Assert.assertEquals
import org.junit.Test

class SessionSourceOfTest {
    @Test
    fun knownSourcesMapToTheirEnum() {
        assertEquals(SessionSource.LIVE, sessionSourceOf("LIVE"))
        assertEquals(SessionSource.IMPORT_CARSCANNER, sessionSourceOf("IMPORT_CARSCANNER"))
    }

    @Test
    fun unknownOrEmptySourceReadsAsLiveInsteadOfThrowing() {
        assertEquals(SessionSource.LIVE, sessionSourceOf("LEGACY_APP"))
        assertEquals(SessionSource.LIVE, sessionSourceOf(""))
        assertEquals(SessionSource.LIVE, sessionSourceOf("live"))
    }
}
