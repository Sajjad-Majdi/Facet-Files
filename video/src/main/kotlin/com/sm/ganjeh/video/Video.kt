package com.sm.ganjeh.video

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.sm.ganjeh.design.Empty
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.Page
import com.sm.ganjeh.design.paneName

/** How the rest of the app sends the user into this pane. The pane takes the request and sets it back to null. */
object VideoDoor {
    /** a folder whose films are to be shown */
    var folder by mutableStateOf<String?>(null)
}

@Composable
fun VideoPane(active: Boolean) = Page(paneName(3)) { Empty(Ic.video, "…") }

/** The player for a path or link; [next] = the films after it, in order. */
fun playerIntent(c: Context, uri: String, next: List<String> = emptyList()): Intent = Intent()
