package io.github.iampopovich.eculense.feature.settings

import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.core.os.LocaleListCompat
import io.github.iampopovich.eculense.core.ui.HubCard

/** App language options; [tag] = null follows the system language. */
internal enum class AppLanguage(val tag: String?) {
    SYSTEM(null),
    ENGLISH("en"),
    RUSSIAN("ru"),
    ;

    companion object {
        /** Language of the first app locale ("ru-RU" → RUSSIAN); unknown or empty → SYSTEM. */
        fun fromTag(tag: String?): AppLanguage {
            val language = tag?.substringBefore('-')?.substringBefore('_')?.lowercase()
            if (language.isNullOrEmpty()) return SYSTEM
            return entries.firstOrNull { it.tag == language } ?: SYSTEM
        }
    }
}

/** On API 33+ the system stores the choice; below that AppCompat does it (autoStoreLocales in the app manifest). */
internal fun currentAppLanguage(): AppLanguage {
    val locales = AppCompatDelegate.getApplicationLocales()
    return if (locales.isEmpty) AppLanguage.SYSTEM else AppLanguage.fromTag(locales[0]?.toLanguageTag())
}

/** Recreates the activity; the navigation back stack is saveable, so the user stays in the settings. */
internal fun applyAppLanguage(language: AppLanguage) {
    val locales = language.tag?.let { LocaleListCompat.forLanguageTags(it) } ?: LocaleListCompat.getEmptyLocaleList()
    AppCompatDelegate.setApplicationLocales(locales)
}

/** Settings item: shows the current language, a tap opens [LanguageDialog] over the settings. */
@Composable
internal fun LanguageItem() {
    var selected by remember { mutableStateOf(currentAppLanguage()) }
    var open by rememberSaveable { mutableStateOf(false) }
    HubCard(
        stringResource(R.string.settings_language_title),
        languageLabel(selected),
        painterResource(R.drawable.ic_language),
        onClick = { open = true },
    )
    if (open) {
        LanguageDialog(
            selected,
            onSelect = { language ->
                open = false
                if (language != selected) {
                    selected = language
                    applyAppLanguage(language)
                }
            },
            onDismiss = { open = false },
        )
    }
}

/** M3 basic dialog for a quick selection: a tap applies the language and closes it; the list scrolls, the title does not. */
@Composable
internal fun LanguageDialog(selected: AppLanguage, onSelect: (AppLanguage) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_language_title)) },
        text = {
            Column(Modifier.selectableGroup().verticalScroll(rememberScrollState())) {
                AppLanguage.entries.forEach { language ->
                    val current = language == selected
                    ListItem(
                        headlineContent = { Text(languageLabel(language)) },
                        trailingContent = if (current) {
                            { Icon(painterResource(R.drawable.ic_check), contentDescription = null, tint = MaterialTheme.colorScheme.primary) }
                        } else {
                            null
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        // The role is for TalkBack only: «selected, one of three».
                        modifier = Modifier
                            .selectable(selected = current, onClick = { onSelect(language) }, role = Role.RadioButton)
                            .testTag("language-${language.name.lowercase()}"),
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

/** Language names are written in the language itself; only «System default» is translated. */
@Composable
private fun languageLabel(language: AppLanguage): String = stringResource(
    when (language) {
        AppLanguage.SYSTEM -> R.string.settings_language_system
        AppLanguage.ENGLISH -> R.string.settings_language_english
        AppLanguage.RUSSIAN -> R.string.settings_language_russian
    },
)
