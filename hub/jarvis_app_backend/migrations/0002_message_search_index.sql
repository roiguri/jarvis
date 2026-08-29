-- An ordinary FTS5 table — deliberately neither external-content nor
-- contentless. What is searched does not exist as a column: `body` is
-- *derived*, a message's own `text` joined to its block's `summary`. An
-- external-content table can only mirror a column the content table actually
-- has, and a contentless one cannot take the UPDATE that a re-summarised block
-- needs. So the index keeps its own copy of the derived text, and that
-- duplication is the price of indexing something `messages` does not store.
CREATE VIRTUAL TABLE IF NOT EXISTS messages_fts USING fts5(body);

-- The derived body, spelled out below four times over — once per trigger and
-- once for the backfill. SQLite has no way to name an expression and share it,
-- so the four copies must be changed together; a divergence would leave rows
-- indexed under a body no query could predict.
--
-- `blocks` holds a JSON array, and a message carries at most one block (the
-- send path validates that), so the summary is reachable by subscript with no
-- aggregation and no join. `summary` is required on every block kind, which is
-- what keeps kinds that do not exist yet covered by this one expression.
-- `coalesce` on both halves is load-bearing: either column may be NULL, and
-- concatenating a NULL in SQLite yields NULL, which would index nothing at all.

CREATE TRIGGER IF NOT EXISTS messages_fts_after_insert
AFTER INSERT ON messages
BEGIN
  INSERT INTO messages_fts (rowid, body)
  VALUES (
    new.id,
    coalesce(new.text, '') || ' ' || coalesce(json_extract(new.blocks, '$[0].summary'), '')
  );
END;

-- Scoped to the two columns the body reads. Unscoped, every delivery stamp
-- would rewrite an index row that cannot have changed — `stamp_delivered`
-- touches `delivered_at` alone, and it runs on the hot path of every message
-- the agent receives.
CREATE TRIGGER IF NOT EXISTS messages_fts_after_update
AFTER UPDATE OF text, blocks ON messages
BEGIN
  UPDATE messages_fts
  SET body =
    coalesce(new.text, '') || ' ' || coalesce(json_extract(new.blocks, '$[0].summary'), '')
  WHERE rowid = new.id;
END;

CREATE TRIGGER IF NOT EXISTS messages_fts_after_delete
AFTER DELETE ON messages
BEGIN
  DELETE FROM messages_fts WHERE rowid = old.id;
END;

-- The triggers above only ever fire on future writes, so everything already
-- accumulated has to be indexed here, explicitly.
--
-- `INSERT INTO messages_fts(messages_fts) VALUES('rebuild')` is the command
-- this looks like it should be and is not: it rebuilds the index from content
-- the FTS table already holds, which for rows it has never seen is nothing. It
-- would succeed, silently, and index zero rows.
INSERT INTO messages_fts (rowid, body)
SELECT
  id,
  coalesce(text, '') || ' ' || coalesce(json_extract(blocks, '$[0].summary'), '')
FROM messages;
