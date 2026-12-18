package com.jarvis.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

/**
 * The palette.
 *
 * **No pure white or black anywhere** — the warmth is the point, and every neutral
 * here is mixed for it.
 *
 * **The accent is reserved for actions**, and it lives only in this file: no colour
 * anywhere else in the ui tree, ever. That is what made changing it from sage to
 * dusty blue a one-constant edit, and it is what a second palette depends on.
 *
 * The dark palette is the `Dark*` block at the bottom of this file: a slate ramp (paper, card,
 * row, raised, and four ink steps) and one lifted accent, with every other dark value either
 * taken from that ramp or derived from it. It is cool where this palette is warm, by design.
 */

val Background = Color(0xFFF8F4ED)   // warm cream
val Ink = Color(0xFF1C1815)          // charcoal
val Surface = Color(0xFFFFFEFA)      // widget cards, input bar
val UserBubble = Color(0xFFEDE4D3)   // user pill + avatar (never the accent)
val TextSecondary = Color(0xFF8A8072)
val TextTertiary = Color(0xFFA79D8F)

/** Message timestamps. A step back from tertiary — present, never competing with the words. */
val TextQuaternary = Color(0xFFB7AE9F)

/** A standalone glyph's own tone — stronger than [TextSecondary], which reads visibly light once
 * it is the entire content of a small icon rather than a supporting line of text next to it. */
val IconPrimary = Color(0xFF5B5348)

/** Accent is reserved for actions. Static seed when Material You is unavailable. */
val Accent = Color(0xFF5B7893)       // dusty blue
val OnAccent = Color(0xFFFBF7EF)

/** A declared `/command` in the draft — its own hue, apart from [Accent], so it never reads as a
 * link or an action. The lightest violet that still clears 4.5:1 on the composer's surface. */
val CommandAccent = Color(0xFF7E5FB8)

/**
 * The inverse pair a transient dark pill (the action toast) draws with, and the light accent that
 * reads on it. Derived from the palette rather than new hexes; Material's own defaults for these
 * slots are a purple the rest of the palette never uses.
 */
val InverseSurface = Ink
val InverseOnSurface = Background
val InversePrimary = lerp(Accent, Background, 0.55f)

/**
 * The selected-message band: [Accent] at 15% alpha. Derived, not a fresh hex, so the tint
 * always tracks whatever the accent is — the same reasoning the rest of this file's derived
 * colours (e.g. [SuccessBorder]) already follow.
 */
val SelectionTint = Accent.copy(alpha = 0.15f)

val Destructive = Color(0xFFB0563F)
val OnDestructive = Color(0xFFFFF9F4)
val DestructiveSurface = Color(0xFFF7EAE5)   // error banner + error-icon backdrop
val OnDestructiveSurface = Color(0xFF8F4432) // error banner text

/**
 * The debug build's marker — the corner ribbon, and (through the debug source set's colors.xml,
 * which must stay equal to it) the launcher icon's wash and the splash. Its own token
 * rather than [Warning]: it says which build this is, not that something is wrong, and it is never
 * drawn in a release build. Fixed across both themes, so the marker looks the same in each.
 */
val DebugAmber = Color(0xFFF0A030)

val Success = Color(0xFF5F8455)
val SuccessSurface = Color(0xFFEDF0E6)
val SuccessBorder = Color(0x405F8455)
val OnSuccessSurface = Color(0xFF44543E)

val Warning = Color(0xFFC79A45)              // warning icon/glyph
val WarningSurface = Color(0xFFFBF4E4)
val WarningBorder = Color(0xFFDCAF5E)
val OnWarningSurface = Color(0xFF8A6D2E)      // warning banner text

/**
 * A travel note's paper slip — warm stock and a hairline rule, so a remark reads as something
 * tucked into the card rather than more of the card.
 *
 * **Aliases of the [Warning] family rather than fresh values, because the design's own hexes turned
 * out to be these**: its rule is `#DCAF5E` — [WarningBorder] exactly — and its stock is
 * [WarningSurface] to within a rounding step. **Aliased under travel's own names, not used as
 * `warning*`**: a note is not a warning, and `warningSurface` on a note card would read as a defect
 * to the next person through. Same reason travel's category tints carry their own names.
 */
val TravelNoteSurface = WarningSurface
val TravelNoteBorder = WarningBorder.copy(alpha = 0.34f)

/**
 * Ink on the slip — the note's text and its glyph.
 *
 * **Deliberately not [OnWarningSurface].** That is a banner's emphatic voice at `#8A6D2E`, a
 * saturated mustard sized for one short line. This carries two or three lines of body copy, where
 * the browner, quieter value is what keeps a paragraph readable instead of shouted.
 */
val TravelNoteInk = Color(0xFF6A5A3C)

/**
 * A day tag's chip in the trip overview — the same warm stock as the note slip, at a chip's values
 * rather than a paragraph's.
 *
 * **Its own names rather than the note's, for exactly the reason the note has its own rather than
 * `warning*`**: a tag is what kind of day this is, a note is a remark somebody wrote, and one
 * borrowing the other's token would tell the next person through that they are the same thing. The
 * values differ anyway — the rule is a step firmer than [TravelNoteBorder], and the ink is lighter
 * than [TravelNoteInk], which is sized for body copy where this carries one short word.
 */
val TravelTagSurface = WarningSurface
val TravelTagBorder = WarningBorder.copy(alpha = 0.42f)
val TravelTagInk = Color(0xFF8A7A5C)

/**
 * The thinking indicator at rest. How long a turn has been running is neither a warning nor a
 * destructive signal, so this is its own token rather than a borrowed [Accent], [Warning], or
 * [Destructive] — even where the resting dusty-blue hex matches [Accent] so the glyph harmonizes
 * with Jarvis's warm editorial palette.
 */
val ThinkingPlain = Color(0xFF5B7893)

/**
 * The thinking indicator once a turn has run long enough to read as still working rather than
 * instant. Its blue byte alone separates it from [Warning] — a deliberate near-miss, not reuse:
 * how long a turn has run is neither a warning nor a destructive signal, so the escalation gets
 * its own tokens throughout.
 */
val ThinkingWorking = Color(0xFFC79A3E)

/**
 * The thinking indicator once a turn has run long enough to read as stuck. The same hex as
 * [Destructive], again a near-miss rather than reuse: this escalates a tier, it does not report
 * an error, so it keeps its own token even where the value happens to coincide.
 */
val ThinkingStuck = Color(0xFFB0563F)

/** The menu panel's account footer — a shade down from Background, to sit it back. */
val MenuFooter = Color(0xFFF5F1E9)

/** The dashed "nothing here yet" card. A shade UP from Background, to lift it forward. */
val EmptyStateSurface = Color(0xFFFBF8F1)

/**
 * A control drawn in its place but with nowhere to go — the trip overview's paging arrows, at the
 * first page and the last.
 *
 * **A recessed grey rather than a faded copy of the live control.** Fading reads as *not ready
 * yet*, as though something were still loading; sitting the control back reads as *there is
 * nothing that way*, which is what is true. Deeper than [MenuFooter], which sets a whole panel
 * back where this has to separate one small control from the card tone beside it.
 */
val ControlInertSurface = Color(0xFFEAE5DB)

/** The chat top bar's bottom edge. The faintest line in the system, by design. */
val BorderHairline = Color(0x0D1C1815)

/**
 * The trip status pill's two dated fills — Success and Accent at 13% alpha, the mock's own
 * figure for the pill's "during" and "before" states, following [SelectionTint]'s own
 * precedent of deriving a tint from an existing token rather than adding a hex. 13% is
 * higher than [SuccessSurface]'s own alpha because a pill reads as a tinted badge, not a
 * card surface, and wants more of the colour to show through.
 *
 * The one deliberate exception to this file's "the accent is reserved for actions" rule
 * above: the mock ties this exact hue to the "before" pill, and deriving from the token
 * keeps that borrowed meaning traceable instead of adding a fifth hex to carry it.
 */
val TravelDuringSurface = Success.copy(alpha = 0.13f)
val TravelBeforeSurface = Accent.copy(alpha = 0.13f)

/**
 * Foreground for the "before" pill's tinted fill. Mid-tone ink on a pale wash of itself is
 * low-contrast — worst in light mode, where the wash is palest — so the pill's text needs
 * to sit darker than the raw [Accent] hue, the same problem [OnSuccessSurface] solves for
 * [Success] above. There is no existing "on-accent-surface" token to reuse, so this one is
 * new: [Accent] mixed toward [Ink] by the same rough proportion [OnSuccessSurface] sits at
 * relative to [Success], rather than a hand-picked hex.
 */
val OnAccentSurface = lerp(Accent, Ink, 0.4f)

/**
 * The trip status pill's two neutral states, `after` (Finished) and `undated` (Someday) —
 * alphas of [TextSecondary], the same hue both already use for their own pill text, rather
 * than a second neutral derived from [Ink]. They are deliberately not the same treatment:
 * one trip is over, the other was never scheduled at all, and a subtle *filled* chip with a
 * solid hairline reads differently from an unfilled one with a *dashed* hairline — the dash
 * is what carries "provisional".
 */
val TravelAfterSurface = TextSecondary.copy(alpha = 0.055f)
val TravelAfterBorder = TextSecondary.copy(alpha = 0.09f)
val TravelUndatedBorder = TextSecondary.copy(alpha = 0.26f)

/**
 * The file chip's type-tinted icon square (design "G · document") — a closed, per-category
 * set, not a per-mime-type palette: PDF gets the design's own rust tint, video gets a blue,
 * and every other file kind reuses [ChipBackground]/[TextSecondary] (already the app's
 * neutral pairing) rather than a third bespoke tone.
 */
val FileTintPdfSurface = Color(0xFFF1E7E2)
val FileTintPdfOn = Color(0xFFB0563F)
val FileTintVideoSurface = Color(0xFFE3EAEF)
val FileTintVideoOn = Color(0xFF5B7893)

/**
 * The fullscreen image viewer's scrim (design: lightbox `bOpen`/`closeLB`, `#141210`) — near-
 * black, full-bleed behind the photo. Its own colour, not [Ink]: nothing else in the system
 * goes this dark, and deriving it from a lighter neutral would drift the moment that neutral
 * changed for an unrelated reason.
 */
val ImageViewerScrim = Color(0xFF141210)

/**
 * The gradient band laid under the viewer's top and bottom chrome, fading out toward the middle
 * of the photo — what gives the page counter and the thumbnail strip a ground of their own
 * without putting a hard-edged bar across the picture.
 *
 * [ImageViewerScrim]'s own RGB rather than a fresh hex, the same derive-don't-invent reasoning
 * [SelectionTint] follows, so the band reads as the viewer's scrim fading in rather than as a
 * second, unrelated dark.
 */
val ImageViewerEdgeScrim = Color(0xB8141210)

/**
 * Chrome standing over a PHOTO, which on these two screens is every control there is: the
 * fullscreen viewer's close-X and Save, both screens' prev/next arrows, and the send preview's
 * back button, add-another tiles and caption field (design: `rgba(0,0,0,.5)`). Dark, because the
 * ground behind it is whatever the picture happens to be, so it must read over a bright one as
 * well as a dark one.
 *
 * **There is one fill because there is one ground.** A second, light tint stood beside this for
 * chrome said to sit on the viewer's own near-black scrim instead — and no control ever really
 * did: that scrim is a gradient, faded to almost nothing by the height the chrome sits at, and
 * the send preview's bottom stack rides the keyboard inset up and off it altogether. Every
 * control given the light tint disappeared over a bright photo in the end, which is the whole of
 * why it is gone.
 */
val ImageViewerPhotoChromeFill = Color(0x80000000)

/** The viewer's close-X stroke and glyph — the same warm cream as [Background], legible on the scrim. */
val ImageViewerCloseStroke = Color(0xFFF8F4ED)

/** The multi-image grid's `+N` overflow tile scrim (design: `rgba(28,24,21,.5)`) — that RGB is
 * [Ink] itself, so this is [Ink] at 50% rather than a fresh hex, the same reasoning [SelectionTint]
 * above already follows for a derived tint. */
val ImageGridOverflowScrim = Ink.copy(alpha = 0.5f)

/**
 * The date divider's pill: the screen's own background, very slightly translucent.
 *
 * **The design says 82% + a 6px backdrop blur. We have the translucency and not the blur**,
 * because Compose has no backdrop blur — `Modifier.blur` blurs a layer's own content, not what
 * is behind it — and the alternatives are a third-party RenderEffect library or hand-rolled
 * layer capture, both of which are a bad trade for one pill.
 *
 * The blur is not decoration, though: it is what turns the thread behind the pill into an
 * indistinct wash. Without it, 82% over near-black message ink leaves **legible letterforms**
 * showing through, and a pinned pill you can read the conversation through looks like a
 * rendering bug rather than like glass. Seen on the Pixel, not guessed.
 *
 * So the alpha carries the job the blur was doing: 0xF7 (~97%) keeps a trace of the warmth
 * moving underneath without ever resolving into words. A deliberate deviation from the drawn
 * design, and this comment is the record of it.
 */
val DateDividerSurface = Color(0xF7F8F4ED)
val BorderDivider = Color(0x0F1C1815)

val BorderCard = Color(0x141C1815)
val BorderInput = Color(0x1A1C1815)
val BorderField = Color(0x1F1C1815)
val BorderGhost = Color(0x241C1815)
val ChipBackground = Color(0x0D1C1815)

/** The day strip's unselected-chip hairline — [Ink] at the mock's own 9%, a shade past
 * [BorderCard] because a day chip sits directly on [Background] rather than on a card. */
val TravelChipBorder = Ink.copy(alpha = 0.09f)

/** The concentric ring that marks *today* on the day strip — [Ink] at 46%, drawn a fixed gap
 * outside the chip's own border so it survives the dark selected fill, where a darker border
 * would vanish, and can't be mistaken for the unselected chip's own hairline. The gap itself
 * is the page background, read directly rather than as a token here, since "a gap in the page
 * colour" is the ring's whole argument. */
val TravelTodayRing = Ink.copy(alpha = 0.46f)

/** The selected day chip's date line (`14 Apr`, under `Day 3`) — [Background] at the mock's
 * own 62%, the palest ink-on-dark reads it needs against the chip's [Ink] fill. */
val TravelChipSelectedDateText = Background.copy(alpha = 0.62f)

/** The empty-day panel's dashed hairline — [Ink] at 18%, past [TravelChipBorder] because a
 * dashed line reads fainter than a solid one at the same alpha and wants more of it. */
val TravelEmptyDayBorder = Ink.copy(alpha = 0.18f)

/** The empty-day panel's calendar glyph. No existing neutral sits this light — [TextTertiary]
 * and [TextQuaternary] both read darker — so this is the mock's own hex kept as a named
 * constant rather than a fresh literal in the composable that draws it. */
val TravelEmptyDayIcon = Color(0xFFC3B9AA)

/**
 * The category icon system — four colour families over eleven categories, not eleven tints.
 * `outdoors` and `transit` reuse [Success] and [Accent] outright; the other two are new pairs
 * the mock supplies nowhere else. Backgrounds are the foreground at the mock's own 11–13%,
 * the same "tint at an alpha" shape [SelectionTint] and the travel pill fills above already
 * follow.
 */
val TravelCategoryFoodFg = Color(0xFFA6603A)          // restaurant · cafe · dessert · bar · market
val TravelCategoryFoodSurface = TravelCategoryFoodFg.copy(alpha = 0.11f)
val TravelCategorySightsFg = Color(0xFF8A6291)        // sights · shopping
val TravelCategorySightsSurface = TravelCategorySightsFg.copy(alpha = 0.13f)
val TravelCategoryOutdoorsSurface = Success.copy(alpha = 0.13f)
val TravelCategoryTransitSurface = Accent.copy(alpha = 0.13f)

// `other`'s pin and `lodging`'s reused stay glyph carry no colour family on purpose, so they
// draw on the neutral pairing the rest of the app already reaches for — [IconPrimary] over
// [ChipBackground] — rather than a fifth family for two categories.

/**
 * The training grid's five steps. Level 0 is [ChipBackground] outright — a week with nothing
 * logged is the same faint ink wash every other resting surface uses — and the four above it
 * are a blue ramp the mock supplies and nothing else in the app does. [Accent] sits between
 * levels 2 and 3, so it cannot stand in for any single step without collapsing two of them.
 */
val FitnessGridLevel1 = Color(0xFFD6DEE6)
val FitnessGridLevel2 = Color(0xFFA9BBCA)
val FitnessGridLevel3 = Color(0xFF7A96AE)
val FitnessGridLevel4 = Color(0xFF4C6C87)

/**
 * The streak flame. Warmer and brighter than [TravelCategoryFoodFg], which is the nearest
 * thing already here and reads muddy at 12dp beside the grid's blues.
 */
val FitnessStreak = Color(0xFFD2703A)

/**
 * Native Jarvis Live avatar palette — the character's fixed physical material and LED colors
 * (warm cream cel-shaded armor, slate-blue headband/collar/knees, terracotta accents, dark visor,
 * warm ink outlines, amber visor LEDs, metallic joint sockets, matte-glass sheen).
 * Fixed across light and dark themes except [AvatarGroundShadowLight]/[AvatarGroundShadowDark],
 * which adapt to the screen ground beneath Jarvis's feet.
 */
val AvatarArmorHighlight = Color(0xFFF6ECDC)
val AvatarArmorBase = Color(0xFFEEE1CE)
val AvatarArmorShadow = Color(0xFFD8C1A2)
val AvatarArmorDeepShadow = Color(0xFFC3AA8A)
val AvatarSlateHighlight = Color(0xFF7B96B0)
val AvatarSlateBase = Color(0xFF5A738C)
val AvatarSlateShadow = Color(0xFF3C5166)
val AvatarTerracotta = Color(0xFFB3533E)
val AvatarTerracottaHighlight = Color(0xFFD67259)
val AvatarVisorBase = Color(0xFF171611)
val AvatarVisorTop = Color(0xFF27251E)
val AvatarInk = Color(0xFF221F16)
val AvatarAmber = Color(0xFFE6B960)
val AvatarAmberBright = Color(0xFFFFF3C8)
val AvatarAmberGlow = Color(0xFFEBB854)
val AvatarEarGlow = Color(0xFFEB6644)
val AvatarChestPulse = Color(0xFFF68A48)
val AvatarChestCore = Color(0xFFFFE096)
val AvatarVisorSheen = Color(0xFFFFFAF0)
val AvatarJointOuter = Color(0xFF161512)
val AvatarJointInner = Color(0xFF2E3642)
val AvatarJointHighlight = Color(0xFFF5ECDC)
val AvatarGroundShadowLight = Color(0x381E1A16)
val AvatarGroundShadowDark = Color(0x9E040609)

// ---- Dark palette -------------------------------------------------------------------------

/** The dark ramp, lightest surface step last. Every dark neutral below is one of these, or a mix
 * of two of them, so the whole dark theme re-tones from this block alone. */
val DarkPaper = Color(0xFF12161C)    // the screen
val DarkRow = Color(0xFF171C23)      // a row resting a step above the screen
val DarkCard = Color(0xFF1B2129)     // cards, the input bar
val DarkRaised = Color(0xFF252C36)   // the sent bubble, a recessed control, a sheet's top surface

val DarkInk = Color(0xFFE9EDF2)
val DarkInk2 = Color(0xFFC5CCD5)
val DarkInk3 = Color(0xFF9DA6B2)
val DarkMuted = Color(0xFF747E8B)
val DarkFaint = Color(0xFF59626E)

/** The accent lifted for a dark ground, and the two inks that read on it. */
val DarkAccent = Color(0xFF86B2F0)
val DarkOnAccent = Color(0xFF0D1A2C)
val DarkOnAccent2 = Color(0xFF1D3556)

/** [CommandAccent] for a dark ground: a light lavender, well clear of 4.5:1 on [DarkCard]. */
val DarkCommandAccent = Color(0xFFC3A8F0)

/** Semantic hues retuned for dark: brighter and a little less saturated than their light
 * counterparts, so they glow on a dark surface instead of sinking into it. */
val DarkDestructive = Color(0xFFE8806A)
val DarkOnDestructive = Color(0xFF2A0F09)
val DarkSuccess = Color(0xFF5FD8A4)
val DarkWarning = Color(0xFFE2B15A)
val DarkCategoryFood = Color(0xFFFF9E5E)
val DarkCategorySights = Color(0xFFC79BD0)

/** A semantic hue as a surface: [hue] mixed into [DarkCard] by [amount], opaque. */
internal fun darkTint(hue: Color, amount: Float): Color = lerp(DarkCard, hue, amount)

/** [DarkInk] at [alpha] — the dark theme's hairlines and washes. */
internal fun darkInkAlpha(alpha: Float): Color = DarkInk.copy(alpha = alpha)
