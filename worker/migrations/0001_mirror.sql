-- Mind-Ur-Set D1 mirror schema (Proposal §7.1, §8.2; F-15, UC-22, NFR-08).
--
-- Privacy by construction:
-- - `summary_mirror` contains no free-text column; every column is an integer,
--   a fixed enum, or a fixed-format opaque hex/UUID identifier.
-- - `backup_mirror` stores only an opaque client-encrypted ciphertext BLOB;
--   the Worker and anyone holding the database cannot read its contents.

CREATE TABLE IF NOT EXISTS summary_mirror (
  user_key TEXT NOT NULL
    CHECK (length(user_key) = 64 AND user_key NOT GLOB '*[^0-9a-f]*'),
  session_key TEXT NOT NULL
    CHECK (
      (length(session_key) = 64 AND session_key NOT GLOB '*[^0-9a-f]*')
      OR (
        length(session_key) = 36
        AND session_key LIKE '________-____-____-____-____________'
        AND session_key NOT GLOB '*[^0-9a-f-]*'
      )
    ),
  period_start INTEGER NOT NULL CHECK (period_start >= 0),
  period_end INTEGER NOT NULL CHECK (period_end >= period_start),
  check_in_count INTEGER NOT NULL CHECK (check_in_count >= 0),
  reframe_count INTEGER NOT NULL CHECK (reframe_count >= 0),
  journal_count INTEGER NOT NULL CHECK (journal_count >= 0),
  trend TEXT NOT NULL
    CHECK (trend IN ('IMPROVING', 'STEADY', 'DIPPING', 'INSUFFICIENT_DATA')),
  risk_level TEXT NOT NULL
    CHECK (risk_level IN ('L0', 'L1', 'L2', 'L3')),
  written_at INTEGER NOT NULL CHECK (written_at >= 0),
  PRIMARY KEY (user_key, session_key)
) STRICT;

CREATE TABLE IF NOT EXISTS backup_mirror (
  user_key TEXT PRIMARY KEY
    CHECK (length(user_key) = 64 AND user_key NOT GLOB '*[^0-9a-f]*'),
  envelope_version TEXT NOT NULL
    CHECK (envelope_version IN ('v1')),
  ciphertext BLOB NOT NULL
    CHECK (typeof(ciphertext) = 'blob' AND length(ciphertext) > 0 AND length(ciphertext) <= 1048576),
  includes_journal INTEGER NOT NULL
    CHECK (includes_journal IN (0, 1)),
  byte_size INTEGER NOT NULL
    CHECK (byte_size > 0 AND byte_size <= 1048576 AND byte_size = length(ciphertext)),
  written_at INTEGER NOT NULL CHECK (written_at >= 0)
) STRICT;

CREATE INDEX IF NOT EXISTS idx_summary_mirror_written_at
  ON summary_mirror (written_at);

CREATE INDEX IF NOT EXISTS idx_backup_mirror_written_at
  ON backup_mirror (written_at);
