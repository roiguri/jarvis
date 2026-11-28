# Attachments + voice — invariants

The attachment pipeline end to end: the hub's byte store, the URL the client forms for itself,
the two on-device caches (attachment bytes, Coil's image cache) and the three actions that read
them, and the single audio player. Then, at the end, **where a voice note's bytes come from in the
first place** — the recorder, its gestures, and the platform behaviour that constrains them. What
follows is what must stay true, and what breaks if it changes — not a walkthrough.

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

## The send moves what the app owns and copies what it does not, and that is a correctness rule

Bytes arriving from another app's share are copied into `shared_streams/` on receipt — the grant
that came with them dies with the sending app's task and cannot be persisted, so there is no other
way to still be allowed to read them when the send finally uploads. `SentFileCache.promote` then
**moves** them into `attachment_files/` once the upload lands, rather than copying: the app wrote
that file, so there is no second owner to leave a copy for.

**The reason this is not merely thrift is `discard`.** `MessageCache.discard` releases a failed
message's bytes by *uploaded id* — `attachmentCacheFolder`, nothing else. A left-behind share copy
is therefore unreachable to it: discarding a failed shared-file message would free the cache copy
and orphan the share copy for the life of the install, in a cache with no eviction. Moving leaves
exactly one local copy, and it is the one `discard` knows how to release.

A SAF pick is the opposite case and still copies. The app never owned that location, so its bytes
can only be read and duplicated — which is why a sent SAF document is knowingly stored twice, and
why the guard is `isAppOwnedFile` (a `file://` path this app wrote) rather than a kind or a
producer. A move that fails falls back to the copy: the rename not happening means the source is
still there to read.

**This is why a staged share holds a plain path rather than a `FileProvider` URI.** `FileProvider`
exists to hand a URI to *another* app, and nothing hands a staged share out — so `shared_streams`
is deliberately absent from `file_paths.xml`. Owning the bytes outright is what makes the move
expressible at all; `camera_captures` keeps its entry because the camera app writes into it.

## A shared `audio/ogg` is promoted exactly like a recorded take, and it has to be

`MessageSender` branches on **kind**, and `attachmentKindForMime` reads `audio/ogg` as `audio` —
so a shared clip goes to `RecordedAudioCache.promote`, not to `SentFileCache`. That is the same
move, guarded the same way (`isAppOwnedFile`), and it is correct: the app copied those bytes in, so
it owns them exactly as it owns a recording, and moving them leaves the clip playable from disk
with no orphan behind.

This became true when a staged share started holding a plain path. While it carried a
`FileProvider` `content://` URI the guard read it as somebody else's, so nothing was promoted and
the share copy was stranded after every send — the same unreachable-copy bug the section above
describes, reached by a different route. **The lesson is that the ownership guard, not the kind, is
what decides**, and both promoters now ask the same question.

## Nothing evicts these caches, and both sides carry that debt on purpose, not by oversight

The on-device attachment-bytes cache (`attachment_files/`) is unbounded: a downloaded file, a
downloaded voice note, and a copied sent-document all accumulate there for the life of the install,
with no cap and no LRU — only Coil's own image cache is bounded (~256 MB). **`shared_streams/` no
longer accumulates sent shares** — a successful upload moves them out (above) — but it still holds
a share whose send never got that far: one abandoned before the message was sent, or discarded
while its upload had not yet landed. `discard` releases bytes by uploaded id, so it cannot reach
those either. Bounded by how often a share is abandoned rather than by anything watching it. The only eviction planned
for either is a future manual "clear cache." The hub carries the same shape of debt on its own side:
an uploaded attachment that a message never links (an abandoned pick, a killed app) is never swept —
the per-upload size cap is the only bound today, and a reaper is future ops work, not tracked to a
phase. Both are accepted, and both are recorded here rather than found later as a surprise.

## An edited photo is a copy the app owns, rendered from an original it keeps

The editor never changes a pick's bytes in place. Done renders the spec from the pick's
**original** into a new JPEG under `edited_images/` (a plain `file://` path, so `isAppOwnedFile`
is true) and swaps that copy into the same pick — same `localId`, so the carousel, the strip and
the zoom map never see it move. The original stays on the preview state beside it, and every later
edit renders from it again; that is what makes a second edit lossless and the identity an exact
restore rather than a re-encode.

**Who deletes a copy follows from who can still reach it.** A copy that a re-edit or a restore
supersedes, a pick removed from the preview, and every copy on a discarded preview are deleted at
once: nothing will ever point at them again, and this cache has no eviction. A **sent** copy is
kept, for the reason a camera capture is — it is what the queued bubble draws and what a retried
upload reads — and it then carries the same unbounded-cache debt the section above records. Its
**original** goes the other way once the send is staged: nothing reads it any more, so when the app
wrote it (a capture, a copied-in share) it is deleted, and a `content://` original is left to its
owner. A render that lands after its pick has left the preview deletes its own output rather than
writing it into a preview that no longer has the slot. JPEG has no alpha, so a transparent source
is flattened onto white rather than left to encode as black.

## The editor's spec has three frames, and the render applies them in one order

**Strokes are held on the upright photo, the crop on the turned one.** A stroke is a list of
fractions of the upright photo, so a later turn or crop carries it along; the crop is a window onto
the photo *as turned*, because that is the frame the user drags. So the render is fixed at
**strokes, then turn, then crop**, on the photo decoded at the output cap. A stroke's width is a
fraction of the shorter side, the same formula on screen and in the render — that equality is what
"what you drew is what is sent" rests on, and nothing tests it but glass.

**Every crop is built on a 1e-5 grid** (`CropRect.snapped`). Turning a dragged window re-derives two
sides by subtraction; off the grid, right-then-left lands a float step away, the editor then thinks
a photo turned away and back has changed, and the discard question names a crop nobody touched.
Clamps inside the drag math must tolerate a window sitting one grid step past an edge.

**The editor's touches are geometry the platform does for it, and two layouts depend on that.** The
draw layer lives *inside* the photo's rotating layer, sized to the upright photo: Compose hands a
transformed layer its touches in its own coordinates, so a finger on the turned photo is already a
point on the upright one — map it by hand as well and every stroke lands rotated. The crop overlay
reaches 24 dp past the photo so each handle's 48 dp target is whole, and that reach must stay
**inside the overlay's parent**: a child past its parent's bounds is not reliably hit-tested, which
is why the stage keeps its edge room inside its own box rather than as outer padding. And the
editor is drawn over the preview in the same tree, so its root takes every touch itself — without
that, a tap on empty editor space reaches the send button underneath.

## A video is a `file` the app draws as media, cut and played by Media3

**The type decides, never the kind.** A video stays `kind: "file"` on the wire (ARCH §5); the app
draws it as media — preview slide, video cell, player — because its mime type is `video/*`, and so
does the agent's router. One helper (`isVideoMime`) is the rule everywhere the app asks, so a
caller that tested `kind` instead would quietly put a video back in the chip row.

**A video's passthrough is read when it is picked, not when it uploads.** Size, length and a
`blur_preview` from a frame come off the file at pick time (and again after a trim), ride the
`PendingAttachment`, and the upload sends them as they are. That is the opposite of an image,
whose blur is made at upload so a pick costs nothing — a video needs a frame for its poster the
moment it is staged anyway, and opening it twice would be the waste.

**The cut starts exactly where the handle is.** `VideoMedia.trim` hands the range to Media3's
`Transformer`, which re-encodes the whole cut. So the editor never snaps — any frame is a valid
start on any video — and must not reintroduce keyframe snapping: a lossless copy can only start on
a keyframe, a phone video can carry as few as two, and that is what made the start handle work on
one video and sit still on the next. A whole re-encode takes long enough that Done shows the
cut's progress, not just a spinner. Media3's trim optimisation (re-encode to the next keyframe,
copy the rest) is deliberately not used: it is an experimental API — ARCH §9, `M12`. The size the editor shows
is an estimate (bytes ∝ duration) held under the cap with a 5% margin; a cut that still lands over
the cap is refused at send by the same pre-check every pick goes through, never uploaded to fail.

**Playback is ExoPlayer, one per surface, released with it.** The range a trim editor plays is
held by seeking, not by a clipped media item, so dragging a handle moves the playhead without
re-preparing the player. The platform `MediaPlayer` is not used for video: it re-anchors its clock
to the audio once audio starts, which replays a video's first moments on every first play.

**A trimmed video is an app-owned copy, exactly like an edited photo** — `trimmed_videos/`, the
original kept beside it, every trim cut from the original, superseded and removed cuts deleted, a
sent cut kept and its app-written original let go. The rules in the edited-photo section above
apply as written; only the directory differs.

**In the thread a video sits wherever a photo would.** A message's photos and videos are one
media list, in wire order: two or more make one grid, and a tap on any tile opens one viewer that
pages through all of them. A video page plays on its own; a photo page zooms. Nothing may give
video a viewer of its own again — the grid folds everything past its fourth tile behind `+N`, and
only a viewer that pages through every item reaches what is folded there. A video page downloads
and builds its player only once it is the page the viewer settles on, so swiping past a video
neither spends its bytes nor holds a player open.

**Playback is download-first.** A video plays from the attachment cache, where a sent video
already is (a sent `file` is promoted there on upload); otherwise the player fetches the whole
file, counting its bytes, before it plays — never a partial stream.

---

# Recording a voice note — invariants

Where those bytes come from. Everything above is about handling bytes that already exist; this is
about producing them. Each rule below was paid for — the alternative was built, or nearly built, and
broke on a real phone.

## The platform lies about failure

**`MediaRecorder.stop()` does not throw when the audio session underneath it is gone — it blocks
forever.** The OS tears the session down when the app leaves the foreground; a `stop()` arriving
after that hangs, leaving `AudioFlinger: session id … not found` as the only trace, and nothing after
the call ever runs.

This is the most expensive fact in this subsystem, because it defeats the obvious defence:
`VoiceRecorder.stop()` catches `RuntimeException` and treats it as a hard failure — *delete the file*
— and that catch is never reached. So:

- **A take must be stopped while its session is still alive.** That is why leaving the app stops the
  take from `ON_PAUSE`, not `ON_STOP`: by `ON_STOP` the session can already be gone. Moving this
  later reintroduces a permanent hang.
- **Do not bound it with a timeout instead.** A timeout converts a hang into a file the encoder never
  finalised, and an unplayable take is worse than a stopped one. Considered and rejected.
- **A hung `stop()` poisons every later one.** State never advances, so the next `stop()`/`cancel()`
  passes the same guard and hangs too. No recovery within the process.

The symptom is not a crash — it is a take that cannot resolve, and a send attempt then clears the
locked bar as though it worked while nothing is ever uploaded.

## A take outlives the composition; a finger does not

**The recorder, the locked state and the elapsed clock live on `ChatViewModel`.** A locked take
survives rotation only because of this; when they lived in the composition, rotating destroyed the
recording. Proven with a real destroy-and-recreate mid-take, against the resulting note's own
duration.

The split cuts both ways:

- **Drag offsets and "a gesture is active" belong to the composition** and *should* die with it. A
  finger cannot survive a rotation, and Android delivers the pointer cancel before tearing the window
  down, so an unlocked hold ends through the ordinary release path.
- **The encoder cannot be handed across scopes mid-take**, so the recorder starts from the *first
  press*, not from the lock. Starting it later leaves a window where a rotation strands a running
  encoder nothing owns.
- **Haptics are events, not state** (`replay = 0`): a replaying flow re-fires the buzz on the very
  recomposition a rotation causes.

`onCleared` is therefore the last defence against a leaked encoder — and it cannot be `suspend`,
which is why its cleanup is best-effort. ARCH §7 carries the accepted risk.

## What may guard a send, and what may not

**Never guard a non-idempotent path on a value read through `collectAsState()`.** A composition's
read can lag the write that set it by a frame — enough for a second send. The guards live where the
writes are synchronous:

- **A send claims its take by file identity, not a boolean.** A flag that is set and cleared has the
  same race it was introduced to fix.
- **A release refuses to act on a locked take**, and **cancel/discard refuse to delete a file a send
  has claimed** — which matters because `cancel()` deletes unconditionally from `Stopped`, while a
  send does not move the file to safety until its upload succeeds.

Derived UI state may lag freely; one stale frame on the pause button costs nothing. The rule is about
*decisions*, not rendering.

## One clock, and it measures capture

**`VoiceRecorder` solely owns elapsed time, and elapsed means *active* capture** — paused spans do
not count, so a take paused for an hour and recorded for four minutes still has a minute before the
cap. The failure this prevents is two clocks disagreeing: when the timer and the cap each computed
`now - startedAtMs`, pausing changed neither. Any new consumer reads the recorder's clock rather than
computing its own.

Duration on the wire is measured from the **encoded file**, not the clock — the encoder's startup
latency makes every take read longer than it was.

## Transitions are serialised; reads are not

**A `Mutex` serialises `start`/`stop`/`pause`/`resume`/`cancel`.** Without it two `stop()` calls on
different IO threads both read a stale state and both enter `MediaRecorder.stop()` — reachable by the
cap firing while send is tapped. The mutex is what makes `stop()`'s idempotence real; cancelling a
coroutine does not, since there is no cancellation checkpoint inside the platform call.

Reads (`elapsedMs()`, `maxAmplitude()`) deliberately stay outside the lock; a sample read mid-update
is self-correcting. **That tolerance ends the moment a read informs a decision** — a stray waveform
bar is nothing, a stale read deciding whether a take may be sent is not. ARCH §7.

## Capture stopping is not a send

**Nothing may send a take the user did not send.** The five-minute cap and leaving the app both stop
capture on their own, and both land in the same place: capture stopped, bar up, send and discard
live, nothing uploaded. This is why the cap deliberately does *not* clear the locked state — leaving
it set is what keeps the bar on screen with live controls. Any future stop trigger inherits the rule.

**Leaving the app stops rather than pauses.** A paused `MediaRecorder` still holds the microphone —
the OS privacy indicator stays lit while the user is elsewhere — and a `resume()` after the OS
revoked mic access can throw, which is the delete-the-file path. Stop finalises the bytes first, so
its worst case is a finished take rather than no take.

## The waveform must be able to be wrong

**Bars are driven by real amplitude, and silence must look different from speech** (§7b). A strip
that moves the same whether or not you are talking is decoration impersonating feedback, which is
worse than no strip. Concretely that forbids:

- **Decorative per-bar animation.** The mock's looping bars are for a static picture; here they would
  lie. A bar is frozen history and never re-animates once drawn.
- **Pushing silence while paused.** `maxAmplitude()` reports nothing unless recording, so a paused
  strip holds its last real content. Pausing stops capture; it does not erase what was captured —
  which is why a paused strip **dims** rather than flattens. Scaling heights down crushes real speech
  into the silence floor and reads as blank.
- **Geometry that depends on the width it is given.** When bar width was derived from available
  space, a control leaving the row silently re-laid-out the same samples as fatter bars — which is
  what "the waveform went flat" turned out to be. Fixed geometry, centred, offset floored so a
  too-narrow row crowds rather than drawing off-canvas (Compose clips without complaining).

Sensitivity is honest but poor — the mapping is linear against the platform's full range and ordinary
speech occupies under 3% of it. Improving it is planned (**P14.8**, ARCH §9), bounded by the same
rule: more sensitivity must not become a gain that makes silence look like speech.

Amplitude is sampled off the main thread and discarded as it ages, so the strip is a short rolling
window and **a sent note's shape is not retained.** Drawing a note's waveform later means persisting
the samples first.

## What has no automated coverage, and cannot

The Compose half — rendering, animation, pointer plumbing — has no harness in this repo. What carries
tests is every seam that could be pulled out of it: the drag's three-way outcome, the recorder's
state machine and pause arithmetic, the amplitude-to-height mapping, the poll-to-bar folding, and the
ViewModel's orchestration.

**So the on-glass pass is the only instrument for a whole class of defect here.** Two real bugs — the
flat waveform, and bars stretching in landscape — were invisible to the tests and to logcat, and were
found by looking.
