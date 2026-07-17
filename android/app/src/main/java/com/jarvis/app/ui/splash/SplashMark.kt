package com.jarvis.app.ui.splash

import androidx.compose.ui.unit.dp

/**
 * The size the system splash renders the adaptive launcher icon at — Android's
 * documented splash canvas for an icon that carries a background layer. The
 * Welcome screen draws the mark at exactly this size and screen position so the
 * hand-off from the system splash to the first frame has nothing to jump. Kept in
 * one place so the screen and the splash cannot drift apart.
 */
val SPLASH_MARK_CANVAS = 240.dp
