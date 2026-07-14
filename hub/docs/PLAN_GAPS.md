# Plan gaps — working list

**What this doc is:** the open findings from the 2026-07-13 cross-doc review of [JARVIS_APP_ARCHITECTURE.md](JARVIS_APP_ARCHITECTURE.md) (ARCH), [JARVIS_APP_IMPL.md](JARVIS_APP_IMPL.md) (IMPL), [JARVIS_APP_CHECKLIST.md](JARVIS_APP_CHECKLIST.md) (CHECK) and [APP_CHANNEL_PLAN.md](APP_CHANNEL_PLAN.md) (CHAN).

**How it is used:** each gap is discussed, written into the real docs, and then **deleted from here** — not ticked off. Only open items live in this file, so its length is the size of the remaining work. When it is empty, it goes.

Nothing here is a decision, and nothing here is a record. The docs above hold the decisions; git holds the history. A resolved gap kept around as `[x]` would be a third copy of both, which is the failure this review exists to remove.

**Legend:** `[ ]` open · `[~]` under discussion

---

## Duplication — copies that will drift (two already have)

### [ ] G25 — the duplication ledger

The pattern the docs already use well elsewhere is **cite the section, don't restate it** (IMPL M4's "Not hold-and-slide (§10)"; M5's "(architecture §5)"). Ranked by drift risk:

| # | Duplicated | Where | Status |
|---|---|---|---|
| 1 | Bot API surface + contract facts | ARCH §5 ↔ CHAN | ~~drifted~~ — **fixed**; CHAN now carries a digest marked non-canonical |
| 2 | Sync-point table + build order | IMPL ↔ CHAN | ~~drifted~~ — **fixed** with G11; IMPL owns it, CHAN links |
| 3 | Unread rules (monotonic write, newest-id grouping, dismissal writes nothing) | ARCH §6c ↔ IMPL M3 ↔ IMPL M10 | 3 copies, verbatim in places |
| 4 | Block taxonomy + composition rule | ARCH §5 ↔ IMPL A1's contract notes | **defused, not removed** — ARCH §5 is now explicitly non-normative and CONTRACT.md is generated from the models, so the copies can no longer *drift*; they can still fall out of date |
| 5 | `text` → plain-text notification body | ARCH §4 ↔ ARCH §5 ↔ IMPL M-push | 3 copies, twice within ARCH |
| 6 | Bot-update ack semantics | ARCH §7 ↔ CHAN flag 3 | CHAN now points at ARCH §7 rather than restating — **fixed** |
| 7 | Outbound media notifications (open item) | ARCH §7 ↔ CHAN open items | identical. ARCH §7 is *entirely* Track B items — consider making it a pointer |
| 8 | Theme-token rule | ARCH §9 ↔ IMPL standing bars ↔ CHECK gate | 3 copies; a standing gate legitimately restates, but 3 is where it rots |
| 9 | Single-uvicorn-worker rule | ARCH §4 ↔ IMPL A1 | 2 copies |
| 10 | Per-device read cursor deferral | ARCH §4 ↔ ARCH §10 | twice within ARCH |
| 11 | MVP-vs-deferred bin explainer | ARCH §8 ↔ CHECK | 2 copies of a *rule* |
| 12 | Topology / ASCII diagram | ARCH §2 ↔ CHAN | benign, identical — leave it |

**Untouched pending a separate pass** — the status column is kept truthful only because today's work happened to fix rows 1, 2, 4 and 6 in passing.
