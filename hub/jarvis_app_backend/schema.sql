-- The frozen baseline schema — version 0 for the migration runner (db.py). A
-- table nothing reads is a claim the schema can't cash, so a table lands here
-- only when something first reads it. This file is not edited to change the
-- schema: once the runner is live a change is a migration under migrations/,
-- applied on top of this baseline, and an existing database is carried forward
-- rather than rebuilt from this script.

-- One user for now: a row, not a constant, so a second person is additive
-- rather than a rewrite.
CREATE TABLE IF NOT EXISTS users (
  user_id        TEXT PRIMARY KEY,
  display_name   TEXT,
  password_hash  TEXT,
  created_at     TEXT NOT NULL
);

-- token_hash is the credential lookup key; device_id is a prefixed ULID
-- minted by the caller, not the schema. No `fcm_token` (nothing yet sends a
-- push, and a push registration belongs in its own table) and no
-- `expires_at` (a column nothing ever writes, for a feature that does not
-- exist).
CREATE TABLE IF NOT EXISTS devices (
  device_id      TEXT PRIMARY KEY,
  user_id        TEXT NOT NULL REFERENCES users(user_id) ON DELETE CASCADE,
  token_hash     BLOB NOT NULL,
  device_name    TEXT,
  created_at     TEXT NOT NULL,
  last_seen_at   TEXT,
  revoked_at     TEXT
);

CREATE INDEX IF NOT EXISTS idx_devices_user_id ON devices (user_id);
CREATE UNIQUE INDEX IF NOT EXISTS idx_devices_token_hash ON devices (token_hash);

-- id is the sync cursor: AUTOINCREMENT so a value is never reused once a row
-- is gone. client_msg_id UNIQUE makes "same key, same message" a constraint
-- the database enforces rather than a convention a retry can slip past —
-- and SQLite treats every NULL as distinct under UNIQUE, so the many
-- messages with no client_msg_id (nothing the client sent) never collide
-- with each other or with a repeat of themselves.
CREATE TABLE IF NOT EXISTS messages (
  id            INTEGER PRIMARY KEY AUTOINCREMENT,
  client_msg_id TEXT UNIQUE,
  role          TEXT NOT NULL,
  text          TEXT,
  blocks        TEXT,
  meta          TEXT,
  client_ts     TEXT,
  delivered_at  TEXT,
  created_at    TEXT NOT NULL,
  updated_at    TEXT NOT NULL
);

-- The agent's inbox: the hub's queue of updates it long-polls via
-- GET /bot/v1/updates. id is the offset key — server-monotonic (AUTOINCREMENT,
-- never reused), same discipline as messages.id. There is no `acked` column:
-- a poll at offset=N acks everything below N by DELETING it, so the offset is
-- the entire ack state and the durable receipt lives on messages.delivered_at.
-- type is "message" (the frozen message a client send produced, for the agent
-- to run a turn against) or "action" (a validated tap, carrying the block's
-- kind and callback_id so the agent can route and resolve it).
CREATE TABLE IF NOT EXISTS bot_updates (
  id       INTEGER PRIMARY KEY AUTOINCREMENT,
  type     TEXT NOT NULL,
  payload  TEXT NOT NULL
);

-- One row per uploaded blob (architecture §5: attachments are bytes,
-- referenced by id). id is a prefixed ULID minted by the caller, not the
-- schema, same discipline as devices.device_id. Bytes only, owned by
-- device_id — except a bot upload has none: the agent authenticates as one
-- static token, not a per-row identity (auth/agent.py), so there is no
-- device to reference and device_id is NULL. NULL is what "belongs to the
-- agent" means for the ownership check a bot send runs over its own
-- attachment_ids, the same way a specific device_id is what "belongs to
-- this device" means for a client send. message_id and position start NULL
-- (an upload precedes the send that will reference it) and are set
-- together, in the same transaction as the send that links it, from the
-- id's index in that send's attachment_ids — the row it points at is never
-- re-created, so CASCADE is the correct cleanup if a message ever is.
-- position exists because a read must serve attachments back in the order
-- the user arranged them in the composer, which upload-completion order
-- does not reliably preserve.
CREATE TABLE IF NOT EXISTS attachments (
  id            TEXT PRIMARY KEY,
  device_id     TEXT REFERENCES devices(device_id) ON DELETE CASCADE,
  message_id    INTEGER REFERENCES messages(id) ON DELETE CASCADE,
  position      INTEGER,
  kind          TEXT NOT NULL,
  mime_type     TEXT NOT NULL,
  size          INTEGER NOT NULL,
  storage_path  TEXT NOT NULL,
  filename      TEXT,
  duration_ms   INTEGER,
  width         INTEGER,
  height        INTEGER,
  blur_preview  TEXT,
  created_at    TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_attachments_message_id ON attachments (message_id, position);

-- device_id is the PK, not a surrogate id: a device holds exactly one
-- registration, so a second `register` for the same device is a token
-- rotation, not a second row — the caller's own `ON CONFLICT(device_id) DO
-- UPDATE` is what makes that an upsert instead of a UNIQUE violation.
-- References devices(device_id) ON DELETE CASCADE so a registration never
-- outlives the device it would be tickling; a *soft*-deleted (revoked)
-- device leaves its row in place on purpose — that cleanup is a filter at
-- send time, not a table this cascade ever touches.
CREATE TABLE IF NOT EXISTS push_registrations (
  device_id  TEXT PRIMARY KEY REFERENCES devices(device_id) ON DELETE CASCADE,
  platform   TEXT NOT NULL,
  token      TEXT NOT NULL,
  created_at TEXT NOT NULL,
  updated_at TEXT NOT NULL
);
