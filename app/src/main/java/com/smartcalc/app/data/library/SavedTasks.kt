package com.smartcalc.app.data.library

import android.content.Context
import androidx.annotation.MainThread
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Local bookmarks refer to library identities, never to indices or exported examples. */
class SavedTasks(context: Context) {
    private val prefs = context.getSharedPreferences("saved_library_tasks", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(prefs.getStringSet("ids", null).orEmpty().toSet())
    val ids = state.asStateFlow()

    @MainThread fun toggle(id: String) {
        val current = state.value
        update(if (id in current) current - id else current + id)
    }

    @MainThread fun remove(ids: Set<String>) = update(state.value - ids)

    private fun update(next: Set<String>) {
        if (state.value == next) return
        prefs.edit().putStringSet("ids", next).apply()
        state.value = next
    }
}
