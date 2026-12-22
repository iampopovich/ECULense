package io.github.iampopovich.eculense.feature.aisettings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.iampopovich.aikit.core.AiKit
import io.github.iampopovich.aikit.ui.AiSettingsScreen
import io.github.iampopovich.eculense.core.ai.OnDeviceLlm
import io.github.iampopovich.eculense.core.ai.OnDeviceRating
import io.github.iampopovich.eculense.core.ai.OnDeviceSummary
import io.github.iampopovich.eculense.core.navigation.AiArtifactsDestination
import io.github.iampopovich.eculense.core.navigation.AiMemoryDestination
import io.github.iampopovich.eculense.core.navigation.AiSkillsDestination
import io.github.iampopovich.eculense.core.navigation.LocalModelDestination
import io.github.iampopovich.eculense.core.navigation.LocalNavigator
import io.github.iampopovich.eculense.core.ui.aboveKeyboard
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import io.github.iampopovich.aikit.R as AiKitR

@Composable
internal fun AiSettingsRoute(kit: AiKit, onDevice: OnDeviceLlm?, onDeviceRoute: Boolean, onDeviceInOtherBuild: Boolean) {
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val local by (onDevice?.summary ?: flowOf(null)).collectAsStateWithLifecycle(null)
    AiSettingsScreen(
        kit = kit,
        onBack = null,
        modifier = Modifier.aboveKeyboard(),
        // Connecting a provider means the user wants it, not the model on the phone.
        onSaved = { scope.launch { onDevice?.deactivate() } },
        header = {
            when {
                onDeviceRoute -> OnDeviceItems(local, onOpen = { navigator.navigate(LocalModelDestination) }, onStop = { scope.launch { onDevice?.deactivate() } })
                onDeviceInOtherBuild -> ListItem(headlineContent = { Text(stringResource(R.string.aisettings_on_device)) }, supportingContent = { Text(stringResource(R.string.aisettings_on_device_other_build)) })
            }
        },
        footer = {
            HorizontalDivider()
            LinkItem(stringResource(AiKitR.string.aikit_memory_title), stringResource(R.string.aisettings_memory_hint)) { navigator.navigate(AiMemoryDestination) }
            LinkItem(stringResource(AiKitR.string.aikit_skills_title), stringResource(R.string.aisettings_skills_hint)) { navigator.navigate(AiSkillsDestination) }
            LinkItem(stringResource(AiKitR.string.aikit_artifacts_title), stringResource(R.string.aisettings_artifacts_hint)) { navigator.navigate(AiArtifactsDestination) }
        },
    )
}

/** Not a cloud provider: its own screen (phone check → download → test); no key or URL needed. */
@Composable
internal fun OnDeviceItems(local: OnDeviceSummary?, onOpen: () -> Unit, onStop: () -> Unit) {
    Column {
        if (local == null) {
            LinkItem(stringResource(R.string.aisettings_on_device), stringResource(R.string.aisettings_on_device_desc), onOpen)
        } else {
            LinkItem(
                stringResource(R.string.aisettings_current_on_device, local.model),
                listOf(onDeviceDetail(local), stringResource(R.string.aisettings_on_device_note)).joinToString("\n"),
                onOpen,
            )
            LinkItem(stringResource(R.string.aisettings_dont_use), stringResource(R.string.aisettings_dont_use_hint), onStop)
        }
        HorizontalDivider()
    }
}

@Composable
private fun LinkItem(title: String, hint: String, onClick: () -> Unit) {
    ListItem(headlineContent = { Text(title) }, supportingContent = { Text(hint) }, modifier = Modifier.clickable(onClick = onClick))
}

/** «GPU · 13.2 tok/s · Comfortable». */
@Composable
private fun onDeviceDetail(local: OnDeviceSummary): String = listOfNotNull(
    local.backend,
    local.decodeTokensPerSecond?.let { stringResource(R.string.aisettings_tokens_per_second, String.format(LocalConfiguration.current.locales[0], "%.1f", it)) },
    local.rating?.let {
        stringResource(
            when (it) {
                OnDeviceRating.COMFORT -> R.string.aisettings_rating_comfort
                OnDeviceRating.SLOW -> R.string.aisettings_rating_slow
                OnDeviceRating.UNSUITABLE -> R.string.aisettings_rating_unsuitable
            },
        )
    },
).joinToString(" · ")
