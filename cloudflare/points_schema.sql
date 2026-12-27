-- xtby 积分 / 卡密系统表结构（Worker 首次调用会自动执行同样的 CREATE IF NOT EXISTS）
-- 可直接在 D1 控制台执行，便于提前建表或审阅

CREATE TABLE IF NOT EXISTS points_users (
  id TEXT PRIMARY KEY,
  username TEXT NOT NULL COLLATE NOCASE UNIQUE,
  password_hash TEXT NOT NULL,
  password_salt TEXT NOT NULL,
  points INTEGER NOT NULL DEFAULT 0,
  last_sign_in_date TEXT,
  sign_in_streak INTEGER NOT NULL DEFAULT 0,
  disabled INTEGER NOT NULL DEFAULT 0,
  daily_reward INTEGER,
  created_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS points_logs (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  user_id TEXT NOT NULL,
  delta INTEGER NOT NULL,
  reason TEXT NOT NULL,
  ref TEXT,
  created_at TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_points_logs_user ON points_logs (user_id, id DESC);

-- 充值积分用的卡密（管理员后台生成）
CREATE TABLE IF NOT EXISTS points_codes (
  code TEXT PRIMARY KEY,
  value INTEGER NOT NULL,
  max_uses INTEGER NOT NULL DEFAULT 1,
  used_count INTEGER NOT NULL DEFAULT 0,
  expires_at TEXT,
  created_at TEXT NOT NULL,
  note TEXT
);

CREATE TABLE IF NOT EXISTS points_redemptions (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  code TEXT NOT NULL,
  user_id TEXT NOT NULL,
  value INTEGER NOT NULL,
  created_at TEXT NOT NULL
);

-- 积分兑换下载订单
CREATE TABLE IF NOT EXISTS points_orders (
  id TEXT PRIMARY KEY,
  user_id TEXT NOT NULL,
  item_id TEXT NOT NULL,
  item_name TEXT,
  cost INTEGER NOT NULL,
  share_id TEXT NOT NULL,
  created_at TEXT NOT NULL,
  expires_at INTEGER NOT NULL,
  downloads_left INTEGER NOT NULL DEFAULT 1,
  revoked INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS idx_points_orders_user ON points_orders (user_id, created_at DESC);

CREATE TABLE IF NOT EXISTS points_sessions (
  token_hash TEXT PRIMARY KEY,
  user_id TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  expires_at INTEGER NOT NULL
);

-- 卡密库存：管理员添加，用户兑换成功即从本表删除（自动下架）
CREATE TABLE IF NOT EXISTS points_card_stock (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  code TEXT NOT NULL UNIQUE,
  item_id TEXT NOT NULL,
  note TEXT,
  created_at TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_points_card_stock_item ON points_card_stock (item_id, id);

-- 卡密兑换记录：用户侧长期保留查询（库存删除后这里仍保留卡密）
CREATE TABLE IF NOT EXISTS points_card_redemptions (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  user_id TEXT NOT NULL,
  username TEXT,
  code TEXT NOT NULL,
  item_id TEXT NOT NULL,
  item_name TEXT,
  cost INTEGER NOT NULL,
  created_at TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_points_card_redemptions_user ON points_card_redemptions (user_id, id DESC);

-- 卡密商品（后台可改价格/名称/启用状态；首次调用 Worker 时按默认项写入）
CREATE TABLE IF NOT EXISTS points_card_products (
  id TEXT PRIMARY KEY,
  name TEXT NOT NULL,
  description TEXT,
  cost INTEGER NOT NULL,
  enabled INTEGER NOT NULL DEFAULT 1,
  sort INTEGER NOT NULL DEFAULT 0,
  created_at TEXT NOT NULL
);

-- 全局设置（daily_reward / signup_bonus）
CREATE TABLE IF NOT EXISTS points_settings (
  key TEXT PRIMARY KEY,
  value TEXT NOT NULL
);

-- 后台登录会话（Cookie，12 小时）
CREATE TABLE IF NOT EXISTS points_admin_sessions (
  token_hash TEXT PRIMARY KEY,
  created_at INTEGER NOT NULL,
  expires_at INTEGER NOT NULL,
  ip TEXT
);

-- 后台操作审计
CREATE TABLE IF NOT EXISTS points_admin_audit (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  action TEXT NOT NULL,
  target TEXT,
  detail TEXT,
  ip TEXT,
  created_at TEXT NOT NULL
);

-- 登录失败限流
CREATE TABLE IF NOT EXISTS points_login_guard (
  key TEXT PRIMARY KEY,
  fails INTEGER NOT NULL DEFAULT 0,
  first_at INTEGER NOT NULL,
  blocked_until INTEGER NOT NULL DEFAULT 0
);

-- 后台发布的驱动
CREATE TABLE IF NOT EXISTS points_drivers (
  id TEXT PRIMARY KEY,
  name TEXT NOT NULL,
  description TEXT,
  kernel_key TEXT,
  version TEXT,
  cost INTEGER NOT NULL DEFAULT 0,
  r2_key TEXT NOT NULL,
  file_name TEXT NOT NULL,
  file_size INTEGER NOT NULL DEFAULT 0,
  content_type TEXT,
  enabled INTEGER NOT NULL DEFAULT 1,
  created_at TEXT NOT NULL,
  updated_at TEXT
);
-- points_orders 另需：ALTER TABLE points_orders ADD COLUMN driver_id TEXT;
