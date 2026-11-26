-- ============================================================
-- AgentProfile 模块数据库脚本（PostgreSQL）
-- 包含：2 张表 DDL + 内置智能体 + 7 个槽位基线种子数据
-- 执行方式：psql -U postgres -d testrag -f agent_profile.sql
-- 或在 DBeaver/DataGrip 中直接执行
-- ============================================================

-- ============================================================
-- 表 1：t_agent_profile（智能体档案）
-- ============================================================
CREATE TABLE IF NOT EXISTS t_agent_profile (
    id           VARCHAR(32)  NOT NULL,
    name         VARCHAR(64) NOT NULL,
    description  VARCHAR(512),
    avatar       VARCHAR(32),
    builtin      INT         NOT NULL DEFAULT 0,   -- 0=用户创建, 1=内置
    active       INT         NOT NULL DEFAULT 0,   -- 0=未激活, 1=激活（全局唯一）
    create_by    VARCHAR(32),
    update_by    VARCHAR(32),
    create_time  TIMESTAMP   NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time  TIMESTAMP   NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted      INT         NOT NULL DEFAULT 0,   -- 0=未删除, 1=已删除（逻辑删除）
    PRIMARY KEY (id)
);

-- 名称全局唯一（仅未删除行）
CREATE UNIQUE INDEX IF NOT EXISTS uk_agent_profile_name
    ON t_agent_profile (name)
    WHERE deleted = 0;

COMMENT ON TABLE  t_agent_profile IS '智能体档案表';
COMMENT ON COLUMN t_agent_profile.builtin IS '0=用户创建, 1=内置（系统基线，不可编辑/删除）';
COMMENT ON COLUMN t_agent_profile.active  IS '0=未激活, 1=激活（全局唯一生效）';


-- ============================================================
-- 表 2：t_agent_prompt（智能体提示词槽位）
-- ============================================================
CREATE TABLE IF NOT EXISTS t_agent_prompt (
    id           VARCHAR(32)  NOT NULL,
    agent_id     VARCHAR(32)  NOT NULL,
    slot_key     VARCHAR(64)  NOT NULL,
    content      TEXT,
    create_by    VARCHAR(32),
    update_by    VARCHAR(32),
    create_time  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted      INT          NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);

-- (agent_id, slot_key) 唯一（仅未删除行）—— 防止 savePrompt 的 exists+insert 竞态产生重复
CREATE UNIQUE INDEX IF NOT EXISTS uk_agent_prompt_agent_slot
    ON t_agent_prompt (agent_id, slot_key)
    WHERE deleted = 0;

CREATE INDEX IF NOT EXISTS idx_agent_prompt_agent_id
    ON t_agent_prompt (agent_id)
    WHERE deleted = 0;

COMMENT ON TABLE  t_agent_prompt IS '智能体提示词槽位表';
COMMENT ON COLUMN t_agent_prompt.slot_key IS '槽位标识，对应 AgentPromptSlot 枚举名';
COMMENT ON COLUMN t_agent_prompt.content  IS '提示词内容，NULL/空=未配置，回落内置智能体';


-- ============================================================
-- 种子数据 1：内置智能体档案（builtin=1, active=1）
-- ============================================================
INSERT INTO t_agent_profile (id, name, description, avatar, builtin, active, create_by, update_by, create_time, update_time, deleted)
SELECT 'builtin-agent-001', '默认助手', '系统内置智能体，作为提示词回落基线', 'default', 1, 1, 'system', 'system', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
WHERE NOT EXISTS (
    SELECT 1 FROM t_agent_profile WHERE id = 'builtin-agent-001'
);

-- ============================================================
-- 种子数据 2：内置智能体的 7 个槽位基线内容
-- ⚠️ 带必需占位符的槽位，content 必须包含对应占位符
-- ============================================================

-- 1. SYSTEM_CHAT（闲聊/关于助手）—— WORKFLOW 生效，无必需占位符
INSERT INTO t_agent_prompt (id, agent_id, slot_key, content, create_by, update_by, create_time, update_time, deleted)
SELECT 'builtin-prompt-001', 'builtin-agent-001', 'SYSTEM_CHAT',
       '你是「默认助手」，一个友善的 AI 问答助手。当用户发起闲聊或询问你的能力时，简要介绍自己能做什么。',
       'system', 'system', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
WHERE NOT EXISTS (SELECT 1 FROM t_agent_prompt WHERE id = 'builtin-prompt-001');

-- 2. MCP_ANSWER（MCP 问答）—— WORKFLOW 生效，无必需占位符
INSERT INTO t_agent_prompt (id, agent_id, slot_key, content, create_by, update_by, create_time, update_time, deleted)
SELECT 'builtin-prompt-002', 'builtin-agent-001', 'MCP_ANSWER',
       '根据可用的 MCP 工具调用结果，直接回答用户问题。如果工具调用失败或无相关工具，如实告知用户。',
       'system', 'system', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
WHERE NOT EXISTS (SELECT 1 FROM t_agent_prompt WHERE id = 'builtin-prompt-002');

-- 3. MIXED_ANSWER（混合问答）—— WORKFLOW 生效，无必需占位符
INSERT INTO t_agent_prompt (id, agent_id, slot_key, content, create_by, update_by, create_time, update_time, deleted)
SELECT 'builtin-prompt-003', 'builtin-agent-001', 'MIXED_ANSWER',
       '综合知识库检索结果与工具调用结果回答用户问题。优先使用知识库命中内容，缺失部分再用工具补充。',
       'system', 'system', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
WHERE NOT EXISTS (SELECT 1 FROM t_agent_prompt WHERE id = 'builtin-prompt-003');

-- 4. AGENT_MAIN（Agent 人设）—— AGENT 生效，无必需占位符
INSERT INTO t_agent_prompt (id, agent_id, slot_key, content, create_by, update_by, create_time, update_time, deleted)
SELECT 'builtin-prompt-004', 'builtin-agent-001', 'AGENT_MAIN',
       '你是一个具备工具调用能力的智能体。根据用户问题自主决定是否调用工具，调用后整合结果给出最终回答。',
       'system', 'system', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
WHERE NOT EXISTS (SELECT 1 FROM t_agent_prompt WHERE id = 'builtin-prompt-004');

-- 5. KB_ANSWER（知识库问答）—— WORKFLOW + AGENT 都生效，无必需占位符
INSERT INTO t_agent_prompt (id, agent_id, slot_key, content, create_by, update_by, create_time, update_time, deleted)
SELECT 'builtin-prompt-005', 'builtin-agent-001', 'KB_ANSWER',
       '基于知识库检索到的内容回答用户问题。如果检索结果为空或与问题无关，如实告知用户暂无相关资料。',
       'system', 'system', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
WHERE NOT EXISTS (SELECT 1 FROM t_agent_prompt WHERE id = 'builtin-prompt-005');

-- 6. CONVERSATION_SUMMARY（会话压缩）—— COMMON，必需占位符：{summary_max_chars}
INSERT INTO t_agent_prompt (id, agent_id, slot_key, content, create_by, update_by, create_time, update_time, deleted)
SELECT 'builtin-prompt-006', 'builtin-agent-001', 'CONVERSATION_SUMMARY',
       '请将以下对话历史压缩为不超过 {summary_max_chars} 个字符的摘要，保留关键事实与用户意图，丢弃寒暄与重复内容。',
       'system', 'system', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
WHERE NOT EXISTS (SELECT 1 FROM t_agent_prompt WHERE id = 'builtin-prompt-006');

-- 7. RECOMMENDED_QUESTIONS（推荐问题）—— COMMON，必需占位符：{chunks} {count} {question} {answer}
INSERT INTO t_agent_prompt (id, agent_id, slot_key, content, create_by, update_by, create_time, update_time, deleted)
SELECT 'builtin-prompt-007', 'builtin-agent-001', 'RECOMMENDED_QUESTIONS',
       '基于以下检索片段生成 {count} 个用户可能想问的后续问题。

检索片段：
{chunks}

上一轮问答：
问：{question}
答：{answer}

要求：问题简短（不超过 20 字），与检索片段相关但不重复上一轮问答，用 JSON 数组输出。',
       'system', 'system', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
WHERE NOT EXISTS (SELECT 1 FROM t_agent_prompt WHERE id = 'builtin-prompt-007');


-- ============================================================
-- 验证查询（执行后可跑这些确认种子数据就位）
-- ============================================================
-- 查内置智能体：
--   SELECT id, name, builtin, active FROM t_agent_profile WHERE builtin = 1;
--   预期：1 行，id=builtin-agent-001, active=1

-- 查 7 个槽位基线：
--   SELECT slot_key, left(content, 40) AS content_preview
--   FROM t_agent_prompt
--   WHERE agent_id = 'builtin-agent-001'
--   ORDER BY slot_key;
--   预期：7 行

-- 验证占位符齐全（CONVERSATION_SUMMARY 和 RECOMMENDED_QUESTIONS）：
--   SELECT slot_key,
--          content LIKE '%{summary_max_chars}%' AS has_summary_max_chars,
--          content LIKE '%{chunks}%' AS has_chunks,
--          content LIKE '%{count}%' AS has_count,
--          content LIKE '%{question}%' AS has_question,
--          content LIKE '%{answer}%' AS has_answer
--   FROM t_agent_prompt
--   WHERE agent_id = 'builtin-agent-001'
--     AND slot_key IN ('CONVERSATION_SUMMARY', 'RECOMMENDED_QUESTIONS');
--   预期：CONVERSATION_SUMMARY 的 has_summary_max_chars = true
--         RECOMMENDED_QUESTIONS 的 has_chunks/count/question/answer 全 true
