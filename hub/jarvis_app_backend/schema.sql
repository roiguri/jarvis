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
  created_at     TEXT NOT NULL,
  disabled_at    TEXT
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
