-- Latest typed device-observed signal snapshot per (device_id, kind).
-- References devices(device_id) ON DELETE CASCADE so a hard-deleted device
-- leaves no orphan rows; soft-revoked devices are filtered out on read
-- (`WHERE d.revoked_at IS NULL`), matching push_registrations.
CREATE TABLE IF NOT EXISTS device_signals (
  device_id    TEXT NOT NULL REFERENCES devices(device_id) ON DELETE CASCADE,
  kind         TEXT NOT NULL,
  payload      TEXT NOT NULL,
  observed_at  TEXT NOT NULL,
  updated_at   TEXT NOT NULL,
  PRIMARY KEY (device_id, kind)
);

CREATE INDEX IF NOT EXISTS idx_device_signals_kind ON device_signals (kind);
