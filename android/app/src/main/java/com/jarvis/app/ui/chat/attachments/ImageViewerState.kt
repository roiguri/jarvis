package com.jarvis.app.ui.chat.attachments

import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver

/**
 * One item inside a gallery — a photo or a video, which the viewer pages through alike.
 * [attachmentId] is what [FullscreenMediaViewer] keys that page's own zoom state on — an item's
 * identity, not its position, is what should own a zoom level, so swiping away and back never
 * bleeds one photo's zoom onto another. [url] rides along rather than being re-derived later,
 * since the cell that produced it already had it (`attachmentUrl(baseUrl, id)` — the same URL Coil
 * loaded inline). [isVideo] picks the page: a photo zooms, a video plays.
 *
 * Public, unlike [GalleryTarget] below it: this one crosses into `AttachmentSlot`'s and
 * `MessageRow`'s own public `onMediaTap` signatures, so it cannot be more restricted than they
 * are — those two stay public because they are called across packages (`ui.chat` ↔
 * `ui.chat.attachments`).
 */
data class GalleryItem(val attachmentId: String, val url: String, val isVideo: Boolean = false)

/**
 * The gallery the fullscreen viewer is showing, or null when it is closed — hoisted above the
 * message list (`ChatScreen`), not kept per-cell, so a tap on any cell in the thread opens the
 * SAME viewer instance rather than each cell owning a fullscreen state of its own. [items] is
 * the tapped message's own photos and videos, in the same order the inline slot renders them;
 * [startIndex] is which one was tapped. A single-item message is just a one-item gallery —
 * there is no separate "single" type, which is what lets the pager's chrome-only-if->1-item rule
 * (`FullscreenMediaViewer`) be the only place that distinction is ever made.
 */
internal data class GalleryTarget(val items: List<GalleryItem>, val startIndex: Int)

/**
 * [GalleryTarget]'s `rememberSaveable` saver — `startIndex` then each item's id/url/isVideo
 * triple, flattened into one list. A closed ([target] null) viewer saves nothing at all: `listSaver`
 * returns `null` for an empty list rather than persisting one, so the closed state is never
 * written to the Bundle — but that is still correct, because a slot with nothing saved restores
 * by falling back to the caller's own `mutableStateOf<GalleryTarget?>(null)` default, the same
 * closed state. What actually survives a rotation is the OPEN case, where there is something to
 * round-trip — that, and the CURRENT PAGE, which `HorizontalPager`'s own `rememberPagerState`
 * already saves on its own (it carries a `Saver` of its own), so this type never duplicates it.
 */
internal val GalleryTargetSaver: Saver<GalleryTarget?, Any> = listSaver(
    save = { target ->
        if (target == null) {
            emptyList()
        } else {
            listOf(target.startIndex) + target.items.flatMap { listOf(it.attachmentId, it.url, it.isVideo) }
        }
    },
    restore = { saved ->
        if (saved.isEmpty()) {
            null
        } else {
            val startIndex = saved[0] as Int
            val items = saved.drop(1).chunked(3).map { (id, url, isVideo) ->
                GalleryItem(id as String, url as String, isVideo as Boolean)
            }
            GalleryTarget(items, startIndex)
        }
    },
)
