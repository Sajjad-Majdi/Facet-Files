package com.sm.ganjeh.gallery

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import com.sm.ganjeh.core.Pic
import com.sm.ganjeh.design.Empty
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.Page
import com.sm.ganjeh.design.paneName

/** How the rest of the app sends the user into this pane. The pane takes the request and sets it back to null. */
object GalleryDoor {
    /** a folder to show as an album */
    var album by mutableStateOf<String?>(null)
}

@Composable
fun GalleryPane(active: Boolean) = Page(paneName(1)) { Empty(Ic.image, "…") }

/** The photo viewer over everything of the window. Grows from [from] (root bounds) and calls [onClose] when it has left. */
@Composable
fun PhotoViewer(list: List<Pic>, index: Int, from: Rect?, onClose: () -> Unit) = Unit
