-- ============================================
-- AI Java Multi-Agent Studio 数据库
-- SQLite 语法（与 MySQL 几乎一致）
-- ============================================

-- Worker 配置表
CREATE TABLE IF NOT EXISTS workers (
    id              INTEGER PRIMARY KEY AUTOINCREMENT,
    name            TEXT    NOT NULL,
    system_prompt   TEXT    NOT NULL,
    model           TEXT    NOT NULL,
    provider        TEXT    NOT NULL CHECK(provider IN ('local', 'cloud')),
    is_leader       INTEGER NOT NULL DEFAULT 0 CHECK(is_leader IN (0, 1)),
    created_at      INTEGER NOT NULL,
    updated_at      INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_workers_provider ON workers(provider);

-- ⭐ 唯一 Leader:SQLite 部分唯一索引,保证最多 1 个 is_leader=1
CREATE UNIQUE INDEX IF NOT EXISTS uniq_workers_leader
    ON workers(is_leader) WHERE is_leader = 1;

-- ⭐ 老库升级兼容:加 is_leader 列
-- (启动前手动用 sqlite3 ALTER 一次,这里不再写 ALTER 避免重启冲突)

-- 讨论记录表
CREATE TABLE IF NOT EXISTS discussions (
    id              TEXT    PRIMARY KEY,
    topic           TEXT    NOT NULL,
    leader_provider TEXT    NOT NULL,
    leader_model    TEXT    NOT NULL,
    status          TEXT    NOT NULL DEFAULT 'pending',
    created_at      INTEGER NOT NULL,
    finished_at     INTEGER,
    error_msg       TEXT
);

-- ⭐ 老库升级兼容:如果表已存在但缺 error_msg 列,自动加上
-- SQLite 不支持 ADD COLUMN 的 IF NOT EXISTS,用程序侧捕错兜底
-- (Spring SQL init 在每次启动都跑一遍,DDL 重复执行报错被吃掉即可)

CREATE INDEX IF NOT EXISTS idx_discussions_created ON discussions(created_at DESC);

-- ============================================
-- ⭐ 消息表(改写)—— 一条记录对应一次 SSE 事件
-- 设计原则:
--   1) 8 种 kind 与 SSE 事件一一对应,反查/重放都自然
--   2) Worker 字段(worker_model/provider/subtask_desc)只在 worker_done 时填
--   3) speaker_name 是给人看的名字,避免前端硬编码规则
-- ============================================
CREATE TABLE IF NOT EXISTS messages (
    id              INTEGER PRIMARY KEY AUTOINCREMENT,
    discussion_id   TEXT    NOT NULL,
    kind            TEXT    NOT NULL CHECK(kind IN (
                        'start', 'phase', 'plan_done',
                        'worker_start', 'worker_done',
                        'final_answer', 'done', 'error',
                        'user'                  -- 用户原始输入(单独一条)
                    )),
    speaker_name    TEXT    NOT NULL,
    role            TEXT    NOT NULL CHECK(role IN ('user','assistant','system')),
    content         TEXT    NOT NULL,
    worker_model    TEXT,
    worker_provider TEXT    CHECK(worker_provider IS NULL OR worker_provider IN ('local','cloud')),
    subtask_desc    TEXT,
    timestamp       INTEGER NOT NULL,
    FOREIGN KEY(discussion_id) REFERENCES discussions(id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_messages_discussion ON messages(discussion_id);
CREATE INDEX IF NOT EXISTS idx_messages_kind ON messages(discussion_id, kind);
