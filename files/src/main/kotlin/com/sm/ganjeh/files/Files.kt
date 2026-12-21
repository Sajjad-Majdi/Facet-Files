package com.sm.ganjeh.files

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.sm.ganjeh.design.Empty
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.Page
import com.sm.ganjeh.design.paneName

/** How the rest of the app sends the user into this pane. The pane takes the request and sets it back to null. */
object FilesDoor {
    class Ask(val path: String, val mark: String? = null, val kind: Kind = Kind.FOLDER) { enum class Kind { FOLDER, ZIP, TEXT, TRASH } }

    var ask by mutableStateOf<Ask?>(null)
}

/** The Files pane. [active] = it is the pane on screen (only then back presses are its own). */
@Composable
fun FilesPane(active: Boolean) = Page(paneName(0)) { Empty(Ic.folder, "…") }
