package io.github.iampopovich.eculense.feature.sessions

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.iampopovich.eculense.core.model.Session
import io.github.iampopovich.eculense.core.model.SessionSource
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import io.github.iampopovich.eculense.core.ui.R as CoreUiR

/** Texts come from resources, so the test passes in any device language. */
@RunWith(AndroidJUnit4::class)
class SessionsScreenTest {
    @get:Rule
    val rule = createComposeRule()

    private fun string(id: Int) = InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    private val trip = Session(7, "Test trip", 1_700_000_000_000, 1_700_000_060_000, SessionSource.LIVE)

    @Test
    fun emptyListExplainsHowToRecord() {
        rule.setContent { SessionsScreen(emptyList(), onOpen = {}, onDelete = {}) }
        rule.onNodeWithText(string(R.string.sessions_empty)).assertExists()
    }

    @Test
    fun sourceIsShownAsText() {
        rule.setContent { SessionsScreen(listOf(trip), onOpen = {}, onDelete = {}) }
        rule.onNodeWithText(string(R.string.sessions_source_live), substring = true).assertExists()
        rule.onNodeWithText("LIVE", substring = true).assertDoesNotExist()
    }

    @Test
    fun rowOpensAndDeleteAsksFirst() {
        val opened = mutableListOf<Long>()
        val requested = mutableListOf<Long>()
        rule.setContent { SessionsScreen(listOf(trip), onOpen = { opened += it.id }, onDelete = { requested += it.id }) }
        rule.onNodeWithText("Test trip").performClick()
        rule.onNodeWithText(string(CoreUiR.string.common_delete)).performClick()
        assertEquals(listOf(7L), opened)
        // the row button only requests the dialog; deletion itself happens on its confirm button
        assertEquals(listOf(7L), requested)
    }

    @Test
    fun deleteDialogNamesTheRecordingAndConfirmsOrCancels() {
        var confirmed = 0
        var dismissed = 0
        rule.setContent { DeleteRecordingDialog(trip, onConfirm = { confirmed++ }, onDismiss = { dismissed++ }) }
        rule.onNodeWithText(string(R.string.sessions_delete_title)).assertExists()
        rule.onNodeWithText("Test trip", substring = true).assertExists()
        rule.onNodeWithText(string(CoreUiR.string.common_cancel)).performClick()
        rule.onNodeWithText(string(CoreUiR.string.common_delete)).performClick()
        assertEquals(1, dismissed)
        assertEquals(1, confirmed)
    }

    @Test
    fun importLinkIsAvailableEvenWithoutRecordings() {
        var clicks = 0
        rule.setContent { SessionsScreen(emptyList(), onOpen = {}, onDelete = {}, onImport = { clicks++ }) }
        rule.onNodeWithText(string(R.string.sessions_import)).performClick()
        assertEquals(1, clicks)
    }

    @Test
    fun noImportLinkWithoutTheBackupFeature() {
        rule.setContent { SessionsScreen(listOf(imported), onOpen = {}, onDelete = {}, onImport = null) }
        rule.onNodeWithText(string(R.string.sessions_import)).assertDoesNotExist()
        rule.onNodeWithText(string(R.string.sessions_source_carscanner), substring = true).assertExists()
    }

    private val imported = Session(8, "Car Scanner · 2026-01-02 12-00-00", 1_700_000_000_000, 1_700_000_060_000, SessionSource.IMPORT_CARSCANNER)
}
