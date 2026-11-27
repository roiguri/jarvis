package com.jarvis.app.ui.chat.attachments

/** Which mosaic shape a message's image count renders as (design "C · media — multiple") — the
 * 4-image 2×2 is the one arrangement the design actually mocks; 2 and 3 were decided with the
 * user since the design leaves them unmocked, and 5+ reuses the 2×2 with its 4th tile overlaid. */
internal enum class GridArrangement { SIDE_BY_SIDE, BIG_LEFT_TWO_SMALL_RIGHT, GRID_2X2, GRID_2X2_OVERFLOW }

/** Precondition: [imageCount] is at least 2 — a single image never reaches the grid at all (see
 * `AttachmentSlot`), so there is no "one tile" arrangement to return here. */
internal fun gridArrangementFor(imageCount: Int): GridArrangement = when (imageCount) {
    2 -> GridArrangement.SIDE_BY_SIDE
    3 -> GridArrangement.BIG_LEFT_TWO_SMALL_RIGHT
    4 -> GridArrangement.GRID_2X2
    else -> GridArrangement.GRID_2X2_OVERFLOW
}

/** `+N` on the 4th tile — only meaningful once a 5th image exists to fold away; the caller only
 * reads this once [isOverflowTile] says so. */
internal fun gridOverflowCount(imageCount: Int): Int = imageCount - 4

/** Only the 4th tile (index 3), and only once a 5th image exists to hide behind it — a 4-image
 * grid's own 4th tile is a plain tile like the rest, nothing folded away. */
internal fun isOverflowTile(tileIndex: Int, imageCount: Int): Boolean = tileIndex == 3 && imageCount > 4

/** Which image a tile opens the gallery pager at — always the tile's own position, including the
 * overflow tile: it shows image index 3 and opens there too, so swiping onward from it reaches
 * the images the `+N` folded away rather than stranding the reader on a dead end. */
internal fun gridTileImageIndex(tileIndex: Int): Int = tileIndex
