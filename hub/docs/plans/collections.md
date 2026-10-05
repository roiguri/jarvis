# M18 — the collections app (`P25.40`)

Scaffolding for one bin; deleted at its close. Contract: the agent handoff (`gateway/apps/collections.py`, Track B `B11` — **already in prod**). Style: Claude Design `Jarvis Collections.dc.html`. **Mock owns style, payload owns data.** Where they differ the payload wins: `set_status` is `update_item {"status"}`; home arrives sorted by name and is drawn in arrival order; items arrive in display order and are grouped, never re-sorted.

Every slice ships honest on its own: a control that cannot yet write is **not drawn**, so each intermediate screen must read as complete without it — the same shape the archived (read-only) collection already has.

## M18.0 — the bin is scoped in the docs · `independent`
- **Goal:** ARCH §9 carries the reasoning (first app write; `P25.2`'s confirmation question answered for this app by the agent's split — item writes direct, collection-level and schema in chat); checklist `P25.40` becomes bin `M18`, with `B11` (the agent's `collections`) ticked as shipped to prod.
- **Files:** `docs/JARVIS_APP_ARCHITECTURE.md`, `docs/JARVIS_APP_CHECKLIST.md`
- **Done when:** both docs state the scope; its own `docs` commit before any code.

## M18.1 — the tile appears and home is real · `after M18.0`
- **Goal:** `collections` in `AppCatalog` (`ic_app_lists`, through the shared `AppHeader`), `CollectionsDto.kt` with **the home summary and its envelope only** (the schema, item and collection shapes arrive with the slice that first reads them), home rows (name · `N open` or `N items` · updated relative) **that are not tappable and draw no chevron** — a row that looked pressable and opened nothing would be a §7b lie — archived behind the toggle, the shared loading / didn't-answer / error notices. `fake_agent` declares all five entries and **answers `home` only**; its collections fixture covers every schema shape: open/done + sections, custom states + money, `closed: []`, no status + tags/rating/choice/date, empty, archived.
- **Files:** `ui/apps/AppCatalog.kt`, `data/apps/CollectionsDto.kt`, `ui/apps/collections/{CollectionsScreen,CollectionsViewModel,CollectionsFormat}.kt`, `scripts/fake_agent.py` (+ `fake_agent_collections.py`), tests for DTO parse, format, VM.
- **Done when:** the tile opens against `fake_agent`; home draws in payload order; archived toggle hides/shows; all three failure states reachable; `collections normal|empty|archived` switches the fixture.

## M18.2 — the collection screen, read-only · `after M18.1`
- **Goal:** one schema-driven screen: header + sub, archived banner, Open/Closed tabs only when status is on and `closed` non-empty (each tab named for its single state, else `Open` / `Closed`), tag filter row only when a `tags` field exists, section headings only when `sections`, rows with only the schema's fields (url chip → browser, drawn as its host with an ellipsis cap and the arrow always visible, `Link` when no host reads, money right-aligned, rating, choice, date, number, text, tags), custom-state label chip, done-and-struck rows for open/done, every empty state. **No checkbox yet.**
- **Reuse first, for every UI element:** before building one, search the tree for an existing equivalent and use it — candidates include `SegmentedSwitch` (Open/Closed), `TabRail` / `AppChipStrip` (tag row), `StatusChip` / `AppPill` (state label, choice), `AppNotice`, `AppHeader`. Where the nearest match is app-local or close-but-not-quite, make it shareable by `apps.md`'s two tests (a generic primitive → `ui/components/` on sight; app chrome → `ui/apps/` on a second caller) rather than writing a third copy. A promotion is its own commit, before the slice that first uses it. **The same rule holds for every later slice** (sheet, toast, input, confirm).
- **Built:** home rows are tappable and open the collection **inside the app** (the opened collection is the ViewModel's state and back walks out of it before it leaves the app, as memory's folders do). Coming back re-reads home **without blanking it**; a failed re-read changes nothing. The DTO carries `collection`'s header, schema (`fields[name,type]`, `status`, `sections`) and items (`item_id`, `title`, `section`, `status`, `closed`, `fields` as raw JSON decoded per schema type by `decodeFieldValue`) — **`notes`, `position`, `created_at` and a choice field's `options` are left for the sheet slice that first reads them.** A `url` is drawn when it is `http` or `https` and never under any other scheme. Open/Closed is `SegmentedSwitch`, as in travel and fitness. The collection header wears the app's icon like every other app level, with the collection's name as its title. `not_found` from the agent is a "This collection is gone" notice with a way back, matched on the agent's code since the hub's own unknown-app and unknown-entry 404s are failures. `fake_agent` answers `collection` and `collections drop <id>` removes one from home and the detail so a stale home hits `not_found` on tap.
- **Files:** `ui/apps/collections/{CollectionScreen,CollectionRows,CollectionsContent,CollectionsFields}.kt`, VM + tests; promoted before the slice: `AppChipStrip` (from travel's chip strip) and `AppFilterChip` (from the day tags' chip).
- **Done when:** every fixture shape renders on glass as the mock draws it, minus the checkbox; grouping matches arrival order; each new element is either an existing shared component or a reasoned new one, listed in the slice's summary.

## M18.3 — the detail sheet, read-only · `after M18.2`
- **Goal:** tap a row → `BottomDrawer` sheet: the item's title as the drawer's heading with the kicker (collection · section) under it, added/edited meta, status as a read-only chip, the fields table, full notes, and the line **"Edits happen in chat — just tell Jarvis."** An archived collection's sheet says "Archived collection · read-only". **No status buttons, no delete yet**, and the footer line changes in the slice that adds the buttons, since until then nothing on the sheet edits. The DTO gains `notes`, `created_at` and `updated_at`, which the sheet is the first to read (`position` and a choice field's `options` stay out). The open item is the ViewModel's state and is replayed across process death; an answer that no longer has the item closes the sheet; back closes the sheet, then the collection.
- **Files:** `ui/apps/collections/{CollectionItemSheet,CollectionsSheet}.kt`, the row's tap in `CollectionRows.kt`, VM + tests.
- **Done when:** every field type and long multi-line RTL notes render in the sheet.

## M18.4 — the first write: status · `after M18.3`
- **Goal:** `AppQueryClient.post()`; `update_item` with `changes={"status":…}`. The checkbox on open/done rows (48 dp target, moved ripple, row lingers before leaving the tab), one button per state in the sheet (current highlighted; the sheet's edit-hint line is reworded then, since status is no longer chat-only), toast with Undo, refetch after every write. Errors: `not_found` → refetch + toast; `invalid_request` → its message as a transient toast; else a generic failure. Archived stays read-only. `fake_agent` answers `update_item`.
- **Files:** `data/apps/AppQueryClient.kt`, collections VM/rows/sheet, `fake_agent`, tests (post wiring, changes encoding, error mapping, VM).
- **Done when:** toggling and sheet status round-trip locally; Undo restores; a forced `not_found` and `invalid_request` each show the right toast.

## M18.5 — quick-add · `after M18.4`
- **Goal:** the bottom input (`Add to <name>`), Add button only with a draft, Enter submits; on a sectioned collection a **Section chip row** above the input (shown while there is a draft or a section is picked) — the collection's sections in arrival order plus `None`, defaulting to `None`; `quick_add` sends `section` only when one is picked and never on an unsectioned collection. After the add: switch to Open, scroll the new item into view and flash it briefly, toast `Added to <section or collection>`. Hidden on archived.
- **Files:** collections screen/VM, `fake_agent`, tests.
- **Done when:** an add with no section lands under the unsectioned group, an add into a section lands at that section's end, the new row is scrolled to and flashed, and the home count moves.

## M18.6 — delete · `after M18.4`
- **Goal:** Delete item in the sheet → inline Keep/Delete confirm → `delete_item`, sheet closes, toast. Hidden on archived.
- **Files:** sheet/VM, `fake_agent`, tests.
- **Done when:** a delete round-trips locally and the item leaves the list and the count.

## Close
Staging against the real agent's `collections` (`jarvis-deploy-stage`) — the first write through the real relay, and the first time the client meets the real payload rather than `fake_agent`'s copy of it. Invariants that outlive the bin go into `docs/design/apps.md` under *The collections app*.
