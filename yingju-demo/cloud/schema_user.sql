CREATE TABLE IF NOT EXISTS app_user (
  id TEXT PRIMARY KEY,
  auto_id TEXT,
  username TEXT,
  password_hash TEXT,
  email TEXT,
  phone TEXT,
  security_q TEXT,
  security_a TEXT,
  calibrated INTEGER DEFAULT 0,
  created_at TEXT DEFAULT (datetime('now'))
);
CREATE UNIQUE INDEX IF NOT EXISTS idx_app_user_name ON app_user(username COLLATE NOCASE);

CREATE TABLE IF NOT EXISTS session (
  token TEXT PRIMARY KEY,
  user_id TEXT,
  created_at TEXT DEFAULT (datetime('now')),
  expires_at TEXT
);
CREATE INDEX IF NOT EXISTS idx_session_user ON session(user_id);

CREATE TABLE IF NOT EXISTS mark (
  user_id TEXT,
  movie_id INTEGER,
  state TEXT,
  scene TEXT,
  created_at TEXT DEFAULT (datetime('now')),
  PRIMARY KEY (user_id, movie_id)
);
CREATE INDEX IF NOT EXISTS idx_mark_user ON mark(user_id, state);

-- 已观看独立保存，避免与喜欢/一般般/不喜欢三态互相覆盖
CREATE TABLE IF NOT EXISTS user_watched (
  user_id TEXT,
  movie_id INTEGER,
  created_at TEXT DEFAULT (datetime('now')),
  PRIMARY KEY (user_id, movie_id)
);

-- L2 行为信号：只追加，不回写 L1 显式库；画像引擎消费 L1+L2 合并层
CREATE TABLE IF NOT EXISTS user_event (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  user_id TEXT,
  work_id INTEGER,
  kind TEXT,
  source TEXT,
  payload TEXT,
  created_at TEXT DEFAULT (datetime('now'))
);
CREATE INDEX IF NOT EXISTS idx_user_event_user ON user_event(user_id, created_at);
CREATE INDEX IF NOT EXISTS idx_user_event_work ON user_event(work_id, kind);

-- 近期搜索词：登录用户存 D1（跨设备共享），按 query 去重、重复词置顶。
-- 未登录时由前端存 localStorage，登录后合并上报。
CREATE TABLE IF NOT EXISTS search_history (
  user_id TEXT,
  query TEXT,
  scope TEXT DEFAULT 'all',
  hits INTEGER DEFAULT 1,
  created_at TEXT DEFAULT (datetime('now')),
  PRIMARY KEY (user_id, query)
);
CREATE INDEX IF NOT EXISTS idx_search_hist_user ON search_history(user_id, created_at);

-- 冷启动画像：性别 / 出生年代 / 语言与地区偏好 / 自选最爱影片与影人（全部选填）
-- experience = novice / casual / enthusiast（阅历）
-- generation = g10/g00/g90/g80/g70/g60/g50（十年一档出生年代，界面展示客观出生年份区间）
-- age 不再由用户填写：由 generation 的出生年份区间中点推算，未选则为 0（见 age_from_generation）
-- preferred_langs = zh/ja/ko/en_other；preferred_regions = cn/hk/tw/jp/kr/us/eu
CREATE TABLE IF NOT EXISTS user_taste (
  user_id TEXT PRIMARY KEY,
  gender TEXT,
  age INTEGER,
  fav_movies TEXT,
  fav_people TEXT,
  experience TEXT DEFAULT 'casual',
  generation TEXT,
  preferred_langs TEXT,
  preferred_regions TEXT,
  ui_lang TEXT,
  updated_at TEXT DEFAULT (datetime('now'))
);

CREATE TABLE IF NOT EXISTS answer_log (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  user_id TEXT,
  movie_id INTEGER,
  state TEXT,
  created_at TEXT DEFAULT (datetime('now'))
);

-- 观影偏好初探 v1.1：L1 显式口味档案（说出口的喜欢 / 偏爱方向 / 猜片反馈分开存）。
-- user_taste 只由此派生（L3），guess_feedback 的 unknown 不写 mark，也不当 neutral。
CREATE TABLE IF NOT EXISTS user_taste_profile (
  user_id TEXT PRIMARY KEY,
  profile_version TEXT,
  data TEXT,
  updated_at TEXT DEFAULT (datetime('now'))
);
