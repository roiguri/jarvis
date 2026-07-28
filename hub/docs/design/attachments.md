# Attachments + voice — invariants

The attachment pipeline end to end: the hub's byte store, the URL the client forms for itself,
the two on-device caches (attachment bytes, Coil's image cache) and the three actions that read
them, and the single audio player. What follows is what must stay true, and what breaks if it
changes — not a walkthrough.

## The hub stores bytes; it understands none of them

**Dimensions, duration, and the blur preview are uploader-computed passthrough, never hub-derived.**
The hub carries `width`/`height`/`blur_preview` (image) and `duration_ms` (audio) exactly as it
receives them and decodes nothing. Two reasons hold this in place, not one: it keeps the hub a byte
store rather than growing an image pipeline, and a blur/decode is CPU-bound — running it here would
put work on the one event loop every SSE stream and the bot long-poll also depend on (§4). All four
are optional, so an uploader that omits one degrades the client to placeholder-then-measure — never
a hard error over a field the hub was never going to compute anyway.

**`filename` is the one field the hub computes itself, and for the opposite reason.** It is captured
straight off the multipart part header (`UploadFile.filename`), never trusted as a caller-supplied
form field, so it can never name something other than the part it rides with. It is display-only —
the file chip's title — never a filesystem path: bytes are always stored under the server-minted
attachment id, and the hub's own sanitiser only trims control characters, bidi-override characters,
and length before it's shown, never anything path-related. The client's sanitiser (below) is the one
that has to treat it as a path.

**The bot side and the device side share one streaming core.** `upload_attachment_core` /
`download_attachment_core` are the actual routes with the auth dependency lifted out, so an agent
uploading through `/bot/v1/attachments` gets the identical streaming discipline a phone gets through
`/v1/attachments` — written once, not twice, with two thin route wrappers choosing the auth.

## There is no `url` on the wire

The client composes `base_url` + `/v1/attachments/{id}` itself; the hub does not reliably know its
own public address, so a `url` field on `Attachment` would have to be guessed at write time and
would go stale the moment the hub is reached by a different path than it was uploaded through.
`GET /v1/attachments/{id}` is gated on a valid device token and nothing else — any attachment id on
the account is fetchable by any of its devices, not just the one that uploaded it. That's safe in
practice because an id is an unguessable 80-bit ULID handed only to the device that made it, not
because the route checks who that was.

## Uploads are streamed, and the hub's own memory never tracks their size

Starlette spools each multipart part to disk past 1 MiB; the hub's own copy (`_persist`) reads and
writes fixed 1 MiB chunks, each write on the threadpool; the fetch side answers through a chunked
`FileResponse`. Nothing in either direction ever holds a whole attachment in process memory. Break
the chunking — read a part whole before writing it, say — and one large upload blocks the single
worker's loop while every open SSE stream and the bot long-poll queue up behind it (§4). This is
asserted, not assumed: a test runs several large uploads concurrently with an open SSE stream and an
open bot long-poll and checks that neither one stalls, and that hub RSS does not track upload size.

## The per-message count cap, and the link to a message, both live at send, not upload

A bare upload has no message yet to count against. A first cut bounded a device's *unlinked-upload
pool* as a stand-in — but an abandoned pick (the app killed mid-compose) leaves orphans that count
against that pool with no GC to clear them, blocking new uploads for a reason that no longer means
anything. The cap and the `attachments.message_id` link both moved to the send transaction, where an
actual list of ids exists to count. The upload route stores bytes and nothing else. The orphan
question this reopened is still open: an uploaded, never-linked attachment is not cleaned up
anywhere today — accepted, since the per-upload size cap still bounds the damage one can do.

## Filling the attachment cache is the download affordance's job alone

Save and Share **read** `attachmentCacheFile`; neither one **fills** it. The reason is narrower than
"consistency": the file chip and the audio cell each check that cache exactly once, in a
`LaunchedEffect` keyed on an id that never changes — the shape that lets a cell be cheap ("check
once, render") instead of watching for arrivals. A second writer racing that one-time check — Save
quietly fetching in the background, say — would turn a latent staleness bug (bytes could in
principle arrive after the check) into a live one (they now routinely do), because nothing tells the
cell to look again. This is why `SaveAction` hardcodes its own fetch step to a stand-in that always
returns failure rather than accepting a real one to inject: there is no safe way to give it one. Share
checks the identical cache before ever offering to run (`selectionAttachmentsPresent`), so a selection
can never look shareable and then fail to be.

## An attachment is promoted into the cache the instant its own upload succeeds — before the send is even attempted

Inside `MessageSender.send`, each part's id is recorded (`recordAttachmentUploaded`) the moment its
upload lands, and — per kind — its bytes follow it into the cache right there: an audio part's own
temp file is *moved* (free; the app made that file), a SAF-sourced document's bytes are *copied*
(the app never owned the SAF location, so a sent document is now stored twice — accepted knowingly),
an image needs neither because Coil already holds it from rendering the queued bubble. This all
happens before the send call that might still reject the whole message. Three consequences follow
directly, not incidentally:

- a retry never re-uploads a part that already has an id — the id itself is the skip signal;
- a message that ultimately **fails to send** can still own real, cached bytes;
- the outbox row is the only thing left pointing at those bytes, which is exactly why `discard`
  releases them only for a `FAILED` row, never a `QUEUED` one (whose upload may still be in flight),
  and never later than the moment the row itself is deleted — there is no later pointer to release
  them from.

## A sent voice note plays back from local disk, forever — the one deliberate exception to "sent bytes may re-fetch"

Every other sent attachment kind (a document, chiefly) accepts a real round trip the first time it's
reopened after sending, because it's large and rarely reopened right away. Voice does not get that
trade: a clip is small (Opus, capped at five minutes) and near-certain to be tapped within seconds of
being sent, so the round trip would be the most visible, most-repeated case of a tap that looks slow
for no reason. The promotion above is what makes this true without a special case in the cell itself
— the confirmed cell's ordinary cache-first check simply finds the bytes already there and never
fetches. The promotion is best-effort: a failure (disk full, a cross-volume rename error) is
swallowed, never fails the send, and the cell falls back to the ordinary fetch path exactly as if
nothing had promoted it.

## The cache is keyed by attachment id as a folder, with the real filename inside it

`FileProvider` reports a shared file's own name to whatever opens it, so a flat cache named after the
id would hand a system viewer something like `att_01k…` instead of the real filename. The folder
supplies the uniqueness a bare filename can't, which is what lets the file inside it keep its real
name. The sanitiser is the real work, because that name is untrusted, externally supplied text
headed straight into a filesystem path: keep only the last path segment (no separator can nest or
escape), strip control and bidi-override characters, refuse an empty result or `.`/`..` outright
(the two names a filesystem reads specially, not just oddly), then truncate at a **UTF-8 byte**
budget — never a UTF-16 character count — always on a whole code point so a truncated emoji can't
produce a byte sequence nothing can decode. Every one of those steps is proved rather than trusted:
`attachmentCacheFile` asserts the sanitized result's parent is still the folder it started in, so a
name that ever slipped past the sanitiser surfaces as a crash, never a silent escape onto a path
outside it.

## Copy, Share and Save each refuse rather than degrade, and their enablement rules are deliberate, non-identical mirrors

§7b: none of the three may quietly do less than the selection it was handed asked for.

- **Copy needs every selected message to contribute text** — an ALL. One uncaptioned photo in a
  selection used to silently vanish from the clipboard export instead of blocking Copy.
- **Save needs every selected message to carry an attachment** — the true mirror, also an ALL. A
  text-only message riding along would otherwise vanish from what actually lands on disk, with no
  trace.
- Neither could be an ANY ("something in the selection qualifies"): that reads like the same rule
  but is strictly weaker, because it lets the one message that *doesn't* qualify ride along and
  disappear silently — precisely the failure both rules exist to remove.
- **Share asks a third, independent question: coherence, not presence.** A selection may not mix a
  media message with a stand-alone text message, because a share receiver reads `EXTRA_TEXT` as the
  caption *for* the media it rode in with — a separate text message would arrive claiming to
  describe a photo it never did.
- Save and Share both also refuse when any attachment in the selection isn't already local — read
  from the same cache the section above describes, and computed **once** into a single value both
  derive from, not as two checks that could quietly drift apart. Two copies of "is everything here?"
  is two things to get wrong, in a rule whose entire job is that the button never promises what the
  disk cannot deliver.
- A completed Save reports honestly: three of five saved is said as three of five, never rounded to
  a flat success or a flat failure, and only a fully successful batch may disable the button again —
  a partial failure with no way back in is the dead-affordance trap this whole rule exists to close.

## One clip plays at a time, and the rule lives outside the Compose tree

`AudioPlaybackController` sits in `AppContainer`, instantiated `by lazy` at the same tier as the
attachment file downloader and image loader — never a `ChatViewModel` field, never state owned by
the cell itself. A `LazyColumn` row (and the cell inside it) can be discarded and recreated by
scrolling while its clip is still playing, and only something living outside the Compose tree
survives that. It wraps exactly one live `MediaPlayer`, so starting playback on one attachment stops
whatever was playing for another *structurally* — there is only one instance to hold — not by a rule
the controller has to remember to enforce.

## Voice playback is download-first

Tapping play with nothing cached fetches the whole clip before playing it, never streams mid-fetch —
clips are small and the simpler machine is the right one. `MediaPlayer` (platform, no dependency)
was chosen deliberately over Media3/ExoPlayer: everything the design needs — play/pause/seek,
elapsed/total, one clip at a time — decodes Opus-in-OGG nine API levels below this app's floor, and
Media3's real advantages (background and lock-screen control via a `MediaSessionService`) answer
nothing here, since background/lock-screen playback is itself a deferred feature (§10) — which is
the tell that Media3 buys exactly the half MVP does not want yet. Playback **pauses**, never
releases, when the app backgrounds, off the same foreground-only lifecycle hook that already drops
the SSE connection — so a clip resumes exactly where it was left rather than looking like nothing
ever played.

## Nothing evicts these caches, and both sides carry that debt on purpose, not by oversight

The on-device attachment-bytes cache (`attachment_files/`) is unbounded: a downloaded file, a
downloaded voice note, and a copied sent-document all accumulate there for the life of the install,
with no cap and no LRU — only Coil's own image cache is bounded (~256 MB). The only eviction planned
for either is a future manual "clear cache." The hub carries the same shape of debt on its own side:
an uploaded attachment that a message never links (an abandoned pick, a killed app) is never swept —
the per-upload size cap is the only bound today, and a reaper is future ops work, not tracked to a
phase. Both are accepted, and both are recorded here rather than found later as a surprise.
