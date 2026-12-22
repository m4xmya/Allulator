package com.allulator.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged

/** The row a controller was on, on a page of rows. It is kept while something lies over the page. */
class Place { internal var row: String? = null }

/** One showing of that page: it starts on the row that had the focus the last time. */
class Showing internal constructor(private val place: Place) {
    private val row = place.row
    private val focus = FocusRequester()
    private var taken = false

    /** Gives the focus back to that row, once. @return false: there is no such row, the page starts where it starts */
    suspend fun take(): Boolean {
        if (taken || row == null) return false
        taken = true
        return focus.take()
    }

    internal fun of(id: String): Modifier = Modifier.onFocusChanged { if (it.hasFocus) place.row = id }.then(if (id == row) Modifier.focusRequester(focus) else Modifier)
}

@Composable
fun rememberShowing(place: Place): Showing = remember(place) { Showing(place) }

/** Takes the focus. A list has no rows yet in its first frame, so it is asked again for a moment. */
suspend fun FocusRequester.take(): Boolean {
    repeat(8) {
        if (runCatching { requestFocus(FocusDirection.Enter) }.getOrDefault(false)) return true
        withFrameNanos { }
    }
    return false
}
