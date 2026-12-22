package io.github.iampopovich.eculense.feature.aisettings

import androidx.compose.foundation.clickable
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.iampopovich.aikit.core.AiKit
import io.github.iampopovich.aikit.ui.AiSettingsScreen
import io.github.iampopovich.eculense.core.navigation.AiArtifactsDestination
import io.github.iampopovich.eculense.core.navigation.AiMemoryDestination
import io.github.iampopovich.eculense.core.navigation.AiSkillsDestination
import io.github.iampopovich.eculense.core.navigation.LocalNavigator
import io.github.iampopovich.eculense.core.ui.aboveKeyboard
import io.github.iampopovich.aikit.R as AiKitR

@Composable
internal fun AiSettingsRoute(kit: AiKit) {
    val navigator = LocalNavigator.current
    AiSettingsScreen(
        kit = kit,
        onBack = null,
        modifier = Modifier.aboveKeyboard(),
        footer = {
            HorizontalDivider()
            LinkItem(stringResource(AiKitR.string.aikit_memory_title), stringResource(R.string.aisettings_memory_hint)) { navigator.navigate(AiMemoryDestination) }
            LinkItem(stringResource(AiKitR.string.aikit_skills_title), stringResource(R.string.aisettings_skills_hint)) { navigator.navigate(AiSkillsDestination) }
            LinkItem(stringResource(AiKitR.string.aikit_artifacts_title), stringResource(R.string.aisettings_artifacts_hint)) { navigator.navigate(AiArtifactsDestination) }
        },
    )
}

@Composable
private fun LinkItem(title: String, hint: String, onClick: () -> Unit) {
    ListItem(headlineContent = { Text(title) }, supportingContent = { Text(hint) }, modifier = Modifier.clickable(onClick = onClick))
}
