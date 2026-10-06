# P15.6 — the image editor in the send preview (rotate · crop · draw)

Scaffolding for one bin; deleted at its close. Style: Claude Design `Jarvis Chat - Attachments.dc.html`, the **Image editor** screen. **No contract change and no hub change**: an edited photo is a new JPEG the app writes, and it rides the existing image upload exactly as a camera capture does, with width, height and blur preview recomputed from the new bytes by the existing uploader-side code. **No new dependency**: `ImageDecoder` (minSdk 35), `Bitmap`/`Canvas`, Compose.

Every slice ships honest on its own: a tool that does not work yet is **not drawn** in the tool row.

## P15.6.0 — the bin is scoped in the docs · `independent`
- **Goal:** ARCH §9 Stage 15 carries P15.6's decisions: the editor works one photo at a time; **edits are a spec re-applied to the original pick**, so re-editing is lossless and Revert returns the original exactly; Done renders a JPEG (quality 90) off the main thread, its longest side capped at 4096 px — decoded at that size, never at full resolution, so a 50 MP photo cannot exhaust memory; the spec lives on the preview's ViewModel state and is not persisted, like the rest of the preview. The checklist marks `P15.6` in progress.
- **Files:** `docs/JARVIS_APP_ARCHITECTURE.md`, `docs/JARVIS_APP_CHECKLIST.md`
- **Done when:** both docs state it; its own `docs` commit before any code.

## P15.6.1 — edit → rotate → Done, end to end · `after P15.6.0`
- **Goal:** the pencil in the preview's top bar (42 dp drawn, 48 dp target, dark chrome) opens a full-screen editor on the current pick: Cancel · Done, the photo on the scrim, a tool row holding **Rotate only**, with Rotate left / Rotate right. Done renders the edited JPEG into a new `edited_images/` staging file (`stagedAttachmentFile`, plain `file://` path, so `isAppOwnedFile` is true) and swaps that pick's `uri`/`mimeType`/`width`/`height`/`sizeBytes`. The original `PendingAttachment` is held beside the pick so the next edit starts from it. The slide, the strip thumbnail (with the **edited** mark) and the sent bubble all show the edited bytes. Re-editing replaces and deletes the previous edited file. The render never runs on the main thread.
- **Files:** `ui/chat/attachments/{ImageEdit,ImageEditorScreen,MediaPreviewScreen,MediaPreviewState}.kt`, `data/attachments/EditedImageRenderer.kt`, `ui/chat/ChatViewModel.kt`, `ui/chat/ChatScreen.kt`; tests for the edit spec (quarter turns, output dimensions), preview-state apply/replace, and the renderer's file naming and replacement. `docs/design/attachments.md` gains the edited file's ownership and lifecycle.
- **Done when:** a rotated photo sends rotated and the hub stores the new dimensions; re-editing starts from the original; rotating the phone mid-edit keeps the edit; tests green.

## P15.6.2 — Cancel asks, Revert undoes · `after P15.6.1`
- **Goal:** Cancel with unsaved changes raises **Discard edits?** (Keep editing / Discard, the shared `ConfirmDialog`); with no changes it just closes. **Revert** appears only when the spec isn't the identity, and resets it to the identity. Done on the identity restores the original pick and deletes the edited file.
- **Files:** `ui/chat/attachments/{ImageEditorScreen,ImageEdit,MediaPreviewState}.kt`, `ui/chat/ChatViewModel.kt`, tests.
- **Done when:** each path behaves as above; Revert + Done leaves no file in `edited_images/`.

## P15.6.3 — Crop · `after P15.6.1`
- **Goal:** the Crop tool, which becomes the editor's default: a frame over the whole photo with the outside dimmed, four corner handles and four edge handles (drawn small, **48 dp targets with press feedback moved back onto the drawn mark: the CLAUDE.md pair rule**), the whole frame draggable, a thirds grid only while dragging, aspect chips **Free · Original · Square** (a locked aspect hides the edge handles), and **Reset** only when the crop has changed. The crop is held in the rotated frame and turns with the photo. Done renders the crop.
- **Files:** `ui/chat/attachments/{ImageEdit,ImageCropOverlay,ImageEditorScreen}.kt`, `data/attachments/EditedImageRenderer.kt`, tests for crop drag math (each handle, minimum size, locked aspect, clamping) and crop-under-rotation.
- **Done when:** a cropped photo sends cropped; the math tests cover every handle; on glass every handle grabs at 48 dp and presses on its mark.

## P15.6.4 — Draw · `after P15.6.1`
- **Goal:** the Draw tool: freehand strokes, six swatches drawn from existing palette tokens (`Background`, `Ink`, `Accent`, `Destructive`, `Success`, `Warning`), three sizes (S/M/L), Undo/Redo (dimmed when empty). Strokes are stored in the upright photo's normalised space, so a later rotate or crop carries them. Stroke width scales with the photo, so a thick line is thick at any resolution. Done renders them.
- **Files:** `ui/chat/attachments/{ImageEdit,ImageDrawLayer,ImageEditorScreen}.kt`, `data/attachments/EditedImageRenderer.kt`, tests for point mapping under each rotation, undo/redo, and stroke scaling.
- **Done when:** a drawn photo sends with its strokes where they were drawn, including after a later rotate or crop.

## P15.6.5 — landscape · `after P15.6.3, P15.6.4`
- **Goal:** the editor in landscape: the tool row becomes a side rail and the tool controls stack beside the photo, so the photo keeps most of the screen. The mock has no landscape frame, so this is judged on glass.
- **Files:** `ui/chat/attachments/ImageEditorScreen.kt`
- **Done when:** every tool is usable in landscape on the phone, and rotating the phone mid-stroke or mid-crop loses nothing already committed.
