package com.jarvis.app.ui.components

import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Shared so the bars docked at the top of a screen cannot drift apart on the numbers they do
// still hold in common: MARK_CANVAS is the mark's drawn size AND — through ChatBar — the floor
// on every bar's content height, so a bar with shorter content grows to meet it rather than
// sitting lower than its neighbour.
//
// They no longer describe a shared LAYOUT. The chat bar leads with the menu and puts the mark
// on the trailing edge; the menu panel's own header is a back arrow and a title, in the ordinary
// full-screen shape. Matching their leading slots mattered while one screen replaced the other
// in place — it does not once the menu stops being a screen.
val MARK_CANVAS = 60.dp
val TOP_BAR_START_PADDING = 10.dp
val TOP_BAR_TITLE_SIZE = 21.sp
