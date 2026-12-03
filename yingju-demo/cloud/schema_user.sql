CREATE TABLE IF NOT EXISTS app_user (
  id TEXT PRIMARY KEY,
  auto_id TEXT,
  username TEXT,
  created_at TEXT DEFAULT (datetime('now'))
);

CREATE TABLE IF NOT EXISTS mark (
  user_id TEXT,
  movie_id INTEGER,
  state TEXT,
  scene TEXT,
  created_at TEXT DEFAULT (datetime('now')),
  PRIMARY KEY (user_id, movie_id)
);

CREATE INDEX IF NOT EXISTS idx_mark_user ON mark(user_id, state);

CREATE TABLE IF NOT EXISTS answer_log (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  user_id TEXT,
  movie_id INTEGER,
  state TEXT,
  created_at TEXT DEFAULT (datetime('now'))
);
