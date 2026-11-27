-- A single-row table, not a general key/value store: today there is exactly
-- one fact worth stamping on a database's identity, and nothing reads this
-- table by key — only ever the one row. A general table earns its shape once
-- something actually reads it generically; until then this is the smaller,
-- honest thing.
--
-- `value` is minted once, here, at migration time — never by the app — so a
-- fresh database gets a new one only by re-running this migration, which
-- only happens when the database (and with it, `schema_migrations`) is gone.
-- A restart or a backup-restore carries the same database file forward, so
-- the runner skips this step (already stamped) and the value is unchanged.
CREATE TABLE IF NOT EXISTS history_epoch (
  value TEXT NOT NULL
);

INSERT INTO history_epoch (value) VALUES (lower(hex(randomblob(16))));
