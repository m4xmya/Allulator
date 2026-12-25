package com.allulator.shell.art

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap

/** One of the covers that a search found. [picture] comes a moment after its place on the screen. */
class FoundCover(val at: SteamGridDb.Cover) {
    var picture by mutableStateOf<ImageBitmap?>(null)
        internal set
}

/** The search for the art of one game, under a text of the person's own. */
class ArtSearch(val uid: String, title: String) {
    var text by mutableStateOf(title)
    /** What was found, null until the first answer. It stays while the next search runs. */
    var covers by mutableStateOf<List<FoundCover>?>(null)
        internal set
    var busy by mutableStateOf(false)
        internal set
    /** Why there is nothing to show. */
    var problem by mutableStateOf("")
        internal set

    /** Counts the searches: the answers to an earlier one are not waited for any more. */
    @Volatile internal var turn = 0
}
