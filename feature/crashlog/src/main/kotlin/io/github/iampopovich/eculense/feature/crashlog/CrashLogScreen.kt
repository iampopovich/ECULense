package io.github.iampopovich.eculense.feature.crashlog

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.iampopovich.eculense.core.ui.EcuDates
import io.github.iampopovich.eculense.core.ui.isLoadedAndEmpty
import org.koin.compose.viewmodel.koinViewModel
import io.github.iampopovich.eculense.core.ui.R as CoreUiR

@Composable
internal fun CrashLogRoute(viewModel: CrashLogViewModel = koinViewModel()) {
    val reports by viewModel.reports.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val chooserTitle = stringResource(R.string.crashlog_chooser)
    CrashLogScreen(
        reports = reports,
        loadText = viewModel::text,
        onShare = { report ->
            runCatching {
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.crashlog.files", report.file)
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                context.startActivity(Intent.createChooser(send, chooserTitle))
            }
        },
        onClear = viewModel::clear,
    )
}

@Composable
internal fun CrashLogScreen(
    reports: List<CrashReport>?,
    loadText: suspend (CrashReport) -> String,
    onShare: (CrashReport) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf<CrashReport?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    LazyColumn(modifier.fillMaxSize()) {
        item {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.crashlog_title), style = MaterialTheme.typography.headlineSmall)
                Text(stringResource(R.string.crashlog_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (!reports.isNullOrEmpty()) {
                    OutlinedButton(onClick = { confirmClear = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.crashlog_clear))
                    }
                }
            }
        }
        // null = still reading the folder: no empty-state text yet
        if (reports.isLoadedAndEmpty()) {
            item { Text(stringResource(R.string.crashlog_empty), Modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge) }
        }
        items(reports.orEmpty(), key = { it.file.name }) { r ->
            ListItem(
                headlineContent = { Text(r.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                supportingContent = { Text(EcuDates.dateTime(r.atMs)) },
                modifier = Modifier.clickable { open = r },
            )
            HorizontalDivider()
        }
    }
    open?.let { r -> ReportDialog(r, loadText, onShare = { onShare(r) }, onDismiss = { open = null }) }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.crashlog_clear_title)) },
            text = { Text(stringResource(R.string.crashlog_clear_text)) },
            confirmButton = { TextButton(onClick = { confirmClear = false; onClear() }) { Text(stringResource(R.string.crashlog_clear)) } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(CoreUiR.string.common_cancel)) } },
        )
    }
}

@Composable
private fun ReportDialog(report: CrashReport, loadText: suspend (CrashReport) -> String, onShare: () -> Unit, onDismiss: () -> Unit) {
    var text by remember(report) { mutableStateOf<String?>(null) }
    LaunchedEffect(report) { text = loadText(report) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(EcuDates.dateTime(report.atMs)) },
        text = {
            SelectionContainer {
                Text(
                    text.orEmpty(),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()),
                )
            }
        },
        confirmButton = { TextButton(onClick = onShare) { Text(stringResource(R.string.crashlog_share)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(CoreUiR.string.common_ok)) } },
    )
}
