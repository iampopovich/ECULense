package io.github.iampopovich.eculense.core.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ListLoadingTest {
    @Test
    fun `no empty state while the list is still loading`() {
        val loading: List<String>? = null
        assertFalse(loading.isLoadedAndEmpty())
    }

    @Test
    fun `empty state only for a loaded empty list`() {
        assertTrue(emptyList<String>().isLoadedAndEmpty())
        assertFalse(listOf("Test car").isLoadedAndEmpty())
    }
}
