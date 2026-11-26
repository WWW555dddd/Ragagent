-- 智能体提示词槽位表
-- 一个智能体（t_agent_profile.id）对应多条槽位记录
-- slot_key 取值见 AgentPromptSlot 枚举（Phase 0 Part 2 创建）
-- content 为 NULL 或空串时视为「未配置」，运行时自动回落内置智能体
CREATE TABLE IF NOT EXISTS t_agent_prompt (
    id          VARCHAR(20)  NOT NULL PRIMARY KEY,
    agent_id    VARCHAR(20)  NOT NULL,
    slot_key    VARCHAR(64)  NOT NULL,
    content     TEXT,
    create_by   VARCHAR(20),
    update_by   VARCHAR(20),
    create_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted     SMALLINT     NOT NULL DEFAULT 0
);

-- 内置智能体的槽位种子数据（7 个槽位，全部非空）
INSERT INTO t_agent_prompt
    (id, agent_id, slot_key, content, create_by, update_by, create_time, update_time)
VALUES
    ('1935000000000000001', '1935000000000000999', 'SYSTEM_CHAT',       '你是 testrag 智能助手，能处理智能文档检索与问答。',                       'system', 'system', '2026-10-13 10:00:00', '2026-10-13 10:00:00'),
    ('1935000000000000002', '1935000000000000999', 'MCP_ANSWER',        '你通过 MCP 工具获取数据后进行综合回答。',                                'system', 'system', '2026-10-13 10:00:00', '2026-10-13 10:00:00'),
    ('1935000000000000003', '1935000000000000999', 'MIXED_ANSWER',      '你综合多个数据源的结果进行回答。',                                      'system', 'system', '2026-10-13 10:00:00', '2026-10-13 10:00:00'),
    ('1935000000000000004', '1935000000000000999', 'AGENT_MAIN',        '你是一个自主决策的 ReAct Agent，根据用户意图选择合适的工具。',           'system', 'system', '2026-10-13 10:00:00', '2026-10-13 10:00:00'),
    ('1935000000000000005', '1935000000000000999', 'KB_ANSWER',         '基于检索到的文档内容回答问题，确保答案准确有据可依。',                   'system', 'system', '2026-10-13 10:00:00', '2026-10-13 10:00:00'),
    ('1935000000000000006', '1935000000000000999', 'CONVERSATION_SUMMARY', '请将以下对话压缩为不超过 {summary_max_chars} 字的摘要。',             'system', 'system', '2026-10-13 10:00:00', '2026-10-13 10:00:00'),
    ('1935000000000000007', '1935000000000000999', 'RECOMMENDED_QUESTIONS', '基于以下文档片段 {chunks} 和用户问题「{question}」，请生成 {count} 个推荐问题。', 'system', 'system', '2026-10-13 10:00:00', '2026-10-13 10:00:00')
ON CONFLICT (id) DO NOTHING;
