# Stage 15 — media bin

Branch `worktree-stage-15-media`, off `main` at `771438a`.

Scope: the caption-field bug (new), `P15.3`, `P15.4`, `P15.5`, `P15.9`. **`P15.6` is out** —
crop and draw each need a dependency decision, and both land cheaper on top of `S2`'s shared base.

Reasoning: ARCH §9 Stage 15. Invariants: `docs/design/attachments.md`.

## Where the shared base stops

`S2` and `S4` extract; the line is drawn here so later slices don't drift past it.

**Shared** — both surfaces need identical behaviour, and a second copy is the drift ARCH §9
`P15.2` already records: the zoom transform math (`ImageZoomState.kt`, already pure and
type-agnostic), the pinch/pan detector, the pan-vs-page gating, the per-page zoom map and its
saver, the thumbnail tile's own treatment, and the centre-the-tile effect.

**Not shared** — the two screens, their top bars, the caption/send bar, the save affordance, the
page counter, **and the thumbnail strips themselves**. Different jobs, not different skins.

The strips were planned as one and are not, on evidence found while building: they differ in six
of nine properties, and the two fixes they were meant to share land on different surfaces —
`P15.4`'s ✕ exists only in the preview, and `P15.5`'s legibility problem cannot exist there at
all, since that strip sits on the screen's own scrim below the pager rather than over the photo.
Unifying them would mean a component whose parameters mostly describe how its two callers differ.

**Generalised, not moved**: the gating is keyed to `GalleryImage`/`attachmentId` today and becomes
a plain `String` key — the gallery passes `attachmentId`, the preview passes
`PendingAttachment.localId`.

---

## S0 — the checklist gains the caption bug · `independent`

**Goal** The bug is tracked before it is fixed (CLAUDE.md: fix the doc first, in its own commit).
It is not in Stage 15 today, and the checklist holds progress and ordering only.

**Files** `docs/JARVIS_APP_CHECKLIST.md`

**Done when** Stage 15 carries a `P15.11` line for the caption field not sharing the composer's
text properties. No ARCH §9 paragraph — the cause is one omitted style property and the commit
body carries it; §9 is for reasoning a line cannot hold.

## S1 — the caption field shares the composer's text properties · `after S0`

**Goal** A Hebrew caption behaves like a Hebrew draft. `ChatInputBar.kt:434-440` sets
`textDirection = TextDirection.Content` with a comment saying why; `CaptionField`
(`MediaPreviewScreen.kt:574`) copies colour and size only, so the caret sits at the left of a
Hebrew line. **The reported bug is "does not share properties", of which direction is the instance
found** — so audit the rest of the divergence (placeholder alignment, the `HiddenContentIndicator`
thumb, line-limit and scroll treatment) and report what else differs before deciding what to
change. The two fields differ *deliberately* in size, colour and line cap; do not unify those.

**Files** `MediaPreviewScreen.kt`

**Done when** A Hebrew caption's caret and placeholder sit on the right on glass, in both the
picker-opened and share-opened preview; a Latin caption is unchanged; the audit's other findings
are reported with a recommendation, not silently fixed or silently dropped.

## S2 — the zoom base is shared, and the gallery is unchanged · `independent`

**Goal** Extract the glue `P15.9` needs, with **no behaviour change anywhere**. Kept apart from
`S3` deliberately: bundled, a gallery regression would read as preview work.

`detectZoomAndConditionalPan` is private in `FullscreenImageViewer.kt:146-190`; the gating
(`transformGestureEligible`, `pagerScrollEnabled`, `settledPageScale`,
`resetTransformsOnPageChange`) is in `GalleryPagerState.kt` keyed to `GalleryImage`. Move the
gating to `ImageZoomState.kt` (already the pure zoom module) keyed on a plain `String`; put the
detector and the zoomable page composable in a new file. `GalleryPagerState.kt` keeps what is
genuinely gallery-only: `pageCounterLabel`, `clampGalleryStartIndex`, `imageSaveAffordance`,
`thumbnailAlpha`, `centeredThumbnailScrollOffset`, `toggleOverlayVisible`.

**Files** `ImageZoomState.kt`, `GalleryPagerState.kt`, `FullscreenImageViewer.kt`, new
`ZoomablePagerPage.kt`; `FullscreenImageViewerTest.kt`, `GalleryPagerStateTest.kt` (tests follow
the functions they cover).

**Done when** The existing zoom/pager unit tests pass against the generalised functions with their
assertions intact, not rewritten to fit; the gallery on glass still pinches, pans, double-taps,
gates paging at fit, resets a neighbour's zoom on page change, and survives a rotation mid-zoom.

## S3 — pinch-zoom and pan in the pre-send preview (`P15.9`) · `after S2`

**Goal** `MediaPreviewScreen`'s pager page (`MediaPreviewScreen.kt:205-225`) is a bare
`Box` + `AsyncImage` with no `pointerInput` at all — which is the actual cause of the reported
"zoom, then the screen stops responding": a two-finger touch reaches the `HorizontalPager`'s own
drag recognition with nothing arbitrating it. It adopts `S2`'s zoomable page, keyed on
`PendingAttachment.localId`.

**Files** `MediaPreviewScreen.kt`

**Done when** On glass: two-finger pinch zooms and never wedges the screen; pan works while zoomed
and paging is gated at fit exactly as the gallery is; double-tap toggles fit ↔ 2×; leaving a slide
resets its zoom; a rotation mid-zoom reopens on the same slide. And the preview's own existing
behaviour is intact — the remove badge, the caption, the send FAB, the discard confirm.

## S4 — share the tile and the centring, not the strip · `after S3`

**Goal** `PreviewThumbnailStrip` (`MediaPreviewScreen.kt`) and `GalleryThumbnailStrip`
(`FullscreenImageViewer.kt`) look like one component and are not — see *Where the shared base
stops* above for why the one-strip plan was dropped. Extract only what is genuinely identical:
the centre-the-tile `LaunchedEffect`, currently duplicated **verbatim** in both screens, and the
tile's own treatment — the dim-when-unselected alpha, the clip, the border on the selected tile,
and the click. Everything the two strips actually disagree about (tile size, content padding, key,
image model, click label, touch target, the preview's ✕ overlay) stays at the call site, and the
two `LazyRow`s stay where they are.

**No visual change intended in this slice.**

**Files** New `MediaThumbnailTile.kt`, `MediaPreviewScreen.kt`, `FullscreenImageViewer.kt`

**Done when** Both strips render and behave exactly as before on glass — tap to page, the current
tile bordered and centred, the rest dimmed, the preview's ✕ on the current tile only. The centring
effect exists once. The tile treatment exists once. What remains per-strip is only what genuinely
differs, and a reader can tell which is which without diffing.

## S5 — the ✕ on a staged image sits centred, and its target is honest (`P15.4`) · `after S4`

**Goal** `PreviewRemoveBadge` (`MediaPreviewScreen.kt:445-464`) has
`minimumInteractiveComponentSize()` as its outer modifier inside a fixed 52 dp tile — the same
cause `DocumentChipRow.kt:284-351` already records and solves (a sibling whose `layout{}` reports
`(0, 0)` while placing its real 48 dp at a derived offset). **Read that prior art before deriving
one.** CLAUDE.md's paired rule applies and is checked as a pair, not in sequence: the invisible-box
target *and* moving press feedback back onto the drawn circle are two separate fixes, and one
holding is no evidence for the other. Also resolve the inconsistency `S4` will have surfaced —
preview tiles carry no `minimumInteractiveComponentSize` at all while gallery tiles do.

**Files** `MediaPreviewScreen.kt`, possibly `MediaThumbnailTile.kt`

**Done when** The ✕ glyph is centred in its drawn circle at rest; the drawn circle does not inflate
and the tile does not widen; a tap anywhere in a 48 dp region around it removes the pick; the
ripple paints the circle, never the target's rectangle; a neighbouring tile's tap area is not
swallowed. Both halves demonstrated separately on glass.

## S6 — the viewer's overlay chrome stops fighting the image (`P15.5`) · `after S4`

**Goal** All of it, not the strip alone — widened on glass, ARCH §9 amended to match. The strip
has no backdrop at all (tiles sit straight on the paged image, unselected at
`THUMBNAIL_DIMMED_ALPHA` 0.5), and the close-X and Save fill is `ImageViewerCloseFill` =
`0x1FFFFFFF`, 12% white, which vanishes over a bright photo. The arrows already got
`0x80000000` and a comment saying an arrow can sit over any part of the image — so the split is
real, undocumented, and exactly what tuning half a surface produces. **Judge all four together
against the same photos**; the viewer should read as one surface.

**Inside the overlay, both options.** A real backing (what the prior art points at) or a stronger
alpha. Un-overlaying is **withdrawn** — see `P15.13`. Small enough to build and show rather than
stop over.

**Files** `FullscreenImageViewer.kt`, `Color.kt`/`Theme.kt` (the chrome tokens),
possibly `MediaThumbnailTile.kt` (`THUMBNAIL_DIMMED_ALPHA`)

**Done when** On glass, over a bright photo and a dark one: the strip, the close-X, the Save
button and the arrows are all legible, and read as one family rather than four tunings. The
current tile still reads as current. The chrome still fades out entirely on a tap and cannot be
tapped while hidden. Landscape does not break. The send preview, which shares none of these
tokens' problems, is unchanged.

## S7 — add more pictures from the preview (`P15.3`) · `after S4` · **stop first**

**Goal** `openMediaPreview` (`ChatViewModel.kt:1109`) replaces unconditionally, so a second photo
today means backing out through the discard confirm, losing the caption, and picking the whole set
again. `stage(ComposerRequest(landing = Preview))` is already the single entry point the picker,
the camera and a share all use — so the state change is *append when a preview is open*, and
`PickedFile.kt`'s `addPickedFiles`/`PickedFilesUpdate` is already the append-cap-and-report shape
§7b needs (built for the composer's chip row; mirror or generalise it).

**Two decisions are the user's, taken before code.** (a) Where the affordance lives — note the
thumbnail strip renders only when `picks.size > 1`, so a `+` tile in the strip is unreachable from
a single pick, which is exactly the camera "take another" case ARCH calls the sharpest. (b)
Whether it offers the camera as well as the photo picker.

Three things to settle in the same slice: appending must not disturb `captionFocusPending`;
`currentIndex` must move deliberately (jump to the first new pick, or hold) rather than by
accident; and a batch the 10-cap trims is said out loud, never silently truncated (§7b). One more
to name rather than assume: a *share* arriving while a preview is open would now append too, and
its own text would meet a caption already typed — decide what that does.

**Files** `MediaPreviewState.kt`, `ChatViewModel.kt`, `MediaPreviewScreen.kt`,
`MediaPreviewStateTest.kt`

**Done when** The affordance and the camera question are the user's calls, taken before code. Unit
tests cover append, the cap's overflow count, index movement and focus preservation. On glass: add
from a single-pick preview and from a bundle; add by camera if that was chosen; the caption
survives; adding past 10 refuses out loud and keeps the first 10; the send FAB's count badge
follows.
