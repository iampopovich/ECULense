package io.github.iampopovich.eculense.core.ui

/**
 * List StateFlows of screens with an empty-state text start as `null` (= not read yet) instead of `emptyList()`, so a
 * screen never flashes «Nothing here yet» while the first database read is still running. The empty state is real only
 * once the list was loaded and is empty; while loading the screen shows nothing (or a progress indicator).
 */
fun List<*>?.isLoadedAndEmpty(): Boolean = this != null && isEmpty()
