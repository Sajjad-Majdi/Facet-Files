package com.sm.ganjeh.gallery

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sm.ganjeh.core.Kind
import com.sm.ganjeh.core.Kinds
import com.sm.ganjeh.core.Pic
import com.sm.ganjeh.core.Prefs
import com.sm.ganjeh.core.ops.FileOps
import com.sm.ganjeh.core.ops.TrashItem
import com.sm.ganjeh.core.text.Fmt
import com.sm.ganjeh.design.Ask
import com.sm.ganjeh.design.Btn
import com.sm.ganjeh.design.BtnKind
import com.sm.ganjeh.design.C
import com.sm.ganjeh.design.Chip
import com.sm.ganjeh.design.Empty
import com.sm.ganjeh.design.Entry
import com.sm.ganjeh.design.HandRow
import com.sm.ganjeh.design.Ic
import com.sm.ganjeh.design.Loading
import com.sm.ganjeh.design.LocalGo
import com.sm.ganjeh.design.M
import com.sm.ganjeh.design.MenuButton
import com.sm.ganjeh.design.Page
import com.sm.ganjeh.design.Selection
import com.sm.ganjeh.design.SelectionBar
import com.sm.ganjeh.design.Stack
import com.sm.ganjeh.design.SwapText
import com.sm.ganjeh.design.T
import com.sm.ganjeh.design.Wipe
import com.sm.ganjeh.design.tell
import com.sm.ganjeh.design.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A picture or video in the trash. [Pic.id] is below zero: it is not in the library of the phone. Its time is the day it was deleted. */
internal class Binned(val item: TrashItem, val pic: Pic)

internal suspend fun binned(): List<Binned> = withContext(Dispatchers.Default) {
    val used = HashSet<Long>()
    FileOps.trashItems().filter { !it.isDir && Kinds.of(it.name).let { k -> k == Kind.IMAGE || k == Kind.VIDEO } }.map {
        var id = -((("${it.volume}/${it.id}").hashCode().toLong() and 0xFFFFFFFFL) + 2)
        while (!used.add(id)) id--
        Binned(it, Pic(id, it.path.substringBeforeLast('/'), it.path.substringAfterLast('/'), it.trashed, it.trashed, it.size, 0, 0, if (Kinds.of(it.name) == Kind.VIDEO) 0 else -1, false))
    }
}

/** How many days a deleted thing still has, null = it stays. */
internal fun daysLeft(trashed: Long, keep: Int, now: Long): Int? = if (keep <= 0) null else (keep - (now - trashed) / 86_400_000L).toInt().coerceIn(0, keep)

/**
 * The trash of the gallery: the same photo wall as everywhere, by the day of deleting. A tap opens the picture large or plays the video, right here,
 * with the ways back and out below it.
 */
@Composable
internal fun TrashWall(active: Boolean, stack: Stack<String>) {
    val go = LocalGo.current
    val version by FileOps.trashVersion.collectAsStateWithLifecycle()
    var items by remember { mutableStateOf<List<Binned>?>(null) }
    LaunchedEffect(version) { items = binned() }
    // 0 = both, 1 = photos, 2 = videos
    var kind by rememberSaveable { mutableStateOf(0) }
    val seen = remember(items, kind) { items?.filter { kind == 0 || it.pic.isVideo == (kind == 2) } }
    val pics = remember(seen) { seen?.map { it.pic } }
    val wall = rememberWallState(Level.DAY)
    val sel = remember { Selection<Long>() }
    val keep by Prefs.trashDays.flow.collectAsStateWithLifecycle()
    var back by remember { mutableStateOf<List<String>?>(null) }
    var wipe by remember { mutableStateOf<List<String>?>(null) }
    fun chosen() = seen.orEmpty().filter { it.pic.id in sel }.map { it.item.id }
    fun count(l: List<String>) = Fmt.count(l.size, "مورد", "item", "items")
    LaunchedEffect(pics) { pics?.let { l -> sel.keep(l.map { it.id }) } }
    if (active) SelectionBar(
        sel,
        {
            listOf(
                Entry(tr("حذف همیشگی", "Delete forever"), Ic.trash, danger = true, wipe = true) { chosen().takeIf { it.isNotEmpty() }?.let { FileOps.deleteFromTrash(it).tell(); sel.clear() } },
                Entry(tr("برگرداندن", "Restore"), Ic.restore) { FileOps.restore(chosen()).tell(); sel.clear() },
            )
        },
        all = { pics.orEmpty().map { it.id } },
    )
    Page(
        tr("سطل زباله", "Trash"), onBack = { stack.pop() },
        actions = {
            AnimatedVisibility(!pics.isNullOrEmpty(), enter = M.popIn, exit = M.popOut) {
                Wipe(tr("خالی کردن", "Empty"), { wipe = seen.orEmpty().map { it.item.id }.takeIf { it.isNotEmpty() } }, Modifier.padding(horizontal = 8.dp), hold = false, height = 40.dp)
            }
        },
        under = if (items.isNullOrEmpty()) null else ({
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).widthIn(min = maxWidth).padding(horizontal = 16.dp, vertical = 4.dp),
                    Arrangement.SpaceBetween, Alignment.CenterVertically,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Chip(tr("عکس", "Photos"), on = kind == 1, icon = Ic.image) { kind = if (kind == 1) 0 else 1 }
                        Chip(tr("ویدیو", "Videos"), on = kind == 2, icon = Ic.video) { kind = if (kind == 2) 0 else 2 }
                    }
                    Spacer(Modifier.width(8.dp))
                    LevelSwitch(wall)
                }
            }
        }),
    ) { pad ->
        Climb(wall, stack, active)
        when {
            pics == null -> Box(Modifier.padding(pad)) { Late { Loading() } }
            pics.isEmpty() -> Box(Modifier.fillMaxSize().padding(pad), Alignment.Center) {
                Empty(Ic.trash, when (if (items.isNullOrEmpty()) 0 else kind) { 1 -> tr("عکسی در سطل زباله نیست", "No photos in the trash"); 2 -> tr("ویدیویی در سطل زباله نیست", "No videos in the trash"); else -> tr("سطل زباله خالی است", "The trash is empty") })
            }

            else -> PhotoWall(pics, pad, state = wall, sel = sel, head = {
                HandRow(Modifier.fillMaxWidth().padding(start = 16.dp, end = 10.dp, bottom = 4.dp), 8.dp, hand = {
                    Btn(tr("برگرداندن همه", "Restore all"), { back = seen.orEmpty().map { it.item.id } }, kind = BtnKind.SOFT, icon = Ic.restore)
                }) {
                    val days = Fmt.count(keep, "روز", "day", "days")
                    SwapText(if (keep > 0) tr("$days پس از حذف برای همیشه پاک می‌شوند", "They go for good $days after deleting") else count(seen.orEmpty().map { it.item.id }), Modifier.weight(1f), T.small, C.dim, lines = 2)
                }
            }) { n, r -> go.photos(pics, n, r) }
        }
    }
    val part = kind != 0
    wipe?.let { l ->
        Ask(
            tr("${count(l)} برای همیشه حذف شود؟", "Delete ${count(l)} forever?"), tr("حذف", "Delete"), { wipe = null },
            text = if (part) tr("فقط همین‌ها که دیده می‌شوند حذف می‌شوند", "Only what is shown now goes") else tr("فایل‌های دیگر سطل زباله می‌مانند", "Other files in the trash stay"),
        ) { FileOps.deleteFromTrash(l).tell(); sel.clear() }
    }
    back?.let { l ->
        Ask(tr("${count(l)} به جای پیشین برگردد؟", "Restore ${count(l)} to where they were?"), tr("برگرداندن", "Restore"), { back = null }, danger = false) { FileOps.restore(l).tell(); sel.clear() }
    }
}
