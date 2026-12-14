package io.github.iampopovich.eculense.feature.crashlog

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** «Crash log» screen: saved reports newest first (null while reading), full text on demand, clear all. */
internal class CrashLogViewModel(
    private val store: CrashLogStore,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private val _reports = MutableStateFlow<List<CrashReport>?>(null)
    val reports: StateFlow<List<CrashReport>?> = _reports.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch { _reports.value = withContext(io) { store.reports() } }
    }

    suspend fun text(report: CrashReport): String = withContext(io) { runCatching { report.file.readText() }.getOrDefault("") }

    fun clear() {
        viewModelScope.launch {
            withContext(io) { store.clear() }
            refresh()
        }
    }
}
