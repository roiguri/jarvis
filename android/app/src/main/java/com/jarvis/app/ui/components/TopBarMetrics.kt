package com.jarvis.app.ui.components

import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// The menu header reproduces the chat top bar's geometry so the two align — a leading
// slot exactly MARK_CANVAS wide, then the title at TOP_BAR_TITLE_SIZE. Kept in one place
// so the menu and (later) the chat top bar cannot drift apart.
val MARK_CANVAS = 60.dp
val TOP_BAR_START_PADDING = 10.dp
val TOP_BAR_TITLE_SIZE = 21.sp
