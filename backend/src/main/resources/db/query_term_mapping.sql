-- 关键词映射表（t_query_term_mapping）
-- match_type: 1 精确匹配 2 前缀匹配 3 正则匹配 4 整词匹配
-- priority:   数值越小优先级越高
-- enabled:    1 生效 0 禁用
-- deleted:    逻辑删除标记（配合 MyBatis-Plus @TableLogic）
CREATE TABLE IF NOT EXISTS t_query_term_mapping (
    id          VARCHAR(20)  NOT NULL PRIMARY KEY,
    domain      VARCHAR(64),
    source_term VARCHAR(128) NOT NULL,
    target_term VARCHAR(128) NOT NULL,
    match_type  SMALLINT     NOT NULL DEFAULT 1,
    priority    INTEGER      NOT NULL DEFAULT 100,
    enabled     SMALLINT     NOT NULL DEFAULT 1,
    remark      VARCHAR(255),
    create_by   VARCHAR(20),
    update_by   VARCHAR(20),
    create_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted     SMALLINT     NOT NULL DEFAULT 0
);

-- 测试数据：10 条，覆盖 4 种 match_type、priority 10~100 各不同、2 条 enabled=0、3 条含「花呗」
INSERT INTO t_query_term_mapping
    (id, domain, source_term, target_term, match_type, priority, enabled, remark, create_by, update_by, create_time, update_time)
VALUES
    ('1935000000000000001', 'payment',    '花呗',                '蚂蚁花呗',       1, 10,  1, '精确匹配：花呗 → 蚂蚁花呗',          'admin', 'admin', '2026-10-13 10:00:00', '2026-10-13 10:00:00'),
    ('1935000000000000002', 'payment',    '花呗分期',            '蚂蚁花呗分期',   2, 20,  1, '前缀匹配：花呗分期',                 'admin', 'admin', '2026-10-13 10:01:00', '2026-10-13 10:01:00'),
    ('1935000000000000003', 'e-commerce', '开通花呗',            '花呗开通流程',   4, 30,  1, '整词匹配：开通花呗',                 'admin', 'admin', '2026-10-13 10:02:00', '2026-10-13 10:02:00'),
    ('1935000000000000004', 'payment',    '余额宝',              '余额宝理财',     1, 40,  1, '精确匹配：余额宝 → 余额宝理财',      'admin', 'admin', '2026-10-13 10:03:00', '2026-10-13 10:03:00'),
    ('1935000000000000005', 'payment',    '借呗',                '蚂蚁借呗',       3, 50,  0, '正则匹配（禁用中）',                 'admin', 'admin', '2026-10-13 10:04:00', '2026-10-13 10:04:00'),
    ('1935000000000000006', 'logistics',  '快递单号',            '物流单号',       1, 60,  1, '精确匹配：快递单号 → 物流单号',      'admin', 'admin', '2026-10-13 10:05:00', '2026-10-13 10:05:00'),
    ('1935000000000000007', 'logistics',  '退货运费',            '运费险',         2, 70,  0, '前缀匹配（禁用中）',                 'admin', 'admin', '2026-10-13 10:06:00', '2026-10-13 10:06:00'),
    ('1935000000000000008', 'account',    '改密',                '修改密码',       4, 80,  1, '整词匹配：改密 → 修改密码',          'admin', 'admin', '2026-10-13 10:07:00', '2026-10-13 10:07:00'),
    ('1935000000000000009', 'account',    '^(忘记|找回)密码$',   '找回密码流程',   3, 90,  1, '正则匹配：忘记/找回密码',            'admin', 'admin', '2026-10-13 10:08:00', '2026-10-13 10:08:00'),
    ('1935000000000000010', 'general',    '客服',                '人工客服',       1, 100, 1, '精确匹配：客服 → 人工客服',          'admin', 'admin', '2026-10-13 10:09:00', '2026-10-13 10:09:00')
ON CONFLICT (id) DO NOTHING;
