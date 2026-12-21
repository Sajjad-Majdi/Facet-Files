package com.sm.ganjeh.music

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import com.sm.ganjeh.design.Empty
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.Page
import com.sm.ganjeh.design.paneName

/** How the rest of the app sends the user into this pane. The pane takes the request and sets it back to null. */
object MusicDoor {
    /** a folder whose songs are to be shown */
    var folder by mutableStateOf<String?>(null)
}

@Composable
fun MusicPane(active: Boolean) = Page(paneName(2)) { Empty(Ic.music, "…") }

/** The big player over everything of the window. Grows from [from] (root bounds) and calls [onClose] when it has left. */
@Composable
fun NowPlaying(from: Rect?, onClose: () -> Unit) = Unit
