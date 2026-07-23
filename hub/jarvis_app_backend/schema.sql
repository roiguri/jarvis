-- Three tables, and nothing else here: a table nothing reads is a claim the
-- schema can't cash. No version column, no schema-version stamp table — a
-- schema change means deleting this file; init_db() rebuilds it from this
-- script on the next start.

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
-- type is only "message" — the one kind the hub enqueues today; payload is the
-- frozen message the agent reads to run its turn.
CREATE TABLE IF NOT EXISTS bot_updates (
  id       INTEGER PRIMARY KEY AUTOINCREMENT,
  type     TEXT NOT NULL,
  payload  TEXT NOT NULL
);

-- One row per uploaded blob (architecture §5: attachments are bytes,
-- referenced by id). id is a prefixed ULID minted by the caller, not the
-- schema, same discipline as devices.device_id. Bytes only, owned by
-- device_id — nothing here yet ties a row to the message that will
-- reference it; a later phase adds that column when something reads it.
CREATE TABLE IF NOT EXISTS attachments (
  id            TEXT PRIMARY KEY,
  device_id     TEXT NOT NULL REFERENCES devices(device_id) ON DELETE CASCADE,
  kind          TEXT NOT NULL,
  mime_type     TEXT NOT NULL,
  size          INTEGER NOT NULL,
  storage_path  TEXT NOT NULL,
  duration_ms   INTEGER,
  width         INTEGER,
  height        INTEGER,
  blur_preview  TEXT,
  created_at    TEXT NOT NULL
);
