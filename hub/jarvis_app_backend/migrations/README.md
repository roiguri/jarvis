# Migrations

The database is carried forward, never wiped. `schema.sql` (one directory up) is
the frozen **baseline** — the schema as it stood when migrations were switched on
— and is version 0. Every schema change *after* that is a file here:

    NNNN_short_name.sql          e.g. 0001_add_message_edited_at.sql

- `NNNN` is a zero-padded version, ascending from `0001`. It is the integer the
  runner records in `schema_migrations`; files are applied in that order.
- A file may hold several statements — and a trigger's `BEGIN ... END` body counts
  as one statement, not severed at its inner `;`. Terminate every statement with `;`.
- Each file is applied exactly once, inside one transaction with its version stamp,
  and is never edited afterwards: a change that needs undoing is a *new* migration,
  not an edit to a landed one.

The runner is `init_db` in `../db.py`. A fresh database replays the baseline and
then every file here; an existing one applies only what it has not yet recorded.
