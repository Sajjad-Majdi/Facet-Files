package com.sm.ganjeh.design

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.geometry.Rect
import com.sm.ganjeh.core.Pic
import com.sm.ganjeh.core.Song

/** The ways between the panes. The app provides it; a feature never knows another feature. */
interface Go {
    /** Opens any file by its type: photo in the viewer, song in the player, film, text, zip, apk … [among] = its neighbours in order. */
    fun open(path: String, among: List<String> = emptyList(), from: Rect? = null)

    /** Files pane at this folder; [mark] = path of the thing to scroll to and light up. */
    fun folder(path: String, mark: String? = null)

    /** Gallery pane showing one folder as an album. */
    fun album(dir: String)

    /** Music pane showing the songs of one folder. */
    fun songs(dir: String)

    /** Video pane showing the films of one folder. */
    fun films(dir: String)

    /** The photo viewer over the present pane, growing from [from]. */
    fun photos(list: List<Pic>, index: Int, from: Rect? = null)

    /** Starts a list of songs. */
    fun play(songs: List<Song>, index: Int = 0)

    /** The big player page, growing from the disc or [from]. */
    fun nowPlaying(from: Rect? = null)

    /** The film player. [uri] is a path or a link; [next] = the films after it; [at] = where it starts (ms), -1 = where it was left. */
    fun film(uri: String, next: List<String> = emptyList(), from: Rect? = null, at: Long = -1)

    /** System share sheet / "open with" chooser. */
    fun share(paths: List<String>)
    fun openWith(path: String)

    /** Puts things on the tray, with a short message. */
    fun carry(paths: List<String>)

    /** To the trash with undo, from any pane. */
    fun trash(paths: List<String>)

    fun search(inside: String? = null)
    fun settings()
}

val LocalGo = compositionLocalOf<Go> { error("no Go") }

/** Extra of the film player: the place it starts at, in ms. */
const val FILM_AT = "at"
