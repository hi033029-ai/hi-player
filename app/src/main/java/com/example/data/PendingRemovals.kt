package com.example.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Hides files from the libraries while they are being deleted. UI only: it never means a file is gone. */
object PendingRemovals {
    private val pending = mutableSetOf<String>()
    private val _hiddenPaths = MutableStateFlow<Set<String>>(emptySet())
    val hiddenPaths = _hiddenPaths.asStateFlow()

    @Synchronized fun begin(paths: Set<String>) { pending.addAll(paths); _hiddenPaths.value = pending.toSet() }
    @Synchronized fun finish(paths: Set<String>) { pending.removeAll(paths); _hiddenPaths.value = pending.toSet() }

    fun isHidden(path: String, hidden: Set<String>): Boolean = path.isNotBlank() && path in hidden
}
