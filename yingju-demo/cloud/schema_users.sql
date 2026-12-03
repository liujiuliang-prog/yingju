-- 影视荐 · D1 用户库表结构（部署到 yingju-users 数据库）
-- 用法：npx wrangler d1 execute yingju-users --file=schema_users.sql --remote

CREATE TABLE IF NOT EXISTS "user" (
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

CREATE INDEX IF NOT EXISTS idx_mk_user ON mark(user_id, state);
CREATE INDEX IF NOT EXISTS idx_mk_state ON mark(state);

CREATE TABLE IF NOT EXISTS answer_log (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  user_id TEXT,
  movie_id INTEGER,
  state TEXT,
  created_at TEXT DEFAULT (datetime('now'))
);
